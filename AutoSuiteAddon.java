package dev.autosuite.addon;

import com.mojang.logging.LogUtils;
import dev.autosuite.addon.modules.AutoEatPlus;
import dev.autosuite.addon.modules.AutoSandMiner;
import dev.autosuite.addon.modules.AutoTotemBuy;
import dev.autosuite.addon.modules.FixedRegionMiner;
import dev.autosuite.addon.modules.LitematicaBuilder;
import meteordevelopment.meteorclient.addons.MeteorAddon;
import meteordevelopment.meteorclient.systems.modules.Category;
import meteordevelopment.meteorclient.systems.modules.Modules;
import org.slf4j.Logger;

public class AutoSuiteAddon extends MeteorAddon {
    public static final Logger LOG = LogUtils.getLogger();
    public static final Category CATEGORY = new Category("Auto Suite");

    @Override
    public void onInitialize() {
        LOG.info("Initializing Auto Suite");

        Modules.get().add(new FixedRegionMiner());
        Modules.get().add(new AutoEatPlus());
        Modules.get().add(new AutoTotemBuy());
        Modules.get().add(new AutoSandMiner());
        Modules.get().add(new LitematicaBuilder());
    }

    @Override
    public void onRegisterCategories() {
        Modules.registerCategory(CATEGORY);
    }

    // Must match the Java package that contains your modules, otherwise @EventHandler methods are not found.
    @Override
    public String getPackage() {
        return "dev.autosuite.addon";
    }
}
