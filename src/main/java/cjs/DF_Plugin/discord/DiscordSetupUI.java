package cjs.DF_Plugin.discord;

import cjs.DF_Plugin.DF_Main;
import cjs.DF_Plugin.pylon.clan.Clan;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.event.ClickEvent;
import net.kyori.adventure.text.event.HoverEvent;
import net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer;
import org.bukkit.Bukkit;
import org.bukkit.Sound;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.AsyncPlayerChatEvent;
import org.bukkit.event.player.PlayerQuitEvent;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 마크 안에서 디스코드 봇을 설정하는 화면과 명령어.
 *
 * 관리자: /df admin discord  → 봇 토큰 입력 → 서버 선택 → 전체 공지 채널 선택 → 가문 카테고리 선택
 * 플레이어: /df discord link <디스코드 아이디>, /df discord code <코드>, /df discord unlink
 *
 * 봇 토큰은 명령어 인자로 받지 않고 채팅창에 붙여넣게 합니다. (콘솔 로그에 남지 않도록)
 */
public class DiscordSetupUI implements Listener {

    private static final long CAPTURE_TIMEOUT_MILLIS = 60_000L;
    private static final LegacyComponentSerializer LEGACY = LegacyComponentSerializer.legacySection();

    private final DF_Main plugin;
    private final DiscordManager discord;
    /** 봇 토큰 입력을 기다리는 관리자 → 만료 시각 */
    private final Map<UUID, Long> pendingToken = new ConcurrentHashMap<>();

    public DiscordSetupUI(DF_Main plugin, DiscordManager discord) {
        this.plugin = plugin;
        this.discord = discord;
    }

    // ------------------------------------------------------------------
    // 관리자 명령어: /df admin discord ...
    // ------------------------------------------------------------------

    public void handleAdmin(Player player, String[] args) {
        if (args.length == 0) {
            openAdminPanel(player);
            return;
        }
        switch (args[0].toLowerCase()) {
            case "token" -> {
                pendingToken.put(player.getUniqueId(), System.currentTimeMillis() + CAPTURE_TIMEOUT_MILLIS);
                player.sendMessage("§9[디스코드] §f디스코드 §b봇 토큰§f을 채팅창에 붙여넣으세요.");
                player.sendMessage("§9[디스코드] §7(60초 안에 입력, 취소하려면 '취소'. 입력한 토큰은 다른 사람과 콘솔에 보이지 않습니다.)");
                player.sendMessage(botHowTo());
            }
            case "disconnect" -> {
                discord.clearBot();
                player.sendMessage("§e[디스코드] 봇 연결을 해제했습니다. (서버·채널 설정과 계정 연동 정보는 남아 있습니다)");
                openAdminPanel(player);
            }
            case "invite" -> sendInviteLink(player);
            case "guilds" -> listGuilds(player);
            case "guild" -> {
                if (args.length < 2) return;
                selectGuild(player, args[1]);
            }
            case "channels" -> listChannels(player, DiscordBot.TYPE_TEXT);
            case "channel" -> {
                if (args.length < 2) return;
                if (args[1].equalsIgnoreCase("new")) createGlobalChannel(player);
                else selectChannel(player, args[1], DiscordBot.TYPE_TEXT);
            }
            case "categories" -> listChannels(player, DiscordBot.TYPE_CATEGORY);
            case "category" -> {
                if (args.length < 2) return;
                if (args[1].equalsIgnoreCase("new")) createCategory(player);
                else selectChannel(player, args[1], DiscordBot.TYPE_CATEGORY);
            }
            case "test" -> {
                String channelId = discord.getGlobalChannelId();
                if (channelId.isEmpty()) {
                    player.sendMessage("§c[디스코드] 전체 공지 채널을 먼저 선택하세요.");
                    return;
                }
                JsonObject embed = new JsonObject();
                embed.addProperty("title", "✅ 다크포레스트 연결 확인");
                embed.addProperty("description", "전체 공지가 이 채널로 전송됩니다.");
                embed.addProperty("color", DiscordManager.COLOR_GAME);
                discord.async(b -> { b.sendMessage(channelId, null, embed, false, null); return null; },
                        ok -> player.sendMessage("§a[디스코드] 전체 공지 채널로 테스트 메시지를 보냈습니다."),
                        error -> player.sendMessage("§c[디스코드] 전송 실패: " + error));
            }
            case "sync" -> {
                if (discord.getCategoryId().isEmpty()) {
                    player.sendMessage("§c[디스코드] 가문 카테고리를 먼저 선택하세요.");
                    return;
                }
                player.sendMessage("§7[디스코드] 모든 가문의 채널과 권한을 맞추는 중...");
                discord.syncAllClans(player::sendMessage);
            }
            default -> {
                if (args[0].length() >= 50 && args[0].chars().filter(c -> c == '.').count() == 2) {
                    // 봇 토큰을 명령어로 입력한 경우: 명령어는 서버 로그에 남으므로 쓰지 않습니다.
                    player.sendMessage("§c[디스코드] 봇 토큰을 명령어로 입력하면 서버 로그에 그대로 남습니다!");
                    player.sendMessage("§9[디스코드] §c보안을 위해 개발자 포털에서 토큰을 다시 발급(Reset Token)한 뒤,");
                    player.sendMessage("§9[디스코드] §c[봇 토큰 입력]을 누르고 '채팅창'에 붙여넣어 주세요.");
                    return;
                }
                openAdminPanel(player);
            }
        }
    }

