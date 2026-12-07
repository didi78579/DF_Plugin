package cjs.DF_Plugin.pylon.beacongui;

import cjs.DF_Plugin.DF_Main;
import cjs.DF_Plugin.events.game.settings.GameMode;
import cjs.DF_Plugin.item.ItemBuilder;
import cjs.DF_Plugin.pylon.beacongui.giftbox.GiftBoxManager;
import cjs.DF_Plugin.pylon.beacongui.recruit.RecruitGuiManager;
import cjs.DF_Plugin.pylon.beacongui.resurrect.ResurrectGuiManager;
import cjs.DF_Plugin.pylon.beacongui.shop.PylonShopManager;
import cjs.DF_Plugin.pylon.clan.Clan;
import org.bukkit.Bukkit;
import org.bukkit.Color;
import org.bukkit.FireworkEffect;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Sound;
import org.bukkit.entity.Firework;
import org.bukkit.entity.Player;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.FireworkMeta;

import java.util.Map;
import java.util.Set;

public class BeaconGUIManager {

    private static final Set<String> TEAM_MODE_LOCKED_FEATURES = Set.of("pylon_storage", "shop", "resurrect", "giftbox");

    private final DF_Main plugin;
    private final RecruitGuiManager recruitGuiManager;
    private final ResurrectGuiManager resurrectGuiManager;
    private final GiftBoxManager giftBoxManager;
    private final PylonShopManager shopManager;
    public static final NamespacedKey GUI_BUTTON_KEY = new NamespacedKey(DF_Main.getInstance(), "df_gui_button");

    public BeaconGUIManager(DF_Main plugin) {
        this.plugin = plugin;
        this.recruitGuiManager = new RecruitGuiManager(plugin);
        this.resurrectGuiManager = new ResurrectGuiManager(plugin);
        this.giftBoxManager = plugin.getGiftBoxManager();
        this.shopManager = new PylonShopManager(plugin);
    }

    public static String getMainMenuTitle(Clan clan) {
        return clan.getColor() + "[" + clan.getName() + " 가문]";
    }

    /**
     * 파일런 메인 메뉴 GUI를 엽니다.
     */
    public void openMainMenu(Player player) {
        Clan clan = plugin.getClanManager().getClanByPlayer(player.getUniqueId());
        if (clan == null) {
            player.sendMessage("§c[파일런] §c가문 정보를 찾을 수 없습니다.");
            return;
        }

        String title = getMainMenuTitle(clan);
        Inventory gui = Bukkit.createInventory(null, 9, title);

        GameMode currentGameMode = plugin.getGameModeManager().getCurrentGameMode();

        // 아이템 생성 및 배치
        if (currentGameMode == GameMode.TEAM_MODE) {
            // 팀 모드에서는 특정 기능들이 잠금 해제 필요
            gui.setItem(0, createLockedGuiItem(Material.ENDER_CHEST, "§f파일런 창고", "pylon_storage", clan));
            gui.setItem(2, createLockedGuiItem(Material.BEACON, "§b파일런 상점", "shop", clan));
            gui.setItem(4, createGuiItem(Material.DIAMOND, "§6팀원 뽑기", "recruit", "§7팀원 모집은 현재 비활성화되어 있습니다.", "§7모든 플레이어는 이미 가문에 소속되어 시작합니다."));
            gui.setItem(6, createLockedGuiItem(Material.TOTEM_OF_UNDYING, "§a팀원 부활", "resurrect", clan));
            gui.setItem(8, createGiftBoxItem(clan));
        } else {
            // 기존 게임 모드
            gui.setItem(0, createGuiItem(Material.ENDER_CHEST, "§f파일런 창고", "pylon_storage", "§7가문 공유 창고를 엽니다."));
            gui.setItem(2, createGuiItem(Material.BEACON, "§b파일런 상점", "shop", "§7다양한 아이템을 구매합니다."));
            gui.setItem(4, createGuiItem(Material.DIAMOND, "§6팀원 뽑기", "recruit", "§7새로운 팀원을 영입합니다."));
            gui.setItem(6, createGuiItem(Material.TOTEM_OF_UNDYING, "§a팀원 부활", "resurrect", "§7사망한 팀원을 부활시킵니다."));
            gui.setItem(8, createGiftBoxItem(clan));
        }

        player.openInventory(gui);
    }

