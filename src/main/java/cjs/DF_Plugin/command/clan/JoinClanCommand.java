package cjs.DF_Plugin.command.clan;

import cjs.DF_Plugin.DF_Main;
import cjs.DF_Plugin.pylon.clan.Clan;
import cjs.DF_Plugin.pylon.clan.ClanManager;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.NotNull;

import java.util.Arrays;

public class JoinClanCommand {

    private final DF_Main plugin;
    private final ClanManager clanManager;

    public JoinClanCommand(DF_Main plugin) {
        this.plugin = plugin;
        this.clanManager = plugin.getClanManager();
    }

    public boolean handle(@NotNull Player player, @NotNull String[] args) {
        if (args.length < 1) {
            player.sendMessage("§c[가문] §c사용법: /df clan join <가문명>");
            return true;
        }

        if (clanManager.getClanByPlayer(player.getUniqueId()) != null) {
            player.sendMessage("§c[가문] §c이미 가문에 소속되어 있습니다.");
            return true;
        }

        String clanName = String.join(" ", Arrays.copyOf(args, args.length));
        Clan clan = clanManager.getClanByName(clanName);
        if (clan == null) {
            player.sendMessage("§c[가문] §c존재하지 않는 가문입니다: " + clanName);
            return true;
        }

        if (clan.getMembers().size() >= clanManager.getMaxMembers()) {
            player.sendMessage("§c[가문] §c해당 가문은 최대 인원에 도달했습니다.");
            return true;
        }

        clanManager.addPlayerToClan(player, clan);
        player.sendMessage("§a[가문] §a" + clan.getDisplayName() + "§a 가문에 가입했습니다.");
        clan.broadcastMessage("§a[가문] §a" + player.getName() + "님이 가문에 가입했습니다.");
        return true;
    }
}
