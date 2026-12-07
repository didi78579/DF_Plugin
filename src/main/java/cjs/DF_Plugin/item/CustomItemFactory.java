package cjs.DF_Plugin.item;

import cjs.DF_Plugin.DF_Main;
import org.bukkit.Color;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.enchantments.Enchantment;
import org.bukkit.inventory.ItemFlag;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.inventory.meta.PotionMeta;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;

import java.util.Arrays;

/**
 * 모든 커스텀 아이템의 생성과 식별을 담당하는 유틸리티 클래스입니다.
 */
public final class CustomItemFactory {

    // --- Item Identification Keys ---
    public static final NamespacedKey MAIN_PYLON_CORE_KEY = new NamespacedKey(DF_Main.getInstance(), "main_pylon_core");
    public static final NamespacedKey AUXILIARY_PYLON_CORE_KEY = new NamespacedKey(DF_Main.getInstance(), "auxiliary_pylon_core");
    public static final NamespacedKey RETURN_SCROLL_KEY = new NamespacedKey(DF_Main.getInstance(), "return_scroll");
    public static final NamespacedKey OBSIDIAN_POTION_KEY = new NamespacedKey(DF_Main.getInstance(), "obsidian_potion");

    // --- Item Stat Keys (for SpecialItemListener) ---
    public static final NamespacedKey BONUS_DAMAGE_KEY = new NamespacedKey(DF_Main.getInstance(), "bonus_damage");
    public static final NamespacedKey MAGIC_DAMAGE_KEY = new NamespacedKey(DF_Main.getInstance(), "magic_damage");
    public static final NamespacedKey BONUS_HEALTH_KEY = new NamespacedKey(DF_Main.getInstance(), "bonus_health");
    public static final NamespacedKey BONUS_CDR_KEY = new NamespacedKey(DF_Main.getInstance(), "bonus_cdr");
    public static final NamespacedKey BONUS_GENERIC_REDUCTION_KEY = new NamespacedKey(DF_Main.getInstance(), "bonus_generic_reduction");
    public static final NamespacedKey BONUS_SKILL_REDUCTION_KEY = new NamespacedKey(DF_Main.getInstance(), "bonus_skill_reduction");
    public static final NamespacedKey BONUS_SPEED_KEY = new NamespacedKey(DF_Main.getInstance(), "bonus_speed");

    private CustomItemFactory() {
        // 유틸리티 클래스는 인스턴스화할 수 없습니다.
    }

    // --- Item Creation Methods ---

    /**
     * '파일런 코어' 아이템을 생성합니다.
     * @return 생성된 파일런 코어 ItemStack.
     */
    public static ItemStack createMainPylonCore() {
        return createItem(Material.BEACON, "§b§l파일런 코어", MAIN_PYLON_CORE_KEY, Enchantment.LURE, "§7가문의 중심이 되는 강력한 코어입니다.", "§7설치 시 가문의 영역이 생성됩니다.");
    }

    /**
     * '보조 파일런 코어' 아이템을 생성합니다.
     * @return 생성된 보조 파일런 코어 ItemStack.
     */
    public static ItemStack createAuxiliaryPylonCore() {
        return createItem(Material.BEACON, "§d보조 파일런 코어", AUXILIARY_PYLON_CORE_KEY, Enchantment.LURE, "§7주 파일런의 신호기 범위 내에 설치하여", "§7가문의 영역을 확장할 수 있습니다.");
    }

    /**
     * '귀환 주문서' 아이템을 생성합니다.
     * @return 생성된 귀환 주문서 ItemStack.
     */
    public static ItemStack createReturnScroll() {
        return createItem(Material.GLOBE_BANNER_PATTERN, "§b귀환 주문서", RETURN_SCROLL_KEY, Enchantment.FORTUNE, "§7가문 파일런 영역 내의 안전한 곳으로", "§7자신을 소환합니다.", "", "§e[사용법] §f손에 들고 우클릭하여 사용합니다.", "§c(시전 중 이동하거나 피격 시 취소)");
    }

    public static ItemStack createObsidianPotion() {
        ItemStack potion = new ItemStack(Material.POTION);
        PotionMeta meta = (PotionMeta) potion.getItemMeta();
        if (meta != null) {
            meta.setDisplayName("§5흑요석 포션");
            meta.addCustomEffect(new PotionEffect(PotionEffectType.FIRE_RESISTANCE, 216000, 0, false, true), true); // 3 hours
            meta.setColor(Color.fromRGB(75, 0, 130)); // Indigo
            meta.setLore(Arrays.asList("§7워든의 힘이 담긴 포션입니다.", "§7마시면 3시간 동안 지옥의 불길을 견딜 수 있습니다."));
            meta.getPersistentDataContainer().set(OBSIDIAN_POTION_KEY, PersistentDataType.BYTE, (byte) 1);
            potion.setItemMeta(meta);
        }
        return potion;
    }

    // --- Item Identification Methods ---

    public static boolean isMainPylonCore(ItemStack item) {
        return hasKey(item, MAIN_PYLON_CORE_KEY);
    }

    public static boolean isAuxiliaryPylonCore(ItemStack item) {
        return hasKey(item, AUXILIARY_PYLON_CORE_KEY);
    }

    public static boolean isReturnScroll(ItemStack item) {
        return hasKey(item, RETURN_SCROLL_KEY);
    }

    public static boolean isObsidianPotion(ItemStack item) {
        return hasKey(item, OBSIDIAN_POTION_KEY);
    }

    // --- Helper Methods ---

    private static ItemStack createItem(Material material, String name, NamespacedKey key, Enchantment enchant, String... lore) {
        ItemStack item = new ItemStack(material);
        ItemMeta meta = item.getItemMeta();
        if (meta != null) {
            meta.setDisplayName(name);
            meta.setLore(Arrays.asList(lore));
            meta.addEnchant(enchant, 1, false);
            meta.addItemFlags(ItemFlag.HIDE_ENCHANTS);
            meta.getPersistentDataContainer().set(key, PersistentDataType.BYTE, (byte) 1);
            item.setItemMeta(meta);
        }
        return item;
    }

    private static boolean hasKey(ItemStack item, NamespacedKey key) {
        if (item == null || !item.hasItemMeta()) {
            return false;
        }
        return item.getItemMeta().getPersistentDataContainer().has(key, PersistentDataType.BYTE);
    }

    public static boolean isArmor(Material material) {
        String name = material.name();
        return name.endsWith("_HELMET") || name.endsWith("_CHESTPLATE") || name.endsWith("_LEGGINGS") || name.endsWith("_BOOTS");
    }

    public static boolean isWeapon(Material material) {
        String name = material.name();
        return name.endsWith("_SWORD") ||name.endsWith("_SPEAR") || material == Material.TRIDENT || material == Material.MACE;
    }
}