package cjs.DF_Plugin.upgrade.specialability.impl;

import cjs.DF_Plugin.DF_Main;
import cjs.DF_Plugin.events.rift.RiftManager;
import cjs.DF_Plugin.item.CustomItemFactory;
import cjs.DF_Plugin.pylon.beaconinteraction.PylonAreaManager;
import cjs.DF_Plugin.upgrade.UpgradeManager;
import cjs.DF_Plugin.upgrade.specialability.ISpecialAbility;
import cjs.DF_Plugin.upgrade.specialability.SpecialAbilityManager;
import org.bukkit.*;
import org.bukkit.block.Block;
import org.bukkit.entity.FallingBlock;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.event.player.PlayerMoveEvent;
import org.bukkit.event.player.PlayerToggleSneakEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.metadata.FixedMetadataValue;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.util.Vector;

import java.util.Map;
import java.util.Random;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

public class HarpoonAbility implements ISpecialAbility {

    private final Map<UUID, Long> divingPlayers = new ConcurrentHashMap<>();
    private final Random random = new Random();

    @Override
    public String getInternalName() {
        return "harpoon";
    }

    @Override
    public String getDisplayName() {
        return "§c작살";
    }

    @Override
    public String getDescription() {
        return "§7공중에서 웅크려 기력 30%를 소모하고 급강하, 충격파를 일으킵니다.";
    }

    @Override
    public double getCooldown() {
        return 1.0;
    }

    @Override
    public void onPlayerToggleSneak(PlayerToggleSneakEvent event, Player player, ItemStack item) {
        if (!event.isSneaking()) {
            return;
        }

        UpgradeManager upgradeManager = DF_Main.getInstance().getUpgradeManager();
        if (!upgradeManager.isSpear(item) || upgradeManager.getUpgradeLevel(item) < UpgradeManager.MAX_UPGRADE_LEVEL) {
            return;
        }

        if (player.isOnGround() || !isHighEnough(player)) {
            return;
        }

        SpecialAbilityManager manager = DF_Main.getInstance().getSpecialAbilityManager();
        int level = upgradeManager.getUpgradeLevel(item);
        double maxGauge = level * SpecialAbilityManager.GAUGE_PER_LEVEL;
        double currentGauge = manager.getAbilityGauge(player, "lunge");
        double requiredGauge = maxGauge * 0.3;

        if (currentGauge < requiredGauge) {
            player.playSound(player.getLocation(), Sound.UI_BUTTON_CLICK, 0.8f, 0.8f);
            return;
        }

        if (!manager.tryUseAbility(player, this, item)) return;

        manager.setAbilityGauge(player, "lunge", currentGauge - requiredGauge);
        executeAerialDive(player);
    }

    private boolean isHighEnough(Player player) {
        Location loc = player.getLocation();
        for (int i = 1; i <= 5; i++) {
            if (!loc.clone().subtract(0, i, 0).getBlock().isPassable()) {
                return false;
            }
        }
        return true;
    }

    @Override
    public void onPlayerMove(PlayerMoveEvent event, Player player, ItemStack item) {
        if (!divingPlayers.containsKey(player.getUniqueId())) return;

        if (player.isOnGround()) {
            float fallDistance = player.getFallDistance();
            divingPlayers.remove(player.getUniqueId());
            player.setFallDistance(0);

            if (fallDistance > 3) {
                handleImpact(player, fallDistance);
            }
        } else {
            renderDiveEffect(player);
        }
    }

    public void executeAerialDive(Player player) {
        divingPlayers.put(player.getUniqueId(), System.currentTimeMillis());
        player.setVelocity(new Vector(0, -2.5, 0));
        player.getWorld().playSound(player.getLocation(), Sound.ENTITY_ENDER_DRAGON_FLAP, 1.5f, 0.5f);
    }