    // ------------------------------------------------------------------
    // 플레이어 명령어: /df discord ...
    // ------------------------------------------------------------------

    public void handlePlayer(Player player, String[] args) {
        if (args.length == 0) {
            String linked = discord.getLinkedDiscordName(player.getUniqueId());
            player.sendMessage(cjs.DF_Plugin.util.ChatPanel.header("§9", "디스코드 연동"));
            if (linked != null) {
                player.sendMessage("§f  연동된 계정: §b" + linked);
                player.sendMessage(Component.text("  ").append(button("§c[연동 해제]", "/df discord unlink", "§7디스코드 계정 연동을 해제합니다.")));
            } else {
                player.sendMessage("§7  아직 디스코드 계정이 연동되지 않았습니다.");
                player.sendMessage(LEGACY.deserialize("  §a[연동하기]")
                        .clickEvent(ClickEvent.suggestCommand("/df discord link "))
                        .hoverEvent(HoverEvent.showText(LEGACY.deserialize("§7클릭한 뒤 디스코드 사용자명을 입력하세요."))));
            }
            player.sendMessage("§7  연동하면 가문 전용 디스코드 채팅방·통화방에 자동으로 들어갈 수 있습니다.");
            player.sendMessage("§7  /df discord link <디스코드 사용자명>  →  DM으로 받은 코드  →  /df discord code <코드>");
            player.sendMessage(cjs.DF_Plugin.util.ChatPanel.footer("§9", "디스코드 연동"));
            return;
        }
        switch (args[0].toLowerCase()) {
            case "link" -> {
                if (args.length < 2) {
                    player.sendMessage("§c[디스코드] 사용법: /df discord link <디스코드 사용자명 또는 ID>");
                    return;
                }
                discord.startLink(player, String.join(" ", java.util.Arrays.copyOfRange(args, 1, args.length)));
            }
            case "code" -> {
                if (args.length < 2) {
                    player.sendMessage("§c[디스코드] 사용법: /df discord code <6자리 코드>");
                    return;
                }
                discord.confirmLink(player, args[1]);
            }
            case "unlink" -> {
                if (discord.getLinkedDiscordId(player.getUniqueId()) == null) {
                    player.sendMessage("§c[디스코드] 연동된 디스코드 계정이 없습니다.");
                    return;
                }
                discord.unlink(player.getUniqueId());
                player.sendMessage("§e[디스코드] 디스코드 계정 연동을 해제했습니다.");
            }
            default -> player.sendMessage("§c[디스코드] 사용법: /df discord [link|code|unlink]");
        }
    }

