package cjs.DF_Plugin.discord;

import cjs.DF_Plugin.DF_Main;
import cjs.DF_Plugin.pylon.clan.Clan;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import org.bukkit.Bukkit;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.scheduler.BukkitTask;

import java.io.File;
import java.io.IOException;
import java.security.SecureRandom;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;

/**
 * 디스코드 봇 연동.
 *
 * - 전체 공지 채널: 봇이 메시지를 보냄
 * - 가문 채널: 가문이 생기면 지정한 카테고리 안에 가문 전용 채팅방·통화방을 만들고,
 *   디스코드 계정을 연동한 가문원에게만 보기 권한을 줍니다. 가문원이 바뀌면 권한도 자동으로 맞춥니다.
 * - 계정 연동: 마크에서 /df discord link <디스코드 아이디> → 봇이 DM으로 인증코드 전송 → /df discord code <코드>
 *   디스코드 서버에 있는 사람은 누구나 연동할 수 있고, 연동하면 봇이 전체 공지 채널·가문 카테고리 보기 권한을 줍니다.
 *
 * 설정·연동 정보는 plugins/.../discord.yml 에 저장합니다. (설정 초기화에도 유지)
 * 디스코드 요청은 전용 스레드 한 개에서 순서대로 처리합니다.
 */
public class DiscordManager {

    public static final int COLOR_GAME = 0x57F287;
    public static final int COLOR_RIFT = 0x9B59B6;
    public static final int COLOR_DEATH = 0xED4245;
    public static final int COLOR_REVIVE = 0x2ECC71;
    public static final int COLOR_CLAN = 0x3498DB;
    public static final int COLOR_PYLON = 0xE67E22;
    public static final int COLOR_END = 0x5B2C83;
    public static final int COLOR_SERVER = 0x95A5A6;

    /** 전체 공지 알림 종류 (config: discord.global-alerts.<key>) */
    public enum GlobalAlert {
        GAME("game"), RIFT("rift"), END("end"), CLAN("clan"), SERVER("server");
        final String key;
        GlobalAlert(String key) { this.key = key; }
    }

    /** 가문 채널 알림 종류 (config: discord.team-alerts.<key>) */
    public enum TeamAlert {
        PYLON_INTRUSION("pylon-intrusion"),
        PYLON_DESTROYED("pylon-destroyed"),
        MEMBER_DEATH("member-death"),
        MEMBER_REVIVE("member-revive"),
        PYLON_RETRIEVAL("pylon-retrieval"),
        PYLON_INSTALL("pylon-install");
        final String key;
        TeamAlert(String key) { this.key = key; }
    }

    /** 가문 채널 메시지의 멘션 방식 */
    public enum Mention { NONE, EVERYONE }

    private record PendingLink(String discordId, String discordName, String code, long expiresAt) {}

