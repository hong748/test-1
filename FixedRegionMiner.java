package dev.autosuite.addon.modules;

import dev.autosuite.addon.AutoSuiteAddon;
import dev.autosuite.addon.util.Mining;
import dev.autosuite.addon.util.Tools;
import meteordevelopment.meteorclient.events.render.Render3DEvent;
import meteordevelopment.meteorclient.events.world.TickEvent;
import meteordevelopment.meteorclient.renderer.ShapeMode;
import meteordevelopment.meteorclient.settings.*;
import meteordevelopment.meteorclient.systems.modules.Module;
import meteordevelopment.meteorclient.systems.modules.Modules;
import meteordevelopment.meteorclient.utils.render.color.SettingColor;
import meteordevelopment.meteorclient.utils.world.BlockUtils;
import meteordevelopment.orbit.EventHandler;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.LiquidBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;

import java.util.List;

import static meteordevelopment.meteorclient.MeteorClient.mc;

public class FixedRegionMiner extends Module {
    public enum ListMode { Whitelist, Blacklist }
    public enum ToolMode { Pickaxe_1x1, Hammer_3x3 }

    private final SettingGroup sgGeneral = settings.getDefaultGroup();
    private final SettingGroup sgTool = settings.createGroup("Tool");
    private final SettingGroup sgSafety = settings.createGroup("Safety");
    private final SettingGroup sgRender = settings.createGroup("Render");

    // Region
    private final Setting<BlockPos> pos1 = sgGeneral.add(new BlockPosSetting.Builder()
        .name("corner-1").description("First corner of the mining box (inclusive).")
        .defaultValue(BlockPos.ZERO).build());

    private final Setting<BlockPos> pos2 = sgGeneral.add(new BlockPosSetting.Builder()
        .name("corner-2").description("Opposite corner of the mining box (inclusive).")
        .defaultValue(BlockPos.ZERO).build());

    private final Setting<ListMode> listMode = sgGeneral.add(new EnumSetting.Builder<ListMode>()
        .name("block-filter-mode").description("Whether the block list is a whitelist or a blacklist.")
        .defaultValue(ListMode.Blacklist).build());

    private final Setting<List<Block>> blocks = sgGeneral.add(new BlockListSetting.Builder()
        .name("blocks").description("Blocks the filter applies to.")
        .defaultValue(Blocks.CHEST, Blocks.TRAPPED_CHEST, Blocks.BARREL, Blocks.ENDER_CHEST, Blocks.SPAWNER)
        .build());

    private final Setting<Double> range = sgGeneral.add(new DoubleSetting.Builder()
        .name("range").description("Max distance to mine from (capped by the server reach).")
        .defaultValue(4.5).range(1, 6).sliderRange(1, 6).build());

    private final Setting<Integer> delay = sgGeneral.add(new IntSetting.Builder()
        .name("delay").description("Ticks to wait after each broken block.")
        .defaultValue(0).range(0, 20).sliderRange(0, 20).build());

    private final Setting<Boolean> topDown = sgGeneral.add(new BoolSetting.Builder()
        .name("top-down").description("Mine layer by layer from the highest Y to the lowest.")
        .defaultValue(true).build());

    private final Setting<Boolean> requireExposed = sgGeneral.add(new BoolSetting.Builder()
        .name("only-exposed").description("Only target blocks touching a non-solid block (avoids mining through walls).")
        .defaultValue(true).build());

    private final Setting<Boolean> rotate = sgGeneral.add(new BoolSetting.Builder()
        .name("rotate").description("Look at the block while mining.").defaultValue(true).build());

    private final Setting<Boolean> swing = sgGeneral.add(new BoolSetting.Builder()
        .name("swing").description("Swing your hand client side.").defaultValue(true).build());

    // Tool
    private final Setting<ToolMode> toolMode = sgTool.add(new EnumSetting.Builder<ToolMode>()
        .name("tool-mode")
        .description("Pickaxe_1x1 = one block at a time. Hammer_3x3 = 3x3 hammer, only used where the whole 3x3 stays inside the frame.")
        .defaultValue(ToolMode.Pickaxe_1x1).build());

    private final Setting<String> hammerMatch = sgTool.add(new StringSetting.Builder()
        .name("hammer-match")
        .description("Items whose name or id contains this text are the 3x3 hammer; every other tool counts as the 1x1 pickaxe.")
        .defaultValue("hammer").build());

    private final Setting<Boolean> edgeFallback = sgTool.add(new BoolSetting.Builder()
        .name("edge-fallback")
        .description("In 3x3 mode, finish the edges the hammer can't reach without leaving the frame using the 1x1 pickaxe. Off = never mine those blocks.")
        .defaultValue(true).visible(() -> toolMode.get() == ToolMode.Hammer_3x3).build());

    // Safety
    private final Setting<Boolean> pauseFull = sgSafety.add(new BoolSetting.Builder()
        .name("pause-on-full-inventory").description("Pause when there is no free inventory slot.")
        .defaultValue(true).build());

