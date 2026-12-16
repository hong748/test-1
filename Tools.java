package dev.autosuite.addon.util;

import net.minecraft.world.item.ItemStack;
import java.util.function.Predicate;
import net.minecraft.world.level.block.state.BlockState;

import static meteordevelopment.meteorclient.MeteorClient.mc;

/** Small inventory / tool helpers shared by the modules. */
public final class Tools {
    private Tools() {}

    /**
     * @param slot               hotbar slot (0-8) of the best usable tool, or -1 for "use hand / keep current"
     * @param onlyLowDurability  true when the only suitable tools found are at or below the durability threshold
     */
    public record Pick(int slot, boolean onlyLowDurability) {}

    /** Picks the fastest hotbar tool that is correct for the block and has more than {@code minDurability} uses left. */
    public static Pick pickTool(BlockState state, int minDurability) {
        return pickTool(state, minDurability, s -> true);
    }

    /** Same, but only considers stacks accepted by {@code filter} (e.g. "is the 3x3 hammer"). */
    public static Pick pickTool(BlockState state, int minDurability, Predicate<ItemStack> filter) {
        int bestSlot = -1;
        float bestSpeed = 1f;
        boolean lowSeen = false;

        for (int i = 0; i < 9; i++) {
            ItemStack stack = mc.player.getInventory().getItem(i);
            if (stack.isEmpty() || !filter.test(stack) || !stack.isCorrectToolForDrops(state)) continue;

            float speed = stack.getDestroySpeed(state);
            if (speed <= 1f) continue;

            if (isLow(stack, minDurability)) {
                lowSeen = true;
                continue;
            }

            if (speed > bestSpeed) {
                bestSpeed = speed;
                bestSlot = i;
            }
        }

        return new Pick(bestSlot, bestSlot == -1 && lowSeen);
    }

    public static boolean isLow(ItemStack stack, int minDurability) {
        return stack.isDamageableItem() && stack.getMaxDamage() - stack.getDamageValue() <= minDurability;
    }

    /** True when hotbar + main inventory (slots 0-35) have no empty slot. */
    public static boolean inventoryFull() {
        for (int i = 0; i < 36; i++) {
            if (mc.player.getInventory().getItem(i).isEmpty()) return false;
        }
        return true;
    }
}