    private final DF_Main plugin;
    private final File dataFile;
    private final YamlConfiguration data;
    private final ExecutorService worker = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "DF-Discord");
        t.setDaemon(true);
        return t;
    });
    private final SecureRandom random = new SecureRandom();

    private volatile DiscordBot bot;
    private final Map<String, BukkitTask> pendingSyncs = new HashMap<>();
    private final Map<UUID, PendingLink> pendingLinks = new ConcurrentHashMap<>();
    private final Map<String, Long> lastIntrusionAlert = new HashMap<>();
    private final Set<UUID> reviveAnnounced = new HashSet<>();
    private BukkitTask reviveWatcher;

    /** 어디서든 알림을 보낼 때 사용합니다. 아직 초기화 전이면 null. */
    public static DiscordManager get() {
        DF_Main main = DF_Main.getInstance();
        return main == null ? null : main.getDiscordManager();
    }

    public static void sendGlobal(GlobalAlert alert, String title, String description, int color) {
        DiscordManager d = get();
        if (d != null) d.global(alert, title, description, color);
    }

    public static void sendTeam(Clan clan, TeamAlert alert, Mention mention, String title, String description, int color) {
        DiscordManager d = get();
        if (d != null) d.team(clan, alert, mention, null, title, description, color);
    }

    /** 가문원 수가 바뀌었을 때 호출 (Clan.addMember/removeMember). */
    public static void onClanMembersChanged(Clan clan) {
        DiscordManager d = get();
        if (d != null) d.scheduleClanSync(clan.getName());
    }

    public DiscordManager(DF_Main plugin) {
        this.plugin = plugin;
        this.dataFile = new File(plugin.getDataFolder(), "discord.yml");
        this.data = YamlConfiguration.loadConfiguration(dataFile);
        String token = data.getString("bot.token", "");
        if (!token.isEmpty()) bot = new DiscordBot(token);

        // 4.0의 웹훅 설정(integrations)은 더 이상 쓰지 않습니다.
        FileConfiguration config = plugin.getGameConfigManager().getConfig();
        if (config.contains("integrations")) {
            config.set("integrations", null);
            plugin.getGameConfigManager().save();
        }
        data.set("global-webhook", null);
    }

    public void startTasks() {
        reviveWatcher = Bukkit.getScheduler().runTaskTimer(plugin, this::checkRevives, 20L * 30, 20L * 30);
    }

    public void shutdown() {
        if (reviveWatcher != null) reviveWatcher.cancel();
        pendingSyncs.values().forEach(BukkitTask::cancel);
        worker.shutdown();
        try {
            worker.awaitTermination(3, TimeUnit.SECONDS);
        } catch (InterruptedException ignored) {
            Thread.currentThread().interrupt();
        }
        saveData();
    }

    // ------------------------------------------------------------------
    // 저장된 설정
    // ------------------------------------------------------------------

    public synchronized void saveData() {
        try {
            data.save(dataFile);
        } catch (IOException e) {
            plugin.getLogger().warning("[디스코드] discord.yml 저장 실패: " + e.getMessage());
        }
    }

    public boolean hasBot() { return bot != null; }
    public String getBotName() { return data.getString("bot.name", ""); }
    public String getBotId() { return data.getString("bot.id", ""); }
    public String getGuildId() { return data.getString("guild.id", ""); }
    public String getGuildName() { return data.getString("guild.name", ""); }
    public String getGlobalChannelId() { return data.getString("global-channel.id", ""); }
    public String getGlobalChannelName() { return data.getString("global-channel.name", ""); }
    public String getCategoryId() { return data.getString("clan-category.id", ""); }
    public String getCategoryName() { return data.getString("clan-category.name", ""); }

    public boolean isGuildReady() { return bot != null && !getGuildId().isEmpty(); }

    public void setBot(String token, String id, String name) {
        data.set("bot.token", token);
        data.set("bot.id", id);
        data.set("bot.name", name);
        bot = token == null || token.isEmpty() ? null : new DiscordBot(token);
        saveData();
    }

    public void clearBot() {
        data.set("bot", null);
        bot = null;
        saveData();
    }

    public void setGuild(String id, String name) {
        if (!id.equals(getGuildId())) {
            // 다른 서버로 바꾸면 채널 설정은 새로 골라야 합니다.
            data.set("global-channel", null);
            data.set("clan-category", null);
            data.set("clan-channels", null);
        }
        data.set("guild.id", id);
        data.set("guild.name", name);
        saveData();
    }

    public void setGlobalChannel(String id, String name) {
        data.set("global-channel.id", id);
        data.set("global-channel.name", name);
        saveData();
    }

    /** 카테고리를 바꾸면 전체 공지 채널은 새 카테고리 안에서 다시 고르도록 비웁니다. */
    public void clearGlobalChannelIfOutside() {
        String channelId = getGlobalChannelId();
        String categoryId = getCategoryId();
        if (channelId.isEmpty() || bot == null) return;
        async(b -> b.getChannel(channelId), channel -> {
            String parent = channel.has("parent_id") && !channel.get("parent_id").isJsonNull() ? channel.get("parent_id").getAsString() : "";
            if (!parent.equals(categoryId)) {
                data.set("global-channel", null);
                saveData();
            }
        }, error -> {
            data.set("global-channel", null);
            saveData();
        });
    }

    public void setCategory(String id, String name) {
        data.set("clan-category.id", id);
        data.set("clan-category.name", name);
        saveData();
    }

    public int getLinkedCount() {
        ConfigurationSection links = data.getConfigurationSection("links");
        return links == null ? 0 : links.getKeys(false).size();
    }

    public String getLinkedDiscordId(UUID playerId) {
        return data.getString("links." + playerId + ".id", null);
    }

    public String getLinkedDiscordName(UUID playerId) {
        return data.getString("links." + playerId + ".name", null);
    }

    private UUID findPlayerByDiscordId(String discordId) {
        ConfigurationSection links = data.getConfigurationSection("links");
        if (links == null) return null;
        for (String key : links.getKeys(false)) {
            if (discordId.equals(links.getString(key + ".id"))) {
                try {
                    return UUID.fromString(key);
                } catch (IllegalArgumentException ignored) { }
            }
        }
        return null;
    }

    private String clanKey(String clanName) {
        return "clan-channels." + clanName.toLowerCase().replace('.', '_');
    }

    /** 플러그인이 만든 가문 채팅방·통화방인지 */
    public boolean isClanChannel(String channelId) {
        ConfigurationSection section = data.getConfigurationSection("clan-channels");
        if (section == null) return false;
        for (String key : section.getKeys(false)) {
            if (channelId.equals(section.getString(key + ".text")) || channelId.equals(section.getString(key + ".voice"))) return true;
        }
        return false;
    }

    public String getClanTextChannel(String clanName) {
        return data.getString(clanKey(clanName) + ".text", "");
    }

    // ------------------------------------------------------------------
    // 비동기 실행 도우미
    // ------------------------------------------------------------------

    public interface DiscordTask<T> {
        T run(DiscordBot bot) throws Exception;
    }

    /** 디스코드 작업을 비동기로 실행하고 결과(또는 오류 메시지)를 메인 스레드로 돌려줍니다. */
    public <T> void async(DiscordTask<T> task, Consumer<T> onSuccess, Consumer<String> onError) {
        asyncWith(bot, task, onSuccess, onError);
    }

    /** 지정한 봇(예: 아직 저장 전인 새 토큰)으로 작업을 실행합니다. */
    public <T> void asyncWith(DiscordBot current, DiscordTask<T> task, Consumer<T> onSuccess, Consumer<String> onError) {
        if (current == null) {
            if (onError != null) onError.accept("봇이 연결되지 않았습니다.");
            return;
        }
        worker.execute(() -> {
            try {
                T result = task.run(current);
                if (onSuccess != null) Bukkit.getScheduler().runTask(plugin, () -> onSuccess.accept(result));
            } catch (DiscordBot.DiscordException e) {
                String message = describe(e);
                if (onError != null) Bukkit.getScheduler().runTask(plugin, () -> onError.accept(message));
                else plugin.getLogger().warning("[디스코드] " + message);
            } catch (Exception e) {
                String message = e.getClass().getSimpleName() + ": " + e.getMessage();
                if (onError != null) Bukkit.getScheduler().runTask(plugin, () -> onError.accept(message));
                else plugin.getLogger().warning("[디스코드] " + message);
            }
        });
    }

    public static String describe(DiscordBot.DiscordException e) {
        return switch (e.status) {
            case -1 -> e.getMessage();
            case 401 -> "봇 토큰이 올바르지 않습니다 (401)";
            case 403 -> "봇에게 권한이 없습니다 (403) - 봇 역할에 관리자 권한이 있는지 확인하세요";
            case 404 -> "찾을 수 없습니다 (404) - 채널·서버가 삭제되었을 수 있습니다";
            default -> "디스코드 오류 " + e.getMessage();
        };
    }

    // ------------------------------------------------------------------
    // 알림
    // ------------------------------------------------------------------

    public boolean isEnabled(GlobalAlert alert) {
        return plugin.getGameConfigManager().getConfig().getBoolean("discord.global-alerts." + alert.key, true);
    }

    public boolean isEnabled(TeamAlert alert) {
        return plugin.getGameConfigManager().getConfig().getBoolean("discord.team-alerts." + alert.key, true);
    }

    public void global(GlobalAlert alert, String title, String description, int color) {
        if (!isEnabled(alert) || bot == null) return;
        String channelId = getGlobalChannelId();
        if (channelId.isEmpty()) return;
        JsonObject embed = embed(title, description, color);
        async(b -> { b.sendMessage(channelId, null, embed, false, null); return null; }, null, null);
    }

    /**
     * 가문 채널로 보냅니다.
     * @param mentionPlayer 멘션할 플레이어 (연동돼 있으면 디스코드에서 알림이 감)
     */
    public void team(Clan clan, TeamAlert alert, Mention mention, UUID mentionPlayer, String title, String description, int color) {
        if (clan == null || !isEnabled(alert) || bot == null) return;
        String channelId = getClanTextChannel(clan.getName());
        if (channelId.isEmpty()) return;

        if (alert == TeamAlert.PYLON_INTRUSION) {
            long cooldownMillis = plugin.getGameConfigManager().getConfig().getLong("discord.intrusion-cooldown-seconds", 60) * 1000L;
            long now = System.currentTimeMillis();
            Long last = lastIntrusionAlert.get(clan.getName());
            if (last != null && now - last < cooldownMillis) return;
            lastIntrusionAlert.put(clan.getName(), now);
        }

        String content = mention == Mention.EVERYONE ? "@everyone" : null;
        String userId = mentionPlayer == null ? null : getLinkedDiscordId(mentionPlayer);
        if (userId != null) content = (content == null ? "" : content + " ") + "<@" + userId + ">";
        JsonObject embed = embed(title, description, color);
        String finalContent = content;
        async(b -> { b.sendMessage(channelId, finalContent, embed, mention == Mention.EVERYONE, userId); return null; }, null, null);
    }

    private static JsonObject embed(String title, String description, int color) {
        JsonObject embed = new JsonObject();
        embed.addProperty("title", strip(title));
        if (description != null && !description.isEmpty()) embed.addProperty("description", strip(description));
        embed.addProperty("color", color);
        embed.addProperty("timestamp", Instant.now().toString());
        return embed;
    }

    private static String strip(String text) {
        return text == null ? "" : text.replaceAll("(?i)§[0-9a-fk-orx]", "");
    }

    // ------------------------------------------------------------------
    // 가문 채널 (생성 · 권한 동기화 · 삭제)
    // ------------------------------------------------------------------

    /** 가문원 변경이 몰려도 한 번만 처리하도록 2초 뒤에 동기화합니다. */
    public void scheduleClanSync(String clanName) {
        BukkitTask previous = pendingSyncs.remove(clanName.toLowerCase());
        if (previous != null) previous.cancel();
        pendingSyncs.put(clanName.toLowerCase(), Bukkit.getScheduler().runTaskLater(plugin, () -> {
            pendingSyncs.remove(clanName.toLowerCase());
            syncClan(clanName, null);
        }, 40L));
    }

    public void syncAllClans(Consumer<String> report) {
        // 연동된 모든 사람에게 전체 공지 채널·가문 카테고리 보기 권한을 다시 맞춥니다.
        ConfigurationSection links = data.getConfigurationSection("links");
        if (links != null) {
            for (String key : links.getKeys(false)) {
                String id = links.getString(key + ".id");
                if (id != null) grantBaseAccess(id);
            }
        }
        for (Clan clan : plugin.getClanManager().getAllClans()) {
            syncClan(clan.getName(), report);
        }
    }

    /** 가문 채널이 없으면 만들고, 연동된 가문원에게만 권한을 줍니다. */
    public void syncClan(String clanName, Consumer<String> report) {
        if (bot == null || getGuildId().isEmpty() || getCategoryId().isEmpty()) return;
        Clan clan = plugin.getClanManager().getClanByName(clanName);
        if (clan == null) return;

        // 메인 스레드에서 필요한 값만 미리 꺼내 둡니다.
        String guildId = getGuildId();
        String categoryId = getCategoryId();
        String botId = getBotId();
        String key = clanKey(clan.getName());
        String textId = data.getString(key + ".text", "");
        String voiceId = data.getString(key + ".voice", "");
        String channelName = toTextChannelName(clan.getName());
        String voiceName = clan.getName() + " 통화방";
        Set<String> wanted = new HashSet<>();
        for (UUID member : clan.getMembers()) {
            String id = getLinkedDiscordId(member);
            if (id != null) wanted.add(id);
        }

        async(b -> {
            String text = ensureChannel(b, guildId, categoryId, botId, textId, channelName, DiscordBot.TYPE_TEXT);
            String voice = ensureChannel(b, guildId, categoryId, botId, voiceId, voiceName, DiscordBot.TYPE_VOICE);
            int changed = syncOverwrites(b, text, botId, wanted) + syncOverwrites(b, voice, botId, wanted);
            return new String[]{text, voice, Integer.toString(changed)};
        }, result -> {
            data.set(key + ".name", clan.getName());
            data.set(key + ".text", result[0]);
            data.set(key + ".voice", result[1]);
            saveData();
            if (report != null) report.accept("§a" + clan.getName() + "§7: 채널 준비 완료, 연동된 가문원 " + wanted.size() + "명");
        }, error -> {
            plugin.getLogger().warning("[디스코드] " + clan.getName() + " 가문 채널 동기화 실패: " + error);
            if (report != null) report.accept("§c" + clan.getName() + "§7: " + error);
        });
    }

    private static String ensureChannel(DiscordBot b, String guildId, String categoryId, String botId,
                                        String existingId, String name, int type) throws DiscordBot.DiscordException {
        if (!existingId.isEmpty()) {
            try {
                b.getChannel(existingId);
                return existingId;
            } catch (DiscordBot.DiscordException e) {
                if (e.status != 404) throw e;
            }
        }
        JsonArray overwrites = new JsonArray();
        // @everyone 은 보기·접속 금지
        JsonObject everyone = new JsonObject();
        everyone.addProperty("id", guildId);
        everyone.addProperty("type", 0);
        everyone.addProperty("allow", "0");
        everyone.addProperty("deny", Long.toString(DiscordBot.PERM_VIEW_CHANNEL | DiscordBot.PERM_CONNECT));
        overwrites.add(everyone);
        if (!botId.isEmpty()) {
            JsonObject self = new JsonObject();
            self.addProperty("id", botId);
            self.addProperty("type", 1);
            self.addProperty("allow", Long.toString(DiscordBot.MEMBER_ALLOW));
            self.addProperty("deny", "0");
            overwrites.add(self);
        }
        return b.createChannel(guildId, name, type, categoryId, overwrites).get("id").getAsString();
    }

    /** @return 바뀐 권한 수 */
    private static int syncOverwrites(DiscordBot b, String channelId, String botId, Set<String> wanted) throws DiscordBot.DiscordException {
        JsonObject channel = b.getChannel(channelId);
        Set<String> current = new HashSet<>();
        if (channel.has("permission_overwrites")) {
            for (JsonElement el : channel.getAsJsonArray("permission_overwrites")) {
                JsonObject ow = el.getAsJsonObject();
                if (ow.get("type").getAsInt() == 1 && !ow.get("id").getAsString().equals(botId)) {
                    current.add(ow.get("id").getAsString());
                }
            }
        }
        int changed = 0;
        for (String id : wanted) {
            if (current.contains(id)) continue;
            try {
                b.setPermissionOverwrite(channelId, id, 1, DiscordBot.MEMBER_ALLOW, 0);
                changed++;
            } catch (DiscordBot.DiscordException e) {
                // 디스코드 서버를 나간 사람 등은 건너뜁니다.
                if (e.status != 404 && e.status != 400) throw e;
            }
        }
        for (String id : current) {
            if (wanted.contains(id)) continue;
            b.deletePermissionOverwrite(channelId, id);
            changed++;
        }
        return changed;
    }

    private static String toTextChannelName(String clanName) {
        String name = clanName.trim().toLowerCase().replaceAll("\\s+", "-").replaceAll("[^\\p{L}\\p{N}_-]", "");
        return name.isEmpty() ? "가문" : name;
    }

    /**
     * 가문이 흡수(합병)됐을 때 호출합니다. (흡수당한 가문 채널을 지우기 전에)
     * - 흡수당한 가문의 예전 채팅방에 안내 메시지를 남깁니다.
     * - 예전 가문 통화방에 들어가 있는 연동된 가문원을 흡수한 가문 통화방으로 옮깁니다.
     * 흡수한 가문 채널 권한은 가문원 추가 시 자동 동기화로 이미 주어지므로, 그 뒤(3초 후)에 실행합니다.
     */
    public void onClanAbsorbed(Clan defender, Clan attacker, java.util.Collection<UUID> absorbedMembers) {
        if (bot == null || getGuildId().isEmpty()) return;
        String guildId = getGuildId();
        String oldKey = clanKey(defender.getName());
        String oldText = data.getString(oldKey + ".text", "");
        String oldVoice = data.getString(oldKey + ".voice", "");
        String attackerName = attacker.getName();
        String defenderName = defender.getName();
        Set<String> discordIds = new HashSet<>();
        for (UUID member : absorbedMembers) {
            String id = getLinkedDiscordId(member);
            if (id != null) discordIds.add(id);
        }

        if (!oldText.isEmpty()) {
            JsonObject notice = embed("⚔ 가문 흡수", defenderName + " 가문이 " + attackerName
                    + " 가문에 흡수되었습니다.\n가문원들은 이제 " + attackerName + " 가문 채널을 사용합니다. 이 채널은 기록으로 남습니다.", COLOR_PYLON);
            async(b -> { b.sendMessage(oldText, null, notice, false, null); return null; }, null, null);
        }

        // 흡수한 가문 채널 동기화(2초 뒤)가 끝난 다음에 통화방을 옮깁니다.
        Bukkit.getScheduler().runTaskLater(plugin, () -> {
            String newText = getClanTextChannel(attackerName);
            String newVoice = data.getString(clanKey(attackerName) + ".voice", "");
            if (newVoice.isEmpty() && newText.isEmpty()) return;
            async(b -> {
                int moved = 0;
                for (String userId : discordIds) {
                    if (newVoice.isEmpty() || oldVoice.isEmpty()) break;
                    try {
                        JsonElement state = b.get("/guilds/" + guildId + "/voice-states/" + userId);
                        String current = state.isJsonObject() && state.getAsJsonObject().has("channel_id")
                                && !state.getAsJsonObject().get("channel_id").isJsonNull()
                                ? state.getAsJsonObject().get("channel_id").getAsString() : "";
                        if (!current.equals(oldVoice)) continue;
                        JsonObject body = new JsonObject();
                        body.addProperty("channel_id", newVoice);
                        b.patch("/guilds/" + guildId + "/members/" + userId, body);
                        moved++;
                    } catch (DiscordBot.DiscordException e) {
                        // 통화방에 없으면 404 → 옮길 필요 없음
                        if (e.status != 404) throw e;
                    }
                }
                if (!newText.isEmpty() && !discordIds.isEmpty()) {
                    StringBuilder mentions = new StringBuilder();
                    for (String id : discordIds) mentions.append("<@").append(id).append("> ");
                    JsonObject welcome = embed("🤝 새 가문원 합류", defenderName + " 가문의 가문원들이 " + attackerName + " 가문에 합류했습니다.", COLOR_CLAN);
                    b.sendMessageMentioning(newText, mentions.toString().trim(), welcome, false, discordIds);
                }
                return moved;
            }, moved -> {
                if (moved > 0) plugin.getLogger().info("[디스코드] 흡수된 가문원 " + moved + "명을 " + attackerName + " 통화방으로 옮겼습니다.");
            }, null);
        }, 100L);
    }

    /**
     * 가문이 사라졌을 때 호출합니다.
     * @param deleteChannels true면 디스코드 채널도 지우고, false면 채널은 그대로 두고 관리만 멈춥니다. (흡수·합병)
     */
    public void onClanDeleted(String clanName, boolean deleteChannels) {
        BukkitTask pendingSync = pendingSyncs.remove(clanName.toLowerCase());
        if (pendingSync != null) pendingSync.cancel();
        String key = clanKey(clanName);
        String text = data.getString(key + ".text", "");
        String voice = data.getString(key + ".voice", "");
        data.set(key, null);
        saveData();
        if (bot == null || !deleteChannels) return;
        async(b -> {
            for (String id : new String[]{text, voice}) {
                if (id.isEmpty()) continue;
                try {
                    b.delete("/channels/" + id);
                } catch (DiscordBot.DiscordException e) {
                    if (e.status != 404) throw e;
                }
            }
            return null;
        }, null, null);
    }

    // ------------------------------------------------------------------
    // 계정 연동
    // ------------------------------------------------------------------

    /** /df discord link <아이디> */
    public void startLink(Player player, String query) {
        if (!isGuildReady() || getGlobalChannelId().isEmpty()) {
            player.sendMessage("§c[디스코드] 아직 서버 관리자가 디스코드 연동을 설정하지 않았습니다.");
            return;
        }
        String guildId = getGuildId();
        String channelId = getGlobalChannelId();
        UUID playerId = player.getUniqueId();
        String playerName = player.getName();
        player.sendMessage("§7[디스코드] 디스코드에서 '" + query + "' 계정을 찾는 중...");

        async(b -> {
            JsonObject member = findMember(b, guildId, query);
            if (member == null) return new String[]{"notfound"};
            JsonObject user = member.getAsJsonObject("user");
            if (user.has("bot") && user.get("bot").getAsBoolean()) return new String[]{"notfound"};
            String discordId = user.get("id").getAsString();
            String discordName = user.get("username").getAsString();

            // 전체 공지 채널을 볼 권한이 없어도 연동할 수 있습니다. 연동하면 봇이 필요한 권한을 줍니다.

            String code = String.format("%06d", random.nextInt(1_000_000));
            try {
                b.sendDirectMessage(discordId, "🌲 **다크포레스트 계정 연동**\n마인크래프트 **" + playerName
                        + "** 계정과 연동하려면 게임에서 아래 명령어를 입력하세요. (5분간 유효)\n```/df discord code " + code + "```"
                        + "\n본인이 요청한 것이 아니라면 이 메시지를 무시하세요.");
            } catch (DiscordBot.DiscordException e) {
                if (e.status == 403 || e.status == 400) return new String[]{"nodm", discordName};
                throw e;
            }
            return new String[]{"ok", discordName, discordId, code};
        }, result -> {
            switch (result[0]) {
                case "notfound" -> {
                    player.sendMessage("§c[디스코드] 디스코드 서버에서 '" + query + "' 계정을 찾을 수 없습니다.");
                    player.sendMessage("§9[디스코드] §7디스코드 사용자명(예: abc123) 또는 숫자로 된 사용자 ID를 입력하세요. 서버에 먼저 들어가 있어야 합니다.");
                }
                case "nodm" -> {
                    player.sendMessage("§c[디스코드] " + result[1] + " 님에게 DM을 보낼 수 없습니다.");
                    player.sendMessage("§9[디스코드] §7디스코드 서버 설정의 '개인정보 보호'에서 다이렉트 메시지를 허용한 뒤 다시 시도하세요.");
                }
                default -> {
                    pendingLinks.put(playerId, new PendingLink(result[2], result[1], result[3], System.currentTimeMillis() + 5 * 60_000L));
                    player.sendMessage("§a[디스코드] " + result[1] + " 님에게 인증코드를 DM으로 보냈습니다.");
                    player.sendMessage("§9[디스코드] §7디스코드 DM을 확인하고 §f/df discord code <6자리 코드>§7 를 입력하세요. (5분간 유효)");
                }
            }
        }, error -> player.sendMessage("§c[디스코드] 계정 확인 실패: " + error));
    }

    private static JsonObject findMember(DiscordBot b, String guildId, String query) throws DiscordBot.DiscordException {
        String q = query.trim();
        if (q.startsWith("@")) q = q.substring(1);
        if (q.matches("\\d{15,21}")) {
            try {
                return b.getMember(guildId, q);
            } catch (DiscordBot.DiscordException e) {
                if (e.status == 404) return null;
                throw e;
            }
        }
        JsonArray results = b.searchMembers(guildId, q);
        JsonObject fallback = null;
        int fallbackCount = 0;
        for (JsonElement el : results) {
            JsonObject member = el.getAsJsonObject();
            JsonObject user = member.getAsJsonObject("user");
            if (user.get("username").getAsString().equalsIgnoreCase(q)) return member;
            String global = user.has("global_name") && !user.get("global_name").isJsonNull() ? user.get("global_name").getAsString() : "";
            String nick = member.has("nick") && !member.get("nick").isJsonNull() ? member.get("nick").getAsString() : "";
            if (global.equalsIgnoreCase(q) || nick.equalsIgnoreCase(q)) {
                fallback = member;
                fallbackCount++;
            }
        }
        // 별명이 겹치면 누군지 확신할 수 없으므로 찾지 못한 것으로 처리합니다.
        return fallbackCount == 1 ? fallback : null;
    }

    /** /df discord code <코드> */
    public void confirmLink(Player player, String code) {
        PendingLink link = pendingLinks.get(player.getUniqueId());
        if (link == null || System.currentTimeMillis() > link.expiresAt()) {
            pendingLinks.remove(player.getUniqueId());
            player.sendMessage("§c[디스코드] 진행 중인 인증이 없거나 시간이 지났습니다. /df discord link <아이디> 부터 다시 해주세요.");
            return;
        }
        if (!link.code().equals(code.trim())) {
            player.sendMessage("§c[디스코드] 인증코드가 맞지 않습니다.");
            return;
        }
        pendingLinks.remove(player.getUniqueId());

        // 같은 디스코드 계정이 다른 마크 계정에 연동돼 있으면 그쪽을 해제합니다.
        UUID previous = findPlayerByDiscordId(link.discordId());
        if (previous != null && !previous.equals(player.getUniqueId())) {
            unlink(previous);
        }
        data.set("links." + player.getUniqueId() + ".id", link.discordId());
        data.set("links." + player.getUniqueId() + ".name", link.discordName());
        data.set("links." + player.getUniqueId() + ".minecraft", player.getName());
        saveData();
        player.sendMessage("§a[디스코드] 디스코드 계정 " + link.discordName() + " 과(와) 연동되었습니다!");
        grantBaseAccess(link.discordId());

        Clan clan = plugin.getClanManager().getClanByPlayer(player.getUniqueId());
        if (clan != null) {
            player.sendMessage("§9[디스코드] §7가문 " + clan.getName() + " 의 디스코드 채널에 곧 들어갈 수 있게 됩니다.");
            scheduleClanSync(clan.getName());
        }
    }

    /**
     * 연동된 사람에게 전체 공지 채널(보기·기록 읽기)과 가문 카테고리(보기) 권한을 줍니다.
     * 가문 전용 채널은 가문 동기화(syncClan)가 따로 맞춥니다.
     */
    public void grantBaseAccess(String discordUserId) {
        String globalChannel = getGlobalChannelId();
        String category = getCategoryId();
        if (bot == null || (globalChannel.isEmpty() && category.isEmpty())) return;
        async(b -> {
            for (String channelId : new String[]{globalChannel, category}) {
                if (channelId.isEmpty()) continue;
                try {
                    b.setPermissionOverwrite(channelId, discordUserId, 1, DiscordBot.PERM_VIEW_CHANNEL | DiscordBot.PERM_READ_HISTORY, 0);
                } catch (DiscordBot.DiscordException e) {
                    if (e.status != 404 && e.status != 400) throw e; // 서버를 나간 사람 등
                }
            }
            return null;
        }, null, null);
    }

    /** 연동 해제 시 봇이 준 전체 공지·카테고리 권한을 거둡니다. */
    public void revokeBaseAccess(String discordUserId) {
        String globalChannel = getGlobalChannelId();
        String category = getCategoryId();
        if (bot == null) return;
        async(b -> {
            for (String channelId : new String[]{globalChannel, category}) {
                if (channelId.isEmpty()) continue;
                try {
                    b.deletePermissionOverwrite(channelId, discordUserId);
                } catch (DiscordBot.DiscordException e) {
                    if (e.status != 404) throw e;
                }
            }
            return null;
        }, null, null);
    }

    public void unlink(UUID playerId) {
        String discordId = getLinkedDiscordId(playerId);
        if (discordId == null) return;
        data.set("links." + playerId, null);
        // 같은 디스코드 계정이 다른 마크 계정에 다시 연동되는 경우(confirmLink)에는 바로 다시 권한을 줍니다.
        revokeBaseAccess(discordId);
        saveData();
        Clan clan = plugin.getClanManager().getClanByPlayer(playerId);
        if (clan != null) scheduleClanSync(clan.getName());
    }

    // ------------------------------------------------------------------
    // 부활
    // ------------------------------------------------------------------

    public void onMemberRevived(UUID playerId) {
        reviveAnnounced.remove(playerId);
        Clan clan = plugin.getClanManager().getClanByPlayer(playerId);
        String name = Bukkit.getOfflinePlayer(playerId).getName();
        team(clan, TeamAlert.MEMBER_REVIVE, Mention.NONE, playerId, "💚 팀원 부활", "**" + name + "** 님이 부활했습니다.", COLOR_REVIVE);
    }

    private void checkRevives() {
        if (!plugin.getGameConfigManager().getConfig().getBoolean("death-timer.enabled", true)) return;
        long banMillis = TimeUnit.MINUTES.toMillis(plugin.getGameConfigManager().getConfig().getInt("death-timer.time", 60));
        long now = System.currentTimeMillis();
        Map<UUID, Long> dead = plugin.getPlayerDeathManager().getDeadPlayers();
        reviveAnnounced.retainAll(dead.keySet());
        List<UUID> ready = new ArrayList<>();
        for (Map.Entry<UUID, Long> entry : dead.entrySet()) {
            if (!reviveAnnounced.contains(entry.getKey()) && now - entry.getValue() >= banMillis) ready.add(entry.getKey());
        }
        for (UUID id : ready) {
            reviveAnnounced.add(id);
            Clan clan = plugin.getClanManager().getClanByPlayer(id);
            String name = Bukkit.getOfflinePlayer(id).getName();
            team(clan, TeamAlert.MEMBER_REVIVE, Mention.NONE, id, "💚 팀원 부활",
                    "**" + name + "** 님의 부활 대기가 끝났습니다. 이제 접속할 수 있습니다.", COLOR_REVIVE);
        }
    }
}
