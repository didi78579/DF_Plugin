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
        return "§7활을 당겨 충전하면 강력한 화살을 발사합니다.";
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

        if (!player.hasMetadata(CHARGED_STATE_KEY)) {
            return;
        }

        DF_Main plugin = DF_Main.getInstance();
        cleanupChargedState(player);
        plugin.getSpecialAbilityManager().setCooldown(player, this, item, getCooldown());

        if (event.getProjectile() instanceof AbstractArrow arrow) {
            int level = plugin.getUpgradeManager().getUpgradeLevel(item);
            GameConfigManager configManager = plugin.getGameConfigManager();
            double damage = configManager.getConfig()
                    .getDouble("upgrade.special-abilities.supercharge.details.damage", 20.0);
            double arrowVelocity = configManager.getConfig()
                    .getDouble("upgrade.special-abilities.supercharge.details.arrow-velocity", 4.5);

            arrow.setMetadata(SUPERCHARGED_ARROW_KEY, new FixedMetadataValue(plugin, true));
            arrow.setMetadata(BowPassiveListener.BOW_CRITICAL_LEVEL_KEY, new FixedMetadataValue(plugin, level));
            arrow.setDamage(damage);
            arrow.setCritical(true);
            arrow.setGravity(false);
            arrow.setVelocity(player.getEyeLocation().getDirection().normalize().multiply(arrowVelocity));
        }

        player.getWorld().playSound(player.getEyeLocation(), Sound.ENTITY_WARDEN_SONIC_BOOM, 1.4f, 1.0f);
        playSonicWaveLine(player);
        applyShooterKnockback(player);
    }

    private void playSonicWaveLine(Player player) {
        DF_Main plugin = DF_Main.getInstance();
        GameConfigManager configManager = plugin.getGameConfigManager();
        Location start = player.getEyeLocation();
        Vector direction = start.getDirection().normalize();
        double maxDistance = configManager.getConfig()
                .getDouble("upgrade.special-abilities.supercharge.details.sonic-wave-range", 45.0);
        double step = configManager.getConfig()
                .getDouble("upgrade.special-abilities.supercharge.details.sonic-wave-step", 3.0);

        new BukkitRunnable() {
            private double distance = 1.5;

            @Override
            public void run() {
                if (distance > maxDistance) {
                    cancel();
                    return;
                }

                Location particleLocation = start.clone().add(direction.clone().multiply(distance));
                if (particleLocation.getBlock().isSolid()) {
                    cancel();
                    return;
                }

                player.getWorld().spawnParticle(Particle.SONIC_BOOM, particleLocation, 1, 0, 0, 0, 0);
                distance += step;
            }
        }.runTaskTimer(plugin, 0L, 1L);
    }

    private void applyShooterKnockback(Player player) {
        double shooterKnockback = DF_Main.getInstance().getGameConfigManager().getConfig()
                .getDouble("upgrade.special-abilities.supercharge.details.shooter-knockback-strength", 0.8);
        Vector knockbackVector = player.getLocation().getDirection().multiply(-1).setY(0.3);
        player.setVelocity(player.getVelocity().add(knockbackVector.multiply(shooterKnockback)));
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onSuperchargedArrowHit(EntityDamageByEntityEvent event) {
        if (!(event.getDamager() instanceof AbstractArrow arrow)
                || !arrow.hasMetadata(SUPERCHARGED_ARROW_KEY)
                || !(event.getEntity() instanceof LivingEntity target)) {
            return;
        }

        double targetKnockback = DF_Main.getInstance().getGameConfigManager().getConfig()
                .getDouble("upgrade.special-abilities.supercharge.details.target-knockback-strength", 1.5);
        Vector direction = arrow.getVelocity();
        if (direction.lengthSquared() > 0) {
            direction.normalize();
            direction.setY(Math.max(direction.getY(), 0.35));
            target.setVelocity(target.getVelocity().add(direction.multiply(targetKnockback)));
        }

        target.getWorld().spawnParticle(Particle.SONIC_BOOM, target.getEyeLocation(), 1, 0, 0, 0, 0);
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
