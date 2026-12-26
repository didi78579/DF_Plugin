package cjs.DF_Plugin.events.rift;

import cjs.DF_Plugin.DF_Main;
import cjs.DF_Plugin.upgrade.UpgradeManager;
import io.papermc.paper.registry.RegistryAccess;
import io.papermc.paper.registry.RegistryKey;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.enchantments.Enchantment;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataType;

import java.util.*;

/**
 * 차원의 균열 보상: 제단에서 떨어진 드래곤 알을 주우면
 * 랜덤한 풀인첸트 10강 무기로 바뀝니다.
 */
public final class RiftRewardWeapon {

    /** 균열 제단에서 떨어진 드래곤 알에만 붙는 표식. 엔더 드래곤 알과 구분합니다. */
    public static final NamespacedKey RIFT_EGG_KEY = new NamespacedKey(DF_Main.getInstance(), "rift_reward_egg");

    /**
     * 기본 보상 목록. 형식: "아이템 인챈트:레벨 인챈트:레벨 ..."
     * config의 events.rift.reward-items 가 비어 있으면 이 목록을 씁니다.
     * 강화 시스템이 붙이는 인챈트(삼지창 급류, 철퇴 돌풍 등)는 그대로 유지됩니다.
     */
    private static final List<String> DEFAULT_REWARDS = List.of(
            "NETHERITE_SWORD sharpness:5 fire_aspect:2 sweeping_edge:3 looting:3",
            "NETHERITE_SPEAR sharpness:5 lunge:3 looting:3 fire_aspect:2",
            "TRIDENT sharpness:5 impaling:5",
            "MACE density:5 sharpness:5 wind_burst:3 fire_aspect:2",
            "BOW power:5 punch:2 multishot:1 flame:1 piercing:3 infinity:1",
            "CROSSBOW power:5 punch:2 quick_charge:3 multishot:1 flame:1 piercing:3 infinity:1",
            "NETHERITE_HELMET protection:4 projectile_protection:4 fire_protection:4 respiration:3 aqua_affinity:1",
            "NETHERITE_CHESTPLATE protection:4 projectile_protection:4 fire_protection:4",
            "NETHERITE_LEGGINGS protection:4 projectile_protection:4 fire_protection:4 swift_sneak:3",
            "NETHERITE_BOOTS protection:4 projectile_protection:4 fire_protection:4 feather_falling:4 depth_strider:3 soul_speed:3"
    );

    private RiftRewardWeapon() {}

    /** 제단에서 떨어뜨릴 표식이 붙은 드래곤 알을 만듭니다. */
    public static ItemStack createRiftEgg() {
        ItemStack egg = new ItemStack(Material.DRAGON_EGG);
        ItemMeta meta = egg.getItemMeta();
        meta.getPersistentDataContainer().set(RIFT_EGG_KEY, PersistentDataType.BYTE, (byte) 1);
        egg.setItemMeta(meta);
        return egg;
    }

    public static boolean isRiftEgg(ItemStack item) {
        if (item == null || item.getType() != Material.DRAGON_EGG || !item.hasItemMeta()) return false;
        return item.getItemMeta().getPersistentDataContainer().has(RIFT_EGG_KEY, PersistentDataType.BYTE);
    }

    /** config의 보상 목록 중 하나를 골라 10강 + 지정 인챈트로 만듭니다. */
    public static ItemStack createRandomWeapon() {
        DF_Main plugin = DF_Main.getInstance();
        List<String> entries = plugin.getGameConfigManager().getConfig().getStringList("events.rift.reward-items");
        if (entries.isEmpty()) entries = DEFAULT_REWARDS;

        List<String[]> pool = new ArrayList<>();
        for (String entry : entries) {
            String[] parts = entry.trim().split("\\s+");
            Material material = Material.matchMaterial(parts[0]);
            if (material != null && material.isItem()) {
                pool.add(parts);
            } else {
                plugin.getLogger().warning("[차원의 균열] 알 수 없는 보상 아이템: " + parts[0]);
            }
        }
        if (pool.isEmpty()) pool.add(DEFAULT_REWARDS.get(0).split("\\s+"));

        return buildReward(pool.get(new Random().nextInt(pool.size())));
    }