    private void renderDiveEffect(Player player) {
        Long startTime = divingPlayers.get(player.getUniqueId());
        if (startTime == null) return;
        long duration = System.currentTimeMillis() - startTime;
        float progress = Math.min(duration / 1500f, 1.0f);

        Color displayColor;
        if (progress < 0.5) {
            float subProgress = progress / 0.5f;
            displayColor = Color.fromRGB(255, (int) (255 * (1 - subProgress)), (int) (255 * (1 - subProgress)));
        } else {
            float subProgress = (progress - 0.5f) / 0.5f;
            displayColor = Color.fromRGB(255, 0, (int) (128 * subProgress));
        }

        Location playerLoc = player.getLocation();
        double baseRadius = 0.1, maxRadius = 0.6, heightRange = 2.0;

        for (int i = 0; i < 30; i++) {
            double yOffset = -0.5 - (random.nextDouble() * heightRange);
            double currentRadius = baseRadius + (maxRadius - baseRadius) * ((-yOffset - 0.5) / heightRange);
            double angle = random.nextDouble() * 2 * Math.PI;
            double x = currentRadius * Math.cos(angle);
            double z = currentRadius * Math.sin(angle);

            Location particleSpawnLoc = playerLoc.clone().add(x, yOffset, z);
            player.getWorld().spawnParticle(Particle.DUST, particleSpawnLoc, 1, new Particle.DustOptions(displayColor, 1.5f));
            player.getWorld().spawnParticle(Particle.FLAME, particleSpawnLoc, 1, 0, 0, 0, 0.01);
            if (random.nextDouble() < 0.2) {
                player.getWorld().spawnParticle(Particle.LAVA, particleSpawnLoc, 1, 0, 0, 0, 0);
            }
        }
    }

    private void handleImpact(Player player, float fallDistance) {
        Location impactLocation = player.getLocation();

        ItemStack weapon = player.getInventory().getItemInMainHand();
        double bonusDamage = 0;
        double baseSpearDamage = 0;

        if (weapon != null && weapon.hasItemMeta()) {
            bonusDamage = weapon.getItemMeta().getPersistentDataContainer().getOrDefault(CustomItemFactory.BONUS_DAMAGE_KEY, PersistentDataType.DOUBLE, 0.0);
            baseSpearDamage = getBaseDamageModifier(weapon.getType());
        }

        // 창의 총 공격력 = 기본 공격력 + 용의 심장 추가 공격력 + 기본 스탯 1
        double totalSpearDamage = baseSpearDamage + bonusDamage + 1.0;

        // 낙하 거리 기반 대미지 (최대 70으로 상향)
        double fallBasedDamage = Math.min(70, Math.pow(fallDistance, 2) / 5.0);

        // 최종 대미지 계산 (공격력 계수 상향)
        double damage = fallBasedDamage * (1 + totalSpearDamage / 8.0);
        double knockback = fallDistance;

        impactLocation.getWorld().playSound(impactLocation, Sound.ENTITY_GENERIC_EXPLODE, 2.0f, 0.5f);
        for (int i = 0; i < 2; i++) {
            Location effectLoc = impactLocation.clone().add(random.nextDouble() * 1.5 - 0.75, 0.5, random.nextDouble() * 1.5 - 0.75);
            Block relative = impactLocation.getBlock().getRelative(0, -1, 0);
            if (relative.getType().isSolid()) {
                effectLoc.getWorld().spawnParticle(Particle.BLOCK, effectLoc, 50, 0.5, 0.5, 0.5, 0.1, relative.getBlockData());
            }
            effectLoc.getWorld().spawnParticle(Particle.CRIT, effectLoc, 30, 0.5, 0.5, 0.5, 0.1);
        }

        // 피해 범위 6으로 상향
        impactLocation.getWorld().getNearbyEntities(impactLocation, 6, 6, 6).forEach(entity -> {
            if (entity instanceof LivingEntity && !entity.equals(player)) {
                player.setMetadata("df_skill_damage", new FixedMetadataValue(DF_Main.getInstance(), true));
                try {
                    ((LivingEntity) entity).damage(damage, player);
                    Vector direction = entity.getLocation().toVector().subtract(impactLocation.toVector()).normalize();
                    direction.setY(0.5).multiply(Math.min(knockback / 20.0, 5.0));
                    entity.setVelocity(direction);
                } finally {
                    player.removeMetadata("df_skill_damage", DF_Main.getInstance());
                }
            }
        });

        spawnFakeDebris(impactLocation, fallDistance);
    }

