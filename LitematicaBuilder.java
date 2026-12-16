package dev.autosuite.addon.modules;

import dev.autosuite.addon.AutoSuiteAddon;
import dev.autosuite.addon.util.Mining;
import dev.autosuite.addon.util.SchematicBridge;
import meteordevelopment.meteorclient.events.world.TickEvent;
import meteordevelopment.meteorclient.settings.*;
import meteordevelopment.meteorclient.systems.modules.Module;
import meteordevelopment.meteorclient.systems.modules.Modules;
import meteordevelopment.meteorclient.utils.player.FindItemResult;
import meteordevelopment.meteorclient.utils.player.InvUtils;
import meteordevelopment.meteorclient.utils.world.BlockUtils;
import meteordevelopment.orbit.EventHandler;
import net.minecraft.core.BlockPos;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BedPart;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

import static meteordevelopment.meteorclient.MeteorClient.mc;

public class LitematicaBuilder extends Module {
    private final SettingGroup sgGeneral = settings.getDefaultGroup();

    private final Setting<Integer> placeDelay = sgGeneral.add(new IntSetting.Builder()
        .name("place-delay").description("Ticks to wait between placement rounds.")
        .defaultValue(2).range(0, 40).sliderRange(0, 20).build());

    private final Setting<Integer> blocksPerRound = sgGeneral.add(new IntSetting.Builder()
        .name("blocks-per-round").description("Blocks placed per round.")
        .defaultValue(1).range(1, 10).sliderRange(1, 5).build());

    private final Setting<Double> range = sgGeneral.add(new DoubleSetting.Builder()
        .name("range").description("Max placement distance (capped by server reach).")
        .defaultValue(4.0).range(1, 6).sliderRange(1, 6).build());

    private final Setting<Boolean> breakMismatched = sgGeneral.add(new BoolSetting.Builder()
        .name("break-mismatched").description("Mine blocks that differ from the schematic so the right block can be placed.")
        .defaultValue(false).build());

    private final Setting<Boolean> refill = sgGeneral.add(new BoolSetting.Builder()
        .name("refill-hotbar").description("Move needed blocks from the main inventory into the hotbar.")
        .defaultValue(true).build());

    private final Setting<Integer> refillSlot = sgGeneral.add(new IntSetting.Builder()
        .name("refill-slot").description("Hotbar slot (1-9) used for refills.")
        .defaultValue(9).range(1, 9).sliderRange(1, 9).visible(refill::get).build());

    private final Setting<List<Block>> ignored = sgGeneral.add(new BlockListSetting.Builder()
        .name("ignored-blocks").description("Schematic blocks that are never placed.").build());

    private final Setting<Boolean> checkEntities = sgGeneral.add(new BoolSetting.Builder()
        .name("check-entities").description("Don't place where an entity is standing.")
        .defaultValue(true).build());

    private final Setting<Boolean> rotate = sgGeneral.add(new BoolSetting.Builder()
        .name("rotate").defaultValue(true).build());

    private final Setting<Boolean> swing = sgGeneral.add(new BoolSetting.Builder()
        .name("swing").defaultValue(true).build());

    private int timer;
    private int pending;
    private boolean warned;

    public LitematicaBuilder() {
        super(AutoSuiteAddon.CATEGORY, "litematica-builder",
            "Places missing blocks from the loaded Litematica schematic, using blocks from your inventory.");
    }

    @Override
    public void onActivate() {
        warned = false;
        if (!SchematicBridge.isLitematicaLoaded()) {
            error("Litematica is not installed.");
            toggle();
        }
    }

    @Override
    public void onDeactivate() {
        Mining.stop();
    }

    @Override
    public String getInfoString() {
        return String.valueOf(pending);
    }

