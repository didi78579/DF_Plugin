package cjs.DF_Plugin.upgrade.specialability.impl;

import cjs.DF_Plugin.DF_Main;
import cjs.DF_Plugin.upgrade.UpgradeManager;
import cjs.DF_Plugin.upgrade.specialability.ISpecialAbility;
import cjs.DF_Plugin.upgrade.specialability.SpecialAbilityListener;
import cjs.DF_Plugin.upgrade.specialability.SpecialAbilityManager;
import org.bukkit.*;
import org.bukkit.block.Biome;
import org.bukkit.block.Block;
import org.bukkit.block.data.BlockData;
import org.bukkit.block.data.type.BubbleColumn;
import org.bukkit.entity.*;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;
import org.bukkit.metadata.FixedMetadataValue;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.scheduler.BukkitRunnable;
import org.bukkit.util.RayTraceResult;
import org.bukkit.util.Vector;

import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ThreadLocalRandom;

public class BackflowAbility implements ISpecialAbility {

    private static final int MAX_UPWARD_HEIGHT = 200;
    private static final int DOWNWARD_HEIGHT = 50;
    private static final int LAYERS_PER_TICK = 5;

    private static final Set<Location> activeEffectCenters = ConcurrentHashMap.newKeySet();
    private record BlockBackup(BlockData blockData, ItemStack[] inventoryContents) {}

    /*
     * 역류가 겹쳐서 쓰이면, 나중 역류가 앞선 역류가 바꿔 놓은 물기둥을 "원래 블록"으로 백업해
     * 끝난 뒤 물기둥이 남는 문제가 있었습니다.
     * 그래서 모든 역류가 원래 상태를 한 곳에 공유하고, 몇 개의 역류가 그 위치를 쓰고 있는지 셉니다.
     * 마지막 역류가 끝날 때만 진짜 원래 상태로 되돌립니다. (메인 스레드에서만 접근)
     */
    private static final Map<Location, BlockBackup> SHARED_BLOCK_ORIGINALS = new HashMap<>();
    private static final Map<Location, Integer> SHARED_BLOCK_USERS = new HashMap<>();
    private static final Map<Location, Biome> SHARED_BIOME_ORIGINALS = new HashMap<>();
    private static final Map<Location, Integer> SHARED_BIOME_USERS = new HashMap<>();

    /** 이 위치를 쓰는 역류를 하나 늘리고, 진짜 원래 상태를 돌려줍니다. */
    private static BlockBackup acquireBlock(Location key, Block block) {
        SHARED_BLOCK_USERS.merge(key, 1, Integer::sum);
        return SHARED_BLOCK_ORIGINALS.computeIfAbsent(key, k -> {
            ItemStack[] contents = null;
            if (block.getState() instanceof InventoryHolder holder) {
                contents = holder.getInventory().getContents().clone();
            }
            return new BlockBackup(block.getBlockData(), contents);
        });
    }

    /** 이 위치를 쓰는 역류를 하나 줄이고, 아무도 안 쓰면 원래 상태로 되돌립니다. */
    private static void releaseBlock(Location key) {
        Integer users = SHARED_BLOCK_USERS.get(key);
        if (users != null && users > 1) {
            SHARED_BLOCK_USERS.put(key, users - 1);
            return; // 다른 역류가 아직 이 위치를 쓰는 중 → 그 역류가 끝날 때 되돌립니다.
        }
        SHARED_BLOCK_USERS.remove(key);
        BlockBackup backup = SHARED_BLOCK_ORIGINALS.remove(key);
        if (backup == null) return;
        Block block = key.getBlock();
        block.setBlockData(backup.blockData(), false);
        if (backup.inventoryContents() != null && block.getState() instanceof InventoryHolder holder) {
            holder.getInventory().setContents(backup.inventoryContents());
        }
    }

    @Override
    public String getInternalName() {
        return "backflow";
    }

    @Override
    public String getDisplayName() {
        return "§3역류";
    }

