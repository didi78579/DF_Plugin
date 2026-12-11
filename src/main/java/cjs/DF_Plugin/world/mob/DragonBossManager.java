package cjs.DF_Plugin.world.mob;

import cjs.DF_Plugin.DF_Main;
import cjs.DF_Plugin.discord.DiscordManager;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.World;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeInstance;
import org.bukkit.block.Block;
import org.bukkit.boss.BarColor;
import org.bukkit.boss.BossBar;
import org.bukkit.boss.DragonBattle;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.entity.AreaEffectCloud;
import org.bukkit.entity.ComplexEntityPart;
import org.bukkit.entity.DragonFireball;
import org.bukkit.entity.EnderCrystal;
import org.bukkit.entity.EnderDragon;
import org.bukkit.entity.Entity;
import org.bukkit.entity.EntityType;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Phantom;
import org.bukkit.entity.Player;
import org.bukkit.entity.Projectile;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockExplodeEvent;
import org.bukkit.event.entity.CreatureSpawnEvent;
import org.bukkit.event.entity.EnderDragonChangePhaseEvent;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.EntityDeathEvent;
import org.bukkit.event.entity.EntityExplodeEvent;
import org.bukkit.event.entity.EntitySpawnEvent;
import org.bukkit.event.entity.ProjectileHitEvent;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.scheduler.BukkitRunnable;
import org.bukkit.scheduler.BukkitTask;
import org.bukkit.util.Vector;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;

/**
 * 엔더 드래곤 보스전 (config: dragon-boss).
 *
 * 패턴: 다이브(급강하 + 충격파 + 마법 파동), 연속 다이브, 연속 화염구, 유성우, 공허빔을 무작위로 사용
 * 착지: perch.interval-seconds마다 포탈에 내려앉습니다. 착지 중에는 패턴을 쓰지 않습니다.
 *
 * 그 밖에: 바닐라 공격 피해 배율, 밀치기 저항, 화염구 착탄 피해, 브레스 장판 1분 지속,
 *          경기장 입자, 등장 연출.
 * 지형(블록)은 부수지 않습니다.
 */
public class DragonBossManager implements Listener {

    private static final String PATH = "dragon-boss.";
    private static final String PATTERN_DAMAGE_META = "df_dragon_pattern_damage";
    private static final String METEOR_META = "df_dragon_meteor";
    private final org.bukkit.NamespacedKey guardKey;

    private final DF_Main plugin;
    private final Map<UUID, Fight> fights = new HashMap<>();

    /** 드래곤 한 마리의 전투 상태 */
    private final class Fight {
        final EnderDragon dragon;
        /** 다음 강제 착지(퍼치) 시각 */
        long nextPerch;
        /** 패턴별 다음 사용 가능 시각 */
        final Map<String, Long> nextUse = new HashMap<>();
        /** 어떤 패턴이든 끝난 뒤 다음 패턴까지 기다리는 시각 */
        long nextAnyPattern;
        String lastPattern = "";
        boolean busy; // 패턴 진행 중
        BukkitTask task;
        int ticks;

        Fight(EnderDragon dragon) {
            this.dragon = dragon;
            long now = System.currentTimeMillis();
            nextAnyPattern = now + 8000; // 등장 직후 8초는 쉬고 시작
            nextPerch = now + seconds("perch.interval-seconds", 60);
        }
    }

    public DragonBossManager(DF_Main plugin) {
        this.plugin = plugin;
        this.guardKey = new org.bukkit.NamespacedKey(plugin, "crystal_guard");
        // 서버가 켜질 때 이미 있는 드래곤, 청크와 함께 불러온 드래곤도 관리합니다. (2초마다 확인)
        Bukkit.getScheduler().runTaskTimer(plugin, this::scanForDragons, 40L, 40L);
    }

    private FileConfiguration config() {
        return plugin.getGameConfigManager().getConfig();
    }

    private boolean enabled() {
        return config().getBoolean(PATH + "enabled", true);
    }

    private boolean patternEnabled(String key) {
        return config().getBoolean(PATH + key + ".enabled", true);
    }

    private long seconds(String key, double def) {
        return (long) (config().getDouble(PATH + key, def) * 1000);
    }

    // ------------------------------------------------------------------
    // 전투 시작 · 종료
    // ------------------------------------------------------------------

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onDragonSpawn(CreatureSpawnEvent event) {
        if (!(event.getEntity() instanceof EnderDragon dragon)) return;
        Bukkit.getScheduler().runTask(plugin, () -> startFight(dragon, true));
    }

    private void startFight(EnderDragon dragon, boolean announce) {
        if (!enabled() || !dragon.isValid() || fights.containsKey(dragon.getUniqueId())) return;
        Fight fight = new Fight(dragon);
        fights.put(dragon.getUniqueId(), fight);

        // 전투 루프를 먼저 시작해 두어, 연출 중 오류가 나도 패턴은 돌아가게 합니다.
        fight.task = new BukkitRunnable() {
            @Override
            public void run() {
                if (!dragon.isValid() || dragon.isDead()) {
                    endFight(dragon.getUniqueId());
                    cancel();
                    return;
                }
                try {
                    tickFight(fight);
                } catch (RuntimeException e) {
                    // 한 번의 오류로 전투가 멈추지 않도록, 진행 중 패턴을 풀고 계속합니다.
                    endPattern(fight);
                    if (fight.ticks % 200 == 0) plugin.getLogger().warning("[드래곤 보스] 패턴 처리 중 오류: " + e);
                }
            }
        }.runTaskTimer(plugin, 1L, 1L);

        BossMobListener.normalizeHealth(dragon); // 예전 체력 배율이 남아 있으면 되돌립니다.
        AttributeInstance knockback = dragon.getAttribute(Attribute.KNOCKBACK_RESISTANCE);
        if (knockback != null) knockback.setBaseValue(1.0); // 화살로 공중에 묶어 두는 것 방지

        try {
            if (announce) playAwakening(dragon);
            removeOldGuards(dragon.getWorld());
            updateBossBar(fight);
        } catch (RuntimeException e) {
            plugin.getLogger().warning("[드래곤 보스] 전투 준비 중 오류: " + e);
        }
        plugin.getLogger().info("[드래곤 보스] 보스전을 시작합니다: " + dragon.getWorld().getName());
    }

