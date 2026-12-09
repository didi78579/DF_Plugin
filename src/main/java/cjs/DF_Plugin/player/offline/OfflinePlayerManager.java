package cjs.DF_Plugin.player.offline;

import cjs.DF_Plugin.DF_Main;
import cjs.DF_Plugin.data.InventoryDataManager;
import cjs.DF_Plugin.item.ItemBuilder;
import cjs.DF_Plugin.item.ItemFactory;
import cjs.DF_Plugin.player.death.PlayerDeathManager;
import cjs.DF_Plugin.player.death.PlayerDeathListener;
import cjs.DF_Plugin.pylon.clan.Clan;
import cjs.DF_Plugin.pylon.clan.ClanManager;
import cjs.DF_Plugin.upgrade.specialability.SpecialAbilityListener;
import org.bukkit.*;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.enchantments.Enchantment;
import org.bukkit.entity.ArmorStand;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDeathEvent;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryCloseEvent;
import org.bukkit.event.player.PlayerInteractAtEntityEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.LeatherArmorMeta;
import org.bukkit.persistence.PersistentDataContainer;
import org.bukkit.persistence.PersistentDataType;

import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 오프라인 플레이어의 '수면 캐릭터'와 인벤토리를 관리하는 클래스.
 */
public class OfflinePlayerManager implements Listener {

    private static final String OFFLINE_KILLED = "offline_killed";
    private static final String KEEP_INVENTORY_AFTER_AVATAR_DEATH = "keep_inventory";
    private final DF_Main plugin;
    public static final NamespacedKey OFFLINE_BODY_KEY = new NamespacedKey(DF_Main.getInstance(), "offline_body_uuid");
    /** 아바타 체력 (접속 종료 시점의 플레이어 체력) */
    public static final NamespacedKey OFFLINE_HEALTH_KEY = new NamespacedKey(DF_Main.getInstance(), "offline_body_health");
    public static final NamespacedKey OFFLINE_MAX_HEALTH_KEY = new NamespacedKey(DF_Main.getInstance(), "offline_body_max_health");
    private final PlayerDeathManager playerDeathManager;
    private final Map<Inventory, UUID> openInventories = new ConcurrentHashMap<>();
    private final Map<UUID, Player> viewingPlayers = new ConcurrentHashMap<>(); // 오프라인 플레이어 UUID -> 현재 GUI를 보고 있는 플레이어

    public OfflinePlayerManager(DF_Main plugin) {
        this.plugin = plugin;
        this.playerDeathManager = plugin.getPlayerDeathManager();
        plugin.getServer().getPluginManager().registerEvents(this, plugin);
    }

    /**
     * 서버 시작 시 월드에 남아있는 모든 오프라인 아바타를 로드하고 유효성을 검사합니다.
     * 주인이 이미 온라인인 아바타(비정상 종료로 남은 경우)는 제거합니다.
     */
    public void loadAndVerifyOfflineStands() {
        plugin.getLogger().info("[오프라인 관리] 오프라인 플레이어 아바타를 불러오는 중...");
        int verifiedCount = 0;
        int removedCount = 0;

        for (World world : Bukkit.getWorlds()) {
            for (ArmorStand stand : world.getEntitiesByClass(ArmorStand.class)) {
                PersistentDataContainer container = stand.getPersistentDataContainer();
                if (container.has(OFFLINE_BODY_KEY, PersistentDataType.STRING)) {
                    String uuidString = container.get(OFFLINE_BODY_KEY, PersistentDataType.STRING);
                    if (uuidString == null) continue;

                    try {
                        UUID ownerUUID = UUID.fromString(uuidString);
                        OfflinePlayer owner = Bukkit.getOfflinePlayer(ownerUUID);

                        // 주인이 온라인 상태라면, 이 아바타는 비정상 종료로 남은 것이므로 제거합니다.
                        if (owner.isOnline()) {
                            stand.remove();
                            removedCount++;
                        } else {
                            verifiedCount++;
                        }
                    } catch (IllegalArgumentException e) {
                        plugin.getLogger().warning("[오프라인 관리] 오프라인 아바타에서 잘못된 UUID 태그를 발견하여 제거합니다: " + uuidString);
                        stand.remove();
                    }
                }
            }
        }
        plugin.getLogger().info("[오프라인 관리] " + verifiedCount + "개의 오프라인 플레이어 아바타를 확인했으며, " + removedCount + "개의 오래된 아바타를 제거했습니다.");
    }