    /**
     * GUI에 사용될 아이템을 생성하는 헬퍼 메소드
     */
    private ItemStack createGuiItem(Material material, String name, String action, String... lore) {
        return new ItemBuilder(material)
                .withName(name)
                .withLore(lore)
                .withPDCString(GUI_BUTTON_KEY, action)
                .build();
    }

    /**
     * 팀 모드에서 잠긴 GUI 아이템을 생성하는 헬퍼 메소드
     */
    private ItemStack createLockedGuiItem(Material material, String name, String action, Clan clan) {
        int cost = getFeatureUnlockCost(clan);
        boolean isUnlocked = isTeamModeFeatureUnlocked(clan, action);

        ItemBuilder builder = new ItemBuilder(isUnlocked ? material : Material.RED_STAINED_GLASS_PANE) // 잠겼으면 빨간 유리판
                .withName(isUnlocked ? name : "§c[잠금] " + name);

        if (isUnlocked) {
            builder.addLoreLine("§7클릭하여 기능을 사용합니다.");
            builder.withPDCString(GUI_BUTTON_KEY, action); // 잠금 해제되었으면 원래 액션
        } else {
            builder.addLoreLine("§7이 기능을 사용하려면 잠금 해제해야 합니다.");
            builder.addLoreLine("§e다이아몬드 " + cost + "개로 잠금 해제");
            builder.addLoreLine("§e클릭하여 잠금 해제합니다.");
            builder.withPDCString(GUI_BUTTON_KEY, "unlock_" + action); // 잠금 해제 액션
        }
        return builder.build();
    }

    ItemStack createGiftBoxItem(Clan clan) {
        GameMode currentGameMode = plugin.getGameModeManager().getCurrentGameMode();

        if (currentGameMode == GameMode.TEAM_MODE) {
            int cost = getFeatureUnlockCost(clan);
            boolean isUnlocked = isTeamModeFeatureUnlocked(clan, "giftbox");

            ItemBuilder builder = new ItemBuilder(isUnlocked ? Material.CHEST : Material.RED_STAINED_GLASS_PANE) // 잠겼으면 빨간 유리판
                    .withName(isUnlocked ? "§d선물상자" : "§c[잠금] §d선물상자");

            if (isUnlocked) {
                long cooldownMillis = plugin.getGameConfigManager().getConfig().getLong("pylon.giftbox.cooldown-minutes", 5) * 60 * 1000;
                long lastUsed = clan.getLastGiftBoxTime();

                if (lastUsed == 0) {
                    builder.addLoreLine("§7다음 선물 보충까지: §e--:--");
                } else {
                    long nextRefillTime = lastUsed + cooldownMillis;
                    long remainingMillis = Math.max(0, nextRefillTime - System.currentTimeMillis());
                    String timeFormatted = String.format("%02d:%02d", (remainingMillis / 1000) / 60, (remainingMillis / 1000) % 60);
                    builder.addLoreLine("§7다음 선물 보충까지:");
                    builder.addLoreLine("§e" + timeFormatted);
                }
                builder.addLoreLine("§7클릭하여 내용물을 확인하세요.");
                builder.withPDCString(GUI_BUTTON_KEY, "giftbox");
            } else {
                builder.addLoreLine("§7이 기능을 사용하려면 잠금 해제해야 합니다.");
                builder.addLoreLine("§e다이아몬드 " + cost + "개로 잠금 해제");
                builder.addLoreLine("§e클릭하여 잠금 해제합니다.");
                builder.withPDCString(GUI_BUTTON_KEY, "unlock_giftbox");
            }
            return builder.build();

        } else {
            // 기존 게임 모드 로직 (변경 없음)
            long cooldownMillis = plugin.getGameConfigManager().getConfig().getLong("pylon.giftbox.cooldown-minutes", 5) * 60 * 1000;
            long lastUsed = clan.getLastGiftBoxTime();

            ItemBuilder builder = new ItemBuilder(Material.CHEST)
                    .withName("§d선물상자")
                    .withPDCString(GUI_BUTTON_KEY, "giftbox");

            if (lastUsed == 0) {
                // 보충 작업이 아직 실행되지 않은 초기 상태
                builder.addLoreLine("§7다음 선물 보충까지: §e--:--");
            } else {
                long nextRefillTime = lastUsed + cooldownMillis;
                long remainingMillis = Math.max(0, nextRefillTime - System.currentTimeMillis());
                String timeFormatted = String.format("%02d:%02d", (remainingMillis / 1000) / 60, (remainingMillis / 1000) % 60);
                builder.addLoreLine("§7다음 선물 보충까지:");
                builder.addLoreLine("§e" + timeFormatted);
            }

            builder.addLoreLine("§7클릭하여 내용물을 확인하세요.");
            return builder.build();
        }
    }


