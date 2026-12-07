package cjs.DF_Plugin.upgrade.profile.passive;

import cjs.DF_Plugin.DF_Main;
import io.papermc.paper.event.entity.EntityLoadCrossbowEvent;
import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.Material;
import org.bukkit.enchantments.Enchantment;
import org.bukkit.NamespacedKey;
import org.bukkit.entity.AbstractArrow;
import org.bukkit.entity.Arrow;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityShootBowEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.PlayerInventory;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.CrossbowMeta;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.metadata.FixedMetadataValue;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.scheduler.BukkitRunnable;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

public class CrossbowPassiveListener implements Listener {

    private final DF_Main plugin;
    public static final NamespacedKey REMAINING_SHOTS_KEY =
            new NamespacedKey(DF_Main.getInstance(), "crossbow_remaining_shots");
    public static final String MULTISHOT_ARROW_KEY = "crossbow_multishot_arrow";

    /** 멀티샷은 한 번 쏠 때 화살마다 EntityShootBowEvent가 발생하므로, 같은 틱의 중복 처리를 막습니다. */
    private final Map<UUID, Integer> lastShotTick = new HashMap<>();

    public CrossbowPassiveListener(DF_Main plugin) {
        this.plugin = plugin;
    }

    @EventHandler
    public void onLoadCrossbow(EntityLoadCrossbowEvent event) {
        if (!(event.getEntity() instanceof Player)) return;
        ItemStack crossbow = event.getCrossbow();
        if (crossbow == null || crossbow.getType() != Material.CROSSBOW) return;

        int level = plugin.getUpgradeManager().getUpgradeLevel(crossbow);
        if (level <= 1) return;

        ItemMeta meta = crossbow.getItemMeta();
        if (meta == null) return;
        meta.getPersistentDataContainer().set(REMAINING_SHOTS_KEY, PersistentDataType.INTEGER, level);
        crossbow.setItemMeta(meta);
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onShootCrossbow(EntityShootBowEvent event) {
        if (!(event.getEntity() instanceof Player player)) return;
        ItemStack crossbow = event.getBow();
        if (crossbow == null || crossbow.getType() != Material.CROSSBOW) return;

        int level = plugin.getUpgradeManager().getUpgradeLevel(crossbow);
        if (level >= 2 && event.getProjectile() instanceof AbstractArrow abstractArrow) {
            abstractArrow.setPickupStatus(AbstractArrow.PickupStatus.DISALLOWED);
        }
        if (level > 0 && event.getProjectile() instanceof Arrow arrow) {
            arrow.setMetadata(MULTISHOT_ARROW_KEY, new FixedMetadataValue(plugin, true));
        }

        int currentTick = Bukkit.getCurrentTick();
        Integer previousTick = lastShotTick.put(player.getUniqueId(), currentTick);
        if (previousTick != null && previousTick == currentTick) return;

        ItemMeta meta = crossbow.getItemMeta();
        if (meta == null) return;

        Integer remaining = meta.getPersistentDataContainer()
                .get(REMAINING_SHOTS_KEY, PersistentDataType.INTEGER);
        if (remaining == null) return;

        if (remaining <= 1) {
            meta.getPersistentDataContainer().remove(REMAINING_SHOTS_KEY);
            crossbow.setItemMeta(meta);
            return;
        }

        int newRemaining = remaining - 1;
        meta.getPersistentDataContainer().set(REMAINING_SHOTS_KEY, PersistentDataType.INTEGER, newRemaining);
        crossbow.setItemMeta(meta);

        new BukkitRunnable() {
            @Override
            public void run() {
                rechargeCrossbow(player);
            }
        }.runTaskLater(plugin, 1L);
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onMultishotArrowHit(EntityDamageByEntityEvent event) {
        if (!(event.getDamager() instanceof Arrow arrow)) return;
        if (!arrow.hasMetadata(MULTISHOT_ARROW_KEY)) return;
        if (!(event.getEntity() instanceof LivingEntity target)) return;

        new BukkitRunnable() {
            @Override
            public void run() {
                target.setNoDamageTicks(0);
            }
        }.runTask(plugin);
    }

    private void rechargeCrossbow(Player player) {
        for (EquipmentSlot slot : new EquipmentSlot[]{EquipmentSlot.HAND, EquipmentSlot.OFF_HAND}) {
            ItemStack item = player.getInventory().getItem(slot);
            if (item == null || item.getType() != Material.CROSSBOW) continue;

            ItemMeta meta = item.getItemMeta();
            if (meta == null) continue;
            if (!meta.getPersistentDataContainer().has(REMAINING_SHOTS_KEY, PersistentDataType.INTEGER)) continue;
            if (!(meta instanceof CrossbowMeta crossbowMeta)) continue;

            int multishot = item.getEnchantmentLevel(Enchantment.MULTISHOT);
            if (multishot > 0) {
                // 멀티샷: 매 발마다 인벤토리의 화살 1개를 소모하고 3갈래로 발사합니다.
                ItemStack ammo = takeOneArrow(player, item.getEnchantmentLevel(Enchantment.INFINITY) > 0);
                if (ammo == null) {
                    // 화살이 없으면 다연발을 종료합니다.
                    crossbowMeta.getPersistentDataContainer().remove(REMAINING_SHOTS_KEY);
                    item.setItemMeta(crossbowMeta);
                    player.getInventory().setItem(slot, item);
                    return;
                }
                List<ItemStack> projectiles = new ArrayList<>();
                for (int i = 0; i < 1 + multishot * 2; i++) {
                    projectiles.add(ammo.clone());
                }
                crossbowMeta.setChargedProjectiles(projectiles);
            } else {
                crossbowMeta.setChargedProjectiles(List.of(new ItemStack(Material.ARROW)));
            }
            item.setItemMeta(crossbowMeta);
            player.getInventory().setItem(slot, item);
            return;
        }
    }

    /**
     * 플레이어에게서 화살 1개를 꺼냅니다. (바닐라처럼 왼손 → 인벤토리 순)
     * 크리에이티브 모드나 무한 인챈트가 있으면 소모하지 않습니다.
     * @return 발사할 화살(수량 1), 화살이 없으면 null
     */
    private ItemStack takeOneArrow(Player player, boolean infinity) {
        PlayerInventory inv = player.getInventory();
        // 크리에이티브이거나 무한 인챈트가 있으면 화살을 소모하지 않습니다. (무한은 화살 1개 이상 필요)
        boolean creative = player.getGameMode() == GameMode.CREATIVE || infinity;

        ItemStack offHand = inv.getItemInOffHand();
        if (isArrow(offHand)) {
            return consume(offHand, creative, () -> inv.setItemInOffHand(offHand.getAmount() > 0 ? offHand : null));
        }
        ItemStack[] contents = inv.getStorageContents();
        for (int i = 0; i < contents.length; i++) {
            ItemStack stack = contents[i];
            if (!isArrow(stack)) continue;
            final int index = i;
            return consume(stack, creative, () -> inv.setItem(index, stack.getAmount() > 0 ? stack : null));
        }
        return player.getGameMode() == GameMode.CREATIVE ? new ItemStack(Material.ARROW) : null;
    }

    private ItemStack consume(ItemStack stack, boolean creative, Runnable writeBack) {
        ItemStack one = stack.clone();
        one.setAmount(1);
        if (!creative) {
            stack.setAmount(stack.getAmount() - 1);
            writeBack.run();
        }
        return one;
    }

    private boolean isArrow(ItemStack item) {
        if (item == null) return false;
        Material type = item.getType();
        return type == Material.ARROW || type == Material.TIPPED_ARROW || type == Material.SPECTRAL_ARROW;
    }
}
