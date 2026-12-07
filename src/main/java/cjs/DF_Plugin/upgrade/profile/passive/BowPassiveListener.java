package cjs.DF_Plugin.upgrade.profile.passive;

import cjs.DF_Plugin.DF_Main;
import org.bukkit.Color;
import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.entity.AbstractArrow;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityShootBowEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.metadata.FixedMetadataValue;

public class BowPassiveListener implements Listener {

    private final DF_Main plugin;
    public static final String BOW_CRITICAL_LEVEL_KEY = "bow_critical_level";

    public BowPassiveListener(DF_Main plugin) {
        this.plugin = plugin;
    }

    @EventHandler
    public void onEntityShootBow(EntityShootBowEvent event) {
        if (!(event.getEntity() instanceof Player) || !(event.getProjectile() instanceof AbstractArrow arrow)) {
            return;
        }

        ItemStack bow = event.getBow();
        if (bow == null || bow.getType() != Material.BOW) return;

        int level = plugin.getUpgradeManager().getUpgradeLevel(bow);
        if (level > 0) {
            arrow.setMetadata(BOW_CRITICAL_LEVEL_KEY, new FixedMetadataValue(plugin, level));
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onDamageByBowArrow(EntityDamageByEntityEvent event) {
        if (!(event.getDamager() instanceof AbstractArrow arrow)
                || !(event.getEntity() instanceof LivingEntity target)
                || !arrow.hasMetadata(BOW_CRITICAL_LEVEL_KEY)) {
            return;
        }

        int level = arrow.getMetadata(BOW_CRITICAL_LEVEL_KEY).getFirst().asInt();
        if (level <= 0 || !isHeadHit(arrow, target)) {
            return;
        }

        double percentPerLevel = plugin.getGameConfigManager().getConfig()
                .getDouble("upgrade.generic-bonuses.bow.critical-damage-percent-per-level", 20.0) / 100.0;
        double damageMultiplier = 1.0 + (percentPerLevel * level);
        event.setDamage(event.getDamage() * damageMultiplier);
        playCriticalHitFeedback(target);
    }

    private boolean isHeadHit(AbstractArrow arrow, LivingEntity target) {
        double margin = plugin.getGameConfigManager().getConfig()
                .getDouble("upgrade.generic-bonuses.bow.head-hitbox-margin", 0.35);
        return arrow.getLocation().getY() >= target.getEyeLocation().getY() - margin;
    }

    private void playCriticalHitFeedback(LivingEntity target) {
        Particle.DustOptions redDust = new Particle.DustOptions(Color.RED, 1.5f);
        target.getWorld().spawnParticle(
                Particle.DUST,
                target.getEyeLocation(),
                20,
                0.25,
                0.2,
                0.25,
                0.02,
                redDust
        );
        target.getWorld().playSound(target.getLocation(), Sound.ENTITY_PLAYER_ATTACK_CRIT, 1.0f, 1.2f);
    }
}
