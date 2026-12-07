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
        return "§7맞은 대상을 짧게 발광시킵니다.";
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
        arrow.setPickupStatus(AbstractArrow.PickupStatus.DISALLOWED);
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
