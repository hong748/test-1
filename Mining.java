package dev.autosuite.addon.util;

import meteordevelopment.meteorclient.utils.player.InvUtils;
import meteordevelopment.meteorclient.utils.player.Rotations;
import meteordevelopment.meteorclient.utils.world.BlockUtils;
import net.minecraft.core.BlockPos;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.state.BlockState;

import java.util.function.Predicate;

import static meteordevelopment.meteorclient.MeteorClient.mc;

/** Shared "pick tool, face block, mine block" step. Call from a TickEvent.Pre handler. */
public final class Mining {
    private Mining() {}

    public enum Result { MINING, LOW_DURABILITY, NO_TOOL }

    public static Result mine(BlockPos pos, int minDurability, boolean rotate, boolean swing) {
        return mine(pos, minDurability, rotate, swing, s -> true);
    }

    public static Result mine(BlockPos pos, int minDurability, boolean rotate, boolean swing, Predicate<ItemStack> toolFilter) {
        BlockState state = mc.level.getBlockState(pos);

        Tools.Pick pick = Tools.pickTool(state, minDurability, toolFilter);
        if (pick.onlyLowDurability()) return Result.LOW_DURABILITY;
        if (pick.slot() < 0 && state.requiresCorrectToolForDrops()) return Result.NO_TOOL;

        if (pick.slot() >= 0 && mc.player.getInventory().getSelectedSlot() != pick.slot()) {
            InvUtils.swap(pick.slot(), false);
        }

        BlockPos target = pos.immutable();
        Runnable doBreak = () -> BlockUtils.breakBlock(target, swing);

        if (rotate) Rotations.rotate(Rotations.getYaw(target), Rotations.getPitch(target), doBreak);
        else doBreak.run();

        return Result.MINING;
    }

    public static void stop() {
        if (mc.gameMode != null) mc.gameMode.stopDestroyBlock();
    }
}
