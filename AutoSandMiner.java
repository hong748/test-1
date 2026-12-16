package dev.autosuite.addon.modules;

import dev.autosuite.addon.AutoSuiteAddon;
import dev.autosuite.addon.util.Mining;
import dev.autosuite.addon.util.Tools;
import meteordevelopment.meteorclient.events.world.TickEvent;
import meteordevelopment.meteorclient.settings.*;
import meteordevelopment.meteorclient.systems.modules.Module;
import meteordevelopment.meteorclient.systems.modules.Modules;
import meteordevelopment.meteorclient.utils.player.InvUtils;
import meteordevelopment.meteorclient.utils.world.BlockUtils;
import meteordevelopment.orbit.EventHandler;
import net.minecraft.core.BlockPos;
import net.minecraft.tags.ItemTags;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;

import java.util.List;

import static meteordevelopment.meteorclient.MeteorClient.mc;

public class AutoSandMiner extends Module {
    private final SettingGroup sgGeneral = settings.getDefaultGroup();

    private final Setting<List<Block>> blocks = sgGeneral.add(new BlockListSetting.Builder()
        .name("blocks").description("Falling blocks to mine.")
        .defaultValue(Blocks.SAND, Blocks.RED_SAND).build());

    private final Setting<Double> range = sgGeneral.add(new DoubleSetting.Builder()
        .name("range").description("Max distance (capped by server reach).")
        .defaultValue(4.5).range(1, 6).sliderRange(1, 6).build());

    private final Setting<Integer> delay = sgGeneral.add(new IntSetting.Builder()
        .name("delay").description("Ticks to wait after each broken block.")
        .defaultValue(0).range(0, 20).sliderRange(0, 20).build());

    private final Setting<Boolean> shovelFromInventory = sgGeneral.add(new BoolSetting.Builder()
        .name("fetch-shovel").description("If there is no shovel in the hotbar, move one from the main inventory.")
        .defaultValue(true).build());

    private final Setting<Boolean> requireExposed = sgGeneral.add(new BoolSetting.Builder()
        .name("only-exposed").description("Only mine sand that touches a non-solid block.")
        .defaultValue(true).build());

    private final Setting<Boolean> pauseFull = sgGeneral.add(new BoolSetting.Builder()
        .name("pause-on-full-inventory").defaultValue(true).build());

    private final Setting<Integer> minDurability = sgGeneral.add(new IntSetting.Builder()
        .name("min-durability").description("Shovels with this many uses left or fewer are not used; pauses if it is the only one.")
        .defaultValue(10).range(1, 500).sliderRange(1, 100).build());

    private final Setting<Boolean> rotate = sgGeneral.add(new BoolSetting.Builder()
        .name("rotate").defaultValue(true).build());

    private final Setting<Boolean> swing = sgGeneral.add(new BoolSetting.Builder()
        .name("swing").defaultValue(true).build());

    private BlockPos target;
    private int timer;
    private boolean paused;

    public AutoSandMiner() {
        super(AutoSuiteAddon.CATEGORY, "auto-sand-miner",
            "Mines nearby sand from the top layer down within reach, using a shovel when available.");
    }

    @Override
    public void onDeactivate() {
        target = null;
        paused = false;
        Mining.stop();
    }

    @EventHandler
    private void onTick(TickEvent.Pre event) {
        if (mc.player == null || mc.level == null || mc.gameMode == null) return;
        if (Modules.get().get(AutoEatPlus.class).eating || mc.screen != null) return; // eating / a GUI (shop) is open

        if (pauseFull.get() && Tools.inventoryFull()) {
            if (!paused) { paused = true; warning("Paused: inventory full."); Mining.stop(); }
            target = null;
            return;
        }
        if (paused) { paused = false; info("Resumed."); }

        if (timer > 0) { timer--; return; }

        if (shovelFromInventory.get()) fetchShovel();

        if (target == null || !isValid(target)) target = findTarget();
        if (target == null) return;

        Mining.Result result = Mining.mine(target, minDurability.get(), rotate.get(), swing.get());
        switch (result) {
            case LOW_DURABILITY -> {
                if (!paused) { paused = true; warning("Paused: shovel durability low."); Mining.stop(); }
                target = null;
            }
            case NO_TOOL -> target = null;
            case MINING -> {
                if (mc.level.getBlockState(target).isAir()) {
                    target = null;
                    timer = delay.get();
                }
            }
        }
    }

    private void fetchShovel() {
        for (int i = 0; i < 9; i++) {
            if (mc.player.getInventory().getItem(i).is(ItemTags.SHOVELS)) return; // already in hotbar
        }
        for (int i = 9; i < 36; i++) {
            ItemStack s = mc.player.getInventory().getItem(i);
            if (s.is(ItemTags.SHOVELS) && !Tools.isLow(s, minDurability.get())) {
                int hotbar = mc.player.getInventory().getSelectedSlot();
                InvUtils.move().from(i).toHotbar(hotbar);
                timer = 3; // let the inventory sync
                return;
            }
        }
    }

    private double reach() {
        return Math.min(range.get(), mc.player.blockInteractionRange());
    }

    private boolean isValid(BlockPos pos) {
        BlockState state = mc.level.getBlockState(pos);
        if (!blocks.get().contains(state.getBlock())) return false;
        double r = reach();
        return mc.player.getEyePosition().distanceToSqr(Vec3.atCenterOf(pos)) <= r * r;
    }

    /** Highest layer first, nearest block within the layer. */
    private BlockPos findTarget() {
        double r = reach();
        int ri = (int) Math.ceil(r);
        BlockPos pp = mc.player.blockPosition();
        Vec3 eye = mc.player.getEyePosition();
        BlockPos.MutableBlockPos mut = new BlockPos.MutableBlockPos();

        for (int y = pp.getY() + ri; y >= pp.getY() - ri; y--) {
            BlockPos best = null;
            double bestDist = Double.MAX_VALUE;

            for (int x = pp.getX() - ri; x <= pp.getX() + ri; x++) {
                for (int z = pp.getZ() - ri; z <= pp.getZ() + ri; z++) {
                    mut.set(x, y, z);
                    if (!isValid(mut)) continue;
                    if (requireExposed.get() && !BlockUtils.isExposed(mut)) continue;

                    double d = eye.distanceToSqr(Vec3.atCenterOf(mut));
                    if (d < bestDist) { bestDist = d; best = mut.immutable(); }
                }
            }
            if (best != null) return best;
        }
        return null;
    }
}