    // ------------------------------------------------------------------
    // 봇 토큰 입력 (채팅 가로채기)
    // ------------------------------------------------------------------

    @EventHandler(priority = EventPriority.LOWEST)
    public void onChat(AsyncPlayerChatEvent event) {
        Long expiresAt = pendingToken.remove(event.getPlayer().getUniqueId());
        if (expiresAt == null) return;
        event.setCancelled(true);
        String message = event.getMessage().trim();
        Player player = event.getPlayer();
        Bukkit.getScheduler().runTask(plugin, () -> completeToken(player, message, expiresAt));
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent event) {
        pendingToken.remove(event.getPlayer().getUniqueId());
    }

    private void completeToken(Player player, String token, long expiresAt) {
        if (System.currentTimeMillis() > expiresAt) {
            player.sendMessage("§c[디스코드] 입력 시간이 지났습니다. 다시 [봇 토큰 입력]을 눌러주세요.");
            return;
        }
        if (token.equals("취소") || token.equalsIgnoreCase("cancel")) {
            player.sendMessage("§7[디스코드] 취소했습니다.");
            return;
        }
        if (token.startsWith("Bot ")) token = token.substring(4).trim();
        if (token.length() < 50 || token.contains(" ")) {
            player.sendMessage("§c[디스코드] 봇 토큰 형식이 아닙니다. 개발자 포털의 Bot 탭에서 Reset Token으로 받은 값을 붙여넣으세요.");
            return;
        }
        String finalToken = token;
        player.sendMessage("§7[디스코드] 봇 토큰을 확인하는 중...");
        discord.asyncWith(new DiscordBot(finalToken), b -> {
            JsonObject self = b.getSelf();
            JsonArray guilds = b.getGuilds();
            return new Object[]{self, guilds};
        }, result -> {
            JsonObject self = (JsonObject) result[0];
            JsonArray guilds = (JsonArray) result[1];
            discord.setBot(finalToken, self.get("id").getAsString(), self.get("username").getAsString());
            player.playSound(player.getLocation(), Sound.ENTITY_EXPERIENCE_ORB_PICKUP, 1f, 1.2f);
            player.sendMessage("§a[디스코드] 봇 '" + self.get("username").getAsString() + "' 연결 완료!");
            if (guilds.isEmpty()) {
                player.sendMessage("§e[디스코드] 봇이 아직 디스코드 서버에 초대되지 않았습니다. 아래 링크로 초대하세요.");
                sendInviteLink(player);
            } else if (guilds.size() == 1 && discord.getGuildId().isEmpty()) {
                JsonObject guild = guilds.get(0).getAsJsonObject();
                discord.setGuild(guild.get("id").getAsString(), guild.get("name").getAsString());
                player.sendMessage("§a[디스코드] 서버 '" + guild.get("name").getAsString() + "' 를 자동으로 선택했습니다.");
                openAdminPanel(player);
            } else {
                openAdminPanel(player);
            }
        }, error -> player.sendMessage("§c[디스코드] 봇 연결 실패: " + error));
    }

    // ------------------------------------------------------------------
    // 서버 · 채널 선택
    // ------------------------------------------------------------------

    private void sendInviteLink(Player player) {
        String botId = discord.getBotId();
        if (botId.isEmpty()) {
            player.sendMessage("§c[디스코드] 봇 토큰을 먼저 입력하세요.");
            return;
        }
        String url = "https://discord.com/oauth2/authorize?client_id=" + botId + "&scope=bot&permissions=8";
        player.sendMessage(LEGACY.deserialize("§9[디스코드] §b§n[여기를 눌러 봇을 디스코드 서버에 초대]")
                .clickEvent(ClickEvent.openUrl(url))
                .hoverEvent(HoverEvent.showText(LEGACY.deserialize("§7브라우저에서 서버를 고르고 '승인'을 누르세요.\n§7채널 생성·권한 설정을 위해 관리자 권한으로 초대됩니다."))));
        player.sendMessage(Component.text("  ").append(button("§a[초대 완료 - 서버 선택]", "/df admin discord guilds", "§7봇이 들어간 서버 목록을 불러옵니다.")));
    }