    /** 보상 목록에 있는 아이템 종류(재료 이름 목록). 명령어 자동완성에 사용합니다. */
    public static List<String> getRewardMaterialNames() {
        List<String> entries = DF_Main.getInstance().getGameConfigManager().getConfig().getStringList("events.rift.reward-items");
        if (entries.isEmpty()) entries = DEFAULT_REWARDS;
        List<String> names = new ArrayList<>();
        for (String entry : entries) {
            String name = entry.trim().split("\s+")[0].toLowerCase(Locale.ROOT);
            if (Material.matchMaterial(name) != null) names.add(name);
        }
        return names;
    }

    /** 보상 목록에서 지정한 재료의 보상 아이템을 만듭니다. 목록에 없으면 null. */
    public static ItemStack createReward(Material material) {
        List<String> entries = DF_Main.getInstance().getGameConfigManager().getConfig().getStringList("events.rift.reward-items");
        if (entries.isEmpty()) entries = DEFAULT_REWARDS;
        for (String entry : entries) {
            String[] parts = entry.trim().split("\s+");
            if (Material.matchMaterial(parts[0]) == material) return buildReward(parts);
        }
        return null;
    }

    /** items.op-enchant 설정으로 막힌 인챈트인지 확인합니다. */
    private static boolean isDisabledOpEnchant(DF_Main plugin, Enchantment enchant) {
        var config = plugin.getGameConfigManager().getConfig();
        if (enchant.equals(Enchantment.INFINITY)) return config.getBoolean("items.op-enchant.infinity-disabled", true);
        if (enchant.equals(Enchantment.THORNS)) return config.getBoolean("items.op-enchant.thorns-disabled", true);
        if (enchant.equals(Enchantment.BREACH)) return config.getBoolean("items.op-enchant.breach-disabled", true);
        return false;
    }

    private static ItemStack buildReward(String[] chosen) {
        DF_Main plugin = DF_Main.getInstance();
        ItemStack reward = new ItemStack(Material.matchMaterial(chosen[0]));

        // 1) 10강 적용 (이름, 설명, 강화 인챈트, 특수 능력)
        plugin.getUpgradeManager().setUpgradeLevel(reward, UpgradeManager.MAX_UPGRADE_LEVEL);

        // 2) 지정된 인챈트를 레벨 그대로 부여 (충돌·적용 대상 제한 무시)
        ItemMeta meta = reward.getItemMeta();
        if (meta != null) {
            var registry = RegistryAccess.registryAccess().getRegistry(RegistryKey.ENCHANTMENT);
            for (int i = 1; i < chosen.length; i++) {
                String[] kv = chosen[i].split(":");
                Enchantment enchant = registry.get(NamespacedKey.minecraft(kv[0].toLowerCase(Locale.ROOT)));
                if (enchant == null) {
                    plugin.getLogger().warning("[차원의 균열] 알 수 없는 인챈트: " + kv[0] + " (" + chosen[0] + ")");
                    continue;
                }
                if (isDisabledOpEnchant(plugin, enchant)) continue; // OP 인챈트 비활성화 옵션 (무한·가시·격파)
                int level = kv.length > 1 ? Integer.parseInt(kv[1]) : enchant.getMaxLevel();
                meta.addEnchant(enchant, level, true);
            }
            if (reward.getType() == Material.NETHERITE_SWORD) {
                meta.addEnchant(Enchantment.BANE_OF_ARTHROPODS, 5, true);
                meta.addEnchant(Enchantment.SMITE, 5, true);
            }
            reward.setItemMeta(meta);
        }
        return reward;
    }
}