    public void handleMenuClick(Player player, String action) {
        // GameConfigManager 대신 GameModeManager에서 현재 게임 모드를 가져옵니다.
        GameMode currentGameMode = plugin.getGameModeManager().getCurrentGameMode();
        Clan clan = plugin.getClanManager().getClanByPlayer(player.getUniqueId());

        if (clan == null) {
            player.sendMessage("§c[파일런] §c가문 정보를 찾을 수 없습니다.");
            player.closeInventory();
            return;
        }

        if (currentGameMode == GameMode.TEAM_MODE && action.equals("recruit")) {
            player.sendMessage("§c[파일런] §c팀모드에서는 팀원 모집을 사용할 수 없습니다. 모든 플레이어는 게임 시작 전 가문에 소속되어야 합니다.");
            player.closeInventory();
            return;
        }

        if (action.startsWith("unlock_")) {
            String feature = action.replace("unlock_", "");
            if (!TEAM_MODE_LOCKED_FEATURES.contains(feature)) {
                player.sendMessage("§c[파일런] §c이 기능은 팀모드 잠금 해제 대상이 아닙니다.");
                player.closeInventory();
                return;
            }

            if (isTeamModeFeatureUnlocked(clan, feature)) {
                player.sendMessage("§e[파일런] §e이미 잠금 해제된 기능입니다.");
                player.closeInventory();
                openMainMenu(player);
                return;
            }

            int cost = getFeatureUnlockCost(clan);

            if (player.getInventory().contains(Material.DIAMOND, cost)) {
                player.getInventory().removeItem(new ItemStack(Material.DIAMOND, cost));
                clan.getFeatureUnlockLevels().put(feature, 1);
                plugin.getClanManager().saveClanData(clan);
                if (feature.equals("giftbox") && plugin.getGameStartManager().isGameStarted()) {
                    plugin.getClanManager().refillGiftBox(clan, System.currentTimeMillis(), false);
                }
                playFeatureUnlockEffects(player);
                player.sendMessage("§a[파일런] §a" + getFeatureDisplayName(feature) + " 기능이 잠금 해제되었습니다!");
                player.closeInventory();
                openMainMenu(player); // GUI 새로고침
            } else {
                player.sendMessage("§c[파일런] §c" + getFeatureDisplayName(feature) + " 잠금 해제에 필요한 다이아몬드가 부족합니다. (필요: " + cost + "개)");
                player.closeInventory();
            }
            return;
        }

        // 팀 모드에서는 잠금 해제된 기능만 사용할 수 있도록 제한
        if (currentGameMode == GameMode.TEAM_MODE && TEAM_MODE_LOCKED_FEATURES.contains(action)) {
            if (!isTeamModeFeatureUnlocked(clan, action)) {
                player.sendMessage("§c[파일런] §c먼저 이 기능을 잠금 해제해야 합니다!");
                player.closeInventory();
                return;
            }
        }

        switch (action) {
            case "pylon_storage":
                if (!plugin.getGameConfigManager().getConfig().getBoolean("pylon.features.storage", true)) {
                    player.sendMessage("§c[파일런] §c파일런 창고 기능이 비활성화되어 있습니다.");
                    player.closeInventory();
                    return;
                }
                plugin.getClanManager().openPylonStorage(player);
                break;
            case "clan_nether":
                if (!plugin.getGameConfigManager().getConfig().getBoolean("pylon.features.clan-nether", true)) {
                    player.sendMessage("§c[파일런] §c클랜 지옥 기능이 비활성화되어 있습니다.");
                    player.closeInventory();
                    return;
                }
                player.sendMessage("§a[클랜 지옥 안내] §7파일런 범위 내에 지옥문을 건설하고 이용하면 가문 전용 지옥으로 입장합니다.");
                player.closeInventory();
                break;
            case "resurrect":
                resurrectGuiManager.openResurrectionGui(player);
                break;
            case "recruit":
                recruitGuiManager.startRecruitmentProcess(player);
                break;
            case "giftbox":
                giftBoxManager.openGiftBox(player);
                break;
            case "recon_firework":
                plugin.getPylonManager().getReconManager().activateRecon(player);
                break;
            case "shop":
                shopManager.openShopGui(player);
                break;
        }
    }