    /** 청크와 함께 불러온 드래곤 등 스폰 이벤트를 거치지 않은 드래곤도 보스전에 넣습니다. */
    private void scanForDragons() {
        if (!enabled()) return;
        for (World world : Bukkit.getWorlds()) {
            if (world.getEnvironment() != World.Environment.THE_END) continue;
            for (EnderDragon dragon : world.getEntitiesByClass(EnderDragon.class)) {
                if (!fights.containsKey(dragon.getUniqueId()) && !dragon.isDead()) startFight(dragon, false);
            }
        }
    }

    private void endFight(UUID dragonId) {
        Fight fight = fights.remove(dragonId);
        if (fight != null && fight.task != null) fight.task.cancel();
    }

    @EventHandler
    public void onDragonDeath(EntityDeathEvent event) {
        if (event.getEntity() instanceof EnderDragon dragon) {
            endFight(dragon.getUniqueId());
        }
    }

    /** 등장 연출: 엔드에 있는 모든 플레이어에게 소리·제목 */
    private void playAwakening(EnderDragon dragon) {
        World world = dragon.getWorld();
        for (Player player : world.getPlayers()) {
            player.playSound(player.getLocation(), Sound.ENTITY_ENDER_DRAGON_GROWL, 1.0f, 0.6f);
            player.playSound(player.getLocation(), Sound.ENTITY_WITHER_SPAWN, 0.6f, 0.5f);
        }
        Location center = portalCenter(world);
        world.spawnParticle(Particle.REVERSE_PORTAL, center.clone().add(0, 3, 0), 300, 4, 4, 4, 0.2);
        breath(world, center.clone().add(0, 2, 0), 200, 6, 2, 6, 0.02);
    }

    // ------------------------------------------------------------------
    // 매 틱 처리
    // ------------------------------------------------------------------

    private void tickFight(Fight fight) {
        fight.ticks++;
        EnderDragon dragon = fight.dragon;
        updateBossBar(fight);

        // 경기장 입자 (0.5초마다)
        if (fight.ticks % 10 == 0) {
            for (Player player : arenaPlayers(dragon.getWorld())) {
                player.spawnParticle(Particle.REVERSE_PORTAL, player.getLocation().add(0, 1, 0), 6, 6, 3, 6, 0.01);
                player.spawnParticle(Particle.ASH, player.getLocation().add(0, 2, 0), 8, 8, 4, 8, 0.0);
            }
        }

        long now = System.currentTimeMillis();

        // 착지(퍼치) 중이거나 착지하러 가는 중에는 패턴을 쓰지 않습니다.
        if (fight.busy || isPerchCycle(dragon)) return;

        // 일정 시간마다 포탈에 내려앉습니다. (크리스탈이 남아 있어도 착지하도록)
        if (config().getBoolean(PATH + "perch.enabled", true) && now >= fight.nextPerch) {
            fight.nextPerch = now + seconds("perch.interval-seconds", 60);
            dragon.setPhase(EnderDragon.Phase.FLY_TO_PORTAL);
            return;
        }

        List<Player> targets = arenaPlayers(dragon.getWorld());
        if (targets.isEmpty()) return;

        if (now < fight.nextAnyPattern) return;

        // 쓸 수 있는 패턴 중 하나를 무작위로 고릅니다. (방금 쓴 패턴은 다른 선택지가 있으면 피함)
        List<String> ready = new ArrayList<>();
        for (String[] pattern : PATTERNS) {
            String key = pattern[0];
            if (!patternEnabled(key)) continue;
            if (now < fight.nextUse.getOrDefault(key, 0L)) continue;
            ready.add(key);
        }
        if (ready.isEmpty()) return;
        if (ready.size() > 1) ready.remove(fight.lastPattern);
        String chosen = ready.get(ThreadLocalRandom.current().nextInt(ready.size()));
        fight.lastPattern = chosen;
        fight.nextUse.put(chosen, now + seconds(chosen + ".cooldown-seconds", defaultCooldown(chosen)));

        switch (chosen) {
            case "dive" -> dive(fight, nearest(dragon, targets), 1);
            case "multi-dive" -> dive(fight, random(targets), config().getInt(PATH + "multi-dive.count", 3));
            case "chain-fireball" -> chainFireballs(fight, targets);
            case "meteor" -> meteorShower(fight);
            case "void-beam" -> voidBeam(fight);
            default -> { }
        }
    }

    /** {패턴 키, 쓸 수 있는 최소 페이즈} */
    private static final String[][] PATTERNS = {
            {"dive", "1"}, {"multi-dive", "1"}, {"chain-fireball", "1"}, {"meteor", "1"}, {"void-beam", "1"}
    };

    private static double defaultCooldown(String key) {
        return switch (key) {
            case "dive" -> 37.5;
            case "multi-dive" -> 60;
            case "chain-fireball" -> 30;
            case "meteor" -> 52.5;
            case "void-beam" -> 67.5;
            default -> 25;
        };
    }

    /** 패턴이 끝나면 호출: 다음 패턴까지 간격을 둡니다. */
    private void endPattern(Fight fight) {
        fight.busy = false;
        fight.nextAnyPattern = System.currentTimeMillis() + seconds("pattern-interval-seconds", 6);
    }

    private void updateBossBar(Fight fight) {
        EnderDragon dragon = fight.dragon;
        DragonBattle battle = dragon.getWorld().getEnderDragonBattle();
        if (battle == null || battle.getBossBar() == null) return;
        BossBar bar = battle.getBossBar();
        // 드래곤의 행동은 따로 알리지 않습니다. (보스바는 바닐라 이름 그대로)
        String title = "엔더 드래곤";
        BarColor color = BarColor.PINK;
        if (!title.equals(bar.getTitle())) bar.setTitle(title);
        if (bar.getColor() != color) bar.setColor(color);
    }