    @Override
    public String getDescription() {
        return "§7강력한 역류를 일으킵니다.";
    }

    @Override
    public double getCooldown() {
        return DF_Main.getInstance().getGameConfigManager().getConfig().getDouble("upgrade.special-abilities.backflow.cooldown", 180.0);
    }

    @Override
    public void onPlayerInteract(PlayerInteractEvent event, Player player, ItemStack item) {
        if (!event.getAction().isLeftClick()) {
            return;
        }

        if (item.hasItemMeta()) {
            String currentMode = item.getItemMeta().getPersistentDataContainer().getOrDefault(UpgradeManager.TRIDENT_MODE_KEY, PersistentDataType.STRING, "backflow");
            if ("lightning_spear".equals(currentMode)) {
                return;
            }
        }

        if (player.getWorld().getEnvironment() == World.Environment.NETHER) {
            player.playSound(player.getLocation(), Sound.BLOCK_FIRE_EXTINGUISH, 1.0f, 1.0f);
            return;
        }

        RayTraceResult rayTraceResult = player.rayTraceBlocks(60);
        if (rayTraceResult == null || rayTraceResult.getHitBlock() == null) {
            return;
        }
        Location center = rayTraceResult.getHitBlock().getLocation().add(0.5, 1.2, 0.5);

        double radius = DF_Main.getInstance().getGameConfigManager().getConfig().getDouble("upgrade.special-abilities.backflow.details.radius", 8.0);
        for (Location activeCenter : activeEffectCenters) {
            if (activeCenter.getWorld().equals(center.getWorld()) && activeCenter.distanceSquared(center) < (radius * 2) * (radius * 2)) {
                return;
            }
        }

        event.setCancelled(true);

        SpecialAbilityManager manager = DF_Main.getInstance().getSpecialAbilityManager();
        if (manager.isOnCooldown(player, this)) {
            return;
        }

        manager.setCooldown(player, this, getCooldown());
        performBackflow(player, center);
    }

    private BlockData getRandomBlockData() {
        List<Material> effectBlocks = Arrays.asList(
                Material.ICE, Material.PACKED_ICE, Material.BLUE_ICE,
                Material.BLUE_STAINED_GLASS, Material.LIGHT_BLUE_STAINED_GLASS, Material.CYAN_STAINED_GLASS,
                Material.SNOW_BLOCK, Material.QUARTZ_BLOCK
        );
        return effectBlocks.get(ThreadLocalRandom.current().nextInt(effectBlocks.size())).createBlockData();
    }