    public RecruitGuiManager getRecruitGuiManager() { return recruitGuiManager; }
    public ResurrectGuiManager getResurrectGuiManager() { return resurrectGuiManager; }
    public GiftBoxManager getGiftBoxManager() { return giftBoxManager; }
    public PylonShopManager getShopManager() {
        return shopManager;
    }

    private int getFeatureUnlockCost(Clan clan) {
        int baseCost = plugin.getGameConfigManager().getConfig().getInt("pylon.recruitment.cost-per-member", 64);
        return baseCost * (getUnlockedTeamModeFeatureCount(clan) + 1);
    }

    private int getUnlockedTeamModeFeatureCount(Clan clan) {
        int count = 0;
        for (Map.Entry<String, Integer> entry : clan.getFeatureUnlockLevels().entrySet()) {
            if (TEAM_MODE_LOCKED_FEATURES.contains(entry.getKey()) && entry.getValue() > 0) {
                count++;
            }
        }
        return count;
    }

    private boolean isTeamModeFeatureUnlocked(Clan clan, String feature) {
        return clan.getFeatureUnlockLevels().getOrDefault(feature, 0) > 0;
    }

    private void playFeatureUnlockEffects(Player player) {
        player.playSound(player.getLocation(), Sound.ENTITY_PLAYER_LEVELUP, 1.0f, 1.2f);

        Firework firework = player.getWorld().spawn(player.getLocation(), Firework.class);
        FireworkMeta meta = firework.getFireworkMeta();

        meta.addEffect(FireworkEffect.builder().flicker(true).withColor(Color.AQUA).with(FireworkEffect.Type.BALL).build());
        meta.addEffect(FireworkEffect.builder().withColor(Color.LIME).with(FireworkEffect.Type.BALL_LARGE).build());
        meta.addEffect(FireworkEffect.builder().withColor(Color.YELLOW).with(FireworkEffect.Type.BURST).build());
        meta.addEffect(FireworkEffect.builder().withColor(Color.ORANGE).with(FireworkEffect.Type.STAR).build());
        meta.addEffect(FireworkEffect.builder().withColor(Color.RED).with(FireworkEffect.Type.CREEPER).build());
        meta.addEffect(FireworkEffect.builder().trail(true).withColor(Color.FUCHSIA).with(FireworkEffect.Type.BALL).build());
        meta.addEffect(FireworkEffect.builder().withColor(Color.WHITE).with(FireworkEffect.Type.STAR).build());
        meta.setPower(2);

        firework.setFireworkMeta(meta);
    }

    private String getFeatureDisplayName(String feature) {
        return switch (feature) {
            case "pylon_storage" -> "파일런 창고";
            case "shop" -> "파일런 상점";
            case "resurrect" -> "팀원 부활";
            case "giftbox" -> "선물상자";
            default -> feature;
        };
    }
}