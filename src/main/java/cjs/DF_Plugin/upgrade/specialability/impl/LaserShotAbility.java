package cjs.DF_Plugin.upgrade.specialability.impl;

import cjs.DF_Plugin.DF_Main;
import cjs.DF_Plugin.events.game.settings.GameConfigManager;
import cjs.DF_Plugin.upgrade.UpgradeManager;
import cjs.DF_Plugin.upgrade.specialability.ISpecialAbility;
import org.bukkit.entity.AbstractArrow;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.event.entity.EntityShootBowEvent;
import org.bukkit.event.EventHandler;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.ProjectileHitEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.metadata.FixedMetadataValue;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;

public class LaserShotAbility implements ISpecialAbility, Listener {

    private static final String LASER_ARROW_KEY = "df_laser_shot_arrow";
    private static final String LASER_MULTIPLIER_KEY = "df_laser_shot_multiplier";

    @Override
    public String getInternalName() {
        return "laser_shot";
    }

    @Override
    public String getDisplayName() {
        return "§b레이저 샷";
    }

    @Override
    public String getDescription() {
        return "§7화살이 10배 빠르게 날아가고(피해는 그대로) 맞은 대상을 짧게 발광시킵니다.";
    }

    @Override
    public double getCooldown() {
        return 0;
    }

    @Override
    public void onEntityShootBow(EntityShootBowEvent event, Player player, ItemStack item) {
        DF_Main plugin = DF_Main.getInstance();
        UpgradeManager upgradeManager = plugin.getUpgradeManager();
        GameConfigManager configManager = plugin.getGameConfigManager();
        int level = upgradeManager.getUpgradeLevel(item);
        int requiredLevel = configManager.getConfig().getInt("upgrade.special-abilities.laser_shot.details.required-level", 10);

        if (level < requiredLevel) return;
        if (!(event.getProjectile() instanceof AbstractArrow arrow)) return;

        arrow.setMetadata(LASER_ARROW_KEY, new FixedMetadataValue(plugin, true));
        // 화살 속도를 N배로 올립니다. 바닐라 화살 피해는 속도에 비례하므로, 맞을 때 N으로 나눠 피해는 그대로 둡니다.
        double multiplier = configManager.getConfig().getDouble("upgrade.special-abilities.laser_shot.details.velocity-multiplier", 10.0);
        if (multiplier > 1.0) {
            arrow.setVelocity(arrow.getVelocity().multiply(multiplier));
            arrow.setMetadata(LASER_MULTIPLIER_KEY, new FixedMetadataValue(plugin, multiplier));
        }
        arrow.setPickupStatus(AbstractArrow.PickupStatus.DISALLOWED);
    }

    /** 빨라진 만큼 늘어난 피해를 되돌려, 레이저 화살 피해가 일반 쇠뇌 화살과 같게 합니다. (힘 인챈트도 그대로 적용) */
    @EventHandler(priority = org.bukkit.event.EventPriority.LOW, ignoreCancelled = true)
    public void onLaserArrowDamage(org.bukkit.event.entity.EntityDamageByEntityEvent event) {
        if (!(event.getDamager() instanceof AbstractArrow arrow)) return;
        if (!arrow.hasMetadata(LASER_MULTIPLIER_KEY)) return;
        double multiplier = arrow.getMetadata(LASER_MULTIPLIER_KEY).getFirst().asDouble();
        if (multiplier > 1.0) {
            event.setDamage(event.getDamage() / multiplier);
        }
    }

    @EventHandler
    public void onLaserArrowHit(ProjectileHitEvent event) {
        if (!event.getEntity().hasMetadata(LASER_ARROW_KEY)) return;
        if (!(event.getHitEntity() instanceof LivingEntity target)) return;

        double glowDurationSeconds = DF_Main.getInstance().getGameConfigManager().getConfig()
                .getDouble("upgrade.special-abilities.laser_shot.details.glow-duration-seconds", 0.5);
        int durationTicks = Math.max(1, (int) Math.round(glowDurationSeconds * 20.0));

        target.addPotionEffect(new PotionEffect(PotionEffectType.GLOWING, durationTicks, 0, false, false, false));
    }
}
