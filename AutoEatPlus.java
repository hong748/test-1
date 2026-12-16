package dev.autosuite.addon.modules;

import dev.autosuite.addon.AutoSuiteAddon;
import dev.autosuite.addon.util.ShopBuyer;
import meteordevelopment.meteorclient.events.game.ReceiveMessageEvent;
import meteordevelopment.meteorclient.events.entity.player.ItemUseCrosshairTargetEvent;
import meteordevelopment.meteorclient.events.world.TickEvent;
import meteordevelopment.meteorclient.settings.*;
import meteordevelopment.meteorclient.systems.modules.Module;
import meteordevelopment.meteorclient.utils.Utils;
import meteordevelopment.meteorclient.utils.player.InvUtils;
import meteordevelopment.orbit.EventHandler;
import meteordevelopment.orbit.EventPriority;
import net.minecraft.core.component.DataComponents;
import net.minecraft.world.food.FoodProperties;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;

import java.util.List;

import static meteordevelopment.meteorclient.MeteorClient.mc;

/** Named "auto-eat-plus" so it does not clash with Meteor's built-in "auto-eat". Disable the built-in one when using this. */
public class AutoEatPlus extends Module {
    public enum Trigger { Any, Both }
    public enum Priority { Hunger, Saturation }

    private final SettingGroup sgGeneral = settings.getDefaultGroup();
    private final SettingGroup sgThreshold = settings.createGroup("Threshold");

    private final Setting<List<Item>> blacklist = sgGeneral.add(new ItemListSetting.Builder()
        .name("blacklist").description("Foods that will never be eaten.")
        .defaultValue(Items.CHORUS_FRUIT, Items.POISONOUS_POTATO, Items.PUFFERFISH, Items.ROTTEN_FLESH,
            Items.SPIDER_EYE, Items.SUSPICIOUS_STEW)
        .filter(Utils::isFood).bypassFilterWhenSavingAndLoading().build());

    private final Setting<Priority> priority = sgGeneral.add(new EnumSetting.Builder<Priority>()
        .name("food-priority").description("What to prefer when several foods are in the hotbar.")
        .defaultValue(Priority.Saturation).build());

    private final Setting<Trigger> trigger = sgThreshold.add(new EnumSetting.Builder<Trigger>()
        .name("trigger").description("Any = hunger OR health below threshold, Both = hunger AND health.")
        .defaultValue(Trigger.Any).build());

    private final Setting<Integer> hungerThreshold = sgThreshold.add(new IntSetting.Builder()
        .name("hunger-threshold").description("Eat when food level is at or below this (20 = full).")
        .defaultValue(14).range(1, 19).sliderRange(1, 19).build());

    private final Setting<Double> healthThreshold = sgThreshold.add(new DoubleSetting.Builder()
        .name("health-threshold").description("Eat when health is at or below this (20 = full).")
        .defaultValue(10).range(1, 19).sliderRange(1, 19).build());

    private final SettingGroup sgBuy = settings.createGroup("Buy");
    private final ShopBuyer buyer = new ShopBuyer(this, sgBuy, "/buy food", 4);

    /** True while this module is holding the use key / has swapped to food. Other modules check this. */
    public boolean eating;
    private int slot = -1;
    private int prevSlot = -1;

    public AutoEatPlus() {
        super(AutoSuiteAddon.CATEGORY, "auto-eat-plus",
            "Switches to hotbar food when hunger or health is low, eats, then restores your previous slot.");
    }

    @Override
    public void onActivate() {
        buyer.reset();
    }

    @Override
    public void onDeactivate() {
        if (eating) stopEating();
    }

    @EventHandler
    private void onMessage(ReceiveMessageEvent event) {
        buyer.onMessage(event.getMessage().getString());
    }

    @EventHandler(priority = EventPriority.LOW)
    private void onTick(TickEvent.Pre event) {
        if (mc.player == null || mc.level == null) return;

        if (!eating) {
            buyer.tick(foodStock());
            if (buyer.isBusy()) return; // shop GUI open / waiting for reply
        }

        if (eating) {
            int best = findSlot();
            if (!shouldEat() || best == -1) {
                stopEating();
                return;
            }

            // Current slot no longer holds usable food (stack ran out) -> move on to the next one.
            if (slot != best && !isUsable(mc.player.getInventory().getItem(slot))) {
                slot = best;
                InvUtils.swap(slot, false);
            }

            keepUsing();
            return;
        }

        if (!shouldEat()) return;
        if (mc.player.isUsingItem()) return; // bow, shield, other food, etc.

        int found = findSlot();
        if (found == -1) return;

        prevSlot = mc.player.getInventory().getSelectedSlot();
        slot = found;
        InvUtils.swap(slot, false);
        eating = true;
        keepUsing();
    }

    // Stop right-click from hitting blocks / entities while we eat.
    @EventHandler
    private void onCrosshairTarget(ItemUseCrosshairTargetEvent event) {
        if (eating) event.target = null;
    }

    private void keepUsing() {
        mc.options.keyUse.setDown(true);
        if (!mc.player.isUsingItem()) Utils.rightClick();
    }

    private void stopEating() {
        mc.options.keyUse.setDown(false);
        if (prevSlot >= 0 && prevSlot <= 8) InvUtils.swap(prevSlot, false);
        eating = false;
        slot = -1;
        prevSlot = -1;
    }

    private boolean shouldEat() {
        boolean hungry = mc.player.getFoodData().getFoodLevel() <= hungerThreshold.get();
        boolean hurt = mc.player.getHealth() <= healthThreshold.get();
        return trigger.get() == Trigger.Any ? hungry || hurt : hungry && hurt;
    }

    private boolean isUsable(ItemStack stack) {
        if (stack.isEmpty() || !Utils.isFood(stack) || blacklist.get().contains(stack.getItem())) return false;
        FoodProperties food = stack.get(DataComponents.FOOD);
        return food != null && (mc.player.getFoodData().needsFood() || food.canAlwaysEat());
    }

    /** Total usable (non-blacklisted) food items in hotbar + main inventory. */
    private int foodStock() {
        int n = 0;
        for (int i = 0; i < 36; i++) {
            ItemStack stack = mc.player.getInventory().getItem(i);
            if (Utils.isFood(stack) && !blacklist.get().contains(stack.getItem())) n += stack.getCount();
        }
        return n;
    }

    private int findSlot() {
        int bestSlot = -1;
        float bestScore = -1;

        for (int i = 0; i < 9; i++) {
            ItemStack stack = mc.player.getInventory().getItem(i);
            if (!isUsable(stack)) continue;

            FoodProperties food = stack.get(DataComponents.FOOD);
            float score = priority.get() == Priority.Hunger ? food.nutrition() : food.saturation();
            if (score > bestScore) {
                bestScore = score;
                bestSlot = i;
            }
        }

        return bestSlot;
    }
}
