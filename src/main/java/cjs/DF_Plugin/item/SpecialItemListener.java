package cjs.DF_Plugin.item;

import cjs.DF_Plugin.DF_Main;
import cjs.DF_Plugin.events.rift.RiftRewardWeapon;
import cjs.DF_Plugin.pylon.clan.Clan;
import cjs.DF_Plugin.util.PluginUtils;
import org.bukkit.*;
import org.bukkit.entity.EntityType;
import org.bukkit.entity.Player;
import org.bukkit.entity.Projectile;
import org.bukkit.entity.ElderGuardian;
import org.bukkit.entity.Warden;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.EntityDeathEvent;
import org.bukkit.event.entity.EntityPickupItemEvent;
import org.bukkit.event.inventory.InventoryPickupItemEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.scheduler.BukkitRunnable;
import org.bukkit.util.Vector;

import java.util.*;

/**
 * Handles all special behaviors and interactions related to custom items,
 * such as the master compass, boss drops and rift rewards.
 */
public class SpecialItemListener implements Listener {

    private final DF_Main plugin;


    public SpecialItemListener(DF_Main plugin) {
        this.plugin = plugin;
    }

    @EventHandler
    public void onCompassUse(PlayerInteractEvent event) {
        Player player = event.getPlayer();
        ItemStack item = event.getItem();

        if (event.getAction() != Action.RIGHT_CLICK_AIR && event.getAction() != Action.RIGHT_CLICK_BLOCK) {
            return;
        }

        if (!MasterCompass.isMasterCompass(item)) {
            return;
        }

        event.setCancelled(true);

        Clan playerClan = plugin.getClanManager().getClanByPlayer(player.getUniqueId());
        if (playerClan == null) {
            player.sendMessage(PluginUtils.colorize("&c[가문] &f가문에 소속되어 있지 않아 사용할 수 없습니다."));
            return;
        }

        // 가장 가까운 '적' 가문의 '주 파일런' 찾기
        Optional<Location> nearestEnemyPylon = plugin.getClanManager().getAllClans().stream()
                .filter(clan -> !clan.equals(playerClan)) // 자신의 가문 제외
                .map(Clan::getMainPylonLocationObject) // 각 가문의 주 파일런 위치 가져오기
                .flatMap(Optional::stream) // Stream<Optional<Location>> -> Stream<Location>
                .filter(loc -> Objects.equals(loc.getWorld(), player.getWorld())) // 같은 월드에 있는 파일런만
                .min(Comparator.comparingDouble(loc -> player.getLocation().distanceSquared(loc))); // 가장 가까운 위치 찾기

        if (nearestEnemyPylon.isPresent()) {
            Location target = nearestEnemyPylon.get();
            item.setAmount(item.getAmount() - 1); // 아이템 소모
            player.sendMessage(PluginUtils.colorize("&a[마스터 컴퍼스] &f가장 가까운 적의 기운을 감지하여 방향을 가리킵니다."));
            player.playSound(player.getLocation(), Sound.ENTITY_ENDERMAN_TELEPORT, 1.0f, 0.8f);
            spawnParticleTrail(player.getEyeLocation(), target);
        } else {
            player.sendMessage(PluginUtils.colorize("&c[마스터 컴퍼스] &f주변에서 적의 파일런을 찾을 수 없습니다."));
            player.playSound(player.getLocation(), Sound.BLOCK_BEACON_DEACTIVATE, 1.0f, 1.0f);
        }
    }

