package cjs.DF_Plugin.world.nether;

import cjs.DF_Plugin.DF_Main;
import org.bukkit.World;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeInstance;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.scheduler.BukkitRunnable;

public class NetherManager implements Listener {

    private final DF_Main plugin;

    public NetherManager(DF_Main plugin) {
        this.plugin = plugin;
        startNetherHandlerTask();
    }

    private void startNetherHandlerTask() {
        new BukkitRunnable() {
            @Override
            public void run() {

                for (Player player : plugin.getServer().getOnlinePlayers()) {
                    World playerWorld = player.getWorld();
                    if (playerWorld.getEnvironment() != World.Environment.NETHER){
                        continue;
                    }
                    // 1. 화염 저항 효과가 있는지 체크
                    if (player.hasPotionEffect(PotionEffectType.FIRE_RESISTANCE)) {
                        continue; // 화염 저항 효과가 있다면, 아무것도 하지 않고 건너뜁니다.
                    }

                    // 2. 보호 수단이 없으면 화염 데미지
                    player.setFireTicks(Math.max(player.getFireTicks(), 40)); // 최소 2초간 불타도록 설정
                }
            }
        }.runTaskTimer(plugin, 0L, 20L); // 1초마다 실행
    }

    /**
     * 지옥에서 플레이어가 받는 화염(불붙음) 피해를 최대 체력의 일정 비율 고정 피해로 바꿉니다.
     * 갑옷, 화염 보호, 저항 효과, 흡수 체력을 모두 무시합니다.
     */
    @SuppressWarnings("deprecation") // DamageModifier: 방어 계산을 끄는 유일한 API
    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onNetherFireDamage(EntityDamageEvent event) {
        if (!(event.getEntity() instanceof Player player)) return;
        if (event.getCause() != EntityDamageEvent.DamageCause.FIRE_TICK) return;
        if (player.getWorld().getEnvironment() != World.Environment.NETHER) return;

        double percent = plugin.getGameConfigManager().getConfig().getDouble("world.rules.nether-fire-max-health-percent", 5.0);
        if (percent <= 0) return;

        AttributeInstance maxHealthAttr = player.getAttribute(Attribute.MAX_HEALTH);
        double maxHealth = maxHealthAttr != null ? maxHealthAttr.getValue() : 20.0;
        double damage = maxHealth * percent / 100.0;

        event.setDamage(EntityDamageEvent.DamageModifier.BASE, damage);
        for (EntityDamageEvent.DamageModifier modifier : EntityDamageEvent.DamageModifier.values()) {
            if (modifier != EntityDamageEvent.DamageModifier.BASE && event.isApplicable(modifier)) {
                event.setDamage(modifier, 0);
            }
        }
    }
}