    private void performBackflow(Player player, Location center) {
        activeEffectCenters.add(center);

        final double preEffectDurationSeconds = 3.0;
        double effectDuration = DF_Main.getInstance().getGameConfigManager().getConfig().getDouble("upgrade.special-abilities.backflow.details.effect-duration-seconds", 3.0);
        double radius = DF_Main.getInstance().getGameConfigManager().getConfig().getDouble("upgrade.special-abilities.backflow.details.radius", 8.0);
        double normalDamagePerSecond = DF_Main.getInstance().getGameConfigManager().getConfig().getDouble("upgrade.special-abilities.backflow.details.normal-damage-per-second", 10.0);
        double healthPercentDamage = DF_Main.getInstance().getGameConfigManager().getConfig().getDouble("upgrade.special-abilities.backflow.details.current-health-percent-damage", 60.0) / 100.0;
        double pullStrength = DF_Main.getInstance().getGameConfigManager().getConfig().getDouble("upgrade.special-abilities.backflow.details.pull-strength", 2.5);

        Location tridentSpawnLoc = center.clone().add(0, 30, 0);
        final Trident fallingTrident = (Trident) center.getWorld().spawnEntity(tridentSpawnLoc, EntityType.TRIDENT);
        fallingTrident.setGravity(true);
        fallingTrident.setInvulnerable(true);
        fallingTrident.setPickupStatus(Trident.PickupStatus.DISALLOWED);
        fallingTrident.setVelocity(new Vector(0, -2.5, 0));
        fallingTrident.setGlowing(true);

        Bukkit.getScheduler().runTaskLater(DF_Main.getInstance(), () -> {
            Location strikeLoc = fallingTrident.isValid() ? fallingTrident.getLocation() : center;
            strikeLoc.getWorld().strikeLightningEffect(strikeLoc);
        }, 10L);

        new BukkitRunnable() {
            private int ticksRun = 0;
            private final int DURATION_TICKS = (int) (preEffectDurationSeconds * 20) - 12;
            @Override
            public void run() {
                if (ticksRun >= DURATION_TICKS) {
                    this.cancel();
                    return;
                }
                for (int i = 0; i < (int) (radius * 5); i++) {
                    double r = Math.random() * radius;
                    double angle = Math.random() * 2 * Math.PI;
                    double x = center.getX() + r * Math.cos(angle);
                    double z = center.getZ() + r * Math.sin(angle);
                    center.getWorld().spawnParticle(Particle.DRIPPING_WATER, x, center.getY(), z, 1, 0, 0, 0, 0);
                }
                ticksRun++;
            }
        }.runTaskTimer(DF_Main.getInstance(), 12L, 1L);

        Bukkit.getScheduler().runTaskLater(DF_Main.getInstance(), () -> {
            final double MUTE_RADIUS = 100.0;
            final int DURATION_TICKS = 3 * 20;
            for (Player p : center.getWorld().getPlayers()) {
                if (p.getLocation().distanceSquared(center) < MUTE_RADIUS * MUTE_RADIUS) {
                    p.addPotionEffect(new PotionEffect(PotionEffectType.DARKNESS, DURATION_TICKS, 0, false, false, false));
                }
            }
        }, (long) (preEffectDurationSeconds * 20) - 40L);

        Bukkit.getScheduler().runTaskLater(DF_Main.getInstance(), () -> {
            if (fallingTrident.isValid()) fallingTrident.remove();
            startMainEffect(player, center, effectDuration, radius, normalDamagePerSecond, healthPercentDamage, pullStrength);
        }, (long) (preEffectDurationSeconds * 20));
    }

    private void startMainEffect(Player player, Location center, double duration, double radius, double normalDamagePerSecond, double healthPercentDamage, double pullStrength) {
        playAmbientSounds(center, duration);
        final Map<Location, Biome> originalBiomes = backupAndChangeBiome(center, radius);
        int durationTicks = (int) Math.ceil(duration * 20.0);
        int upwardHeight = getUpwardHeight(center, durationTicks);
        final List<Map<Location, BlockBackup>> originalBlockChunks = backupBlocks(center, radius, upwardHeight);
        runEffectAnimationAndLogic(player, center, durationTicks, radius, pullStrength, upwardHeight, originalBiomes, originalBlockChunks);
    }

    private void playAmbientSounds(Location center, double duration) {
        final double totalSoundDuration = duration + 2.5;
        new BukkitRunnable() {
            double elapsedTicks = 0;
            @Override
            public void run() {
                if (elapsedTicks >= totalSoundDuration * 20) {
                    this.cancel();
                    return;
                }
                for (Player p : center.getWorld().getPlayers()) {
                    if (p.getLocation().distanceSquared(center) < 100 * 100) {
                        p.playSound(p.getLocation(), Sound.WEATHER_RAIN, 3.0f, 1.0f);
                    }
                }
                elapsedTicks += 4;
            }
        }.runTaskTimer(DF_Main.getInstance(), 0L, 4L);

        center.getWorld().playSound(center, Sound.BLOCK_WATER_AMBIENT, 2.0f, 0.5f);

        final double soundRadiusSquared = 100 * 100;
        for (Player p : center.getWorld().getPlayers()) {
            if (p.getLocation().distanceSquared(center) < soundRadiusSquared) {
                p.playSound(p.getLocation(), Sound.ENTITY_WARDEN_SONIC_BOOM, 2.0f, 0.5f);
                p.playSound(p.getLocation(), Sound.ENTITY_WARDEN_SONIC_BOOM, 2.0f, 0.55f);
                p.playSound(p.getLocation(), Sound.ENTITY_WARDEN_SONIC_BOOM, 2.0f, 0.6f);
            }
        }
    }