    // ------------------------------------------------------------------
    // 착지 (퍼치)
    // ------------------------------------------------------------------

    private boolean isPerched(EnderDragon dragon) {
        EnderDragon.Phase phase = dragon.getPhase();
        return phase == EnderDragon.Phase.BREATH_ATTACK || phase == EnderDragon.Phase.SEARCH_FOR_BREATH_ATTACK_TARGET
                || phase == EnderDragon.Phase.ROAR_BEFORE_ATTACK;
    }

    /** 착지하러 가는 중 ~ 착지 ~ 날아오르는 중 */
    private boolean isPerchCycle(EnderDragon dragon) {
        EnderDragon.Phase phase = dragon.getPhase();
        return isPerched(dragon) || phase == EnderDragon.Phase.FLY_TO_PORTAL || phase == EnderDragon.Phase.LAND_ON_PORTAL
                || phase == EnderDragon.Phase.LEAVE_PORTAL || phase == EnderDragon.Phase.DYING;
    }

    @EventHandler
    public void onPhaseChange(EnderDragonChangePhaseEvent event) {
        Fight fight = fights.get(event.getEntity().getUniqueId());
        if (fight == null || event.getNewPhase() == null) return;
        EnderDragon.Phase next = event.getNewPhase();
        long now = System.currentTimeMillis();

        // 패턴 진행 중에는 바닐라가 착지하러 가지 않게 합니다. (패턴이 끝난 뒤 정해진 주기에 착지)
        if (fight.busy && (next == EnderDragon.Phase.FLY_TO_PORTAL || next == EnderDragon.Phase.LAND_ON_PORTAL)) {
            event.setCancelled(true);
            return;
        }
        if (next == EnderDragon.Phase.SEARCH_FOR_BREATH_ATTACK_TARGET && !isPerched(event.getEntity())) {
            // 착지했습니다. 다음 강제 착지는 지금부터 다시 셉니다.
            fight.nextPerch = now + seconds("perch.interval-seconds", 60);
        }
        if (next == EnderDragon.Phase.LEAVE_PORTAL) {
            // 날아오른 뒤 잠시 쉬고 패턴을 다시 씁니다.
            fight.nextAnyPattern = Math.max(fight.nextAnyPattern, now + seconds("pattern-interval-seconds", 6));
        }
    }

    // ------------------------------------------------------------------
    // 패턴: 다이브
    // ------------------------------------------------------------------

    /** 대상 위치로 내리꽂고 충격파. times번 반복합니다. */
    private void dive(Fight fight, Player target, int times) {
        if (target == null) return;
        EnderDragon dragon = fight.dragon;
        fight.busy = true;
        dragon.setPhase(EnderDragon.Phase.HOVER);
        boolean multi = times > 1;
        double damage = multi ? config().getDouble(PATH + "multi-dive.damage", 30.0) : config().getDouble(PATH + "dive.damage", 40.0);
        double radius = config().getDouble(PATH + "dive.radius", 7.0);

        new BukkitRunnable() {
            int remaining = times;
            int step = -1;
            Location from, to;
            static final int WARN_TICKS = 25, FALL_TICKS = 12, RISE_TICKS = 20;

            @Override
            public void run() {
                if (!dragon.isValid()) {
                    endPattern(fight);
                    cancel();
                    return;
                }
                if (step == -1) {
                    // 내리꽂을 지점 정하고 경고 표시
                    // 연속 다이브는 매번 무작위 플레이어를 노립니다.
                    Player victim = remaining < times ? random(arenaPlayers(dragon.getWorld()))
                            : target.isOnline() && target.getWorld().equals(dragon.getWorld()) ? target : nearest(dragon, arenaPlayers(dragon.getWorld()));
                    if (victim == null) { finish(); return; }
                    to = groundBelow(victim.getLocation());
                    from = dragon.getLocation().clone();
                    step = 0;
                }
                step++;
                if (step <= WARN_TICKS) {
                    drawCircle(to, radius, Particle.WITCH);
                    dragon.teleport(from.clone().add(0, step * 0.15, 0)); // 살짝 솟구치며 준비
                    if (step == 1) to.getWorld().playSound(to, Sound.ENTITY_ENDER_DRAGON_GROWL, 2.0f, 1.3f);
                    return;
                }
                int fall = step - WARN_TICKS;
                if (fall <= FALL_TICKS) {
                    Location start = from.clone().add(0, WARN_TICKS * 0.15, 0);
                    Location pos = start.clone().add(to.clone().add(0, 2, 0).subtract(start).toVector().multiply(fall / (double) FALL_TICKS));
                    pos.setDirection(to.toVector().subtract(start.toVector()));
                    dragon.teleport(pos);
                    if (fall == FALL_TICKS) {
                        shockwave(dragon, to, radius, damage);
                        magicWave(dragon, to, config().getDouble(PATH + "dive.wave-radius", 14.0), config().getDouble(PATH + "dive.wave-damage", 15.0));
                    }
                    return;
                }
                int rise = fall - FALL_TICKS;
                if (rise <= RISE_TICKS) {
                    dragon.teleport(to.clone().add(0, 2 + rise * 1.2, 0));
                    return;
                }
                remaining--;
                if (remaining > 0) {
                    step = -1; // 다음 다이브
                    return;
                }
                finish();
            }

            private void finish() {
                endPattern(fight);
                if (dragon.isValid()) dragon.setPhase(EnderDragon.Phase.CIRCLING);
                cancel();
            }
        }.runTaskTimer(plugin, 1L, 1L);
    }

