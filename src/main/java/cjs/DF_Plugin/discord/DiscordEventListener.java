package cjs.DF_Plugin.discord;

import cjs.DF_Plugin.DF_Main;
import cjs.DF_Plugin.pylon.clan.Clan;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.entity.Projectile;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.PlayerDeathEvent;

/** 디스코드로 보낼 게임 이벤트 중 다른 곳에서 처리하지 않는 것(플레이어 사망)을 처리합니다. */
public class DiscordEventListener implements Listener {

    private final DF_Main plugin;

    public DiscordEventListener(DF_Main plugin) {
        this.plugin = plugin;
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onDeath(PlayerDeathEvent event) {
        Player player = event.getEntity();
        String text = describeDeath(player);

        boolean deathBan = plugin.getGameConfigManager().getConfig().getBoolean("death-timer.enabled", true);
        int minutes = plugin.getGameConfigManager().getConfig().getInt("death-timer.time", 60);
        String banText = deathBan ? "\n" + formatMinutes(minutes) + " 동안 탈락합니다." : "";

        DiscordManager.sendGlobal(DiscordManager.GlobalAlert.DEATH, "💀 플레이어 사망", text + banText, DiscordManager.COLOR_DEATH);

        Clan clan = plugin.getClanManager().getClanByPlayer(player.getUniqueId());
        String reviveText = deathBan ? "\n부활까지 " + formatMinutes(minutes) + " 남았습니다." : "";
        DiscordManager.sendTeam(clan, DiscordManager.TeamAlert.MEMBER_DEATH, DiscordManager.Mention.NONE, "💀 팀원 사망", text + reviveText, DiscordManager.COLOR_DEATH);
    }

    private String describeDeath(Player player) {
        String name = "**" + player.getName() + "**";
        Player killer = player.getKiller();
        if (killer != null && !killer.equals(player)) {
            Clan killerClan = plugin.getClanManager().getClanByPlayer(killer.getUniqueId());
            String killerName = "**" + killer.getName() + "**" + (killerClan != null ? " [" + killerClan.getName() + "]" : "");
            return name + " 님이 " + killerName + " 님에게 처치당했습니다.";
        }

        EntityDamageEvent last = player.getLastDamageCause();
        if (last instanceof EntityDamageByEntityEvent byEntity) {
            Entity damager = byEntity.getDamager();
            if (damager instanceof Projectile projectile && projectile.getShooter() instanceof Entity shooter) {
                damager = shooter;
            }
            if (!(damager instanceof Player)) {
                return name + " 님이 " + damager.getName() + "에게 당했습니다.";
            }
        }
        if (last == null) return name + " 님이 사망했습니다.";
        String cause = switch (last.getCause()) {
            case FALL -> "높은 곳에서 떨어졌습니다";
            case LAVA -> "용암에 빠졌습니다";
            case FIRE, FIRE_TICK, HOT_FLOOR, CAMPFIRE -> "불에 타 사망했습니다";
            case DROWNING -> "익사했습니다";
            case BLOCK_EXPLOSION, ENTITY_EXPLOSION -> "폭발에 휘말렸습니다";
            case VOID -> "공허로 떨어졌습니다";
            case SUFFOCATION -> "질식했습니다";
            case STARVATION -> "굶어 죽었습니다";
            case LIGHTNING -> "벼락에 맞았습니다";
            case WORLD_BORDER -> "월드 보더 밖에서 사망했습니다";
            default -> "사망했습니다";
        };
        return name + " 님이 " + cause + ".";
    }

    private static String formatMinutes(int minutes) {
        if (minutes >= 60 && minutes % 60 == 0) return (minutes / 60) + "시간";
        if (minutes >= 60) return (minutes / 60) + "시간 " + (minutes % 60) + "분";
        return minutes + "분";
    }
}
