package dev.autosuite.addon.util;

import meteordevelopment.meteorclient.settings.*;
import meteordevelopment.meteorclient.systems.modules.Module;
import meteordevelopment.meteorclient.utils.player.ChatUtils;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.core.component.DataComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.world.inventory.ContainerInput;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.ItemLore;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static meteordevelopment.meteorclient.MeteorClient.mc;

/**
 * Reusable "check stock -> (check balance) -> run buy command -> (click shop GUI, check price)" logic.
 * Adds its own settings to the group you pass in. The owning module must call {@link #tick(int)} every
 * tick and forward chat messages to {@link #onMessage(String)}.
 */
public class ShopBuyer {
    public enum ClickType { Pickup, QuickMove }
    private enum State { Idle, WaitingBalance, WaitingForShop }

    private static final Pattern NUMBER = Pattern.compile("(\\d[\\d.,]*)\\s*([kKmMbB])?");
    private static final Pattern PRICE_HINT = Pattern.compile("(?i)(price|cost|gi[aá]|buy|\\$|coins?)");

    private final Module owner;

    private final Setting<Boolean> enabled;
    private final Setting<Integer> restockBelow;
    private final Setting<String> command;
    private final Setting<Integer> cooldown;
    private final Setting<Integer> maxAttempts;
    private final Setting<Double> maxPrice;
    private final Setting<Double> minBalance;
    private final Setting<String> balanceCommand;
    private final Setting<String> balanceKeyword;
    private final Setting<Boolean> useGui;
    private final Setting<String> guiTitle;
    private final Setting<Integer> slot;
    private final Setting<Integer> confirmSlot;
    private final Setting<ClickType> clickType;
    private final Setting<Integer> clickDelay;
    private final Setting<Boolean> closeAfter;

    private State state = State.Idle;
    private int cooldownTimer, timeout, clickTimer, attempts;
    private boolean priceChecked;
    private final Deque<Integer> clicks = new ArrayDeque<>();

    public ShopBuyer(Module owner, SettingGroup sg, String defaultCommand, int defaultRestockBelow) {
        this.owner = owner;

        enabled = sg.add(new BoolSetting.Builder().name("auto-buy")
            .description("Check your stock and buy more when it runs low.").defaultValue(true).build());

        restockBelow = sg.add(new IntSetting.Builder().name("restock-below")
            .description("Buy when the stock in your inventory is at or below this number.")
            .defaultValue(defaultRestockBelow).range(0, 2304).sliderRange(0, 64).build());

        command = sg.add(new StringSetting.Builder().name("buy-command")
            .description("Command / chat message that buys or opens the shop, e.g. /buy totem 4.")
            .defaultValue(defaultCommand).build());

        cooldown = sg.add(new IntSetting.Builder().name("buy-cooldown")
            .description("Ticks between buy attempts.").defaultValue(100).range(20, 1200).sliderRange(20, 400).build());

        maxAttempts = sg.add(new IntSetting.Builder().name("max-attempts")
            .description("Give up after this many attempts in a row (resets once stock is above the limit).")
            .defaultValue(3).range(1, 20).sliderRange(1, 10).build());

        maxPrice = sg.add(new DoubleSetting.Builder().name("max-price")
            .description("Skip the purchase if the shop item's price is above this (0 = off). Needs shop GUI; price is read from the item's name/lore.")
            .defaultValue(0).min(0).sliderRange(0, 100000).build());

        minBalance = sg.add(new DoubleSetting.Builder().name("min-balance")
            .description("Only buy if your balance is at least this (0 = off). Needs a balance command.")
            .defaultValue(0).min(0).sliderRange(0, 1000000).build());

        balanceCommand = sg.add(new StringSetting.Builder().name("balance-command")
            .description("Command that prints your balance in chat, e.g. /bal.")
            .defaultValue("/bal").visible(() -> minBalance.get() > 0).build());

        balanceKeyword = sg.add(new StringSetting.Builder().name("balance-reply-contains")
            .description("Only treat chat lines containing this text as the balance reply (blank = first line with a number).")
            .defaultValue("").visible(() -> minBalance.get() > 0).build());

        useGui = sg.add(new BoolSetting.Builder().name("use-shop-gui")
            .description("After the command, click slots in the container GUI that opens.").defaultValue(false).build());

        guiTitle = sg.add(new StringSetting.Builder().name("shop-title-contains")
            .description("Only act on a GUI whose title contains this (blank = any).").defaultValue("").visible(useGui::get).build());

        slot = sg.add(new IntSetting.Builder().name("shop-slot")
            .description("Slot index to click (0 = top-left).").defaultValue(0).range(0, 107).sliderRange(0, 53).visible(useGui::get).build());

        confirmSlot = sg.add(new IntSetting.Builder().name("confirm-slot")
            .description("Optional second slot to click (confirm menus). -1 = none.")
            .defaultValue(-1).range(-1, 107).sliderRange(-1, 53).visible(useGui::get).build());

        clickType = sg.add(new EnumSetting.Builder<ClickType>().name("click-type")
            .defaultValue(ClickType.Pickup).visible(useGui::get).build());

        clickDelay = sg.add(new IntSetting.Builder().name("click-delay")
            .description("Ticks to wait after the GUI opens and between clicks.")
            .defaultValue(5).range(1, 40).sliderRange(1, 20).visible(useGui::get).build());

        closeAfter = sg.add(new BoolSetting.Builder().name("close-after")
            .description("Close the GUI when done.").defaultValue(true).visible(useGui::get).build());
    }