    @EventHandler
    public void onPlayerQuit(PlayerQuitEvent event) {
        Player player = event.getPlayer();

        // 사망으로 인해 밴(킥)된 플레이어인지 확인합니다.
        if (playerDeathManager.isDeathBanned(player.getUniqueId()) || hasPendingAvatarDeath(player.getUniqueId())) {
            return; // 사망 밴 상태의 플레이어는 아바타를 남기지 않습니다.
        }

        // 관전자 모드인 플레이어는 아바타를 남기지 않습니다.
        if (player.getGameMode() == GameMode.SPECTATOR) {
            return;
        }

        // 플레이어의 머리 아이템을 생성하고 playerdata.yml에 저장합니다.
        ItemStack playerHead = getPlayerHead(player);
        plugin.getPlayerDataManager().setPlayerHead(player.getUniqueId(), playerHead);

        saveInventory(player, playerHead);
        spawnBody(player, playerHead);
    }

    @EventHandler
    public void onPlayerJoin(PlayerJoinEvent event) {
        Player player = event.getPlayer();
        UUID playerUUID = player.getUniqueId();

        Player viewer = closeInventoryViewer(playerUUID);
        if (viewer != null) {
            viewer.sendMessage("§e[인벤토리] §e" + player.getName() + "님이 접속하여 인벤토리가 닫혔습니다.");
        }

        ConfigurationSection deaths = plugin.getInventoryDataManager().getInventoriesSection(OFFLINE_KILLED);
        if (deaths.getBoolean(playerUUID.toString())) {
            // 이전 버전의 true 기록은 이미 월드에 드롭된 인벤토리입니다.
            player.getInventory().clear();
            player.getInventory().setArmorContents(new ItemStack[4]);
            player.getInventory().setItemInOffHand(null);
            deleteOfflineInventory(playerUUID);
        } else {
            if (!hasPendingAvatarDeath(playerUUID)) {
                // 살아 있는 아바타가 받은 피해는 플레이어에게 이어집니다.
                Double avatarHealth = findAvatarHealth(player);
                if (avatarHealth != null) {
                    var maxHealthAttr = player.getAttribute(org.bukkit.attribute.Attribute.MAX_HEALTH);
                    double max = maxHealthAttr != null ? maxHealthAttr.getValue() : 20.0;
                    player.setHealth(Math.max(0.5, Math.min(max, avatarHealth)));
                }
            }

            OfflineInventory offlineInventory = loadOfflineInventory(playerUUID);
            if (offlineInventory != null) {
                player.getInventory().setStorageContents(offlineInventory.main());
                player.getInventory().setArmorContents(offlineInventory.armor());
                player.getInventory().setItemInOffHand(offlineInventory.offHand());
                deleteOfflineInventory(playerUUID);
            }
        }
        removeBody(player);

        if (hasPendingAvatarDeath(playerUUID)) {
            player.sendMessage("§c[알림] 접속을 종료한 사이 당신의 아바타가 처치되었습니다.");
            Bukkit.getScheduler().runTaskLater(plugin, () -> {
                if (player.isOnline() && !player.isDead() && hasPendingAvatarDeath(playerUUID)) {
                    player.setHealth(0);
                }
            }, 2L);
        }
    }