    private void shockwave(EnderDragon dragon, Location center, double radius, double damage) {
        World world = center.getWorld();
        world.playSound(center, Sound.ENTITY_GENERIC_EXPLODE, 3.0f, 0.6f);
        world.playSound(center, Sound.ENTITY_WARDEN_SONIC_BOOM, 1.5f, 0.6f);
        world.spawnParticle(Particle.EXPLOSION_EMITTER, center, 3, 1, 0.5, 1, 0);
        for (int i = 0; i < 36; i++) {
            double angle = Math.PI * 2 * i / 36;
            world.spawnParticle(Particle.CLOUD, center.clone().add(Math.cos(angle) * radius, 0.3, Math.sin(angle) * radius), 3, 0.1, 0.1, 0.1, 0.05);
        }
        for (Player player : world.getPlayers()) {
            if (!player.getGameMode().isInvulnerable() && player.getLocation().distanceSquared(center) <= radius * radius) {
                patternDamage(dragon, player, damage);
                Vector push = player.getLocation().toVector().subtract(center.toVector()).setY(0);
                if (push.lengthSquared() < 0.01) push = new Vector(0.1, 0, 0);
                player.setVelocity(push.normalize().multiply(1.4).setY(0.9));
            }
        }
    }

    // ------------------------------------------------------------------
    // 패턴: 연속 화염구
    // ------------------------------------------------------------------

    private void chainFireballs(Fight fight, List<Player> targets) {
        EnderDragon dragon = fight.dragon;
        int count = config().getInt(PATH + "chain-fireball.count", 5);
        fight.busy = true;
        new BukkitRunnable() {
            int fired = 0;

            @Override
            public void run() {
                if (!dragon.isValid() || fired >= count) {
                    endPattern(fight);
                    cancel();
                    return;
                }
                List<Player> live = arenaPlayers(dragon.getWorld());
                if (live.isEmpty()) { endPattern(fight); cancel(); return; }
                Player target = random(live);
                Location head = dragon.getEyeLocation();
                Vector direction = target.getEyeLocation().toVector().subtract(head.toVector()).normalize();
                DragonFireball fireball = dragon.getWorld().spawn(head.clone().add(direction.clone().multiply(4)), DragonFireball.class, f -> {
                    f.setShooter(dragon);
                    f.setDirection(direction);
                    f.setVelocity(direction.clone().multiply(1.6));
                });
                dragon.getWorld().playSound(head, Sound.ENTITY_ENDER_DRAGON_SHOOT, 2.0f, 1.0f);
                fired++;
            }
        }.runTaskTimer(plugin, 0L, 6L);
    }

    @EventHandler
    public void onFireballHit(ProjectileHitEvent event) {
        if (!(event.getEntity() instanceof DragonFireball fireball) || !(fireball.getShooter() instanceof EnderDragon dragon)) return;
        if (fireball.hasMetadata(METEOR_META)) { // 유성우 불덩이는 직접 착탄 처리합니다.
            event.setCancelled(true);
            return;
        }
        if (!enabled()) return;
        double damage = config().getDouble(PATH + "fireball-impact-damage", 20.0);
        Location at = fireball.getLocation();
        for (Player player : at.getWorld().getPlayers()) {
            if (!player.getGameMode().isInvulnerable() && player.getLocation().distanceSquared(at) <= 2.5 * 2.5) {
                patternDamage(dragon, player, damage);
            }
        }
    }

    /** 브레스·화염구 장판을 1분 동안 남깁니다. */
    @EventHandler
    public void onBreathCloud(EntitySpawnEvent event) {
        if (!(event.getEntity() instanceof AreaEffectCloud cloud) || !enabled()) return;
        if (!(cloud.getSource() instanceof EnderDragon)) return;
        int ticks = (int) (config().getDouble(PATH + "breath-duration-seconds", 60) * 20);
        cloud.setDuration(Math.max(cloud.getDuration(), ticks));
    }

    // ------------------------------------------------------------------
    // 마법 파동: 원형으로 퍼져 나가는 고리. 고리에 닿으면 피해 (점프로 넘을 수 있음)
    // ------------------------------------------------------------------

    private void magicWave(EnderDragon dragon, Location center, double maxRadius, double damage) {
        World world = center.getWorld();
        world.playSound(center, Sound.ENTITY_ILLUSIONER_CAST_SPELL, 3.0f, 0.6f);
        world.playSound(center, Sound.BLOCK_AMETHYST_BLOCK_RESONATE, 3.0f, 0.5f);
        Particle.DustOptions purple = new Particle.DustOptions(org.bukkit.Color.fromRGB(170, 40, 255), 1.6f);
        new BukkitRunnable() {
            double r = 1.0;
            final Set<UUID> hit = new HashSet<>();

            @Override
            public void run() {
                r += 0.7;
                if (r > maxRadius) { cancel(); return; }
                int points = (int) Math.max(16, r * 7);
                for (int i = 0; i < points; i++) {
                    double angle = Math.PI * 2 * i / points;
                    Location at = center.clone().add(Math.cos(angle) * r, 0.3, Math.sin(angle) * r);
                    world.spawnParticle(Particle.DUST, at, 1, 0, 0.1, 0, 0, purple);
                    if (i % 3 == 0) world.spawnParticle(Particle.WITCH, at.add(0, 0.3, 0), 1, 0, 0, 0, 0);
                }
                for (Player player : arenaPlayers(world)) {
                    if (hit.contains(player.getUniqueId())) continue;
                    Location loc = player.getLocation();
                    double dx = loc.getX() - center.getX(), dz = loc.getZ() - center.getZ();
                    double dist = Math.sqrt(dx * dx + dz * dz);
                    if (dist < r - 1.0 || dist > r + 0.6 || Math.abs(loc.getY() - center.getY()) > 1.2) continue;
                    hit.add(player.getUniqueId());
                    patternDamage(dragon, player, damage);
                    Vector push = new Vector(dx, 0, dz);
                    if (push.lengthSquared() < 0.01) push = new Vector(0.1, 0, 0);
                    player.setVelocity(push.normalize().multiply(0.9).setY(0.4));
                }
            }
        }.runTaskTimer(plugin, 0L, 1L);
    }

    // ------------------------------------------------------------------
    // 패턴: 유성우
    // ------------------------------------------------------------------