    private void listGuilds(Player player) {
        discord.async(DiscordBot::getGuilds, guilds -> {
            if (guilds.isEmpty()) {
                player.sendMessage("§e[디스코드] 봇이 들어가 있는 서버가 없습니다.");
                sendInviteLink(player);
                return;
            }
            player.sendMessage("§9[디스코드] §f연결할 디스코드 서버를 선택하세요:");
            for (JsonElement el : guilds) {
                JsonObject g = el.getAsJsonObject();
                String id = g.get("id").getAsString();
                boolean current = id.equals(discord.getGuildId());
                player.sendMessage(Component.text("  ").append(button((current ? "§a▶ " : "§f• ") + g.get("name").getAsString(),
                        "/df admin discord guild " + id, "§7이 서버를 선택합니다.")));
            }
        }, error -> player.sendMessage("§c[디스코드] 서버 목록을 불러오지 못했습니다: " + error));
    }

    private void selectGuild(Player player, String guildId) {
        discord.async(DiscordBot::getGuilds, guilds -> {
            for (JsonElement el : guilds) {
                JsonObject g = el.getAsJsonObject();
                if (g.get("id").getAsString().equals(guildId)) {
                    discord.setGuild(guildId, g.get("name").getAsString());
                    player.sendMessage("§a[디스코드] 서버 '" + g.get("name").getAsString() + "' 를 선택했습니다.");
                    openAdminPanel(player);
                    return;
                }
            }
            player.sendMessage("§c[디스코드] 봇이 그 서버에 들어가 있지 않습니다.");
        }, error -> player.sendMessage("§c[디스코드] " + error));
    }

    private void listChannels(Player player, int type) {
        if (discord.getGuildId().isEmpty()) {
            player.sendMessage("§c[디스코드] 서버를 먼저 선택하세요.");
            return;
        }
        if (type == DiscordBot.TYPE_TEXT && discord.getCategoryId().isEmpty()) {
            player.sendMessage("§c[디스코드] 카테고리를 먼저 선택하세요.");
            return;
        }
        String guildId = discord.getGuildId();
        String categoryId = discord.getCategoryId();
        discord.async(b -> b.getChannels(guildId), channels -> {
            boolean category = type == DiscordBot.TYPE_CATEGORY;
            player.sendMessage("§9[디스코드] §f" + (category ? "카테고리" : "카테고리 안의 전체 공지 채널") + "를 선택하세요:");
            List<JsonObject> list = new ArrayList<>();
            for (JsonElement el : channels) {
                JsonObject c = el.getAsJsonObject();
                if (c.get("type").getAsInt() != type) continue;
                // 전체 공지 채널은 선택한 카테고리 안의 채널만 고를 수 있습니다.
                if (!category) {
                    String parent = c.has("parent_id") && !c.get("parent_id").isJsonNull() ? c.get("parent_id").getAsString() : "";
                    if (!parent.equals(categoryId)) continue;
                    // 가문 채널은 공지 채널 후보에서 뺍니다.
                    if (discord.isClanChannel(c.get("id").getAsString())) continue;
                }
                list.add(c);
            }
            list.sort((a, c) -> Integer.compare(a.get("position").getAsInt(), c.get("position").getAsInt()));
            String currentId = category ? discord.getCategoryId() : discord.getGlobalChannelId();
            for (JsonObject c : list) {
                String id = c.get("id").getAsString();
                String label = (id.equals(currentId) ? "§a▶ " : "§f• ") + (category ? "📁 " : "#") + c.get("name").getAsString();
                player.sendMessage(Component.text("  ").append(button(label,
                        "/df admin discord " + (category ? "category " : "channel ") + id, "§7이 " + (category ? "카테고리" : "채널") + "를 선택합니다.")));
            }
            if (category) {
                player.sendMessage(Component.text("  ").append(button("§a[+ '다크포레스트 가문' 카테고리 새로 만들기]",
                        "/df admin discord category new", "§7새 카테고리를 만들어 선택합니다.")));
            } else {
                player.sendMessage(Component.text("  ").append(button("§a[+ '닼포-전체공지' 채널 새로 만들기]",
                        "/df admin discord channel new", "§7카테고리 안에 전체 공지 채널을 만들어 선택합니다.")));
            }
        }, error -> player.sendMessage("§c[디스코드] 채널 목록을 불러오지 못했습니다: " + error));
    }

