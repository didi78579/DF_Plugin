package cjs.DF_Plugin.world.mob;

import cjs.DF_Plugin.DF_Main;
import cjs.DF_Plugin.events.game.settings.GameConfigManager;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeInstance;
import org.bukkit.entity.EnderDragon;
import org.bukkit.entity.Entity;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Wither;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDamageEvent;

/**
 * 보스몹 강화 (config: boss-mob-strength).
 * 최대 체력은 서버 설정(spigot.yml attribute.maxHealth 상한)에 막히므로 바꾸지 않고,
 * 대신 받는 피해를 1/배율로 줄입니다. (배율 50 = 체력 50배와 같은 효과)
 */
public class BossMobListener implements Listener {

    private static final double DRAGON_BASE_HEALTH = 200.0;
    private static final double WITHER_BASE_HEALTH = 300.0;

    private final GameConfigManager configManager;

    public BossMobListener(DF_Main plugin) {
        this.configManager = plugin.getGameConfigManager();
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onBossDamaged(EntityDamageEvent event) {
        Entity entity = event.getEntity();
        String key;
        if (entity instanceof EnderDragon) key = "ender_dragon";
        else if (entity instanceof Wither) key = "wither";
        else return;

        double multiplier = configManager.getConfig().getDouble("boss-mob-strength." + key, 1.0);
        if (multiplier > 0 && multiplier != 1.0) {
            event.setDamage(event.getDamage() / multiplier);
        }
    }

    /** 예전 버전(체력 배율)으로 체력이 늘어난 보스를 원래 최대 체력으로 되돌립니다. 체력 비율은 유지합니다. */
    public static void normalizeHealth(LivingEntity boss) {
        double base = boss instanceof EnderDragon ? DRAGON_BASE_HEALTH : boss instanceof Wither ? WITHER_BASE_HEALTH : -1;
        if (base <= 0) return;
        AttributeInstance maxHealth = boss.getAttribute(Attribute.MAX_HEALTH);
        if (maxHealth == null || maxHealth.getBaseValue() <= base) return;
        double ratio = boss.getHealth() / maxHealth.getValue();
        maxHealth.setBaseValue(base);
        boss.setHealth(Math.max(1.0, Math.min(maxHealth.getValue(), maxHealth.getValue() * ratio)));
    }
}