    /** 모든 플레이어 주변에 큰 드래곤 화염구가 무작위로 떨어집니다. 떨어질 곳에는 범위가 표시되고, 떨어진 뒤 마법 파동이 퍼집니다. */
    private void meteorShower(Fight fight) {
        EnderDragon dragon = fight.dragon;
        World world = dragon.getWorld();
        List<Player> players = arenaPlayers(world);
        if (players.isEmpty()) return;
        fight.busy = true;
        int perPlayer = config().getInt(PATH + "meteor.count-per-player", 2);
        double radius = config().getDouble(PATH + "meteor.radius", 4.0);
        double damage = config().getDouble(PATH + "meteor.damage", 30.0);
        double waveRadius = config().getDouble(PATH + "meteor.wave-radius", 10.0);
        double waveDamage = config().getDouble(PATH + "meteor.wave-damage", 12.0);
        world.playSound(dragon.getLocation(), Sound.ENTITY_ENDER_DRAGON_GROWL, 4.0f, 0.7f);

        List<Location> spots = new ArrayList<>();
        for (Player player : players) {
            for (int i = 0; i < perPlayer; i++) {
                double angle = ThreadLocalRandom.current().nextDouble(Math.PI * 2);
                double dist = i == 0 ? ThreadLocalRandom.current().nextDouble(0, 2) : ThreadLocalRandom.current().nextDouble(3, 8);
                spots.add(groundBelow(player.getLocation().add(Math.cos(angle) * dist, 0, Math.sin(angle) * dist)));
            }
        }
        java.util.Collections.shuffle(spots);

        final int fallTicks = 34, gap = 8;
        final double height = 30;
        Particle.DustOptions shell = new Particle.DustOptions(org.bukkit.Color.fromRGB(150, 0, 220), 2.2f);
        Particle.DustOptions mark = new Particle.DustOptions(org.bukkit.Color.fromRGB(255, 60, 200), 1.4f);
        Map<Integer, DragonFireball> balls = new HashMap<>();

        new BukkitRunnable() {
            int tick = 0;

            @Override
            public void run() {
                if (!dragon.isValid()) {
                    balls.values().forEach(Entity::remove);
                    endPattern(fight);
                    cancel();
                    return;
                }
                tick++;
                boolean allDone = true;
                for (int i = 0; i < spots.size(); i++) {
                    int local = tick - i * gap;
                    if (local > fallTicks) continue;
                    allDone = false;
                    if (local < 0) continue;
                    Location spot = spots.get(i);

                    // 떨어질 곳 표시 (반지름 4)
                    if (local % 2 == 0) {
                        int points = (int) (radius * 9);
                        for (int k = 0; k < points; k++) {
                            double angle = Math.PI * 2 * k / points;
                            world.spawnParticle(Particle.DUST, spot.clone().add(Math.cos(angle) * radius, 0.2, Math.sin(angle) * radius), 1, 0, 0, 0, 0, mark);
                        }
                        double inner = radius * local / fallTicks; // 안쪽 원이 차오르며 남은 시간을 보여 줌
                        for (int k = 0; k < 16; k++) {
                            double angle = Math.PI * 2 * k / 16;
                            world.spawnParticle(Particle.FLAME, spot.clone().add(Math.cos(angle) * inner, 0.2, Math.sin(angle) * inner), 1, 0, 0, 0, 0);
                        }
                    }

                    // 떨어지는 큰 화염구 (실제 드래곤 화염구 + 3배 크기 껍데기)
                    Location ball = spot.clone().add(0, height * (1 - local / (double) fallTicks) + 1.5, 0);
                    DragonFireball fireball = balls.get(i);
                    if (local == 0) {
                        fireball = world.spawn(ball, DragonFireball.class, f -> {
                            f.setShooter(dragon);
                            f.setDirection(new Vector(0, -1, 0));
                            f.setVelocity(new Vector(0, 0, 0));
                            f.setMetadata(METEOR_META, new org.bukkit.metadata.FixedMetadataValue(plugin, true));
                        });
                        balls.put(i, fireball);
                        world.playSound(ball, Sound.ENTITY_ENDER_DRAGON_SHOOT, 3.0f, 0.5f);
                    } else if (fireball != null && fireball.isValid()) {
                        fireball.teleport(ball);
                        fireball.setVelocity(new Vector(0, 0, 0));
                    }
                    for (int k = 0; k < 14; k++) {
                        Vector v = new Vector(ThreadLocalRandom.current().nextGaussian(), ThreadLocalRandom.current().nextGaussian(), ThreadLocalRandom.current().nextGaussian()).normalize().multiply(1.3);
                        world.spawnParticle(Particle.DUST, ball.clone().add(v), 1, 0, 0, 0, 0, shell);
                    }
                    breath(world, ball, 6, 0.6, 0.6, 0.6, 0.01);
                    world.spawnParticle(Particle.REVERSE_PORTAL, ball.clone().add(0, 1.5, 0), 6, 0.5, 1.0, 0.5, 0.02);

                    if (local == fallTicks) {
                        if (fireball != null) fireball.remove();
                        balls.remove(i);
                        world.playSound(spot, Sound.ENTITY_GENERIC_EXPLODE, 3.0f, 0.7f);
                        world.playSound(spot, Sound.ENTITY_DRAGON_FIREBALL_EXPLODE, 3.0f, 0.8f);
                        world.spawnParticle(Particle.EXPLOSION_EMITTER, spot, 1, 0, 0, 0, 0);
                        breath(world, spot.clone().add(0, 0.5, 0), 80, radius * 0.5, 0.3, radius * 0.5, 0.02);
                        for (Player player : arenaPlayers(world)) {
                            Location loc = player.getLocation();
                            double dx = loc.getX() - spot.getX(), dz = loc.getZ() - spot.getZ();
                            if (dx * dx + dz * dz <= radius * radius && Math.abs(loc.getY() - spot.getY()) <= 4) {
                                patternDamage(dragon, player, damage);
                            }
                        }
                        magicWave(dragon, spot, waveRadius, waveDamage);
                    }
                }
                if (allDone) {
                    endPattern(fight);
                    cancel();
                }
            }
        }.runTaskTimer(plugin, 1L, 1L);
    }

