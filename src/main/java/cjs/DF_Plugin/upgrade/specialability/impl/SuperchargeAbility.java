package cjs.DF_Plugin.upgrade.specialability.impl;

import cjs.DF_Plugin.DF_Main;
import cjs.DF_Plugin.events.game.settings.GameConfigManager;
import cjs.DF_Plugin.upgrade.UpgradeManager;
import cjs.DF_Plugin.upgrade.profile.passive.BowPassiveListener;
import cjs.DF_Plugin.upgrade.specialability.ISpecialAbility;
import cjs.DF_Plugin.upgrade.specialability.SpecialAbilityManager;
import org.bukkit.Location;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.entity.AbstractArrow;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityShootBowEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.metadata.FixedMetadataValue;
import org.bukkit.scheduler.BukkitRunnable;
import org.bukkit.scheduler.BukkitTask;
import org.bukkit.util.Vector;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

public class SuperchargeAbility implements ISpecialAbility, Listener {

    public static final String CHARGED_STATE_KEY = "supercharge_charged_state";
    private static final String SUPERCHARGED_ARROW_KEY = "supercharge_arrow";

    private final Map<UUID, BukkitTask> chargeTasks = new HashMap<>();
    private final Map<UUID, BukkitTask> chargedStateTasks = new HashMap<>();
    /** 같은 틱에 나간 화살(다중발사)을 한 번의 슈퍼차지 발사로 묶습니다. */
    private record Volley(int tick, int level, java.util.Set<UUID> hit) {}
    private final Map<UUID, Volley> volleys = new HashMap<>();

    @Override
    public String getInternalName() {
        return "supercharge";
    }

    @Override
    public String getDisplayName() {
        return "§6슈퍼차지";
    }

    @Override
    public String getDescription() {
        return "§7활을 당겨 충전하면 적을 꿰뚫는 음파 화살을 발사합니다.";
    }

    @Override
    public double getCooldown() {
        return DF_Main.getInstance().getGameConfigManager().getConfig()
                .getDouble("upgrade.special-abilities.supercharge.cooldown", 0.0);
    }

    @Override
    public void onPlayerInteract(PlayerInteractEvent event, Player player, ItemStack item) {
        if (event.getAction() != Action.RIGHT_CLICK_AIR && event.getAction() != Action.RIGHT_CLICK_BLOCK) {
            return;
        }

        int level = DF_Main.getInstance().getUpgradeManager().getUpgradeLevel(item);
        if (level < UpgradeManager.MAX_UPGRADE_LEVEL) {
            return;
        }

        SpecialAbilityManager manager = DF_Main.getInstance().getSpecialAbilityManager();
        if (manager.isOnCooldown(player, this, item) || chargeTasks.containsKey(player.getUniqueId())) {
            return;
        }

        GameConfigManager configManager = DF_Main.getInstance().getGameConfigManager();
        long chargeTicks = (long) (configManager.getConfig()
                .getDouble("upgrade.special-abilities.supercharge.details.charge-time-seconds", 5.0) * 20L);

        BukkitTask chargeTask = new BukkitRunnable() {
            @Override
            public void run() {
                ItemStack currentBow = findHeldSuperchargeBow(player);
                if (player.isOnline() && player.isHandRaised() && currentBow != null) {
                    enterChargedState(player);
                }
                chargeTasks.remove(player.getUniqueId());
            }
        }.runTaskLater(DF_Main.getInstance(), chargeTicks);

        chargeTasks.put(player.getUniqueId(), chargeTask);
    }

    private ItemStack findHeldSuperchargeBow(Player player) {
        ItemStack mainHand = player.getInventory().getItemInMainHand();
        if (hasSupercharge(mainHand)) {
            return mainHand;
        }

        ItemStack offHand = player.getInventory().getItemInOffHand();
        if (hasSupercharge(offHand)) {
            return offHand;
        }

        return null;
    }

    private boolean hasSupercharge(ItemStack item) {
        return DF_Main.getInstance().getSpecialAbilityManager()
                .getAbilityFromItem(item)
                .map(ability -> ability.getInternalName().equals(getInternalName()))
                .orElse(false);
    }

    private void enterChargedState(Player player) {
        BukkitTask oldTask = chargedStateTasks.remove(player.getUniqueId());
        if (oldTask != null) {
            oldTask.cancel();
        }

        player.setMetadata(CHARGED_STATE_KEY, new FixedMetadataValue(DF_Main.getInstance(), true));
        player.playSound(player.getLocation(), Sound.ENTITY_WARDEN_SONIC_CHARGE, 1.5f, 1.0f);

        GameConfigManager configManager = DF_Main.getInstance().getGameConfigManager();
        long durationTicks = (long) (configManager.getConfig()
                .getDouble("upgrade.special-abilities.supercharge.details.charged-duration-seconds", 5.0) * 20L);
        long particleInterval = 2L;

        BukkitTask chargedTask = new BukkitRunnable() {
            private long ticksPassed = 0;

            @Override
            public void run() {
                if (ticksPassed >= durationTicks || !player.isOnline() || findHeldSuperchargeBow(player) == null) {
                    cleanupChargedState(player);
                    return;
                }

                player.getWorld().spawnParticle(
                        Particle.SCULK_SOUL,
                        player.getLocation().add(0, 1, 0),
                        2,
                        0.3,
                        0.5,
                        0.3,
                        0.01
                );
                ticksPassed += particleInterval;
            }
        }.runTaskTimer(DF_Main.getInstance(), 0L, particleInterval);

        chargedStateTasks.put(player.getUniqueId(), chargedTask);
    }