    @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = true)
    public void onOwnerDeath(PlayerDeathEvent event) {
        UUID ownerUUID = event.getEntity().getUniqueId();
        ConfigurationSection deaths = plugin.getInventoryDataManager().getInventoriesSection(OFFLINE_KILLED);
        if (!deaths.isSet(ownerUUID.toString())) return;

        if (KEEP_INVENTORY_AFTER_AVATAR_DEATH.equals(deaths.getString(ownerUUID.toString()))) {
            event.setKeepInventory(true);
            event.getDrops().clear();
            event.deathMessage(null); // 아바타가 처치된 시점에 이미 킬로그를 처리했습니다.
        }
        deaths.set(ownerUUID.toString(), null);
        plugin.getInventoryDataManager().saveConfig();
    }

    @EventHandler
    public void onAvatarDeath(EntityDeathEvent event) {
        if (event.getEntity() instanceof ArmorStand stand
                && stand.getPersistentDataContainer().has(OFFLINE_BODY_KEY, PersistentDataType.STRING)) {
            event.getDrops().clear();
            event.setDroppedExp(0);
        }
    }

    private boolean hasPendingAvatarDeath(UUID ownerUUID) {
        ConfigurationSection deaths = plugin.getInventoryDataManager().getInventoriesSection(OFFLINE_KILLED);
        String key = ownerUUID.toString();
        return deaths.getBoolean(key) || KEEP_INVENTORY_AFTER_AVATAR_DEATH.equals(deaths.getString(key));
    }

    private Player closeInventoryViewer(UUID ownerUUID) {
        Player viewer = viewingPlayers.get(ownerUUID);
        if (viewer == null || !viewer.isOnline()) return null;
        viewer.closeInventory();
        return viewer;
    }

    private void deleteOfflineInventory(UUID ownerUUID) {
        plugin.getInventoryDataManager().getInventoriesSection("player_inventory").set(ownerUUID.toString(), null);
        plugin.getInventoryDataManager().saveConfig();
    }

    @EventHandler
    public void onPlayerInteractAtEntity(PlayerInteractAtEntityEvent event) {
        if (!(event.getRightClicked() instanceof ArmorStand armorStand)) return;

        PersistentDataContainer container = armorStand.getPersistentDataContainer();
        String offlinePlayerUUIDString = container.get(OFFLINE_BODY_KEY, PersistentDataType.STRING);
        if (offlinePlayerUUIDString == null) return;

        event.setCancelled(true);
        UUID offlinePlayerUUID = UUID.fromString(offlinePlayerUUIDString);
        openOfflinePlayerGUI(event.getPlayer(), offlinePlayerUUID);
    }

    @EventHandler
    public void onInventoryClose(InventoryCloseEvent event) {
        Inventory closedInventory = event.getInventory();
        if (!openInventories.containsKey(closedInventory)) return;

        UUID offlinePlayerUUID = openInventories.remove(closedInventory);
        viewingPlayers.remove(offlinePlayerUUID); // 뷰어 정보 제거
        OfflineInventory updatedOfflineInventory = InventoryGUI.fromGui(closedInventory);
        saveOfflineInventory(offlinePlayerUUID, updatedOfflineInventory);
    }

    @EventHandler
    public void onInventoryClick(InventoryClickEvent event) {
        // Check if the open inventory is one of our offline GUIs
        if (!openInventories.containsKey(event.getView().getTopInventory())) return;

        // 유리판과의 상호작용을 막습니다.
        if (InventoryGUI.FILLER_PANE.isSimilar(event.getCurrentItem())) {
            event.setCancelled(true);
            return;
        }

        // 플레이어 머리(슬롯 0)와의 상호작용을 막습니다.
        if (event.getClickedInventory() != null && event.getClickedInventory().equals(event.getView().getTopInventory()) && event.getSlot() == 0) {
            event.setCancelled(true);
            return;
        }

        // 귀속 저주가 걸린 갑옷을 빼는 것을 막습니다.
        if (event.getClickedInventory() != null && event.getClickedInventory().equals(event.getView().getTopInventory())) {
            int slot = event.getSlot();
            // 갑옷 슬롯 (2:헬멧, 3:흉갑, 4:레깅스, 5:부츠)
            if (slot >= 2 && slot <= 5) {
                ItemStack clickedItem = event.getCurrentItem();
                if (clickedItem != null && clickedItem.hasItemMeta() && clickedItem.getEnchantments().containsKey(Enchantment.BINDING_CURSE)) {
                    event.setCancelled(true);
                    return; // 이벤트를 취소하고 더 이상 진행하지 않음
                }
            }
        }

        Inventory topInventory = event.getView().getTopInventory();
        Inventory clickedInventory = event.getClickedInventory();

        // 플레이어 인벤토리에서 GUI로 아이템을 쉬프트-클릭하는 것을 막습니다.
        if (event.isShiftClick() && clickedInventory != null && !clickedInventory.equals(topInventory)) {
            event.setCancelled(true);
            return;
        }

        // GUI 내부에서 아이템을 놓을 때 슬롯 종류를 확인합니다.
        if (clickedInventory != null && clickedInventory.equals(topInventory)) {
            int slot = event.getSlot();
            ItemStack cursorItem = event.getCursor();

            if (cursorItem.getType() != Material.AIR) {
                if (!isPlacementAllowed(slot, cursorItem)) {
                    event.setCancelled(true);
                    if (event.getWhoClicked() instanceof Player p) {
                        p.sendMessage("§c[인벤토리] §c이 슬롯에는 해당 종류의 아이템만 놓을 수 있습니다.");
                    }
                }
            }
        }
    }

    private void spawnBody(Player player, ItemStack playerHead) {
        Location spawnLocation = player.getLocation().getBlock().getLocation().add(0.5, 0.0, 0.5);
        spawnLocation.setYaw(player.getLocation().getYaw());

        ArmorStand as = spawnLocation.getWorld().spawn(spawnLocation, ArmorStand.class);

        // 피해는 onAvatarDamage에서 직접 계산하므로 무적은 끄되, 바닐라 피해(부서짐)는 모두 취소합니다.
        as.setInvulnerable(false);
        var maxHealthAttr = player.getAttribute(org.bukkit.attribute.Attribute.MAX_HEALTH);
        as.getPersistentDataContainer().set(OFFLINE_HEALTH_KEY, PersistentDataType.DOUBLE, player.getHealth());
        as.getPersistentDataContainer().set(OFFLINE_MAX_HEALTH_KEY, PersistentDataType.DOUBLE, maxHealthAttr != null ? maxHealthAttr.getValue() : 20.0);
        as.setPersistent(true);
        as.setGravity(false);
        as.setSmall(true);
        as.setBasePlate(false);
        as.setVisible(false);

        as.getEquipment().setHelmet(playerHead);

        as.getPersistentDataContainer().set(OFFLINE_BODY_KEY, PersistentDataType.STRING, player.getUniqueId().toString());
        ClanManager clanManager = plugin.getClanManager();
        if (clanManager != null) {
            Clan clan = clanManager.getClanByPlayer(player.getUniqueId());
            if (clan != null) {
                Color clanColor = convertChatColorToColor(clan.getColor());
                if (clanColor != null) {
                    as.getEquipment().setChestplate(createDyedArmor(Material.LEATHER_CHESTPLATE, clanColor));
                    as.getEquipment().setLeggings(createDyedArmor(Material.LEATHER_LEGGINGS, clanColor));
                    as.getEquipment().setBoots(createDyedArmor(Material.LEATHER_BOOTS, clanColor));
                }
            }
        }
    }

    private boolean isPlacementAllowed(int slot, ItemStack item) {
        if (item == null) return true;
        return switch (slot) {
            case 2 -> isHelmet(item);
            case 3 -> isChestplate(item);
            case 4 -> isLeggings(item);
            case 5 -> isBoots(item);
            default -> true; // 다른 모든 슬롯은 허용
        };
    }

    private boolean isHelmet(ItemStack item) {
        return item.getType().name().endsWith("_HELMET") || item.getType() == Material.CARVED_PUMPKIN;
    }

    private boolean isChestplate(ItemStack item) {
        return item.getType().name().endsWith("_CHESTPLATE") || item.getType() == Material.ELYTRA;
    }

    private boolean isLeggings(ItemStack item) {
        return item.getType().name().endsWith("_LEGGINGS");
    }

    private boolean isBoots(ItemStack item) {
        return item.getType().name().endsWith("_BOOTS");
    }

    private ItemStack createDyedArmor(Material leatherArmor, Color color) {
        ItemStack item = new ItemStack(leatherArmor);
        LeatherArmorMeta meta = (LeatherArmorMeta) item.getItemMeta();
        if (meta != null) {
            meta.setColor(color);
            item.setItemMeta(meta);
        }
        return item;
    }

    private Color convertChatColorToColor(ChatColor chatColor) {
        if (chatColor == null) return null;
        return switch (chatColor) {
            case BLACK -> Color.BLACK;
            case DARK_BLUE, BLUE -> Color.BLUE;
            case DARK_GREEN -> Color.GREEN;
            case DARK_AQUA -> Color.TEAL;
            case DARK_RED -> Color.MAROON;
            case DARK_PURPLE -> Color.PURPLE;
            case GOLD -> Color.ORANGE;
            case GRAY, DARK_GRAY -> Color.GRAY;
            case GREEN -> Color.LIME;
            case AQUA -> Color.AQUA;
            case RED -> Color.RED;
            case LIGHT_PURPLE -> Color.FUCHSIA;
            case YELLOW -> Color.YELLOW;
            case WHITE -> Color.WHITE;
            default -> null;
        };
    }

    private Double findAvatarHealth(Player player) {
        for (World world : Bukkit.getWorlds()) {
            for (ArmorStand stand : world.getEntitiesByClass(ArmorStand.class)) {
                PersistentDataContainer pdc = stand.getPersistentDataContainer();
                if (player.getUniqueId().toString().equals(pdc.get(OFFLINE_BODY_KEY, PersistentDataType.STRING))) {
                    return pdc.get(OFFLINE_HEALTH_KEY, PersistentDataType.DOUBLE);
                }
            }
        }
        return null;
    }

    // ------------------------------------------------------------------
    // 아바타 피해: 접속 종료한 플레이어의 체력·갑옷을 그대로 적용하고, 체력이 다 닳으면 처치됩니다.
    // ------------------------------------------------------------------

    @EventHandler(priority = EventPriority.HIGH)
    public void onAvatarDamage(org.bukkit.event.entity.EntityDamageEvent event) {
        if (!(event.getEntity() instanceof ArmorStand stand)) return;
        PersistentDataContainer pdc = stand.getPersistentDataContainer();
        String ownerString = pdc.get(OFFLINE_BODY_KEY, PersistentDataType.STRING);
        if (ownerString == null) return;
        event.setCancelled(true); // 바닐라 갑옷 거치대 피해(부서짐)는 막습니다.
        if (!(event instanceof org.bukkit.event.entity.EntityDamageByEntityEvent byEntity)) return;
        if (byEntity.getDamager() instanceof Player p && p.getGameMode() == GameMode.SPECTATOR) return;

        UUID ownerUUID = UUID.fromString(ownerString);
        OfflineInventory inventory = loadOfflineInventory(ownerUUID);
        ItemStack[] armor = inventory != null ? inventory.armor() : new ItemStack[4];
        double damage = applyArmor(event.getDamage(), armor, byEntity);
        damageAvatar(stand, ownerUUID, byEntity.getDamager(), damage, true);
    }

    /** 오프라인 아바타라면 저장된 최대 체력과 스킬 피해 감소를 기준으로 역류 피해를 적용합니다. */
    public boolean applyBackflowDamage(ArmorStand stand, Player attacker, double maxHealthFraction, boolean firstHit) {
        PersistentDataContainer data = stand.getPersistentDataContainer();
        String ownerString = data.get(OFFLINE_BODY_KEY, PersistentDataType.STRING);
        if (ownerString == null) return false;

        UUID ownerUUID = UUID.fromString(ownerString);
        OfflineInventory inventory = loadOfflineInventory(ownerUUID);
        double reduction = inventory == null ? 0.0 : SpecialAbilityListener.getSkillReduction(inventory.armor());
        double maxHealth = data.getOrDefault(OFFLINE_MAX_HEALTH_KEY, PersistentDataType.DOUBLE, 20.0);
        double damage = maxHealth * maxHealthFraction * (1.0 - Math.min(0.8, reduction));
        damageAvatar(stand, ownerUUID, attacker, damage, firstHit);
        return true;
    }

    private void damageAvatar(ArmorStand stand, UUID ownerUUID, Entity attacker, double damage, boolean showFeedback) {
        if (!(damage > 0.0) || !stand.isValid()) return;

        PersistentDataContainer pdc = stand.getPersistentDataContainer();
        double health = pdc.getOrDefault(OFFLINE_HEALTH_KEY, PersistentDataType.DOUBLE, 20.0) - damage;
        double max = pdc.getOrDefault(OFFLINE_MAX_HEALTH_KEY, PersistentDataType.DOUBLE, 20.0);

        if (showFeedback) {
            Location loc = stand.getLocation();
            stand.getWorld().playSound(loc, Sound.ENTITY_PLAYER_HURT, 1.0f, 1.0f);
            stand.getWorld().spawnParticle(Particle.DAMAGE_INDICATOR, loc.add(0, 0.8, 0), 4, 0.2, 0.2, 0.2, 0.1);
        }

        if (health <= 0) {
            killAvatar(stand, ownerUUID, attacker);
            return;
        }
        pdc.set(OFFLINE_HEALTH_KEY, PersistentDataType.DOUBLE, health);
        OfflinePlayer owner = Bukkit.getOfflinePlayer(ownerUUID);
        stand.setCustomName("§f" + owner.getName() + " §c❤ " + String.format("%.1f", health) + "§7/" + String.format("%.0f", max));
        stand.setCustomNameVisible(true);
    }

    /** 바닐라 방어 공식: 방어력·방어 강도 → 보호 인챈트 → 10강 흉갑 일반 피해 감소 */
    private double applyArmor(double damage, ItemStack[] armor, org.bukkit.event.entity.EntityDamageByEntityEvent event) {
        double armorPoints = 0, toughness = 0;
        int epf = 0;
        boolean projectile = event.getDamager() instanceof org.bukkit.entity.Projectile;
        boolean explosion = event.getCause() == org.bukkit.event.entity.EntityDamageEvent.DamageCause.ENTITY_EXPLOSION;
        double genericReduction = 0;
        org.bukkit.inventory.EquipmentSlot[] slots = {
                org.bukkit.inventory.EquipmentSlot.FEET, org.bukkit.inventory.EquipmentSlot.LEGS,
                org.bukkit.inventory.EquipmentSlot.CHEST, org.bukkit.inventory.EquipmentSlot.HEAD};
        for (int i = 0; i < armor.length && i < 4; i++) {
            ItemStack piece = armor[i];
            if (piece == null || piece.getType().isAir()) continue;
            var modifiers = piece.hasItemMeta() && piece.getItemMeta().hasAttributeModifiers()
                    ? piece.getItemMeta().getAttributeModifiers()
                    : piece.getType().getDefaultAttributeModifiers(slots[i]);
            if (modifiers != null) {
                for (var entry : modifiers.entries()) {
                    if (entry.getValue().getOperation() != org.bukkit.attribute.AttributeModifier.Operation.ADD_NUMBER) continue;
                    if (entry.getKey() == org.bukkit.attribute.Attribute.ARMOR) armorPoints += entry.getValue().getAmount();
                    else if (entry.getKey() == org.bukkit.attribute.Attribute.ARMOR_TOUGHNESS) toughness += entry.getValue().getAmount();
                }
            }
            epf += piece.getEnchantmentLevel(Enchantment.PROTECTION);
            if (projectile) epf += 2 * piece.getEnchantmentLevel(Enchantment.PROJECTILE_PROTECTION);
            if (explosion) epf += 2 * piece.getEnchantmentLevel(Enchantment.BLAST_PROTECTION);
            if (slots[i] == org.bukkit.inventory.EquipmentSlot.CHEST) {
                genericReduction += plugin.getUpgradeManager().getUpgradeLevel(piece) / 100.0;
            }
        }
        double effectiveArmor = Math.min(20.0, Math.max(armorPoints / 5.0, armorPoints - damage / (2.0 + toughness / 4.0)));
        damage *= 1.0 - effectiveArmor / 25.0;
        damage *= 1.0 - Math.min(20, epf) / 25.0;
        damage *= 1.0 - Math.min(0.8, genericReduction);
        return Math.max(0, damage);
    }

    private void killAvatar(ArmorStand stand, UUID ownerUUID, Entity killer) {
        Location loc = stand.getLocation();
        World world = stand.getWorld();
        closeInventoryViewer(ownerUUID);
        plugin.getInventoryDataManager().getInventoriesSection(OFFLINE_KILLED)
                .set(ownerUUID.toString(), KEEP_INVENTORY_AFTER_AVATAR_DEATH);
        plugin.getInventoryDataManager().saveConfig();
        stand.remove();

        world.playSound(loc, Sound.ENTITY_PLAYER_DEATH, 1.0f, 1.0f);
        world.spawnParticle(Particle.SOUL, loc.clone().add(0, 0.6, 0), 20, 0.3, 0.4, 0.3, 0.02);

        OfflinePlayer owner = Bukkit.getOfflinePlayer(ownerUUID);
        Entity attacker = killer instanceof org.bukkit.entity.Projectile projectile
                && projectile.getShooter() instanceof Entity shooter ? shooter : killer;
        boolean announced = PlayerDeathListener.announceAvatarDeath(plugin, owner, attacker, loc);
        String killerName = attacker.getName();
        if (!announced && attacker instanceof Player player) {
            player.sendMessage("§c[아바타] §f" + owner.getName() + "님의 아바타를 처치했습니다.");
        }
        Clan clan = plugin.getClanManager() != null ? plugin.getClanManager().getClanByPlayer(ownerUUID) : null;
        cjs.DF_Plugin.discord.DiscordManager.sendTeam(clan, cjs.DF_Plugin.discord.DiscordManager.TeamAlert.MEMBER_DEATH,
                cjs.DF_Plugin.discord.DiscordManager.Mention.NONE, "💀 팀원 아바타 처치",
                "접속을 종료한 **" + owner.getName() + "** 님의 아바타가 **" + killerName + "** 에게 처치되었습니다.",
                cjs.DF_Plugin.discord.DiscordManager.COLOR_DEATH);
    }

    private void removeBody(Player player) {
        for (Entity entity : player.getWorld().getEntitiesByClass(ArmorStand.class)) {
            PersistentDataContainer container = entity.getPersistentDataContainer();
            String offlinePlayerUUIDString = container.get(OFFLINE_BODY_KEY, PersistentDataType.STRING);
            if (offlinePlayerUUIDString != null && offlinePlayerUUIDString.equals(player.getUniqueId().toString())) {
                entity.remove();
            }
        }
    }

    private void saveInventory(Player player, ItemStack playerHead) {
        OfflineInventory offlineInventory = new OfflineInventory(
                player.getInventory().getStorageContents(),
                player.getInventory().getArmorContents(),
                player.getInventory().getItemInOffHand(),
                playerHead
        );
        saveOfflineInventory(player.getUniqueId(), offlineInventory);
    }

    private void saveOfflineInventory(UUID playerUUID, OfflineInventory offlineInventory) {
        Inventory gui = InventoryGUI.create(offlineInventory);
        plugin.getInventoryDataManager().saveInventory(gui, "player_inventory", playerUUID.toString());
    }

    public OfflineInventory loadOfflineInventory(UUID playerUUID) {
        InventoryDataManager idm = plugin.getInventoryDataManager();
        // Check if data exists for this player
        if (!idm.getInventoriesSection("player_inventory").contains(playerUUID.toString())) {
            return null;
        }

        // Create a temporary GUI inventory to load data into
        Inventory gui = Bukkit.createInventory(null, 54, "Offline Load");
        idm.loadInventory(gui, "player_inventory", playerUUID.toString());

        // Convert the GUI inventory back to our DTO
        return InventoryGUI.fromGui(gui);
    }

    public void openOfflinePlayerGUI(Player viewer, UUID offlinePlayerUUID) {
        if (hasPendingAvatarDeath(offlinePlayerUUID)) {
            viewer.sendMessage("§c[인벤토리] §c처치된 아바타의 인벤토리에는 접근할 수 없습니다.");
            return;
        }

        OfflineInventory offlineInventory = loadOfflineInventory(offlinePlayerUUID);

        if (viewingPlayers.containsKey(offlinePlayerUUID)) {
            viewer.sendMessage("§c[인벤토리] §c다른 플레이어가 이미 해당 플레이어의 인벤토리를 보고 있습니다.");
            return;
        }

        if (offlineInventory == null) {
            viewer.sendMessage("§c[인벤토리] §c오프라인 플레이어 정보를 찾을 수 없습니다.");
            return;
        }

        Inventory gui = InventoryGUI.create(offlineInventory);
        viewingPlayers.put(offlinePlayerUUID, viewer);
        openInventories.put(gui, offlinePlayerUUID);
        viewer.openInventory(gui);
    }

    private ItemStack getPlayerHead(Player player) {
        // ItemFactory와 ItemBuilder를 사용하여 일관성 있게 플레이어 머리를 생성합니다.
        return new ItemBuilder(ItemFactory.createPlayerHead(player.getUniqueId()))
                .withName("§f" + player.getName() + "의 정보")
                .build();
    }
}