    @EventHandler
    private void onTick(TickEvent.Pre event) {
        if (mc.player == null || mc.level == null || mc.gameMode == null) return;
        if (Modules.get().get(AutoEatPlus.class).eating) return;
        if (mc.player.containerMenu != mc.player.inventoryMenu) return;

        Level schematic = SchematicBridge.getSchematicWorld();
        if (schematic == null) {
            pending = 0;
            if (!warned) { warned = true; warning("No schematic loaded (or Litematica API not recognised)."); }
            return;
        }
        warned = false;

        if (timer > 0) { timer--; return; }

        List<BlockPos> missing = new ArrayList<>();
        List<BlockPos> wrong = new ArrayList<>();
        scan(schematic, missing, wrong);
        pending = missing.size() + wrong.size();

        Vec3 eye = mc.player.getEyePosition();
        // Build bottom-up so each block has support; nearest first within a layer.
        missing.sort(Comparator.<BlockPos>comparingInt(BlockPos::getY)
            .thenComparingDouble(p -> eye.distanceToSqr(Vec3.atCenterOf(p))));

        int placed = 0;
        for (BlockPos pos : missing) {
            if (placed >= blocksPerRound.get()) break;

            Item item = schematic.getBlockState(pos).getBlock().asItem();
            if (item == Items.AIR) continue;
            if (BlockUtils.getPlaceSide(pos) == null) continue; // nothing to place against yet

            FindItemResult result = InvUtils.findInHotbar(item);
            if (!result.found()) {
                if (refill.get() && refillFromInventory(item)) { timer = 3; return; }
                continue;
            }

            if (BlockUtils.place(pos, result, rotate.get(), 50, swing.get(), checkEntities.get(), true)) placed++;
        }

        if (placed > 0) {
            timer = placeDelay.get();
            return;
        }

        // Nothing placeable: optionally clear a mismatched block.
        if (breakMismatched.get() && !wrong.isEmpty()) {
            wrong.sort(Comparator.<BlockPos>comparingInt(BlockPos::getY).reversed()
                .thenComparingDouble(p -> eye.distanceToSqr(Vec3.atCenterOf(p))));
            Mining.mine(wrong.get(0), 1, rotate.get(), swing.get());
        }
    }

    private void scan(Level schematic, List<BlockPos> missing, List<BlockPos> wrong) {
        double r = Math.min(range.get(), mc.player.blockInteractionRange());
        int ri = (int) Math.ceil(r);
        Vec3 eye = mc.player.getEyePosition();
        BlockPos pp = mc.player.blockPosition();
        BlockPos.MutableBlockPos mut = new BlockPos.MutableBlockPos();

        for (int x = pp.getX() - ri; x <= pp.getX() + ri; x++) {
            for (int y = pp.getY() - ri; y <= pp.getY() + ri; y++) {
                for (int z = pp.getZ() - ri; z <= pp.getZ() + ri; z++) {
                    mut.set(x, y, z);

                    BlockState want = schematic.getBlockState(mut);
                    if (want.isAir() || ignored.get().contains(want.getBlock())) continue;
                    if (isSecondHalf(want)) continue; // placed together with the first half

                    if (eye.distanceToSqr(Vec3.atCenterOf(mut)) > r * r) continue;

                    BlockState have = mc.level.getBlockState(mut);
                    if (have.getBlock() == want.getBlock()) continue;

                    if (have.canBeReplaced()) missing.add(mut.immutable());
                    else wrong.add(mut.immutable());
                }
            }
        }
    }

    private boolean isSecondHalf(BlockState s) {
        if (s.hasProperty(BlockStateProperties.DOUBLE_BLOCK_HALF)
            && s.getValue(BlockStateProperties.DOUBLE_BLOCK_HALF) == DoubleBlockHalf.UPPER) return true;
        return s.hasProperty(BlockStateProperties.BED_PART) && s.getValue(BlockStateProperties.BED_PART) == BedPart.HEAD;
    }

    private boolean refillFromInventory(Item item) {
        for (int i = 9; i < 36; i++) {
            if (mc.player.getInventory().getItem(i).is(item)) {
                InvUtils.move().from(i).toHotbar(refillSlot.get() - 1);
                return true;
            }
        }
        return false;
    }
}