    private void selectChannel(Player player, String channelId, int type) {
        discord.async(b -> b.getChannel(channelId), channel -> {
            if (channel.get("type").getAsInt() != type || !discord.getGuildId().equals(channel.get("guild_id").getAsString())) {
                player.sendMessage("§c[디스코드] 선택할 수 없는 채널입니다.");
                return;
            }
            String name = channel.get("name").getAsString();
            if (type == DiscordBot.TYPE_TEXT) {
                String parent = channel.has("parent_id") && !channel.get("parent_id").isJsonNull() ? channel.get("parent_id").getAsString() : "";
                if (!parent.equals(discord.getCategoryId())) {
                    player.sendMessage("§c[디스코드] 선택한 카테고리 안의 채널만 고를 수 있습니다.");
                    return;
                }
            }
            if (type == DiscordBot.TYPE_CATEGORY) {
                discord.setCategory(channelId, name);
                if (!discord.getCategoryId().isEmpty()) discord.clearGlobalChannelIfOutside();
                player.sendMessage("§a[디스코드] 카테고리를 '" + name + "' 로 정했습니다. 가문 채널을 만듭니다...");
                player.sendMessage("§9[디스코드] §f다음으로 이 카테고리 안에서 전체 공지 채널을 고르세요.");
                discord.syncAllClans(player::sendMessage);
            } else {
                discord.setGlobalChannel(channelId, name);
                player.sendMessage("§a[디스코드] 전체 공지 채널을 '#" + name + "' 로 정했습니다.");
            }
            openAdminPanel(player);
        }, error -> player.sendMessage("§c[디스코드] " + error));
    }

    /** 카테고리 안에 전체 공지 채널을 만듭니다. (일반 사람은 글을 쓸 수 없는 공지 전용) */
    private void createGlobalChannel(Player player) {
        if (discord.getCategoryId().isEmpty()) {
            player.sendMessage("§c[디스코드] 카테고리를 먼저 선택하세요.");
            return;
        }
        String guildId = discord.getGuildId();
        String categoryId = discord.getCategoryId();
        String botId = discord.getBotId();
        discord.async(b -> {
            JsonArray overwrites = new JsonArray();
            JsonObject everyone = new JsonObject();
            everyone.addProperty("id", guildId);
            everyone.addProperty("type", 0);
            everyone.addProperty("allow", "0");
            everyone.addProperty("deny", Long.toString(DiscordBot.PERM_SEND_MESSAGES));
            overwrites.add(everyone);
            if (!botId.isEmpty()) {
                JsonObject self = new JsonObject();
                self.addProperty("id", botId);
                self.addProperty("type", 1);
                self.addProperty("allow", Long.toString(DiscordBot.PERM_VIEW_CHANNEL | DiscordBot.PERM_SEND_MESSAGES));
                self.addProperty("deny", "0");
                overwrites.add(self);
            }
            return b.createChannel(guildId, "닼포-전체공지", DiscordBot.TYPE_TEXT, categoryId, overwrites);
        }, channel -> {
            discord.setGlobalChannel(channel.get("id").getAsString(), channel.get("name").getAsString());
            player.sendMessage("§a[디스코드] 전체 공지 채널 '#" + channel.get("name").getAsString() + "' 을(를) 만들었습니다.");
            discord.syncAllClans(player::sendMessage); // 연동된 사람들에게 보기 권한
            openAdminPanel(player);
        }, error -> player.sendMessage("§c[디스코드] 채널을 만들지 못했습니다: " + error));
    }