    private final Setting<Boolean> pauseLow = sgSafety.add(new BoolSetting.Builder()
        .name("pause-on-low-durability").description("Pause when the best tool is about to break.")
        .defaultValue(true).build());

    private final Setting<Integer> minDurability = sgSafety.add(new IntSetting.Builder()
        .name("min-durability").description("A tool with this many uses left or fewer counts as low.")
        .defaultValue(10).range(1, 500).sliderRange(1, 100).build());

    private final Setting<Boolean> disableOnPause = sgSafety.add(new BoolSetting.Builder()
        .name("disable-on-pause").description("Turn the module off instead of auto-resuming when the pause reason clears.")
        .defaultValue(false).build());

    // Render
    private final Setting<Boolean> renderRegion = sgRender.add(new BoolSetting.Builder()
        .name("render-region").description("Draw the mining box.").defaultValue(true).build());

    private final Setting<ShapeMode> shapeMode = sgRender.add(new EnumSetting.Builder<ShapeMode>()
        .name("shape-mode").defaultValue(ShapeMode.Lines).build());

    private final Setting<SettingColor> sideColor = sgRender.add(new ColorSetting.Builder()
        .name("side-color").defaultValue(new SettingColor(60, 180, 120, 25)).build());

    private final Setting<SettingColor> lineColor = sgRender.add(new ColorSetting.Builder()
        .name("line-color").defaultValue(new SettingColor(60, 180, 120, 255)).build());

    private BlockPos target;
    private int timer;
    private String pausedReason;
    private boolean warnedNoHammer;

    public FixedRegionMiner() {
        super(AutoSuiteAddon.CATEGORY, "fixed-region-miner",
            "Mines every allowed block inside a fixed box with a 1x1 pickaxe or a 3x3 hammer, never breaking anything outside the box.");
    }

    @Override
    public void onActivate() {
        warnedNoHammer = false;
    }

    @Override
    public void onDeactivate() {
        target = null;
        pausedReason = null;
        Mining.stop();
    }

    @Override
    public String getInfoString() {
        return pausedReason != null ? "Paused: " + pausedReason : (toolMode.get() == ToolMode.Hammer_3x3 ? "3x3" : "1x1");
    }

    @EventHandler
    private void onTick(TickEvent.Pre event) {
        if (mc.player == null || mc.level == null || mc.gameMode == null) return;
        if (Modules.get().get(AutoEatPlus.class).eating || mc.screen != null) return; // eating / a GUI (shop) is open

        if (pauseFull.get() && Tools.inventoryFull()) {
            pause("inventory full");
            return;
        }

        if (timer > 0) {
            timer--;
            return;
        }

        if (target == null || !isValidTarget(target)) target = findTarget();

        if (target == null) {
            clearPause();
            return;
        }

        BlockState state = mc.level.getBlockState(target);

        // Decide which tool class this block gets: the hammer only if its whole 3x3 stays inside the frame.
        boolean hammer = toolMode.get() == ToolMode.Hammer_3x3 && hammerFits(target);

        if (hammer) {
            Tools.Pick hp = Tools.pickTool(state, minDurability.get(), this::isHammer);
            if (hp.slot() < 0 && !hp.onlyLowDurability()) {
                // No usable hammer in the hotbar at all.
                if (!edgeFallback.get()) {
                    pause("no 3x3 hammer in hotbar");
                    return;
                }
                if (!warnedNoHammer) {
                    warnedNoHammer = true;
                    warning("No 3x3 hammer in the hotbar, using the 1x1 pickaxe.");
                }
                hammer = false;
            }
        }

        Mining.Result result = Mining.mine(target, minDurability.get(), rotate.get(), swing.get(),
            hammer ? this::isHammer : s -> !isHammer(s));

        switch (result) {
            case LOW_DURABILITY -> {
                if (pauseLow.get()) {
                    pause("low durability");
                    return;
                }
                target = null;
            }
            case NO_TOOL -> target = null;
            case MINING -> {
                clearPause();
                if (mc.level.getBlockState(target).isAir()) {
                    target = null;
                    timer = delay.get();
                }
            }
        }
    }

    private void pause(String reason) {
        if (!reason.equals(pausedReason)) {
            pausedReason = reason;
            warning("Paused: %s.", reason);
            Mining.stop();
        }
        target = null;
        if (disableOnPause.get()) toggle();
    }

    private void clearPause() {
        if (pausedReason != null) {
            info("Resumed.");
            pausedReason = null;
        }
    }

    // ---------- tool classification ----------

    private boolean isHammer(ItemStack stack) {
        String m = hammerMatch.get().trim().toLowerCase();
        if (m.isEmpty()) return false;
        return stack.getHoverName().getString().toLowerCase().contains(m)
            || BuiltInRegistries.ITEM.getKey(stack.getItem()).toString().toLowerCase().contains(m);
    }

