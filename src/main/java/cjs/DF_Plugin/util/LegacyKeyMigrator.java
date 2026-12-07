package cjs.DF_Plugin.util;

import cjs.DF_Plugin.DF_Main;
import org.bukkit.NamespacedKey;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityPickupItemEvent;
import org.bukkit.event.inventory.InventoryOpenEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataContainer;
import org.bukkit.persistence.PersistentDataType;

import java.util.HashSet;
import java.util.List;
import java.util.Locale;

/**
 * 아이템 데이터 키 마이그레이션.
 *
 * 아이템의 플러그인 데이터(10강 능력, 파일런 코어, 강화석 등)는 "플러그인이름:키" 형식으로 저장됩니다.
 * 플러그인 이름이 바뀌면(예: DF_Plugin-4.0 → DF_Plugin-4.5) 기존 아이템의 키를 찾지 못해
 * 10강 아이템인데 능력이 발동하지 않는 등의 문제가 생깁니다. (강화 레벨은 로어의 ★로 읽어서 그대로 보임)
 *
 * 이 리스너는 이전 이름(df_plugin-*)으로 저장된 키를 현재 이름으로 옮깁니다.
 * 접속 시(인벤토리·엔더상자), 상자 등 인벤토리를 열 때, 아이템을 주울 때 적용됩니다.
 */
public class LegacyKeyMigrator implements Listener {

    private static final String LEGACY_NAMESPACE_PREFIX = "df_plugin";

    @SuppressWarnings("rawtypes")
    private static final List<PersistentDataType> TYPES = List.of(
            PersistentDataType.STRING, PersistentDataType.INTEGER, PersistentDataType.DOUBLE,
            PersistentDataType.LONG, PersistentDataType.BYTE, PersistentDataType.SHORT,
            PersistentDataType.FLOAT, PersistentDataType.BYTE_ARRAY, PersistentDataType.INTEGER_ARRAY,
            PersistentDataType.LONG_ARRAY, PersistentDataType.TAG_CONTAINER
    );

    private final DF_Main plugin;
    private final String currentNamespace;

    public LegacyKeyMigrator(DF_Main plugin) {
        this.plugin = plugin;
        this.currentNamespace = plugin.getName().toLowerCase(Locale.ROOT);
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onJoin(PlayerJoinEvent event) {
        Player player = event.getPlayer();
        int migrated = migrateInventory(player.getInventory()) + migrateInventory(player.getEnderChest());
        if (migrated > 0) {
            plugin.getLogger().info("[아이템 변환] " + player.getName() + "의 아이템 " + migrated + "개를 현재 플러그인 이름으로 변환했습니다.");
        }
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onInventoryOpen(InventoryOpenEvent event) {
        migrateInventory(event.getView().getTopInventory());
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onPickup(EntityPickupItemEvent event) {
        ItemStack stack = event.getItem().getItemStack();
        if (migrate(stack)) {
            event.getItem().setItemStack(stack);
        }
    }

    /** @return 변환된 아이템 수 */
    public int migrateInventory(Inventory inventory) {
        if (inventory == null) return 0;
        int count = 0;
        ItemStack[] contents = inventory.getContents();
        for (int i = 0; i < contents.length; i++) {
            ItemStack item = contents[i];
            if (migrate(item)) {
                inventory.setItem(i, item);
                count++;
            }
        }
        return count;
    }

    /** 이전 플러그인 이름의 키를 현재 이름으로 옮깁니다. 바뀐 게 있으면 true. */
    @SuppressWarnings({"unchecked", "rawtypes"})
    public boolean migrate(ItemStack item) {
        if (item == null || !item.hasItemMeta()) return false;
        ItemMeta meta = item.getItemMeta();
        PersistentDataContainer pdc = meta.getPersistentDataContainer();

        boolean changed = false;
        for (NamespacedKey oldKey : new HashSet<>(pdc.getKeys())) {
            String namespace = oldKey.getNamespace();
            if (!namespace.startsWith(LEGACY_NAMESPACE_PREFIX) || namespace.equals(currentNamespace)) continue;

            NamespacedKey newKey = new NamespacedKey(plugin, oldKey.getKey());
            for (PersistentDataType type : TYPES) {
                if (pdc.has(oldKey, type)) {
                    if (!pdc.has(newKey)) {
                        pdc.set(newKey, type, pdc.get(oldKey, type));
                    }
                    break;
                }
            }
            pdc.remove(oldKey);
            changed = true;
        }

        if (changed) {
            item.setItemMeta(meta);
        }
        return changed;
    }
}