    private void createCategory(Player player) {
        if (discord.getGuildId().isEmpty()) {
            player.sendMessage("§c[디스코드] 서버를 먼저 선택하세요.");
            return;
        }
        String guildId = discord.getGuildId();
        discord.async(b -> b.createChannel(guildId, "다크포레스트 가문", DiscordBot.TYPE_CATEGORY, null, null), channel -> {
            discord.setCategory(channel.get("id").getAsString(), channel.get("name").getAsString());
            if (!discord.getCategoryId().isEmpty()) discord.clearGlobalChannelIfOutside();
            player.sendMessage("§a[디스코드] '다크포레스트 가문' 카테고리를 만들었습니다. 가문 채널을 만듭니다...");
            discord.syncAllClans(player::sendMessage);
            openAdminPanel(player);
        }, error -> player.sendMessage("§c[디스코드] 카테고리를 만들지 못했습니다: " + error));
    }

    // ------------------------------------------------------------------
    // 화면
    // ------------------------------------------------------------------

    public void openAdminPanel(Player player) {
        player.sendMessage(cjs.DF_Plugin.util.ChatPanel.header("§9", "디스코드 연동"));

        // 1. 봇
        if (discord.hasBot()) {
            player.sendMessage(LEGACY.deserialize("§f1. 봇: §a● " + discord.getBotName() + " ")
                    .append(button("§e[토큰 변경]", "/df admin discord token", "§7다른 봇 토큰을 입력합니다."))
                    .append(Component.text(" "))
                    .append(button("§c[연결 해제]", "/df admin discord disconnect", "§7봇 연결을 끊습니다.")));
        } else {
            player.sendMessage(LEGACY.deserialize("§f1. 봇: §c● 미연결 ")
                    .append(button("§a[봇 토큰 입력]", "/df admin discord token", "§7클릭한 뒤 봇 토큰을 채팅창에 붙여넣으세요."))
                    .append(Component.text(" "))
                    .append(botHowTo()));
        }

        // 2. 서버
        if (!discord.hasBot()) {
            player.sendMessage("§82. 디스코드 서버: 봇을 먼저 연결하세요");
        } else if (discord.getGuildId().isEmpty()) {
            player.sendMessage(LEGACY.deserialize("§f2. 디스코드 서버: §c● 미선택 ")
                    .append(button("§a[서버 선택]", "/df admin discord guilds", "§7봇이 들어간 서버 중에서 고릅니다."))
                    .append(Component.text(" "))
                    .append(button("§b[봇 초대 링크]", "/df admin discord invite", "§7봇을 디스코드 서버에 초대하는 링크")));
        } else {
            player.sendMessage(LEGACY.deserialize("§f2. 디스코드 서버: §a● " + discord.getGuildName() + " ")
                    .append(button("§e[변경]", "/df admin discord guilds", "§7다른 서버를 고릅니다.")));
        }

        boolean guildReady = discord.isGuildReady();
        boolean categoryReady = guildReady && !discord.getCategoryId().isEmpty();
        // 3. 카테고리 (가문 채팅방·통화방과 전체 공지 채널이 모두 이 안에 들어갑니다)
        if (!guildReady) {
            player.sendMessage("§83. 카테고리: 서버를 먼저 선택하세요");
        } else if (!categoryReady) {
            player.sendMessage(LEGACY.deserialize("§f3. 카테고리: §c● 미선택 ")
                    .append(button("§a[카테고리 선택]", "/df admin discord categories", "§7전체 공지 채널과 가문 채팅방·통화방이 들어갈 카테고리를 고릅니다.")));
        } else {
            player.sendMessage(LEGACY.deserialize("§f3. 카테고리: §a● 📁 " + discord.getCategoryName() + " ")
                    .append(button("§e[변경]", "/df admin discord categories", "§7다른 카테고리를 고릅니다."))
                    .append(Component.text(" "))
                    .append(button("§b[가문 채널 동기화]", "/df admin discord sync", "§7모든 가문의 채널을 만들고 권한을 다시 맞춥니다.")));
        }

        // 4. 전체 공지 채널 (카테고리 안의 채널)
        if (!categoryReady) {
            player.sendMessage("§84. 전체 공지 채널: 카테고리를 먼저 선택하세요");
        } else if (discord.getGlobalChannelId().isEmpty()) {
            player.sendMessage(LEGACY.deserialize("§f4. 전체 공지 채널: §c● 미선택 ")
                    .append(button("§a[채널 선택]", "/df admin discord channels", "§7카테고리 안에서 공지를 보낼 채널을 고르거나 새로 만듭니다.\n§7계정을 연동하면 봇이 이 채널 보기 권한을 자동으로 줍니다.")));
        } else {
            player.sendMessage(LEGACY.deserialize("§f4. 전체 공지 채널: §a● #" + discord.getGlobalChannelName() + " ")
                    .append(button("§e[변경]", "/df admin discord channels", "§7다른 채널을 고릅니다."))
                    .append(Component.text(" "))
                    .append(button("§b[테스트]", "/df admin discord test", "§7테스트 메시지를 보냅니다.")));
        }

        player.sendMessage("§7   연동된 플레이어: §f" + discord.getLinkedCount() + "명 §7(플레이어는 /df discord 로 연동)");

        player.sendMessage(Component.empty());
        player.sendMessage(LEGACY.deserialize("§f전체 공지: ")
                .append(toggle("게임 시작/종료", "discord.global-alerts.game")).append(Component.text(" "))
                .append(toggle("차원의 균열", "discord.global-alerts.rift")).append(Component.text(" "))
                .append(toggle("엔드 이벤트", "discord.global-alerts.end")));
        player.sendMessage(Component.text("           ")
                .append(toggle("가문 소식", "discord.global-alerts.clan")).append(Component.text(" "))
                .append(toggle("서버 열림/닫힘", "discord.global-alerts.server")));
        player.sendMessage(LEGACY.deserialize("§f가문 채널: ")
                .append(toggle("파일런 침입", "discord.team-alerts.pylon-intrusion")).append(Component.text(" "))
                .append(toggle("파일런 파괴", "discord.team-alerts.pylon-destroyed")).append(Component.text(" "))
                .append(toggle("팀원 사망", "discord.team-alerts.member-death")));
        player.sendMessage(Component.text("           ")
                .append(toggle("팀원 부활", "discord.team-alerts.member-revive")).append(Component.text(" "))
                .append(toggle("파일런 회수", "discord.team-alerts.pylon-retrieval")).append(Component.text(" "))
                .append(toggle("파일런 설치", "discord.team-alerts.pylon-install")));
        player.sendMessage(cjs.DF_Plugin.util.ChatPanel.footer("§9", "디스코드 연동"));
    }