    /**
     * A 3x3 hammer breaks a 3x3 square perpendicular to the face you hit (the face looking at your eyes).
     * It is only safe when all 9 positions are inside the frame and none of them is a protected block.
     */
    private boolean hammerFits(BlockPos pos) {
        Vec3 c = Vec3.atCenterOf(pos);
        Vec3 e = mc.player.getEyePosition();
        double dx = Math.abs(e.x() - c.x()), dy = Math.abs(e.y() - c.y()), dz = Math.abs(e.z() - c.z());
        int axis = (dy >= dx && dy >= dz) ? 1 : (dx >= dz ? 0 : 2); // 0 = X face, 1 = Y face, 2 = Z face

        for (int a = -1; a <= 1; a++) {
            for (int b = -1; b <= 1; b++) {
                BlockPos p = switch (axis) {
                    case 0 -> pos.offset(0, a, b);
                    case 1 -> pos.offset(a, 0, b);
                    default -> pos.offset(a, b, 0);
                };

                if (!inRegion(p)) return false;

                BlockState s = mc.level.getBlockState(p);
                if (!s.isAir() && !(s.getBlock() instanceof LiquidBlock) && !isAllowed(s.getBlock())) return false;
            }
        }
        return true;
    }

    // ---------- region helpers ----------

    private int minX() { return Math.min(pos1.get().getX(), pos2.get().getX()); }
    private int minY() { return Math.min(pos1.get().getY(), pos2.get().getY()); }
    private int minZ() { return Math.min(pos1.get().getZ(), pos2.get().getZ()); }
    private int maxX() { return Math.max(pos1.get().getX(), pos2.get().getX()); }
    private int maxY() { return Math.max(pos1.get().getY(), pos2.get().getY()); }
    private int maxZ() { return Math.max(pos1.get().getZ(), pos2.get().getZ()); }

    private boolean inRegion(BlockPos p) {
        return p.getX() >= minX() && p.getX() <= maxX() && p.getY() >= minY() && p.getY() <= maxY()
            && p.getZ() >= minZ() && p.getZ() <= maxZ();
    }

    private boolean isAllowed(Block block) {
        boolean listed = blocks.get().contains(block);
        return listMode.get() == ListMode.Whitelist ? listed : !listed;
    }

    private double reach() {
        return Math.min(range.get(), mc.player.blockInteractionRange());
    }

    private boolean isValidTarget(BlockPos pos) {
        if (!inRegion(pos)) return false;

        BlockState state = mc.level.getBlockState(pos);
        if (state.isAir() || state.getBlock() instanceof LiquidBlock) return false;
        if (!isAllowed(state.getBlock()) || !BlockUtils.canBreak(pos, state)) return false;

        Vec3 eye = mc.player.getEyePosition();
        double r = reach();
        return eye.distanceToSqr(Vec3.atCenterOf(pos)) <= r * r;
    }

    /** 3x3 mode: prefer blocks where the hammer fits; edges only if edge-fallback is on. */
    private BlockPos findTarget() {
        if (toolMode.get() == ToolMode.Hammer_3x3) {
            BlockPos t = scan(true);
            if (t == null && edgeFallback.get()) t = scan(false);
            return t;
        }
        return scan(false);
    }

    private BlockPos scan(boolean hammerOnly) {
        double r = reach();
        int ri = (int) Math.ceil(r);
        BlockPos pp = mc.player.blockPosition();

        int x0 = Math.max(minX(), pp.getX() - ri), x1 = Math.min(maxX(), pp.getX() + ri);
        int y0 = Math.max(minY(), pp.getY() - ri), y1 = Math.min(maxY(), pp.getY() + ri);
        int z0 = Math.max(minZ(), pp.getZ() - ri), z1 = Math.min(maxZ(), pp.getZ() + ri);

        Vec3 eye = mc.player.getEyePosition();
        BlockPos.MutableBlockPos mut = new BlockPos.MutableBlockPos();
        BlockPos best = null;
        double bestDist = Double.MAX_VALUE;

        for (int y = y1; y >= y0; y--) {
            for (int x = x0; x <= x1; x++) {
                for (int z = z0; z <= z1; z++) {
                    mut.set(x, y, z);
                    if (!isValidTarget(mut)) continue;
                    if (requireExposed.get() && !BlockUtils.isExposed(mut)) continue;
                    if (hammerOnly && !hammerFits(mut)) continue;

                    double d = eye.distanceToSqr(Vec3.atCenterOf(mut));
                    if (d < bestDist) {
                        bestDist = d;
                        best = mut.immutable();
                    }
                }
            }
            if (topDown.get() && best != null) return best; // finished the highest layer that has work
        }

        return best;
    }

    @EventHandler
    private void onRender(Render3DEvent event) {
        if (!renderRegion.get()) return;

        event.renderer.box(minX(), minY(), minZ(), maxX() + 1, maxY() + 1, maxZ() + 1,
            sideColor.get(), lineColor.get(), shapeMode.get(), 0);
    }
}