    /**
     * 충격파 연출: 실제 블록은 건드리지 않고, 주변 지면 블록 모양의 가짜 블록(블록 디스플레이)을 튀어 오르게 합니다.
     * 디스플레이는 저장되지 않으며 1.5초 안에 사라집니다.
     */
    private void spawnFakeDebris(Location impactLocation, double fallDistance) {
        World world = impactLocation.getWorld();
        if (world == null) return;
        int radius = 4;
        double power = Math.min(1.2, 0.6 + (fallDistance / 50.0));
        java.util.List<org.bukkit.entity.BlockDisplay> displays = new java.util.ArrayList<>();
        java.util.List<Vector> velocities = new java.util.ArrayList<>();
        java.util.List<Vector> spins = new java.util.ArrayList<>();

        for (int x = -radius; x <= radius; x++) {
            for (int z = -radius; z <= radius; z++) {
                if (x * x + z * z > radius * radius) continue;
                if (random.nextDouble() > 0.7) continue; // 너무 빽빽하지 않게 일부만

                // 이 위치의 지면(위가 비어 있는 가장 높은 블록)을 찾습니다.
                Block ground = null;
                for (int dy = 1; dy >= -2; dy--) {
                    Block b = impactLocation.clone().add(x, dy, z).getBlock();
                    if (b.getType().isSolid() && b.getRelative(0, 1, 0).isPassable()) {
                        ground = b;
                        break;
                    }
                }
                if (ground == null) continue;
                Material type = ground.getType();
                if (type == Material.BEACON || type == Material.DRAGON_EGG || type == Material.BEDROCK
                        || type == Material.END_PORTAL_FRAME || type == Material.BARRIER) continue;

                org.bukkit.block.data.BlockData data = ground.getBlockData();
                Location spawnLoc = ground.getLocation().add(0, 0.02, 0);
                org.bukkit.entity.BlockDisplay display = world.spawn(spawnLoc, org.bukkit.entity.BlockDisplay.class, d -> {
                    d.setBlock(data);
                    d.setPersistent(false);
                    d.setTeleportDuration(1);
                    d.setInterpolationDuration(1);
                });
                double distance = Math.sqrt(x * x + z * z);
                double up = (0.35 + random.nextDouble() * 0.3) * power * (1.2 - distance / (radius * 1.5));
                Vector outward = distance > 0 ? new Vector(x, 0, z).normalize().multiply(0.05 + random.nextDouble() * 0.06) : new Vector();
                displays.add(display);
                velocities.add(outward.setY(Math.max(0.2, up)));
                spins.add(new Vector(random.nextDouble() - 0.5, random.nextDouble() - 0.5, random.nextDouble() - 0.5).multiply(0.5));
            }
        }
        if (displays.isEmpty()) return;

        new org.bukkit.scheduler.BukkitRunnable() {
            int ticks = 0;

            @Override
            public void run() {
                ticks++;
                boolean anyAlive = false;
                for (int i = 0; i < displays.size(); i++) {
                    org.bukkit.entity.BlockDisplay d = displays.get(i);
                    if (!d.isValid()) continue;
                    Vector v = velocities.get(i);
                    Location next = d.getLocation().add(v);
                    v.setY(v.getY() - 0.06); // 중력
                    if (ticks > 30 || (v.getY() < 0 && next.getY() < impactLocation.getY() - 1.5)) {
                        d.remove();
                        continue;
                    }
                    anyAlive = true;
                    d.teleport(next);
                    // 블록 중심 기준으로 조금씩 회전
                    Vector spin = spins.get(i);
                    org.joml.Quaternionf rotation = new org.joml.Quaternionf()
                            .rotateXYZ((float) (spin.getX() * ticks), (float) (spin.getY() * ticks), (float) (spin.getZ() * ticks));
                    org.joml.Vector3f center = new org.joml.Vector3f(0.5f, 0.5f, 0.5f);
                    org.joml.Vector3f translation = new org.joml.Vector3f(center).sub(rotation.transform(new org.joml.Vector3f(center)));
                    d.setInterpolationDelay(0);
                    d.setTransformation(new org.bukkit.util.Transformation(translation, rotation, new org.joml.Vector3f(1f, 1f, 1f), new org.joml.Quaternionf()));
                }
                if (!anyAlive) cancel();
            }
        }.runTaskTimer(DF_Main.getInstance(), 1L, 1L);
    }

    private double getBaseDamageModifier(Material material) {
        String prefix = getMaterialPrefix(material);
        return switch (prefix) {
            case "WOODEN", "GOLDEN" -> 0.0;
            case "STONE", "COPPER" -> 1.0;
            case "IRON" -> 2.0;
            case "DIAMOND" -> 3.0;
            case "NETHERITE", "TRIDENT" -> 4.0;
            default -> 0.0;
        };
    }

    private String getMaterialPrefix(Material material) {
        String name = material.name();
        int underscoreIndex = name.indexOf('_');
        if (underscoreIndex > 0) {
            return name.substring(0, underscoreIndex);
        }
        return name;
    }

    @Override
    public void onCleanup(Player player) {
        divingPlayers.remove(player.getUniqueId());
    }
}