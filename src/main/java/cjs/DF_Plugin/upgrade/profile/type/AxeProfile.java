package cjs.DF_Plugin.upgrade.profile.type;

import cjs.DF_Plugin.upgrade.UpgradeManager;
import cjs.DF_Plugin.upgrade.profile.IUpgradeableProfile;
import cjs.DF_Plugin.upgrade.specialability.ISpecialAbility;
import cjs.DF_Plugin.upgrade.specialability.impl.ShieldBreakerAbility;
import org.bukkit.enchantments.Enchantment;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

public class AxeProfile implements IUpgradeableProfile {

    private static final ISpecialAbility SHIELD_BREAKER_ABILITY = new ShieldBreakerAbility();

    @Override
    public void applyAttributes(ItemStack item, ItemMeta meta, int level) {
        Map<Enchantment, Double> enchantBonuses = new LinkedHashMap<>();
        enchantBonuses.put(Enchantment.EFFICIENCY, 0.5);
        enchantBonuses.put(Enchantment.UNBREAKING, 0.5);
        UpgradeManager.applyCyclingEnchantments(meta, level, enchantBonuses);
    }

    @Override
    public Optional<ISpecialAbility> getSpecialAbility() {
        return Optional.of(SHIELD_BREAKER_ABILITY);
    }

    @Override
    public List<String> getPassiveBonusLore(ItemStack item, int level) {
        return Collections.emptyList();
    }

    @Override
    public List<String> getBaseStatsLore(ItemStack item, int level, double baseValue) {
        return new ArrayList<>();
    }
}