    private Map<Location, Biome> backupAndChangeBiome(Location center, double radius) {
        final Map<Location, Biome> originalBiomes = new HashMap<>();
        final World world = center.getWorld();
        final int centerX = center.getBlockX();
        final int centerZ = center.getBlockZ();
        final int radiusInt = (int) Math.ceil(radius);
        for (int x = centerX - radiusInt; x <= centerX + radiusInt; x++) {
            for (int z = centerZ - radiusInt; z <= centerZ + radiusInt; z++) {
                if (center.distanceSquared(new Location(world, x, center.getY(), z)) <= radius * radius) {
                    Location columnLoc = new Location(world, x, 0, z);
                    SHARED_BIOME_USERS.merge(columnLoc, 1, Integer::sum);
                    Biome original = SHARED_BIOME_ORIGINALS.computeIfAbsent(columnLoc, k -> world.getBiome(x2(k), 0, z2(k)));
                    originalBiomes.put(columnLoc, original);
                    world.setBiome(x, 0, z, Biome.OCEAN);
                }
            }
        }
        return originalBiomes;
    }

    private static int x2(Location l) { return l.getBlockX(); }
    private static int z2(Location l) { return l.getBlockZ(); }

    /** 차원의 균열 제단·알 기둥 블록인지. 역류가 이 블록들을 바꾸거나 되돌리지 않도록 합니다. */
    private boolean isRiftBlock(Location loc) {
        return DF_Main.getInstance().getRiftManager().isRiftBlock(loc);
    }

    private int getUpwardHeight(Location center, int durationTicks) {
        int spaceAbove = center.getWorld().getMaxHeight() - center.getBlockY();
        return (int) Math.max(0, Math.min(Math.min(MAX_UPWARD_HEIGHT, spaceAbove), (long) durationTicks * LAYERS_PER_TICK));
    }

    private List<Map<Location, BlockBackup>> backupBlocks(Location center, double radius, int upwardHeight) {
        final List<Map<Location, BlockBackup>> originalBlockChunks = new ArrayList<>();
        final int radiusInt = (int) Math.ceil(radius);
        final int backupRadius = radiusInt + 8;
        final double backupRadiusSq = backupRadius * backupRadius;
        final int CHUNK_HEIGHT = 10;

        for (int y_base = -DOWNWARD_HEIGHT - 1; y_base <= upwardHeight; y_base += CHUNK_HEIGHT) {
            Map<Location, BlockBackup> chunkMap = new HashMap<>();
            for (int y_offset = 0; y_offset < CHUNK_HEIGHT; y_offset++) {
                int currentYOffset = y_base + y_offset;
                if (currentYOffset > upwardHeight) break;
                for (int x = -backupRadius; x <= backupRadius; x++) {
                    for (int z = -backupRadius; z <= backupRadius; z++) {
                        if (x * x + z * z <= backupRadiusSq) {
                            Location loc = center.clone().add(x, currentYOffset, z);
                            if (isRiftBlock(loc)) continue; // 차원의 균열 제단은 건드리지 않습니다.
                            Block block = loc.getBlock();
                            Location key = block.getLocation();
                            if (chunkMap.containsKey(key)) continue;
                            chunkMap.put(key, acquireBlock(key, block));
                        }
                    }
                }
            }
            if (!chunkMap.isEmpty()) {
                originalBlockChunks.add(chunkMap);
            }
        }
        return originalBlockChunks;
    }

