package cjs.DF_Plugin.pylon.beaconinteraction;

import cjs.DF_Plugin.DF_Main;
import cjs.DF_Plugin.pylon.PylonType;
import cjs.DF_Plugin.pylon.clan.Clan;
import cjs.DF_Plugin.util.PluginUtils;
import org.bukkit.block.Block;
import org.bukkit.entity.Player;

public class PylonRegistrationManager {
    private final DF_Main plugin;
    private static final String MAIN_PYLON_PREFIX = PluginUtils.colorize("&b[파일런] &f");
    private static final String AUX_PYLON_PREFIX = PluginUtils.colorize("&d[보조 파일런] &f");


    public PylonRegistrationManager(DF_Main plugin) {
        this.plugin = plugin;
    }

    public void registerPylon(Player player, Block beacon, Clan clan, PylonType type) {
        // 1. 구조물 설치
        plugin.getPylonManager().getStructureManager().placeBaseAndBarrier(beacon.getLocation(), type);

        // 2. 파일런 정보 등록
        String locationString = PluginUtils.serializeLocation(beacon.getLocation());
        clan.addPylonLocation(locationString, type);
        plugin.getClanManager().saveClanData(clan);

        // 3. 영역 보호 활성화
        plugin.getPylonManager().getAreaManager().addProtectedPylon(beacon.getLocation(), clan);

        // 4. 타입에 따른 추가 처리 및 메시지 전송
        if (type == PylonType.MAIN_CORE) {
            // 파일런을 성공적으로 설치했으므로, 재설치 마감 기한을 완료 처리합니다.
            plugin.getPylonManager().getReinstallManager().completeReinstallation(player);
            player.sendMessage(MAIN_PYLON_PREFIX + "파일런 코어가 성공적으로 설치 및 활성화되었습니다!");
        } else if (type == PylonType.AUXILIARY) {
            player.sendMessage(AUX_PYLON_PREFIX + "보조 파일런이 성공적으로 설치 및 활성화되었습니다!");
        }
        sendInstallAlert(player, beacon, clan, type);
    }

    /** 가문 디스코드 채널에 설치 소식과 다음 회수(재설치) 가능 시간을 알립니다. */
    private void sendInstallAlert(Player player, Block beacon, Clan clan, PylonType type) {
        String where = " (" + beacon.getX() + ", " + beacon.getY() + ", " + beacon.getZ() + ")";
        String description;
        if (type == PylonType.MAIN_CORE) {
            long cooldownMillis = java.util.concurrent.TimeUnit.HOURS.toMillis(
                    plugin.getGameConfigManager().getConfig().getInt("pylon.retrieval.cooldown-hours", 24));
            long remaining = cooldownMillis - (System.currentTimeMillis() - clan.getLastRetrievalTime());
            String cooldownText = remaining > 0
                    ? "⚠ 재설치 쿨타임: 다음 파일런 회수(이전)는 " + (remaining / 3_600_000L) + "시간 " + (remaining / 60_000L % 60) + "분 뒤에 가능합니다."
                    : "다음 파일런 회수(이전)는 지금 바로 가능합니다. 회수하면 " + plugin.getGameConfigManager().getConfig().getInt("pylon.retrieval.cooldown-hours", 24) + "시간 쿨타임이 생깁니다.";
            description = "**" + player.getName() + "** 님이 주 파일런을 설치했습니다." + where + "\n" + cooldownText;
        } else {
            description = "**" + player.getName() + "** 님이 보조 파일런을 설치했습니다." + where;
        }
        cjs.DF_Plugin.discord.DiscordManager.sendTeam(clan, cjs.DF_Plugin.discord.DiscordManager.TeamAlert.PYLON_INSTALL, cjs.DF_Plugin.discord.DiscordManager.Mention.NONE,
                type == PylonType.MAIN_CORE ? "🏗 주 파일런 설치" : "🏗 보조 파일런 설치", description, cjs.DF_Plugin.discord.DiscordManager.COLOR_CLAN);
    }
}