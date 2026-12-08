package cjs.DF_Plugin.upgrade.profile.type;

import cjs.DF_Plugin.DF_Main;
import cjs.DF_Plugin.events.game.settings.GameConfigManager;
import cjs.DF_Plugin.upgrade.profile.IUpgradeableProfile;
import cjs.DF_Plugin.upgrade.specialability.ISpecialAbility;
import cjs.DF_Plugin.upgrade.specialability.impl.SuperchargeAbility;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Optional;

public class BowProfile implements IUpgradeableProfile {

    private static final ISpecialAbility SUPERCHARGE_ABILITY = new SuperchargeAbility();

    @Override
    public void applyAttributes(ItemStack item, ItemMeta meta, int level) {
    }

    @Override
    public List<String> getPassiveBonusLore(ItemStack item, int level) {
        if (level <= 0) {
            return Collections.emptyList();
        }

        GameConfigManager configManager = DF_Main.getInstance().getGameConfigManager();
        double percentPerLevel = configManager.getConfig()
                .getDouble("upgrade.generic-bonuses.bow.damage-percent-per-level", 20.0);
        double critPercentPerLevel = configManager.getConfig()
                .getDouble("upgrade.generic-bonuses.bow.critical-damage-percent-per-level", 20.0);
        List<String> lore = new ArrayList<>();
        lore.add("§b추가 피해: +" + String.format("%.0f", percentPerLevel * level) + "%");
        lore.add("§b치명타 피해량: +" + String.format("%.0f", critPercentPerLevel * level) + "%");
        return lore;
    }

    @Override
    public List<String> getBaseStatsLore(ItemStack item, int level, double baseValue) {
        return new ArrayList<>();
    }

    @Override
    public Optional<ISpecialAbility> getSpecialAbility() {
        return Optional.of(SUPERCHARGE_ABILITY);
    }
}