    private void spawnParticleTrail(Location start, Location end) {
        World world = start.getWorld();
        if (world == null) return;

        // Y좌표를 무시한 수평 방향 벡터를 계산합니다.
        Vector direction = end.toVector().subtract(start.toVector());
        direction.setY(0);
        direction.normalize();

        // 나선형 및 원형 효과를 위한 수직 벡터 계산
        Vector up = new Vector(0, 1, 0);
        Vector side = direction.clone().crossProduct(up).normalize();

        new BukkitRunnable() {
            private int ticks = 0;
            private final int durationTicks = 40; // 2초 동안 파티클 효과 지속

            @Override
            public void run() {
                // 지속 시간이 지나면 작업을 취소합니다.
                if (ticks++ > durationTicks) {
                    this.cancel();
                    return;
                }

                // 시간이 지남에 따라 파티클 생성 확률을 줄여 서서히 사라지는 효과를 만듭니다.
                double spawnChance = 1.0 - ((double) ticks / durationTicks);

                // 시작점부터 목표 지점까지 파티클을 생성합니다.
                for (double d = 1.0; d < 40.0; d += 0.5) { // 최대 40블록, 0.5블록 간격
                    if (Math.random() > spawnChance) {
                        continue;
                    }

                    Location centerTrail = start.clone().add(direction.clone().multiply(d));

                    // 1. 중앙 파티클: 지름 1(반지름 0.5)의 보라색 원
                    double circleRadius = 0.5;
                    for (int i = 0; i < 6; i++) { // 6개의 점으로 원을 표현
                        double circleAngle = ((double) i / 6) * 2 * Math.PI;
                        Vector circleOffset = side.clone().multiply(circleRadius * Math.cos(circleAngle))
                                .add(up.clone().multiply(circleRadius * Math.sin(circleAngle)));
                        Particle.DustOptions dustOptions = new Particle.DustOptions(Color.PURPLE, 0.7f);
                        world.spawnParticle(Particle.DUST, centerTrail.clone().add(circleOffset), 1, 0, 0, 0, 0, dustOptions, true);
                    }

                    // 2. 나선형 파티클 (SOUL_FIRE_FLAME) - 이중 나선
                    double spiralRadius = 1.2; // 나선 반경
                    double spiralAngle = d * 0.8; // 거리에 따라 각도 변경
                    Vector spiralOffset1 = side.clone().multiply(spiralRadius * Math.cos(spiralAngle))
                            .add(up.clone().multiply(spiralRadius * Math.sin(spiralAngle)));
                    Vector spiralOffset2 = side.clone().multiply(spiralRadius * Math.cos(spiralAngle + Math.PI)) // 180도 반대편
                            .add(up.clone().multiply(spiralRadius * Math.sin(spiralAngle + Math.PI)));

                    world.spawnParticle(Particle.SOUL_FIRE_FLAME, centerTrail.clone().add(spiralOffset1), 1, 0, 0, 0, 0);
                    world.spawnParticle(Particle.SOUL_FIRE_FLAME, centerTrail.clone().add(spiralOffset2), 1, 0, 0, 0, 0);
                }
            }
        }.runTaskTimer(plugin, 0L, 2L);
    }

    /**
     * 특정 엔티티 처치 시 커스텀 드롭을 처리합니다.
     * HIGH 우선순위: 마계 보스(위더)는 UnderworldListener가 먼저 보조 파일런 코어를 넣으므로 중복 지급하지 않습니다.
     */
    @EventHandler(priority = EventPriority.HIGH)
    public void onEntityDeath(EntityDeathEvent event) {
        // 워든: 근접뿐 아니라 활·쇠뇌·삼지창(뇌창 번개 포함)·능력 등 플레이어가 처치한 경우 모두 흑요석 포션을 드랍합니다.
        if (event.getEntity() instanceof Warden && event.getEntity().getKiller() != null) {
            event.getDrops().add(CustomItemFactory.createObsidianPotion());
        }

        // 엘더 가디언: 플레이어가 처치하면(무기 무관) 스펀지 대신 귀환 주문서를 드랍합니다.
        if (event.getEntity() instanceof ElderGuardian && event.getEntity().getKiller() != null) {
            event.getDrops().removeIf(item -> item.getType() == Material.SPONGE || item.getType() == Material.WET_SPONGE);
            event.getDrops().add(CustomItemFactory.createReturnScroll());
        }

        if (event.getEntityType() == EntityType.WITHER) {
            event.getDrops().removeIf(item -> item.getType() == Material.NETHER_STAR);
            boolean alreadyHasCore = event.getDrops().stream().anyMatch(CustomItemFactory::isAuxiliaryPylonCore);
            if (!alreadyHasCore) {
                event.getDrops().add(CustomItemFactory.createAuxiliaryPylonCore());
            }
        }

        // 위더 스켈레톤 머리 드롭률 3배 증가
        if (event.getEntityType() == EntityType.WITHER_SKELETON) {
            List<ItemStack> drops = event.getDrops();
            List<ItemStack> additionalSkulls = new ArrayList<>();
            for (ItemStack drop : drops) {
                if (drop.getType() == Material.WITHER_SKELETON_SKULL) {
                    // 기존에 드롭된 스컬 외에 2개를 더 추가하여 총 3배가 되도록 합니다.
                    additionalSkulls.add(new ItemStack(Material.WITHER_SKELETON_SKULL, 2));
                }
            }
            drops.addAll(additionalSkulls);
        }
    }

