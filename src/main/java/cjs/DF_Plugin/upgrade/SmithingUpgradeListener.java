package cjs.DF_Plugin.upgrade;

import cjs.DF_Plugin.DF_Main;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.PrepareSmithingEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;

/**
 * 대장장이 작업대에서 강화 장비를 네더라이트로 업그레이드할 때 능력치를 다시 계산합니다.
 *
 * 강화 장비는 방어력·방어 강도·밀치기 저항·공격력 등을 직접 속성으로 붙여 두는데,
 * 업그레이드하면 다이아몬드 기준 값이 그대로 복사되어 네더라이트의 밀치기 저항 등이 빠지는 문제가 있었습니다.
 */
public class SmithingUpgradeListener implements Listener {

    private final DF_Main plugin;

    public SmithingUpgradeListener(DF_Main plugin) {
        this.plugin = plugin;
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onPrepareSmithing(PrepareSmithingEvent event) {
        ItemStack result = event.getResult();
        if (result == null || result.getType().isAir()) return;
        UpgradeManager upgradeManager = plugin.getUpgradeManager();
        if (upgradeManager == null || upgradeManager.getProfileRegistry().getProfile(result.getType()) == null) return;

        ItemMeta meta = result.getItemMeta();
        // 속성을 직접 붙인(플러그인이 관리하는) 장비만 다시 계산합니다. 일반 장비는 바닐라 값이 그대로 적용됩니다.
        if (meta == null || !meta.hasAttributeModifiers()) return;

        ItemStack refreshed = result.clone();
        upgradeManager.setUpgradeLevel(refreshed, upgradeManager.getUpgradeLevel(refreshed));
        event.setResult(refreshed);
    }
}