    @Override
    public void onEntityShootBow(EntityShootBowEvent event, Player player, ItemStack item) {
        BukkitTask chargeTask = chargeTasks.remove(player.getUniqueId());
        if (chargeTask != null) {
            chargeTask.cancel();
        }

        DF_Main plugin = DF_Main.getInstance();
        int currentTick = org.bukkit.Bukkit.getCurrentTick();
        Volley volley = volleys.get(player.getUniqueId());
        boolean sameVolley = volley != null && volley.tick() == currentTick;

        if (!sameVolley) {
            if (!player.hasMetadata(CHARGED_STATE_KEY)) {
                return;
            }
            // 다중발사 활은 한 번에 화살 여러 발이 같은 틱에 나갑니다 → 모두 슈퍼차지로 만듭니다.
            volley = new Volley(currentTick, plugin.getUpgradeManager().getUpgradeLevel(item), new java.util.HashSet<>());
            volleys.put(player.getUniqueId(), volley);
            cleanupChargedState(player);
            plugin.getSpecialAbilityManager().setCooldown(player, this, item, getCooldown());
        }

        if (event.getProjectile() instanceof AbstractArrow arrow) {
            makeSupercharged(player, arrow, volley);
        }

        if (!sameVolley) {
            player.getWorld().playSound(player.getEyeLocation(), Sound.ENTITY_WARDEN_SONIC_BOOM, 1.4f, 1.0f);
            applyShooterKnockback(player);
            // 다중발사의 나머지 화살은 발사 이벤트 없이 같은 틱에 생깁니다 → 다음 틱에 찾아서 슈퍼차지로 만듭니다.
            final Volley finalVolley = volley;
            org.bukkit.Bukkit.getScheduler().runTask(plugin, () -> {
                if (!player.isOnline()) return;
                for (org.bukkit.entity.Entity entity : player.getNearbyEntities(8, 8, 8)) {
                    if (entity instanceof AbstractArrow extra && player.equals(extra.getShooter())
                            && extra.getTicksLived() <= 2 && !extra.hasMetadata(SUPERCHARGED_ARROW_KEY)) {
                        makeSupercharged(player, extra, finalVolley);
                    }
                }
            });
        }
    }

    /** 같은 틱에 발사된 다른 화살(다중발사)도 슈퍼차지로 만듭니다. */
    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onVolleyArrowLaunch(org.bukkit.event.entity.ProjectileLaunchEvent event) {
        if (!(event.getEntity() instanceof AbstractArrow arrow) || !(arrow.getShooter() instanceof Player player)) return;
        if (arrow.hasMetadata(SUPERCHARGED_ARROW_KEY)) return;
        Volley volley = volleys.get(player.getUniqueId());
        if (volley == null || volley.tick() != org.bukkit.Bukkit.getCurrentTick()) return;
        makeSupercharged(player, arrow, volley);
    }

    /** 화살을 슈퍼차지 화살로 만듭니다: 일반 화살의 N배 속도로 곧게 날아가며 관통하고, 범위 피해를 줍니다. */
    private void makeSupercharged(Player player, AbstractArrow arrow, Volley volley) {
        DF_Main plugin = DF_Main.getInstance();
        // 일반 화살(최대로 당긴 활 = 틱당 약 3칸)의 N배 속도
        double speedMultiplier = plugin.getGameConfigManager().getConfig()
                .getDouble("upgrade.special-abilities.supercharge.details.speed-multiplier", 3.0);
        Vector direction = arrow.getVelocity().lengthSquared() > 0.0001
                ? arrow.getVelocity().normalize()
                : player.getEyeLocation().getDirection().normalize();

        arrow.setMetadata(SUPERCHARGED_ARROW_KEY, new FixedMetadataValue(plugin, true));
        arrow.setMetadata(BowPassiveListener.BOW_CRITICAL_LEVEL_KEY, new FixedMetadataValue(plugin, volley.level()));
        arrow.setCritical(true);
        arrow.setGravity(false);
        arrow.setPierceLevel(127); // 대상을 관통하며 날아가고, 피해는 범위 판정으로 줍니다.
        arrow.setPickupStatus(AbstractArrow.PickupStatus.DISALLOWED);
        arrow.setVelocity(direction.multiply(3.0 * speedMultiplier));
        trackSonicArrow(player, arrow, volley.level(), volley.hit());
    }