    private Component toggle(String name, String key) {
        boolean value = plugin.getGameConfigManager().getConfig().getBoolean(key, true);
        return button((value ? "§a[✔ " : "§7[✘ ") + name + "]",
                "/df admin set " + key + " " + !value, "§e클릭하여 " + (value ? "끄기" : "켜기"));
    }

    private Component button(String label, String command, String hover) {
        return LEGACY.deserialize(label)
                .clickEvent(ClickEvent.runCommand(command))
                .hoverEvent(HoverEvent.showText(LEGACY.deserialize(hover)));
    }

    private Component botHowTo() {
        return LEGACY.deserialize("§8[§7? 봇 만드는 법§8]").hoverEvent(HoverEvent.showText(LEGACY.deserialize(
                "§f디스코드 봇 만드는 법 (처음 한 번만)\n"
                        + "§71. §fdiscord.com/developers/applications §7접속\n"
                        + "§72. §fNew Application §7→ 이름 입력 → 만들기\n"
                        + "§73. 왼쪽 §fBot §7탭 → §fReset Token §7→ 토큰 복사\n"
                        + "§74. 같은 Bot 탭에서 §fServer Members Intent §7켜고 저장\n"
                        + "§75. 마크에서 §a[봇 토큰 입력]§7 → 채팅창에 붙여넣기\n"
                        + "§76. 나오는 §b[봇 초대]§7 링크로 디스코드 서버에 초대")))
                .clickEvent(ClickEvent.openUrl("https://discord.com/developers/applications"));
    }
}
