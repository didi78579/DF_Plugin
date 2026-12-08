package cjs.DF_Plugin.upgrade;

import cjs.DF_Plugin.DF_Main;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeModifier;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerItemHeldEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.PlayerInventory;
import org.bukkit.inventory.meta.ItemMeta;

import java.util.Collection;

/**
 * 예전 10강 검(공격 속도 무한 = 1024)을 지금 규칙(강화 단계 비례 공격 속도, 설명에 공격 속도 표시)으로 고칩니다.
 * 접속할 때 인벤토리 전체, 그리고 검을 손에 들 때 확인합니다.
 */
public class LegacySwordRefreshListener implements Listener {

    private final DF_Main plugin;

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
        Collection<AttributeModifier> modifiers = meta.getAttributeModifiers(Attribute.ATTACK_SPEED);
        if (modifiers == null || modifiers.stream().noneMatch(m -> m.getAmount() >= 100)) return false;
        UpgradeManager upgradeManager = plugin.getUpgradeManager();
        upgradeManager.setUpgradeLevel(item, upgradeManager.getUpgradeLevel(item));
        return true;
    }
}