    /**
     * 슈퍼차지 화살이 지나간 경로를 따라 반지름 0.5의 범위 피해를 줍니다. (워든 음파처럼 한 줄로 관통)
     * 피해 = 기본 피해 × (1 + 활 일반 피해 보너스 + 활 치명타 피해 보너스)
     * 한 대상은 한 번만 맞습니다. (다중발사로 여러 발이 나가도 한 번의 발사에서 같은 대상은 한 번만)
     */
    private void trackSonicArrow(Player player, AbstractArrow arrow, int level, java.util.Set<UUID> hit) {
        DF_Main plugin = DF_Main.getInstance();
        GameConfigManager configManager = plugin.getGameConfigManager();
        double baseDamage = configManager.getConfig().getDouble("upgrade.special-abilities.supercharge.details.damage", 20.0);
        double radius = configManager.getConfig().getDouble("upgrade.special-abilities.supercharge.details.hit-radius", 0.5);
        double range = configManager.getConfig().getDouble("upgrade.special-abilities.supercharge.details.sonic-wave-range", 45.0);
        double knockback = configManager.getConfig().getDouble("upgrade.special-abilities.supercharge.details.target-knockback-strength", 1.5);
        double damage = baseDamage * (1.0 + BowPassiveListener.getDamageBonus(level) + BowPassiveListener.getCriticalBonus(level));
        Location origin = player.getEyeLocation();

        new BukkitRunnable() {
            Location previous = arrow.getLocation().clone();
            int ticks = 0;
            double particleCarry = 0;

            @Override
            public void run() {
                ticks++;
                boolean finished = !arrow.isValid() || arrow.isInBlock() || ticks > 40;
                Location current = arrow.isValid() ? arrow.getLocation().clone() : previous;
                Vector segment = current.toVector().subtract(previous.toVector());
                double length = segment.length();

                if (length > 0.001) {
                    Vector dir = segment.clone().normalize();
                    // 경로를 따라 음파 입자
                    double d = particleCarry;
                    while (d < length) {
                        previous.getWorld().spawnParticle(Particle.SONIC_BOOM, previous.clone().add(dir.clone().multiply(d)), 1, 0, 0, 0, 0);
                        d += 2.0;
                    }
                    particleCarry = d - length;
                    // 경로 근처(반지름 radius)의 대상에게 피해
                    for (org.bukkit.entity.Entity entity : previous.getWorld().getNearbyEntities(
                            org.bukkit.util.BoundingBox.of(previous, current).expand(radius + 1.0))) {
                        if (!(entity instanceof LivingEntity target) || entity.equals(player) || target.isDead()) continue;
                        if (hit.contains(target.getUniqueId())) continue;
                        org.bukkit.util.BoundingBox box = target.getBoundingBox().clone().expand(radius);
                        boolean touched = box.contains(previous.toVector())
                                || box.rayTrace(previous.toVector(), dir, length) != null;
                        if (!touched) continue;
                        hit.add(target.getUniqueId());

                        player.setMetadata("df_skill_damage", new FixedMetadataValue(plugin, true));
                        try {
                            target.setNoDamageTicks(0);
                            target.damage(damage, player);
                        } finally {
                            player.removeMetadata("df_skill_damage", plugin);
                        }
                        Vector push = dir.clone().setY(Math.max(dir.getY(), 0.35)).multiply(knockback);
                        target.setVelocity(target.getVelocity().add(push));
                        target.getWorld().spawnParticle(Particle.SONIC_BOOM, target.getEyeLocation(), 1, 0, 0, 0, 0);
                    }
                }
                previous = current;

                if (finished || current.distanceSquared(origin) > range * range) {
                    if (arrow.isValid()) arrow.remove();
                    cancel();
                }
            }
        }.runTaskTimer(plugin, 1L, 1L);
    }

    private void applyShooterKnockback(Player player) {
        double shooterKnockback = DF_Main.getInstance().getGameConfigManager().getConfig()
                .getDouble("upgrade.special-abilities.supercharge.details.shooter-knockback-strength", 0.8);
        Vector knockbackVector = player.getLocation().getDirection().multiply(-1).setY(0.3);
        player.setVelocity(player.getVelocity().add(knockbackVector.multiply(shooterKnockback)));
    }

    /** 슈퍼차지 화살 자체의 바닐라 피해는 막습니다. (피해는 trackSonicArrow의 범위 판정이 줍니다) */
    @EventHandler(priority = EventPriority.LOWEST)
    public void onSuperchargedArrowHit(EntityDamageByEntityEvent event) {
        if (event.getDamager() instanceof AbstractArrow arrow && arrow.hasMetadata(SUPERCHARGED_ARROW_KEY)) {
            event.setCancelled(true);
        }
    }

    @Override
    public void onDamageByEntity(EntityDamageByEntityEvent event, Player player, ItemStack item) {
    }

    @Override
    public void onCleanup(Player player) {
        BukkitTask chargeTask = chargeTasks.remove(player.getUniqueId());
        if (chargeTask != null) {
            chargeTask.cancel();
        }
        cleanupChargedState(player);
    }

    private void cleanupChargedState(Player player) {
        if (player.hasMetadata(CHARGED_STATE_KEY)) {
            player.removeMetadata(CHARGED_STATE_KEY, DF_Main.getInstance());
        }

        BukkitTask chargedTask = chargedStateTasks.remove(player.getUniqueId());
        if (chargedTask != null) {
            chargedTask.cancel();
        }
    }
}
