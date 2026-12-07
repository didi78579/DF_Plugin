package cjs.DF_Plugin.world;

import cjs.DF_Plugin.DF_Main;
import org.bukkit.Material;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.entity.AbstractArrow;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityShootBowEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.metadata.FixedMetadataValue;

/**
 * 원거리 무기 패치 (설정: ranged-patch).
 * 활·쇠뇌로 쏜 화살의 속도를 설정 배율만큼 올립니다.
 * 바닐라 화살 피해는 속도에 비례하므로, keep-damage가 켜져 있으면 맞을 때 배율만큼 나눠 피해를 원래대로 유지합니다.
 */
public class RangedWeaponPatchListener implements Listener {

    private static final String SPEED_MULTIPLIER_KEY = "df_ranged_patch_multiplier";
    private static final String SUPERCHARGED_ARROW_KEY = "supercharge_arrow";

    private final DF_Main plugin;

    public RangedWeaponPatchListener(DF_Main plugin) {
        this.plugin = plugin;
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onShoot(EntityShootBowEvent event) {
        FileConfiguration config = plugin.getGameConfigManager().getConfig();
        if (!config.getBoolean("ranged-patch.enabled", true)) return;
        if (!(event.getProjectile() instanceof AbstractArrow arrow)) return;
        // 초충전(슈퍼차지) 화살은 자체 속도를 쓰므로 건드리지 않습니다.
        if (arrow.hasMetadata(SUPERCHARGED_ARROW_KEY)) return;

        ItemStack weapon = event.getBow();
        if (weapon == null) return;

        double multiplier;
        if (weapon.getType() == Material.BOW) {
            multiplier = config.getDouble("ranged-patch.bow-speed-multiplier", 4.0);
        } else if (weapon.getType() == Material.CROSSBOW) {
            multiplier = config.getDouble("ranged-patch.crossbow-speed-multiplier", 2.0);
        } else {
            return;
        }
        if (multiplier <= 0 || multiplier == 1.0) return;

        arrow.setVelocity(arrow.getVelocity().multiply(multiplier));
        arrow.setMetadata(SPEED_MULTIPLIER_KEY, new FixedMetadataValue(plugin, multiplier));
    }

    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    public void onArrowDamage(EntityDamageByEntityEvent event) {
        if (!(event.getDamager() instanceof AbstractArrow arrow)) return;
        if (!arrow.hasMetadata(SPEED_MULTIPLIER_KEY)) return;
        if (!plugin.getGameConfigManager().getConfig().getBoolean("ranged-patch.keep-damage", true)) return;

        double multiplier = arrow.getMetadata(SPEED_MULTIPLIER_KEY).getFirst().asDouble();
        if (multiplier > 0) {
            event.setDamage(event.getDamage() / multiplier);
        }
    }
}
