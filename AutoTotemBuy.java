package dev.autosuite.addon.modules;

import dev.autosuite.addon.AutoSuiteAddon;
import dev.autosuite.addon.util.ShopBuyer;
import meteordevelopment.meteorclient.events.game.ReceiveMessageEvent;
import meteordevelopment.meteorclient.events.world.TickEvent;
import meteordevelopment.meteorclient.settings.*;
import meteordevelopment.meteorclient.systems.modules.Module;
import meteordevelopment.meteorclient.utils.player.InvUtils;
import meteordevelopment.orbit.EventHandler;
import meteordevelopment.orbit.EventPriority;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;

import static meteordevelopment.meteorclient.MeteorClient.mc;

/** Named "auto-totem-buy" so it does not clash with Meteor's built-in "auto-totem". */
public class AutoTotemBuy extends Module {
    private final SettingGroup sgEquip = settings.getDefaultGroup();
    private final SettingGroup sgBuy = settings.createGroup("Buy");

    private final Setting<Integer> equipDelay = sgEquip.add(new IntSetting.Builder()
        .name("equip-delay").description("Ticks to wait before moving a totem to the offhand (0 = immediately).")
        .defaultValue(0).range(0, 20).sliderRange(0, 20).build());

    private final ShopBuyer buyer = new ShopBuyer(this, sgBuy, "/buy totem", 0);

    private int equipTimer;

    public AutoTotemBuy() {
        super(AutoSuiteAddon.CATEGORY, "auto-totem-buy",
            "Equips a totem in your offhand immediately; checks stock and restocks via a command / shop GUI.");
    }

    @Override
    public void onActivate() {
        buyer.reset();
        equipTimer = 0;
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    private void onTick(TickEvent.Pre event) {
        if (mc.player == null || mc.level == null) return;

        int slot = findTotemSlot();

        // 1) Equip first, so a restock never delays getting a totem into the offhand.
        boolean offhandHasTotem = mc.player.getOffhandItem().is(Items.TOTEM_OF_UNDYING);
        if (!offhandHasTotem && slot != -1 && mc.player.containerMenu == mc.player.inventoryMenu) {
            if (equipTimer >= equipDelay.get()) {
                InvUtils.move().from(slot).toOffhand();
                equipTimer = 0;
            } else equipTimer++;
        }

        // 2) Stock check / buy.
        buyer.tick(countTotems());
    }

    @EventHandler
    private void onMessage(ReceiveMessageEvent event) {
        buyer.onMessage(event.getMessage().getString());
    }

    private int findTotemSlot() {
        for (int i = 0; i < 36; i++) {
            if (mc.player.getInventory().getItem(i).is(Items.TOTEM_OF_UNDYING)) return i;
        }
        return -1;
    }

    private int countTotems() {
        int n = 0;
        for (int i = 0; i < 36; i++) {
            ItemStack s = mc.player.getInventory().getItem(i);
            if (s.is(Items.TOTEM_OF_UNDYING)) n += s.getCount();
        }
        return n;
    }

    @Override
    public String getInfoString() {
        return String.valueOf(countTotems());
    }
}