    // ------------------------------------------------------------------
    // 패턴: 공허빔
    // ------------------------------------------------------------------

    /** 중앙으로 날아가 멈춘 뒤, 아래로 광선을 쏘며 회전합니다. 광선은 중앙에서 10칸 → 30칸까지 5바퀴를 돌며 멀어집니다. */
    private void voidBeam(Fight fight) {
        EnderDragon dragon = fight.dragon;
        World world = dragon.getWorld();
        fight.busy = true;
        dragon.setPhase(EnderDragon.Phase.HOVER);
        double damage = config().getDouble(PATH + "void-beam.damage", 30.0);
        double startRadius = config().getDouble(PATH + "void-beam.start-radius", 10.0);
        double endRadius = config().getDouble(PATH + "void-beam.end-radius", 30.0);
        double turns = config().getDouble(PATH + "void-beam.turns", 5.0);
        int beamTicks = (int) (config().getDouble(PATH + "void-beam.duration-seconds", 15.0) * 20);
        final int moveTicks = 50, chargeTicks = 30;
        Location center = portalCenter(world);
        Location hover = center.clone().add(0, 16, 0);
        Location from = dragon.getLocation().clone();
        double startAngle = ThreadLocalRandom.current().nextDouble(Math.PI * 2);
        Particle.DustOptions beamColor = new Particle.DustOptions(org.bukkit.Color.fromRGB(120, 0, 200), 2.0f);

        new BukkitRunnable() {
            int tick = 0;
            final Map<UUID, Integer> lastHit = new HashMap<>();
            final java.util.ArrayDeque<Location> trail = new java.util.ArrayDeque<>();

            @Override
            public void run() {
                if (!dragon.isValid()) {
                    endPattern(fight);
                    cancel();
                    return;
                }
                tick++;
                if (tick <= moveTicks) {
                    // 중앙 위로 이동
                    double t = tick / (double) moveTicks;
                    Location pos = from.clone().add(hover.clone().subtract(from).toVector().multiply(t));
                    pos.setDirection(hover.toVector().subtract(from.toVector()).setY(0).lengthSquared() > 0.01 ? hover.toVector().subtract(from.toVector()) : new Vector(0, 0, 1));
                    dragon.teleport(pos);
                    return;
                }
                if (tick <= moveTicks + chargeTicks) {
                    // 기 모으기
                    dragon.teleport(hover);
                    renderBeamCharge(world, hover.clone().add(0, -1, 0), tick - moveTicks, chargeTicks);
                    if (tick == moveTicks + 1) world.playSound(hover, Sound.BLOCK_BEACON_ACTIVATE, 4.0f, 0.5f);
                    // 첫 광선 자리를 미리 보여 줌
                    drawCircle(groundAt(world, center, startAngle, startRadius), 1.5, Particle.WITCH);
                    return;
                }
                int k = tick - moveTicks - chargeTicks;
                if (k > beamTicks) {
                    endPattern(fight);
                    dragon.setPhase(EnderDragon.Phase.CIRCLING);
                    cancel();
                    return;
                }
                double t = k / (double) beamTicks;
                double angle = startAngle + turns * Math.PI * 2 * t;
                double r = startRadius + (endRadius - startRadius) * t;
                Location ground = groundAt(world, center, angle, r);
                Location eye = hover.clone().add(0, -1, 0);
                Location look = hover.clone();
                look.setDirection(ground.toVector().subtract(hover.toVector()).setY(0));
                dragon.teleport(look);

                Vector dir = ground.toVector().subtract(eye.toVector());
                double length = dir.length();
                dir.normalize();
                renderVoidBeam(world, eye, ground, dir, length, k);
                trail.addLast(ground.clone());
                if (trail.size() > 50) trail.removeFirst();
                renderBeamTrail(world, trail, k);
                if (k % 6 == 0) world.playSound(ground, Sound.ENTITY_GUARDIAN_ATTACK, 2.0f, 0.5f);
                if (k % 20 == 0) world.playSound(hover, Sound.BLOCK_BEACON_AMBIENT, 4.0f, 0.5f);

                for (Player player : arenaPlayers(world)) {
                    Integer last = lastHit.get(player.getUniqueId());
                    if (last != null && k - last < 10) continue; // 0.5초마다 한 번
                    if (distanceToBeam(player.getLocation().add(0, 1, 0), eye, dir, length) <= 1.8) {
                        lastHit.put(player.getUniqueId(), k);
                        patternDamage(dragon, player, damage);
                    }
                }
            }
        }.runTaskTimer(plugin, 1L, 1L);
    }

    // ------------------------------------------------------------------
    // 공허빔 연출
    // ------------------------------------------------------------------

    private static final Particle.DustOptions BEAM_CORE = new Particle.DustOptions(org.bukkit.Color.fromRGB(235, 200, 255), 1.3f);
    private static final Particle.DustOptions BEAM_OUTER = new Particle.DustOptions(org.bukkit.Color.fromRGB(110, 0, 190), 2.6f);
    private static final Particle.DustOptions BEAM_HELIX_A = new Particle.DustOptions(org.bukkit.Color.fromRGB(255, 70, 230), 1.4f);
    private static final Particle.DustOptions BEAM_HELIX_B = new Particle.DustOptions(org.bukkit.Color.fromRGB(80, 30, 255), 1.4f);
    private static final Particle.DustOptions BEAM_SCORCH = new Particle.DustOptions(org.bukkit.Color.fromRGB(45, 0, 70), 2.0f);

    /** 멀리서도 보이도록 force로 뿌립니다. */
    private static void dust(World world, Location at, int count, double spread, Particle.DustOptions options) {
        world.spawnParticle(Particle.DUST, at, count, spread, spread, spread, 0, options, true);
    }

