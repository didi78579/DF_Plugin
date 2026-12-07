package cjs.DF_Plugin.upgrade.specialability.impl;

import cjs.DF_Plugin.DF_Main;
import cjs.DF_Plugin.upgrade.specialability.ISpecialAbility;
import cjs.DF_Plugin.upgrade.specialability.SpecialAbilityManager;
import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.potion.PotionEffect;

import java.util.ArrayList;

public class ShieldBreakerAbility implements ISpecialAbility {

    @Override
    public String getInternalName() {
        return "shield_breaker";
    }

    @Override
    public String getDisplayName() {
        return "§4쉴드 브레이커";
    }

    @Override
    public String getDescription() {
        return "§7공격 시 상대의 방패를 30초간 무력화하고, 보호막과 포션 효과를 제거합니다.";
    }

    @Override
    public double getCooldown() {
        return DF_Main.getInstance().getGameConfigManager().getConfig()
                .getDouble("upgrade.special-abilities.shield_breaker.cooldown", 90.0);
    }

    @Override
    public void onDamageByEntity(EntityDamageByEntityEvent event, Player attacker, ItemStack item) {
        if (event.isCancelled()) return;
        if (!(event.getEntity() instanceof LivingEntity target)) return;
        if (target.equals(attacker)) return;

        SpecialAbilityManager manager = DF_Main.getInstance().getSpecialAbilityManager();
        if (!manager.tryUseAbility(attacker, this, item)) return;

        int shieldCooldownSeconds = DF_Main.getInstance().getGameConfigManager().getConfig()
                .getInt("upgrade.special-abilities.shield_breaker.details.shield-cooldown-seconds", 30);
        if (target instanceof Player targetPlayer) {
            targetPlayer.setCooldown(Material.SHIELD, shieldCooldownSeconds * 20);
            clearPassiveAbsorption(targetPlayer, manager);
        }

        target.setAbsorptionAmount(0);

        for (PotionEffect effect : new ArrayList<>(target.getActivePotionEffects())) {
            target.removePotionEffect(effect.getType());
        }

        target.getWorld().playSound(target.getLocation(), Sound.ITEM_SHIELD_BREAK, 1.0f, 0.8f);
        target.getWorld().spawnParticle(Particle.SWEEP_ATTACK, target.getLocation().add(0, 1, 0), 1);
    }

    private void clearPassiveAbsorption(Player targetPlayer, SpecialAbilityManager manager) {
        ISpecialAbility passiveAbsorption = manager.getRegisteredAbility("passive_absorption");
        if (passiveAbsorption == null) {
            return;
        }

        SpecialAbilityManager.ChargeInfo chargeInfo = manager.getChargeInfo(targetPlayer, passiveAbsorption);
        if (chargeInfo == null && !manager.isAbilityActive(targetPlayer, passiveAbsorption.getInternalName())) {
            return;
        }

        int maxCharges = chargeInfo != null ? chargeInfo.max() : passiveAbsorption.getMaxCharges();
        manager.setChargeInfo(targetPlayer, passiveAbsorption, 0, maxCharges);
    }
}