    public boolean isBusy() { return state != State.Idle; }

    public void reset() {
        state = State.Idle;
        clicks.clear();
        attempts = 0;
        cooldownTimer = 0;
    }

    /** @param stock how many of the wanted item you currently hold in the inventory */
    public void tick(int stock) {
        if (cooldownTimer > 0) cooldownTimer--;

        switch (state) {
            case WaitingBalance -> {
                if (--timeout <= 0) {
                    state = State.Idle;
                    owner.warning("No balance reply, skipping purchase.");
                }
                return;
            }
            case WaitingForShop -> {
                tickShop();
                return;
            }
            default -> {}
        }

        if (stock > restockBelow.get()) {
            attempts = 0;
            return;
        }

        if (!enabled.get() || cooldownTimer > 0 || attempts >= maxAttempts.get()) return;
        if (command.get().isBlank() || Tools.inventoryFull()) return;

        attempts++;
        cooldownTimer = cooldown.get();

        if (minBalance.get() > 0 && !balanceCommand.get().isBlank()) {
            ChatUtils.sendPlayerMsg(balanceCommand.get());
            state = State.WaitingBalance;
            timeout = 60;
            return;
        }

        startPurchase();
    }

    /** Forward every received chat line here. */
    public void onMessage(String text) {
        if (state != State.WaitingBalance) return;

        String kw = balanceKeyword.get().trim().toLowerCase();
        if (!kw.isEmpty() && !text.toLowerCase().contains(kw)) return;

        double balance = firstNumber(text);
        if (balance < 0) return;

        if (balance >= minBalance.get()) {
            startPurchase();
        } else {
            state = State.Idle;
            owner.warning("Balance %s is below the minimum %s, not buying.", fmt(balance), fmt(minBalance.get()));
        }
    }

    private void startPurchase() {
        ChatUtils.sendPlayerMsg(command.get());

        if (!useGui.get()) {
            state = State.Idle;
            return;
        }

        state = State.WaitingForShop;
        timeout = 100;
        clickTimer = clickDelay.get();
        priceChecked = false;
        clicks.clear();
        clicks.add(slot.get());
        if (confirmSlot.get() >= 0) clicks.add(confirmSlot.get());
    }

    private void tickShop() {
        if (--timeout <= 0) {
            state = State.Idle;
            clicks.clear();
            return;
        }

        if (!(mc.screen instanceof AbstractContainerScreen<?> screen)) return;

        String filter = guiTitle.get().trim().toLowerCase();
        if (!filter.isEmpty() && !screen.getTitle().getString().toLowerCase().contains(filter)) return;

        if (--clickTimer > 0) return;

        Integer next = clicks.peek();
        if (next == null || next >= screen.getMenu().slots.size()) {
            finish(screen);
            return;
        }

        // Price guard, checked once before the first click.
        if (!priceChecked) {
            priceChecked = true;
            if (maxPrice.get() > 0) {
                double price = readPrice(screen.getMenu().slots.get(next).getItem());
                if (price > maxPrice.get()) {
                    owner.warning("Price %s is above the maximum %s, not buying.", fmt(price), fmt(maxPrice.get()));
                    clicks.clear();
                    finish(screen);
                    return;
                }
            }
        }

        ContainerInput type = clickType.get() == ClickType.QuickMove ? ContainerInput.QUICK_MOVE : ContainerInput.PICKUP;
        mc.gameMode.handleContainerInput(screen.getMenu().containerId, next, 0, type, mc.player);
        clicks.poll();
        clickTimer = clickDelay.get();

        if (clicks.isEmpty()) finish(screen);
    }

    private void finish(AbstractContainerScreen<?> screen) {
        if (closeAfter.get()) mc.player.closeContainer();
        state = State.Idle;
    }

    // ---------- parsing ----------

    /** Price of a shop item, read from lore lines that look like prices, then the name. -1 if unknown. */
    private static double readPrice(ItemStack stack) {
        List<String> lines = new ArrayList<>();
        ItemLore lore = stack.get(DataComponents.LORE);
        if (lore != null) for (Component c : lore.lines()) lines.add(c.getString());
        lines.add(stack.getHoverName().getString());

        for (String line : lines) {
            if (PRICE_HINT.matcher(line).find()) {
                double v = firstNumber(line);
                if (v >= 0) return v;
            }
        }
        return -1;
    }

    /** First number in the text; understands 1,250.5 and 1.5k / 2m / 3b. -1 if none. */
    static double firstNumber(String text) {
        Matcher m = NUMBER.matcher(text);
        while (m.find()) {
            try {
                double v = Double.parseDouble(m.group(1).replace(",", "").replaceAll("\\.$", ""));
                String suffix = m.group(2);
                if (suffix != null) {
                    switch (Character.toLowerCase(suffix.charAt(0))) {
                        case 'k' -> v *= 1_000;
                        case 'm' -> v *= 1_000_000;
                        case 'b' -> v *= 1_000_000_000;
                    }
                }
                return v;
            } catch (NumberFormatException ignored) {}
        }
        return -1;
    }

    private static String fmt(double v) {
        return v == Math.floor(v) ? String.valueOf((long) v) : String.format("%.2f", v);
    }
}