    /** 기 모으기: 사방에서 입 앞으로 빨려 들어가는 구체 */
    private void renderBeamCharge(World world, Location mouth, int tick, int total) {
        double progress = tick / (double) total;
        double orb = 0.4 + progress * 1.4;
        for (int i = 0; i < 40; i++) {
            Vector v = randomUnit().multiply(orb);
            dust(world, mouth.clone().add(v), 1, 0.02, i % 3 == 0 ? BEAM_CORE : BEAM_OUTER);
        }
        for (int i = 0; i < 24; i++) {
            Vector v = randomUnit().multiply(6 - progress * 4);
            // 바깥에서 중심으로 빨려 들어가는 입자 (REVERSE_PORTAL은 원래 중심으로 모임)
            world.spawnParticle(Particle.REVERSE_PORTAL, mouth.clone().add(v), 1, 0, 0, 0, 0.05, null, true);
        }
        world.spawnParticle(Particle.END_ROD, mouth, 6, orb * 0.5, orb * 0.5, orb * 0.5, 0.02, null, true);
        if (tick % 5 == 0) world.playSound(mouth, Sound.BLOCK_RESPAWN_ANCHOR_CHARGE, 3.0f, 0.5f + (float) progress);
    }

    /** 광선 본체: 밝은 심지 + 굵은 보라 외피 + 회전하는 이중 나선 + 불꽃 */
    private void renderVoidBeam(World world, Location eye, Location ground, Vector dir, double length, int tick) {
        // 광선에 수직인 두 축 (나선용)
        Vector side = dir.clone().crossProduct(new Vector(0, 1, 0));
        if (side.lengthSquared() < 1e-4) side = new Vector(1, 0, 0);
        side.normalize();
        Vector up = side.clone().crossProduct(dir).normalize();

        for (double d = 0.5; d < length; d += 0.25) {
            Location point = eye.clone().add(dir.clone().multiply(d));
            dust(world, point, 1, 0.03, BEAM_CORE);                                      // 심지
            if (((int) (d * 4)) % 2 == 0) dust(world, point, 2, 0.28, BEAM_OUTER);        // 외피
            double spin = d * 1.1 + tick * 0.45;                                         // 이중 나선
            double helixRadius = 0.75 + 0.15 * Math.sin(d * 0.8 + tick * 0.3);
            Vector a = side.clone().multiply(Math.cos(spin) * helixRadius).add(up.clone().multiply(Math.sin(spin) * helixRadius));
            dust(world, point.clone().add(a), 1, 0, BEAM_HELIX_A);
            dust(world, point.clone().subtract(a), 1, 0, BEAM_HELIX_B);
            if (((int) (d * 4)) % 6 == 0) {
                world.spawnParticle(Particle.END_ROD, point, 1, 0.25, 0.25, 0.25, 0.03, null, true);
                world.spawnParticle(Particle.REVERSE_PORTAL, point, 3, 0.4, 0.4, 0.4, 0.06, null, true);
            }
            if (((int) (d * 4)) % 10 == 0) world.spawnParticle(Particle.WITCH, point, 2, 0.5, 0.5, 0.5, 0.0, null, true);
        }

        // 입 쪽 섬광
        dust(world, eye, 12, 0.5, BEAM_CORE);
        world.spawnParticle(Particle.FLASH, eye, 1, 0, 0, 0, 0, flashData(), true);

        // 지면 착탄: 퍼지는 고리 + 솟구치는 파편 + 연기
        double ring = 0.6 + (tick % 8) * 0.35;
        for (int i = 0; i < 28; i++) {
            double angle = Math.PI * 2 * i / 28;
            dust(world, ground.clone().add(Math.cos(angle) * ring, 0.15, Math.sin(angle) * ring), 1, 0.02, i % 2 == 0 ? BEAM_HELIX_A : BEAM_OUTER);
        }
        dust(world, ground.clone().add(0, 0.3, 0), 20, 0.7, BEAM_CORE);
        world.spawnParticle(Particle.REVERSE_PORTAL, ground, 40, 0.8, 0.3, 0.8, 0.15, null, true);
        world.spawnParticle(Particle.END_ROD, ground.clone().add(0, 0.3, 0), 8, 0.3, 0.1, 0.3, 0.2, null, true);
        world.spawnParticle(Particle.LARGE_SMOKE, ground.clone().add(0, 0.5, 0), 4, 0.6, 0.3, 0.6, 0.02, null, true);
        breath(world, ground.clone().add(0, 0.3, 0), 10, 1.0, 0.2, 1.0, 0.02);
        org.bukkit.block.Block floor = ground.clone().subtract(0, 1, 0).getBlock();
        if (!floor.getType().isAir()) {
            world.spawnParticle(Particle.BLOCK, ground.clone().add(0, 0.3, 0), 14, 0.6, 0.2, 0.6, 0.3, floor.getBlockData(), true);
        }
        if (tick % 4 == 0) world.spawnParticle(Particle.EXPLOSION, ground.clone().add(0, 0.4, 0), 1, 0.3, 0.1, 0.3, 0, null, true);
    }

    /** 광선이 지나간 자리에 잠깐 남는 그을음 */
    private void renderBeamTrail(World world, java.util.ArrayDeque<Location> trail, int tick) {
        if (tick % 2 != 0) return;
        int index = 0;
        int size = trail.size();
        for (Location at : trail) {
            index++;
            double fade = index / (double) size; // 최근일수록 진하게
            dust(world, at.clone().add(0, 0.1, 0), (int) Math.ceil(3 * fade), 0.45, BEAM_SCORCH);
            if (index % 4 == 0) world.spawnParticle(Particle.SMOKE, at.clone().add(0, 0.2, 0), 2, 0.3, 0.1, 0.3, 0.01, null, true);
            if (index % 6 == 0) world.spawnParticle(Particle.REVERSE_PORTAL, at.clone().add(0, 0.2, 0), 2, 0.3, 0.1, 0.3, 0.02, null, true);
        }
    }

    private static Vector randomUnit() {
        ThreadLocalRandom r = ThreadLocalRandom.current();
        Vector v = new Vector(r.nextGaussian(), r.nextGaussian(), r.nextGaussian());
        return v.lengthSquared() < 1e-6 ? new Vector(0, 1, 0) : v.normalize();
    }

