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
 * 기존 검의 공격력과 공격 속도를 현재 강화 규칙에 맞춥니다.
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
        if (item == null || !item.getType().name().endsWith("_SWORD") || !item.hasItemMeta()) return false;
        ItemMeta meta = item.getItemMeta();
        UpgradeManager upgradeManager = plugin.getUpgradeManager();
        int level = upgradeManager.getUpgradeLevel(item);
        if (!swordProfile.hasOutdatedSpeed(meta, level) && !swordProfile.hasOutdatedDamage(item, meta)) return false;
        upgradeManager.setUpgradeLevel(item, level);
        return true;
    }
}
