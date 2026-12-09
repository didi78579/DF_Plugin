package cjs.DF_Plugin.world.mob;

import cjs.DF_Plugin.DF_Main;
import net.kyori.adventure.text.Component;
import org.bukkit.Location;
import org.bukkit.NamespacedKey;
import org.bukkit.attribute.Attribute;
import org.bukkit.entity.Entity;
import org.bukkit.entity.IronGolem;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.EntityDeathEvent;

import org.bukkit.persistence.PersistentDataType;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

public class TrainingDummyManager implements Listener {

    private static final Component DUMMY_NAME = Component.text("훈련용 더미");
    private static final long DPS_WINDOW_NANOS = TimeUnit.SECONDS.toNanos(1);
    private final Map<UUID, DamageStats> dummies = new HashMap<>();
    private final NamespacedKey dummyKey;

    public TrainingDummyManager(DF_Main plugin) {
        dummyKey = new NamespacedKey(plugin, "training_dummy");
        var server = plugin.getServer();
        server.getPluginManager().registerEvents(this, plugin);
        server.getScheduler().runTaskTimer(plugin, this::updateNames, 5L, 5L);
    }

    public boolean spawn(Location location) {
        IronGolem dummy = location.getWorld().spawn(location, IronGolem.class, golem -> {
            golem.setAI(false);
            golem.customName(DUMMY_NAME);
            golem.setCustomNameVisible(true);
        });
        if (!dummy.isValid()) return false;

        track(dummy);
        return true;
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onDamage(EntityDamageEvent event) {
        DamageStats stats = getStats(event.getEntity());
        if (stats != null) stats.record(event.getFinalDamage());
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onDeath(EntityDeathEvent event) {
        DamageStats stats = getStats(event.getEntity());
        if (stats == null) return;

        event.setReviveHealth(stats.dummy.getAttribute(Attribute.MAX_HEALTH).getValue());
        event.setCancelled(true);
    }

    /** 체력을 직접 줄이는 스킬도 더미에 가한 피해로 기록합니다. */
    public boolean applyDirectDamage(Entity entity, double damage) {
        DamageStats stats = getStats(entity);
        if (stats == null) return false;
        if (!(damage > 0.0) || !Double.isFinite(damage)) return true;

        stats.record(damage);
        IronGolem dummy = stats.dummy;
        double remaining = dummy.getHealth() - damage;
        dummy.setHealth(remaining > 0.0 ? remaining : dummy.getAttribute(Attribute.MAX_HEALTH).getValue());
        dummy.playHurtAnimation(dummy.getLocation().getYaw());
        return true;
    }

    private DamageStats getStats(Entity entity) {
        if (!(entity instanceof IronGolem golem)) return null;
        DamageStats stats = dummies.get(golem.getUniqueId());
        if (stats != null) return stats;

        // 이전 버전에서 명령어로 만든 더미도 첫 피격부터 집계합니다.
        boolean legacyDummy = !golem.hasAI() && golem.isCustomNameVisible() && DUMMY_NAME.equals(golem.customName());
        if (legacyDummy || golem.getPersistentDataContainer().has(dummyKey, PersistentDataType.BYTE)) {
            return track(golem);
        }
        return null;
    }

    private DamageStats track(IronGolem dummy) {
        dummy.getPersistentDataContainer().set(dummyKey, PersistentDataType.BYTE, (byte) 1);
        dummy.setPersistent(false);
        dummy.setMaximumNoDamageTicks(0);
        dummy.setNoDamageTicks(0);
        DamageStats stats = new DamageStats(dummy);
        dummies.put(dummy.getUniqueId(), stats);
        stats.updateName(System.nanoTime());
        return stats;
    }

    private void updateNames() {
        dummies.values().removeIf(stats -> !stats.dummy.isValid());
        long now = System.nanoTime();
        for (DamageStats stats : dummies.values()) {
            if (!stats.lastSecond.isEmpty()) stats.updateName(now);
        }
    }

    private record Hit(long timeNanos, double damage) {}

    private static class DamageStats {
        private final IronGolem dummy;
        private final Deque<Hit> lastSecond = new ArrayDeque<>();
        private double total;
        private double recent;

        private DamageStats(IronGolem dummy) {
            this.dummy = dummy;
        }

        private void record(double damage) {
            if (!(damage > 0.0) || !Double.isFinite(damage)) return;

            long now = System.nanoTime();
            lastSecond.addLast(new Hit(now, damage));
            total += damage;
            recent += damage;
            updateName(now);
        }

        private void updateName(long now) {
            while (!lastSecond.isEmpty() && now - lastSecond.getFirst().timeNanos() >= DPS_WINDOW_NANOS) {
                recent -= lastSecond.removeFirst().damage();
            }
            if (lastSecond.isEmpty()) recent = 0.0;

            Component name = Component.text(String.format(Locale.ROOT,
                    "훈련용 더미 | DPS %.1f | 누적 피해 %.1f", recent, total));
            if (!name.equals(dummy.customName())) dummy.customName(name);
        }
    }
}