    private void runEffectAnimationAndLogic(Player player, Location center, int durationTicks, double radius, double pullStrength, int upwardHeight,
                                            Map<Location, Biome> originalBiomes, List<Map<Location, BlockBackup>> originalBlockChunks) {
        final double radiusSquared = radius * radius;
        final Map<BlockDisplay, Double> risingBars = new HashMap<>();
        final Set<UUID> hitEntities = new HashSet<>(); // 이미 첫 피해(최대 체력 40%)를 받은 대상
        final int radiusInt = (int) Math.ceil(radius);
        final double topY = center.getBlockY() + upwardHeight;

        new BukkitRunnable() {
            int tickCounter = 0;
            int yOffset = 0;
            final int maxHeight = Math.max(upwardHeight, DOWNWARD_HEIGHT + 1);

            @Override
            public void run() {
                for (Iterator<Map.Entry<BlockDisplay, Double>> iterator = risingBars.entrySet().iterator(); iterator.hasNext(); ) {
                    Map.Entry<BlockDisplay, Double> entry = iterator.next();
                    BlockDisplay bar = entry.getKey();
                    double speed = entry.getValue();
                    if (!bar.isValid()) {
                        iterator.remove();
                        continue;
                    }
                    if (advanceRisingBar(bar, speed, topY)) iterator.remove();
                }

                if (tickCounter < durationTicks) {
                    if (yOffset < maxHeight) {
                        for (int i = 0; i < LAYERS_PER_TICK; i++) {
                            if (yOffset >= maxHeight) break;
                            for (double xOffset = -radius; xOffset <= radius; xOffset++) {
                                for (double zOffset = -radius; zOffset <= radius; zOffset++) {
                                    if (xOffset * xOffset + zOffset * zOffset > radiusSquared) continue;
                                    if (yOffset < upwardHeight) {
                                        Location blockLoc = center.clone().add(xOffset, yOffset, zOffset);
                                        if (!isRiftBlock(blockLoc)) {
                                            Block block = blockLoc.getBlock();
                                            BlockData bubbleData = Material.BUBBLE_COLUMN.createBlockData();
                                            ((BubbleColumn) bubbleData).setDrag(false);
                                            block.setBlockData(bubbleData, false);
                                        }
                                    }
                                    if (yOffset > 0 && yOffset <= DOWNWARD_HEIGHT) {
                                        Location blockLoc = center.clone().add(xOffset, -yOffset, zOffset);
                                        if (!isRiftBlock(blockLoc)) {
                                            Block block = blockLoc.getBlock();
                                            BlockData bubbleData = Material.BUBBLE_COLUMN.createBlockData();
                                            ((BubbleColumn) bubbleData).setDrag(false);
                                            block.setBlockData(bubbleData, false);
                                        }
                                    }
                                }
                            }
                            final int airWallRadius = radiusInt + 1;
                            for (int xOffset = -airWallRadius; xOffset <= airWallRadius; xOffset++) {
                                for (int zOffset = -airWallRadius; zOffset <= airWallRadius; zOffset++) {
                                    double distSq = xOffset * xOffset + zOffset * zOffset;
                                    if (distSq > radiusSquared && distSq <= Math.pow(airWallRadius, 2)) {
                                        if (yOffset < upwardHeight) {
                                            Location blockLoc = center.clone().add(xOffset, yOffset, zOffset);
                                            if (!isRiftBlock(blockLoc) && blockLoc.getBlock().getType() != Material.AIR) {
                                                blockLoc.getBlock().setType(Material.AIR, false);
                                            }
                                        }
                                        if (yOffset > 0 && yOffset <= DOWNWARD_HEIGHT) {
                                            Location blockLoc = center.clone().add(xOffset, -yOffset, zOffset);
                                            if (!isRiftBlock(blockLoc) && blockLoc.getBlock().getType() != Material.AIR) {
                                                blockLoc.getBlock().setType(Material.AIR, false);
                                            }
                                        }
                                    }
                                }
                            }
                            if (yOffset == DOWNWARD_HEIGHT) {
                                int airLayerY = -DOWNWARD_HEIGHT - 1;
                                for (double xOffsetLayer = -radius; xOffsetLayer <= radius; xOffsetLayer++) {
                                    for (double zOffsetLayer = -radius; zOffsetLayer <= radius; zOffsetLayer++) {
                                        if (xOffsetLayer * xOffsetLayer + zOffsetLayer * zOffsetLayer <= radiusSquared) {
                                            Location airLoc = center.clone().add(xOffsetLayer, airLayerY, zOffsetLayer);
                                            if (!isRiftBlock(airLoc)) airLoc.getBlock().setType(Material.AIR, false);
                                        }
                                    }
                                }
                            }
                            yOffset++;
                        }
                    }

                    for (int i = 0; i < 1; i++) {
                        double radius = 9.0 + Math.random();
                        double angle = Math.random() * 2 * Math.PI;
                        Location pillarBaseLoc = center.clone().add(radius * Math.cos(angle), 0, radius * Math.sin(angle));
                        double pillarSpeed = 2.0 + Math.random() * 1.5;
                        int pillarHeight = 5 + ThreadLocalRandom.current().nextInt(6);
                        for (int y = 0; y < Math.min(pillarHeight, upwardHeight); y++) {
                            Location blockLoc = pillarBaseLoc.clone().add(0, y, 0);
                            BlockDisplay newBar = center.getWorld().spawn(blockLoc, BlockDisplay.class, bar -> {
                                bar.setBlock(getRandomBlockData());
                                bar.setInterpolationDelay(-1);
                                bar.setInterpolationDuration(3);
                                bar.setTeleportDuration(3);
                            });
                            risingBars.put(newBar, pillarSpeed);
                        }
                    }

                    for (int i = 0; i < 2; i++) {
                        double radius = Math.random() * 8.0;
                        double angle = Math.random() * 2 * Math.PI;
                        Location pillarBaseLoc = center.clone().add(radius * Math.cos(angle), 0, radius * Math.sin(angle));
                        double pillarSpeed = 3.0 + Math.random() * 2.0;
                        int pillarHeight = 5 + ThreadLocalRandom.current().nextInt(6);
                        for (int y = 0; y < Math.min(pillarHeight, upwardHeight); y++) {
                            Location blockLoc = pillarBaseLoc.clone().add(0, y, 0);
                            BlockDisplay newBar = center.getWorld().spawn(blockLoc, BlockDisplay.class, bar -> {
                                bar.setBlock(getRandomBlockData());
                                bar.setInterpolationDelay(-1);
                                bar.setInterpolationDuration(3);
                                bar.setTeleportDuration(3);
                            });
                            risingBars.put(newBar, pillarSpeed);
                        }
                    }

                    for (int i = 0; i < 5; i++) {
                        createSplashParticle(center, 11.0, yOffset);
                    }
                    for (int i = 0; i < 2; i++) {
                        createSplashParticle(center, 12.0, yOffset);
                    }

                    if (tickCounter % 4 == 0) {
                        // 피해: 처음 휘말릴 때 최대 체력의 60%, 이후 초당 최대 체력의 5% (4틱마다 1%)
                        double firstHitPercent = DF_Main.getInstance().getGameConfigManager().getConfig()
                                .getDouble("upgrade.special-abilities.backflow.details.first-hit-max-health-percent", 60.0) / 100.0;
                        double perSecondPercent = DF_Main.getInstance().getGameConfigManager().getConfig()
                                .getDouble("upgrade.special-abilities.backflow.details.max-health-percent-per-second", 5.0) / 100.0;
                        for (Entity entity : center.getWorld().getNearbyEntities(center.clone().add(0, 98, 0), radius, 100, radius)) {
                            if (entity instanceof LivingEntity target && !target.getUniqueId().equals(player.getUniqueId()) && target.isValid() && !target.isDead()) {
                                Vector direction = center.toVector().subtract(target.getLocation().toVector());
                                if (direction.lengthSquared() > 1) {
                                    direction.normalize();
                                }
                                target.setVelocity(target.getVelocity().add(direction.multiply(pullStrength * 0.1)));
                                boolean isBoss = target instanceof Wither || target instanceof EnderDragon;
                                double damageMultiplier = isBoss ? 0.1 : 1.0;
                                boolean firstHit = hitEntities.add(target.getUniqueId());
                                double percent = firstHit ? firstHitPercent : perSecondPercent / 5.0;
                                if (target instanceof ArmorStand stand && DF_Main.getInstance().getOfflinePlayerManager()
                                        .applyBackflowDamage(stand, player, percent, firstHit)) {
                                    continue;
                                }
                                var maxHealthAttr = target.getAttribute(org.bukkit.attribute.Attribute.MAX_HEALTH);
                                double maxHealth = maxHealthAttr != null ? maxHealthAttr.getValue() : target.getHealth();
                                double trueDamage = maxHealth * percent * damageMultiplier;
                                // 고정 피해지만 스킬 피해이므로 대상 플레이어의 바지 스킬 피해 감소를 적용합니다.
                                if (target instanceof Player victimPlayer) {
                                    trueDamage *= 1.0 - Math.min(0.8, SpecialAbilityListener.getSkillReduction(victimPlayer));
                                }
                                if (trueDamage <= 0) continue;
                                if (DF_Main.getInstance().getTrainingDummyManager().applyDirectDamage(target, trueDamage)) {
                                    continue;
                                }
                                ItemStack tridentItem = player.getInventory().getItemInMainHand();
                                player.setMetadata("df_skill_weapon", new FixedMetadataValue(DF_Main.getInstance(), tridentItem.clone()));
                                try {
                                    if (target.getHealth() - trueDamage > 0) {
                                        // 방어구를 무시하는 고정 피해
                                        target.setHealth(target.getHealth() - trueDamage);
                                        target.playHurtAnimation(target.getLocation().getYaw());
                                        if (firstHit) {
                                            // 첫 타격은 실제로 맞은 것처럼 아파하는 소리·화면 흔들림·입자를 보여 줍니다.
                                            org.bukkit.Sound hurtSound = target.getHurtSound();
                                            if (hurtSound != null) {
                                                target.getWorld().playSound(target.getLocation(), hurtSound, 1.0f, 1.0f);
                                            }
                                            target.getWorld().spawnParticle(Particle.DAMAGE_INDICATOR, target.getLocation().add(0, target.getHeight() * 0.7, 0), 8, 0.3, 0.3, 0.3, 0.1);
                                            target.getWorld().playSound(target.getLocation(), Sound.ENTITY_PLAYER_ATTACK_CRIT, 1.0f, 0.8f);
                                        }
                                    } else {
                                        // 체력이 바닥나면 처치자를 기록하며 마무리합니다.
                                        target.setNoDamageTicks(0);
                                        target.damage(target.getHealth() + 1000.0, player);
                                    }
                                } finally {
                                    player.removeMetadata("df_skill_weapon", DF_Main.getInstance());
                                }
                            }
                        }
                    }
                }

                if (tickCounter >= durationTicks) {
                    startDestructionAnimation(center, topY, originalBiomes, risingBars, originalBlockChunks);
                    this.cancel();
                    return;
                }
                tickCounter++;
            }

            private void createSplashParticle(Location center, double radius, double maxHeight) {
                if (maxHeight <= 0) return;
                double angle = Math.random() * 2 * Math.PI;
                double y = Math.random() * maxHeight;
                Location spawnLoc = center.clone().add(radius * Math.cos(angle), y, radius * Math.sin(angle));
                BlockDisplay splash = center.getWorld().spawn(spawnLoc, BlockDisplay.class, s -> s.setBlock(getRandomBlockData()));
                Bukkit.getScheduler().runTaskLater(DF_Main.getInstance(), () -> {
                    if (splash.isValid()) splash.remove();
                }, 6L);
            }
        }.runTaskTimer(DF_Main.getInstance(), 0L, 1L);
    }