    /** 26.x의 FLASH 입자는 색(Color)이 필요하고, 1.21.x는 필요 없습니다. */
    private static Object flashData() {
        return Particle.FLASH.getDataType() == org.bukkit.Color.class ? org.bukkit.Color.fromRGB(200, 120, 255) : null;
    }

    /** 중앙에서 angle 방향으로 radius만큼 떨어진 지면 */
    private Location groundAt(World world, Location center, double angle, double radius) {
        double x = center.getX() + Math.cos(angle) * radius, z = center.getZ() + Math.sin(angle) * radius;
        int y = world.getHighestBlockYAt((int) Math.floor(x), (int) Math.floor(z));
        double groundY = y > world.getMinHeight() ? y + 1 : center.getY() - 20; // 섬 밖은 공허 쪽으로
        return new Location(world, x, groundY, z);
    }

    private static double distanceToBeam(Location point, Location start, Vector direction, double length) {
        Vector toPoint = point.toVector().subtract(start.toVector());
        double along = Math.max(0, Math.min(length, toPoint.dot(direction)));
        return toPoint.subtract(direction.clone().multiply(along)).length();
    }

    // ------------------------------------------------------------------
    // 피해 처리
    // ------------------------------------------------------------------

    /** 패턴 피해는 드래곤 명의로 주되, 바닐라 공격용 피해 배율은 다시 적용하지 않습니다. */
    private void patternDamage(EnderDragon dragon, LivingEntity target, double damage) {
        dragon.setMetadata(PATTERN_DAMAGE_META, new org.bukkit.metadata.FixedMetadataValue(plugin, true));
        try {
            target.damage(damage, dragon);
        } finally {
            dragon.removeMetadata(PATTERN_DAMAGE_META, plugin);
        }
    }

    /** 드래곤의 바닐라 공격(날개·머리·브레스·화염구) 피해 배율 */
    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onDragonAttack(EntityDamageByEntityEvent event) {
        if (!enabled()) return;
        Entity damager = event.getDamager();
        EnderDragon dragon = null;
        if (damager instanceof EnderDragon d) dragon = d;
        else if (damager instanceof ComplexEntityPart part && part.getParent() instanceof EnderDragon d) dragon = d;
        else if (damager instanceof Projectile p && p.getShooter() instanceof EnderDragon d) dragon = d;
        else if (damager instanceof AreaEffectCloud cloud && cloud.getSource() instanceof EnderDragon d) dragon = d;
        if (dragon == null || dragon.hasMetadata(PATTERN_DAMAGE_META)) return;
        event.setDamage(event.getDamage() * config().getDouble(PATH + "damage-multiplier", 3.0));
    }

    // ------------------------------------------------------------------
    // 철창 크리스탈 · 수호 팬텀 · 남은 크리스탈 표시
    // ------------------------------------------------------------------

    /** 예전 버전에서 만들어진 크리스탈 수호 팬텀을 지웁니다. */
    private void removeOldGuards(World world) {
        for (Phantom old : world.getEntitiesByClass(Phantom.class)) {
            if (old.getPersistentDataContainer().has(guardKey)) old.remove();
        }
    }

    // ------------------------------------------------------------------
    // 도우미
    // ------------------------------------------------------------------

    private List<Player> arenaPlayers(World world) {
        List<Player> players = new ArrayList<>();
        for (Player player : world.getPlayers()) {
            if (player.getGameMode().isInvulnerable() || player.isDead()) continue;
            Location loc = player.getLocation();
            if (loc.getX() * loc.getX() + loc.getZ() * loc.getZ() <= 150 * 150) players.add(player);
        }
        return players;
    }

    private Player nearest(EnderDragon dragon, List<Player> players) {
        return players.stream().min(Comparator.comparingDouble(p -> p.getLocation().distanceSquared(dragon.getLocation()))).orElse(null);
    }

    private Player random(List<Player> players) {
        return players.isEmpty() ? null : players.get(ThreadLocalRandom.current().nextInt(players.size()));
    }

    private Location portalCenter(World world) {
        DragonBattle battle = world.getEnderDragonBattle();
        if (battle != null && battle.getEndPortalLocation() != null) {
            return battle.getEndPortalLocation().clone().add(0.5, 1, 0.5);
        }
        return new Location(world, 0.5, world.getHighestBlockYAt(0, 0) + 1, 0.5);
    }

    private Location groundBelow(Location location) {
        World world = location.getWorld();
        int y = world.getHighestBlockYAt(location.getBlockX(), location.getBlockZ());
        if (y < world.getMinHeight() + 1) y = location.getBlockY();
        return new Location(world, location.getX(), Math.min(location.getY(), y + 1), location.getZ());
    }

    private void drawCircle(Location center, double radius, Particle particle) {
        for (int i = 0; i < 24; i++) {
            double angle = Math.PI * 2 * i / 24;
            center.getWorld().spawnParticle(particle, center.clone().add(Math.cos(angle) * radius, 0.2, Math.sin(angle) * radius), 1, 0, 0, 0, 0);
        }
    }

    /** 26.x에서는 드래곤 브레스 입자에 세기(Float) 값이 필요하고, 1.21.x에서는 필요 없습니다. */
    private static void breath(World world, Location at, int count, double dx, double dy, double dz, double speed) {
        Class<?> type = Particle.DRAGON_BREATH.getDataType();
        if (type == Float.class) world.spawnParticle(Particle.DRAGON_BREATH, at, count, dx, dy, dz, speed, 1.0f);
        else if (type == Void.class) world.spawnParticle(Particle.DRAGON_BREATH, at, count, dx, dy, dz, speed);
        else world.spawnParticle(Particle.WITCH, at, count, dx, dy, dz, speed);
    }

    /** 서버 종료 시 정리 */
    public void shutdown() {
        for (UUID id : new ArrayList<>(fights.keySet())) endFight(id);
    }

    @SuppressWarnings("unused")
    private static boolean isDragonType(EntityType type) {
        return type == EntityType.ENDER_DRAGON;
    }
}