    /**
     * 기존 아이템에 남아 있는 추가 공격력(BONUS_DAMAGE_KEY)을 적용합니다.
     */
    @EventHandler
    public void onDamageByEntity(EntityDamageByEntityEvent event) {
        Player attacker = null;
        if (event.getDamager() instanceof Player p) {
            attacker = p;
        } else if (event.getDamager() instanceof Projectile projectile && projectile.getShooter() instanceof Player p) {
            attacker = p;
        }

        if (attacker != null) {
            ItemStack mainHand = attacker.getInventory().getItemInMainHand();
            ItemStack offHand = attacker.getInventory().getItemInOffHand();

            if (CustomItemFactory.isWeapon(mainHand.getType()) && mainHand.hasItemMeta()) {
                double bonusDamage = mainHand.getItemMeta().getPersistentDataContainer().getOrDefault(CustomItemFactory.BONUS_DAMAGE_KEY, PersistentDataType.DOUBLE, 0.0);
                event.setDamage(event.getDamage() + bonusDamage);
            } else if (CustomItemFactory.isWeapon(offHand.getType()) && offHand.hasItemMeta()) {
                double bonusDamage = offHand.getItemMeta().getPersistentDataContainer().getOrDefault(CustomItemFactory.BONUS_DAMAGE_KEY, PersistentDataType.DOUBLE, 0.0);
                event.setDamage(event.getDamage() + bonusDamage);
            }
        }
    }

    /**
     * 차원의 균열 제단에서 떨어진 드래곤 알을 플레이어가 주우면 랜덤 풀인첸트 10강 무기로 바꿉니다.
     * 플레이어가 아닌 몹은 이 알을 주울 수 없습니다.
     */
    @EventHandler(ignoreCancelled = true)
    public void onEntityPickupItem(EntityPickupItemEvent event) {
        if (!RiftRewardWeapon.isRiftEgg(event.getItem().getItemStack())) {
            return;
        }

        if (!(event.getEntity() instanceof Player player)) {
            event.setCancelled(true);
            return;
        }

        ItemStack weapon = RiftRewardWeapon.createRandomWeapon();
        event.getItem().setItemStack(weapon);

        String weaponName = weapon.hasItemMeta() && weapon.getItemMeta().hasDisplayName()
                ? weapon.getItemMeta().getDisplayName() : weapon.getType().name();
        player.sendMessage("§d[차원의 균열] §f드래곤 알이 " + weaponName + "§f(으)로 변했습니다!");
        Bukkit.broadcastMessage("§d[차원의 균열] §f" + player.getName() + "님이 균열의 보상 " + weaponName + "§f을(를) 획득했습니다!");
        cjs.DF_Plugin.discord.DiscordManager.sendGlobal(cjs.DF_Plugin.discord.DiscordManager.GlobalAlert.RIFT, "🏆 균열 보상 획득", player.getName() + " 님이 균열의 보상 " + weaponName + "을(를) 획득했습니다!", cjs.DF_Plugin.discord.DiscordManager.COLOR_RIFT);
        player.playSound(player.getLocation(), Sound.ENTITY_ENDER_DRAGON_GROWL, 1.0f, 1.2f);
    }

    /** 호퍼 등이 균열 보상 알을 빨아들이지 못하게 합니다. */
    @EventHandler(ignoreCancelled = true)
    public void onInventoryPickupItem(InventoryPickupItemEvent event) {
        if (RiftRewardWeapon.isRiftEgg(event.getItem().getItemStack())) {
            event.setCancelled(true);
        }
    }
}
