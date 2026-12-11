package cjs.DF_Plugin.upgrade;

import cjs.DF_Plugin.DF_Main;
import cjs.DF_Plugin.upgrade.profile.type.SwordProfile;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerItemHeldEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.PlayerInventory;
import org.bukkit.inventory.meta.ItemMeta;

/**
 * 기존 검의 공격력과 공격 속도, 도끼(쉴드 브레이커) 설명을 현재 강화 규칙에 맞춥니다.
 * 접속할 때 인벤토리 전체, 그리고 검을 손에 들 때 확인합니다.
 */
public class LegacySwordRefreshListener implements Listener {

    private final DF_Main plugin;
    private final SwordProfile swordProfile = new SwordProfile();

    public LegacySwordRefreshListener(DF_Main plugin) {
        this.plugin = plugin;
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onJoin(PlayerJoinEvent event) {
        PlayerInventory inventory = event.getPlayer().getInventory();
        for (int i = 0; i < inventory.getSize(); i++) {
            ItemStack item = inventory.getItem(i);
            if (refresh(item)) inventory.setItem(i, item);
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onHeld(PlayerItemHeldEvent event) {
        Player player = event.getPlayer();
        ItemStack item = player.getInventory().getItem(event.getNewSlot());
        if (refresh(item)) player.getInventory().setItem(event.getNewSlot(), item);
    }

    /** @return 고쳤으면 true */
    private boolean refresh(ItemStack item) {
        if (item == null || !item.hasItemMeta()) return false;
        if (isAxe(item)) return refreshAxeDescription(item);
        if (!item.getType().name().endsWith("_SWORD")) return false;
        ItemMeta meta = item.getItemMeta();
        UpgradeManager upgradeManager = plugin.getUpgradeManager();
        int level = upgradeManager.getUpgradeLevel(item);
        if (!swordProfile.hasOutdatedSpeed(meta, level) && !swordProfile.hasOutdatedDamage(item, meta)) return false;
        upgradeManager.setUpgradeLevel(item, level);
        return true;
    }

    private static boolean isAxe(ItemStack item) {
        String name = item.getType().name();
        return name.endsWith("_AXE") && !name.endsWith("_PICKAXE");
    }

    /** 쉴드 브레이커 설명이 예전 문구(포션 효과 제거)로 남아 있으면 새 설명으로 다시 만듭니다. */
    private boolean refreshAxeDescription(ItemStack item) {
        ItemMeta meta = item.getItemMeta();
        if (meta == null || !meta.hasLore() || meta.lore() == null) return false;
        boolean outdated = meta.lore().stream()
                .map(line -> net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer.plainText().serialize(line))
                .anyMatch(line -> line.contains("포션 효과를 제거"));
        if (!outdated) return false;
        UpgradeManager upgradeManager = plugin.getUpgradeManager();
        upgradeManager.setUpgradeLevel(item, upgradeManager.getUpgradeLevel(item));
        return true;
    }
}
