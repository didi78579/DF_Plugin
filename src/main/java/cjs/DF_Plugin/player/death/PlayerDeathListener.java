package cjs.DF_Plugin.player.death;

import cjs.DF_Plugin.DF_Main;
import net.kyori.adventure.text.Component;
import org.bukkit.Bukkit;
import org.bukkit.Color;
import org.bukkit.FireworkEffect;
import org.bukkit.GameRule;
import org.bukkit.Location;
import org.bukkit.OfflinePlayer;
import org.bukkit.enchantments.Enchantment;
import org.bukkit.entity.Entity;
import org.bukkit.entity.EntityType;
import org.bukkit.entity.Firework;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.PlayerInventory;
import org.bukkit.inventory.meta.FireworkMeta;
import org.bukkit.metadata.MetadataValue;

import java.util.List;

public class PlayerDeathListener implements Listener {

    // 다른 플러그인이 인벤토리를 조작하기 전에 실행되도록 우선순위를 높게 설정
    @EventHandler(priority = EventPriority.HIGH)
    public void onPlayerDeath(PlayerDeathEvent event) {
        Player player = event.getEntity();
        Player killer = player.getKiller();

        if (killer != null && event.deathMessage() != null) {
            ItemStack skillWeapon = getSkillWeapon(killer);
            if (skillWeapon != null) {
                event.deathMessage(slainMessage(teamName(player.getName()), teamName(killer.getName()), skillWeapon));
            }
        }

        // 킬러가 다른 플레이어인 경우 킬 이펙트 생성
        if (killer != null && !killer.equals(player)) {
            spawnKillFirework(player.getLocation());
        }

        Boolean keepInventory = player.getWorld().getGameRuleValue(GameRule.KEEP_INVENTORY);

        // keepInventory가 true일 때만 소실 저주를 수동으로 처리
        if (keepInventory != null && keepInventory) {
            PlayerInventory inventory = player.getInventory();

            // 1. 주 인벤토리 (핫바 포함) 확인
            ItemStack[] contents = inventory.getContents();
            for (int i = 0; i < contents.length; i++) { // 인덱스로 접근하여 직접 수정
                ItemStack item = contents[i];
                if (item != null && item.hasItemMeta() && item.getEnchantments().containsKey(Enchantment.VANISHING_CURSE)) {
                    inventory.setItem(i, null);
                }
            }

            // 2. 갑옷 슬롯 확인
            ItemStack[] armorContents = inventory.getArmorContents();
            for (int i = 0; i < armorContents.length; i++) {
                ItemStack item = armorContents[i];
                if (item != null && item.hasItemMeta() && item.getEnchantments().containsKey(Enchantment.VANISHING_CURSE)) {
                    armorContents[i] = null; // 복사된 배열을 수정
                }
            }
            inventory.setArmorContents(armorContents); // 수정된 배열을 다시 적용

            // 3. 왼손(오프핸드) 슬롯 확인
            ItemStack offHandItem = inventory.getItemInOffHand();
            if (offHandItem.hasItemMeta() && offHandItem.getEnchantments().containsKey(Enchantment.VANISHING_CURSE)) {
                inventory.setItemInOffHand(null);
            }
        }
    }

    public static boolean announceAvatarDeath(DF_Main plugin, OfflinePlayer owner, Entity killer, Location location) {
        Player playerKiller = killer instanceof Player player ? player : null;
        if (playerKiller != null && !playerKiller.getUniqueId().equals(owner.getUniqueId())) {
            spawnKillFirework(location);
        }

        var config = plugin.getGameConfigManager().getConfig();
        if (config.getBoolean("utility.chat-disabled", true)
                || (playerKiller != null && !config.getBoolean("utility.kill-log-enabled", true))
                || !Boolean.TRUE.equals(location.getWorld().getGameRuleValue(org.bukkit.GameRules.SHOW_DEATH_MESSAGES))) {
            return false;
        }

        String ownerName = owner.getName() != null ? owner.getName() : "알 수 없는 플레이어";
        Component victim = teamName(ownerName);
        if (playerKiller != null) {
            ItemStack weapon = getSkillWeapon(playerKiller);
            if (weapon == null) {
                // 바닐라처럼 이름 붙은 무기로 처치하면 무기 이름을 함께 표시합니다.
                ItemStack hand = playerKiller.getInventory().getItemInMainHand();
                if (!hand.getType().isAir() && hand.hasItemMeta() && hand.getItemMeta().hasDisplayName()) weapon = hand;
            }
            Bukkit.broadcast(slainMessage(victim, teamName(playerKiller.getName()), weapon));
        } else {
            Bukkit.broadcast(Component.translatable("death.attack.mob", victim, killer.name()));
        }
        return true;
    }

    /** 바닐라 킬로그처럼 가문 접두사(스코어보드 팀)를 붙인 이름 */
    private static Component teamName(String name) {
        org.bukkit.scoreboard.Team team = Bukkit.getScoreboardManager().getMainScoreboard().getEntryTeam(name);
        Component text = Component.text(name);
        if (team == null) return text;
        return Component.empty().append(team.prefix()).append(text.color(team.hasColor() ? team.color() : null)).append(team.suffix());
    }

    private static ItemStack getSkillWeapon(Player killer) {
        List<MetadataValue> values = killer.getMetadata("df_skill_weapon");
        return !values.isEmpty() && values.getFirst().value() instanceof ItemStack item ? item : null;
    }

    private static Component slainMessage(Component victim, Component killer, ItemStack weapon) {
        if (weapon == null) return Component.translatable("death.attack.player", victim, killer);
        return Component.translatable("death.attack.player.item", victim, killer,
                weapon.displayName().hoverEvent(weapon.asHoverEvent()));
    }

    private static void spawnKillFirework(Location location) {
        Firework fw = (Firework) location.getWorld().spawnEntity(location, EntityType.FIREWORK_ROCKET);
        FireworkMeta fwm = fw.getFireworkMeta();

        fwm.setPower(1);
        fwm.addEffect(FireworkEffect.builder()
                .with(FireworkEffect.Type.STAR)
                .withColor(Color.PURPLE)
                .withFlicker()
                .build());

        fw.setFireworkMeta(fwm);
        fw.detonate();
    }
}