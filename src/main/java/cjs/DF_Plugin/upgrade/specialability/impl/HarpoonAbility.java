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
    /** 급강하 중 가장 높았던 Y (착지 지점과의 차이로 피해를 계산합니다) */
    private final Map<UUID, Double> diveTopY = new ConcurrentHashMap<>();
    /** 착지 직후 잠깐 낙하 피해를 막을 플레이어 → 만료 시각 */
    private final Map<UUID, Long> fallImmuneUntil = new ConcurrentHashMap<>();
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
        return "§7공중에서 웅크린 채 우클릭을 누르고 있으면 기력을 소모하며 급강하, 착지하며 충격파를 일으킵니다.";
    }

    @Override
    public double getCooldown() {
        return 1.0;
    }

    /*
     * 발동: 공중에서 쉬프트(웅크리기)를 누른 채 우클릭을 누르고 있으면 급강하합니다.
     * 유지: 쉬프트와 우클릭을 둘 다 계속 누르고 있어야 급강하가 이어집니다. 하나라도 떼면 급강하가 끊기고 충격파도 없습니다.
     */
    @Override
    public void onPlayerToggleSneak(PlayerToggleSneakEvent event, Player player, ItemStack item) {
        if (!event.isSneaking() || !player.isHandRaised()) {
            return;
        }
        tryStartDive(player, item);
    }

    @Override
    public void onPlayerInteract(org.bukkit.event.player.PlayerInteractEvent event, Player player, ItemStack item) {
        if (!event.getAction().isRightClick() || !player.isSneaking()) return;
        // 우클릭 직후에는 아직 손을 든 상태로 바뀌지 않았을 수 있어 한 틱 뒤에 확인합니다.
        org.bukkit.Bukkit.getScheduler().runTask(DF_Main.getInstance(), () -> {
            if (player.isOnline() && player.isSneaking() && player.isHandRaised()) tryStartDive(player, item);
        });
    }

    private void tryStartDive(Player player, ItemStack item) {
        if (divingPlayers.containsKey(player.getUniqueId())) return;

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

        // 시전할 때는 기력을 쓰지 않고, 기력이 조금이라도 있어야 시작할 수 있습니다.
        if (currentGauge <= 0) {
            player.playSound(player.getLocation(), Sound.UI_BUTTON_CLICK, 0.8f, 0.8f);
            return;
        }

        if (!manager.tryUseAbility(player, this, item)) return;

        executeAerialDive(player);
        startGaugeDrain(player, maxGauge);
    }

    /**
     * 급강하 중에는 기력이 일반 우클릭(돌진)의 3배 속도로 줄어듭니다. (config: dive-gauge-multiplier)
     * 일반 우클릭 소모(초당 125)는 SpecialAbilityManager의 돌진 처리가 이미 빼므로, 여기서는 나머지(2배분)만 더 뺍니다.
     * 기력이 다 떨어지면 우클릭 가속이 끊기며 작살이 풀립니다. (충격파 없음)
     */
    private void startGaugeDrain(Player player, double maxGauge) {
        SpecialAbilityManager manager = DF_Main.getInstance().getSpecialAbilityManager();
        UUID uuid = player.getUniqueId();
        double multiplier = DF_Main.getInstance().getGameConfigManager().getConfig()
                .getDouble("upgrade.special-abilities.harpoon.details.dive-gauge-multiplier", 3.0);
        double extraPerTick = Math.max(0, multiplier - 1.0) * SpecialAbilityManager.GAUGE_CONSUMPTION_PER_SECOND / 20.0;

        new org.bukkit.scheduler.BukkitRunnable() {
            @Override
            public void run() {
                if (!divingPlayers.containsKey(uuid) || !player.isOnline()) {
                    cancel();
                    return;
                }
                double gauge = Math.max(0, manager.getAbilityGauge(player, "lunge") - extraPerTick);
                manager.setAbilityGauge(player, "lunge", gauge);
                if (gauge <= 0) {
                    divingPlayers.remove(uuid);
                    player.playSound(player.getLocation(), Sound.ENTITY_PHANTOM_FLAP, 0.8f, 1.4f);
                    cancel();
                }
            }
        }.runTaskTimer(DF_Main.getInstance(), 1L, 1L);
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

    /*
     * 착지 판정: 낙하 거리(낙하 피해 수치)가 아니라, 매 틱 실제로 땅에 닿았는지 확인합니다.
     * 피해 높이 = 급강하 중 가장 높았던 Y - 착지한 Y
     */
    private void startDiveTracker(Player player) {
        UUID uuid = player.getUniqueId();
        new org.bukkit.scheduler.BukkitRunnable() {
            @Override
            public void run() {
                Long diveStart = divingPlayers.get(uuid);
                if (diveStart == null || !player.isOnline() || player.isDead()) {
                    diveTopY.remove(uuid);
                    cancel();
                    return;
                }
                Location loc = player.getLocation();
                diveTopY.merge(uuid, loc.getY(), Math::max);

                if (isLanded(player)) {
                    double height = diveTopY.getOrDefault(uuid, loc.getY()) - loc.getY();
                    divingPlayers.remove(uuid);
                    diveTopY.remove(uuid);
                    player.setFallDistance(0);
                    fallImmuneUntil.put(uuid, System.currentTimeMillis() + 1000);
                    if (height > 3) handleImpact(player, (float) height);
                    cancel();
                    return;
                }

                // 쉬프트나 우클릭을 떼면 급강하를 끊습니다. (발동 직후 0.2초는 손 상태가 바뀌는 중일 수 있어 기다림)
                boolean holding = player.isSneaking() && player.isHandRaised();
                if (!holding && System.currentTimeMillis() - diveStart > 200) {
                    divingPlayers.remove(uuid);
                    diveTopY.remove(uuid);
                    player.playSound(loc, Sound.ENTITY_PHANTOM_FLAP, 0.8f, 1.4f);
                    cancel();
                    return;
                }

                // 누르고 있는 동안 아래로 계속 내리꽂습니다.
                Vector velocity = player.getVelocity();
                if (velocity.getY() > -2.5) {
                    player.setVelocity(velocity.setY(-2.5));
                }
                renderDiveEffect(player);
            }
        }.runTaskTimer(DF_Main.getInstance(), 1L, 1L);
    }

    /** 발밑(또는 이번 틱에 내려갈 거리 안)에 밟을 수 있는 블록이 있으면 착지로 봅니다. */
    private boolean isLanded(Player player) {
        if (player.isOnGround() || player.isInWater() || player.isInLava()) return true;
        Location loc = player.getLocation();
        double step = Math.max(0.1, -player.getVelocity().getY());
        for (double d = 0.05; d <= step + 0.05; d += 0.25) {
            Block below = loc.clone().subtract(0, d, 0).getBlock();
            if (!below.isPassable()) return true;
        }
        return false;
    }

    /** 급강하 착지 직후에는 낙하 피해를 받지 않습니다. */
    @Override
    public void onEntityDamage(org.bukkit.event.entity.EntityDamageEvent event, Player player, ItemStack item) {
        if (event.getCause() != org.bukkit.event.entity.EntityDamageEvent.DamageCause.FALL) return;
        UUID uuid = player.getUniqueId();
        Long until = fallImmuneUntil.get(uuid);
        if (divingPlayers.containsKey(uuid) || (until != null && until > System.currentTimeMillis())) {
            event.setCancelled(true);
        }
    }

    public void executeAerialDive(Player player) {
        divingPlayers.put(player.getUniqueId(), System.currentTimeMillis());
        diveTopY.put(player.getUniqueId(), player.getLocation().getY());
        player.setVelocity(new Vector(0, -2.5, 0));
        startDiveTracker(player);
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

        // ── 데미지 계산 ──────────────────────────────────────────────
        // 원본 피해 = 기준 피해 × (낙하 높이 / 기준 높이) × (창 공격력 / 기준 공격력)
        //  · 높이에 정비례 (최대 높이까지만 반영)
        //  · 창 공격력 = 기본 1 + 재질 공격력 + 추가 공격력 + 날카로움 보너스(0.5×레벨+0.5)
        // 기준값(config 기본): 30칸, 네더라이트 창 + 날카로움 5(공격력 8) → 원본 95.6
        //  → 보호 IV 4부위(보호 16) 10강 네더라이트 풀셋 상대로 최종 약 26 피해 (하트 13칸 = 1줄 3칸)
        //    (각반 10강 스킬 피해 감소 10% → 방어력 20/방어 강도 12 → 보호 64% 감소 순으로 적용)
        var config = DF_Main.getInstance().getGameConfigManager().getConfig();
        String path = "upgrade.special-abilities.harpoon.details.";
        double referenceDamage = config.getDouble(path + "reference-damage", 95.6);
        double referenceHeight = config.getDouble(path + "reference-height", 30.0);
        double referenceAttack = config.getDouble(path + "reference-attack", 8.0);
        double maxHeight = config.getDouble(path + "max-height", 100.0);

        int sharpness = weapon != null ? weapon.getEnchantmentLevel(org.bukkit.enchantments.Enchantment.SHARPNESS) : 0;
        double sharpnessBonus = sharpness > 0 ? 0.5 * sharpness + 0.5 : 0.0;
        double spearAttack = 1.0 + baseSpearDamage + bonusDamage + sharpnessBonus;

        double height = Math.min(fallDistance, maxHeight);
        double damage = referenceDamage * (height / referenceHeight) * (spearAttack / referenceAttack);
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