    private boolean advanceRisingBar(BlockDisplay bar, double speed, double topY) {
        Location location = bar.getLocation();
        double nextY = Math.min(topY, location.getY() + speed);
        location.setY(nextY);
        if (!bar.teleport(location)) {
            bar.remove();
            return true;
        }
        if (nextY < topY) return false;

        // 클라이언트가 마지막 이동을 보간할 때까지 꼭대기에 표시합니다.
        Bukkit.getScheduler().runTaskLater(DF_Main.getInstance(), bar::remove, bar.getTeleportDuration() + 1L);
        return true;
    }

    private void startDestructionAnimation(Location center, double topY, Map<Location, Biome> originalBiomes,
                                           Map<BlockDisplay, Double> risingBars, List<Map<Location, BlockBackup>> originalBlockChunks) {
        new BukkitRunnable() {
            final int DESTRUCTION_DURATION_TICKS = originalBlockChunks.size() + 5;
            int chunkIndex = 0;
            int tickCounter = 0;
            boolean destructionFinished = false;

            @Override
            public void run() {
                if ((destructionFinished && risingBars.isEmpty()) || tickCounter > DESTRUCTION_DURATION_TICKS + 40) {
                    if (!risingBars.isEmpty()) {
                        risingBars.forEach((bar, speed) -> { if (bar.isValid()) bar.remove(); });
                        risingBars.clear();
                    }
                    for (Location loc : originalBiomes.keySet()) {
                        Integer users = SHARED_BIOME_USERS.get(loc);
                        if (users != null && users > 1) {
                            SHARED_BIOME_USERS.put(loc, users - 1);
                            continue; // 다른 역류가 아직 사용 중
                        }
                        SHARED_BIOME_USERS.remove(loc);
                        Biome original = SHARED_BIOME_ORIGINALS.remove(loc);
                        if (original != null) {
                            center.getWorld().setBiome(loc.getBlockX(), loc.getBlockY(), loc.getBlockZ(), original);
                        }
                    }
                    originalBiomes.clear();
                    if (originalBlockChunks != null) {
                        for (Map<Location, BlockBackup> chunk : originalBlockChunks) {
                            for (Location key : chunk.keySet()) {
                                releaseBlock(key);
                            }
                            chunk.clear(); // 두 번 되돌리지 않도록
                        }
                    }
                    activeEffectCenters.remove(center);
                    this.cancel();
                    return;
                }

                for (Iterator<Map.Entry<BlockDisplay, Double>> iterator = risingBars.entrySet().iterator(); iterator.hasNext(); ) {
                    Map.Entry<BlockDisplay, Double> entry = iterator.next();
                    BlockDisplay bar = entry.getKey();
                    double originalSpeed = entry.getValue();
                    if (!bar.isValid()) {
                        iterator.remove();
                        continue;
                    }
                    double remainingHeight = topY - bar.getLocation().getY();
                    int remainingTicks = Math.max(1, DESTRUCTION_DURATION_TICKS - tickCounter);
                    double speed = Math.max(originalSpeed, remainingHeight / remainingTicks);
                    if (advanceRisingBar(bar, speed, topY)) iterator.remove();
                }

                if (!destructionFinished) {
                    if (tickCounter % 4 == 0) {
                        int yOffset = -DOWNWARD_HEIGHT + (chunkIndex * 10);
                        Location soundLoc = center.clone().add(0, yOffset, 0);
                        center.getWorld().playSound(soundLoc, Sound.ENTITY_GENERIC_BURN, 2.0f, 0.8f);
                    }
                    if (chunkIndex < originalBlockChunks.size()) {
                        Map<Location, BlockBackup> chunkToRestore = originalBlockChunks.get(chunkIndex);
                        for (Location key : chunkToRestore.keySet()) {
                            releaseBlock(key);
                        }
                        chunkToRestore.clear(); // 마지막 정리 단계에서 두 번 되돌리지 않도록
                        chunkIndex++;
                    }
                    if (chunkIndex >= originalBlockChunks.size()) {
                        destructionFinished = true;
                    }
                }
                tickCounter++;
            }
        }.runTaskTimer(DF_Main.getInstance(), 0L, 2L);
    }
}