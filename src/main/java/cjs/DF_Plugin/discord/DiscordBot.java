package cjs.DF_Plugin.discord;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonNull;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;

/**
 * 디스코드 봇 REST API 클라이언트 (게이트웨이 접속 없이 HTTP 요청만 사용).
 * 모든 메서드는 블로킹이므로 반드시 비동기 스레드에서 호출하세요.
 */
public class DiscordBot {

    private static final String API = "https://discord.com/api/v10";

    public static final long PERM_ADMINISTRATOR = 1L << 3;
    public static final long PERM_VIEW_CHANNEL = 1L << 10;
    public static final long PERM_SEND_MESSAGES = 1L << 11;
    public static final long PERM_READ_HISTORY = 1L << 16;
    public static final long PERM_CONNECT = 1L << 20;
    public static final long PERM_SPEAK = 1L << 21;

    /** 가문원에게 줄 채팅방·통화방 권한 */
    public static final long MEMBER_ALLOW = PERM_VIEW_CHANNEL | PERM_SEND_MESSAGES | PERM_READ_HISTORY | PERM_CONNECT | PERM_SPEAK;

    public static final int TYPE_TEXT = 0;
    public static final int TYPE_VOICE = 2;
    public static final int TYPE_CATEGORY = 4;

    /** 디스코드가 실패 응답을 줬을 때 */
    public static class DiscordException extends Exception {
        public final int status;
        public DiscordException(int status, String message) {
            super(status + " " + message);
            this.status = status;
        }
    }

    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(8)).build();
    private final String token;

    public DiscordBot(String token) {
        this.token = token;
    }

    public JsonElement get(String path) throws DiscordException {
        return request("GET", path, null);
    }

    public JsonElement post(String path, JsonElement body) throws DiscordException {
        return request("POST", path, body);
    }

    public JsonElement put(String path, JsonElement body) throws DiscordException {
        return request("PUT", path, body);
    }

    public JsonElement patch(String path, JsonElement body) throws DiscordException {
        return request("PATCH", path, body);
    }

    public JsonElement delete(String path) throws DiscordException {
        return request("DELETE", path, null);
    }

    private JsonElement request(String method, String path, JsonElement body) throws DiscordException {
        for (int attempt = 0; attempt < 4; attempt++) {
            HttpRequest.Builder builder = HttpRequest.newBuilder(URI.create(API + path))
                    .timeout(Duration.ofSeconds(10))
                    .header("Authorization", "Bot " + token)
                    .header("User-Agent", "DiscordBot (https://papermc.io, 1.0) DarkForest");
            if (body != null) {
                builder.header("Content-Type", "application/json");
                builder.method(method, HttpRequest.BodyPublishers.ofString(body.toString(), StandardCharsets.UTF_8));
            } else if (method.equals("PUT") || method.equals("POST") || method.equals("PATCH")) {
                builder.header("Content-Type", "application/json");
                builder.method(method, HttpRequest.BodyPublishers.ofString("{}", StandardCharsets.UTF_8));
            } else {
                builder.method(method, HttpRequest.BodyPublishers.noBody());
            }

            HttpResponse<String> response;
            try {
                response = http.send(builder.build(), HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new DiscordException(-1, "중단됨");
            } catch (Exception e) {
                throw new DiscordException(-1, "디스코드에 연결할 수 없음: " + e.getMessage());
            }

            int status = response.statusCode();
            if (status == 429) {
                long waitMillis = 1500;
                try {
                    JsonObject obj = JsonParser.parseString(response.body()).getAsJsonObject();
                    waitMillis = (long) (obj.get("retry_after").getAsDouble() * 1000) + 100;
                } catch (Exception ignored) { }
                try {
                    Thread.sleep(Math.min(waitMillis, 15_000L));
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    throw new DiscordException(-1, "중단됨");
                }
                continue;
            }
            if (status >= 300) {
                String message = response.body();
                try {
                    JsonObject obj = JsonParser.parseString(message).getAsJsonObject();
                    if (obj.has("message")) message = obj.get("message").getAsString();
                } catch (Exception ignored) { }
                throw new DiscordException(status, message);
            }
            String text = response.body();
            if (text == null || text.isBlank()) return JsonNull.INSTANCE;
            return JsonParser.parseString(text);
        }
        throw new DiscordException(429, "요청이 너무 많습니다");
    }

    // ------------------------------------------------------------------
    // 편의 메서드
    // ------------------------------------------------------------------

    public JsonObject getSelf() throws DiscordException {
        return get("/users/@me").getAsJsonObject();
    }

    public JsonArray getGuilds() throws DiscordException {
        return get("/users/@me/guilds").getAsJsonArray();
    }

    public JsonArray getChannels(String guildId) throws DiscordException {
        return get("/guilds/" + guildId + "/channels").getAsJsonArray();
    }

    public JsonObject getChannel(String channelId) throws DiscordException {
        return get("/channels/" + channelId).getAsJsonObject();
    }

    /** 채널에 메시지를 보냅니다. mention이 있으면 내용에 넣고 해당 멘션만 허용합니다. */
    public void sendMessage(String channelId, String content, JsonObject embed, boolean allowEveryone, String mentionUserId) throws DiscordException {
        sendMessageMentioning(channelId, content, embed, allowEveryone, mentionUserId == null ? java.util.List.of() : java.util.List.of(mentionUserId));
    }

    /** 여러 사람을 멘션(알림)할 수 있는 버전 */
    public void sendMessageMentioning(String channelId, String content, JsonObject embed, boolean allowEveryone, java.util.Collection<String> mentionUserIds) throws DiscordException {
        JsonObject body = new JsonObject();
        if (content != null && !content.isEmpty()) body.addProperty("content", content);
        if (embed != null) {
            JsonArray embeds = new JsonArray();
            embeds.add(embed);
            body.add("embeds", embeds);
        }
        JsonObject allowed = new JsonObject();
        JsonArray parse = new JsonArray();
        if (allowEveryone) parse.add("everyone");
        allowed.add("parse", parse);
        if (!mentionUserIds.isEmpty()) {
            JsonArray users = new JsonArray();
            mentionUserIds.forEach(users::add);
            allowed.add("users", users);
        }
        body.add("allowed_mentions", allowed);
        post("/channels/" + channelId + "/messages", body);
    }

    public JsonObject createChannel(String guildId, String name, int type, String parentId, JsonArray overwrites) throws DiscordException {
        JsonObject body = new JsonObject();
        body.addProperty("name", name);
        body.addProperty("type", type);
        if (parentId != null) body.addProperty("parent_id", parentId);
        if (overwrites != null) body.add("permission_overwrites", overwrites);
        return post("/guilds/" + guildId + "/channels", body).getAsJsonObject();
    }

    /** type: 0 = 역할, 1 = 멤버 */
    public void setPermissionOverwrite(String channelId, String targetId, int type, long allow, long deny) throws DiscordException {
        JsonObject body = new JsonObject();
        body.addProperty("type", type);
        body.addProperty("allow", Long.toString(allow));
        body.addProperty("deny", Long.toString(deny));
        put("/channels/" + channelId + "/permissions/" + targetId, body);
    }

    public void deletePermissionOverwrite(String channelId, String targetId) throws DiscordException {
        delete("/channels/" + channelId + "/permissions/" + targetId);
    }

    public JsonObject getMember(String guildId, String userId) throws DiscordException {
        return get("/guilds/" + guildId + "/members/" + userId).getAsJsonObject();
    }

    public JsonArray searchMembers(String guildId, String query) throws DiscordException {
        return get("/guilds/" + guildId + "/members/search?limit=10&query=" + java.net.URLEncoder.encode(query, StandardCharsets.UTF_8)).getAsJsonArray();
    }

    /** 개인 메시지(DM)를 보냅니다. */
    public void sendDirectMessage(String userId, String content) throws DiscordException {
        JsonObject body = new JsonObject();
        body.addProperty("recipient_id", userId);
        String channelId = post("/users/@me/channels", body).getAsJsonObject().get("id").getAsString();
        JsonObject message = new JsonObject();
        message.addProperty("content", content);
        post("/channels/" + channelId + "/messages", message);
    }

    /**
     * 멤버가 채널에서 가진 권한을 계산합니다. (서버 소유자·관리자·역할·채널 권한 덮어쓰기 반영)
     */
    public long computePermissions(String guildId, JsonObject member, JsonObject channel) throws DiscordException {
        JsonObject guild = get("/guilds/" + guildId).getAsJsonObject();
        String userId = member.getAsJsonObject("user").get("id").getAsString();
        if (userId.equals(guild.get("owner_id").getAsString())) return -1L;

        JsonArray roles = get("/guilds/" + guildId + "/roles").getAsJsonArray();
        java.util.Set<String> memberRoles = new java.util.HashSet<>();
        member.getAsJsonArray("roles").forEach(r -> memberRoles.add(r.getAsString()));

        long perms = 0;
        for (JsonElement el : roles) {
            JsonObject role = el.getAsJsonObject();
            String id = role.get("id").getAsString();
            if (id.equals(guildId) || memberRoles.contains(id)) {
                perms |= Long.parseLong(role.get("permissions").getAsString());
            }
        }
        if ((perms & PERM_ADMINISTRATOR) != 0) return -1L;

        JsonArray overwrites = channel.has("permission_overwrites") ? channel.getAsJsonArray("permission_overwrites") : new JsonArray();
        long roleAllow = 0, roleDeny = 0;
        for (JsonElement el : overwrites) {
            JsonObject ow = el.getAsJsonObject();
            String id = ow.get("id").getAsString();
            long allow = Long.parseLong(ow.get("allow").getAsString());
            long deny = Long.parseLong(ow.get("deny").getAsString());
            if (id.equals(guildId)) {
                perms &= ~deny;
                perms |= allow;
            } else if (memberRoles.contains(id)) {
                roleAllow |= allow;
                roleDeny |= deny;
            }
        }
        perms &= ~roleDeny;
        perms |= roleAllow;
        for (JsonElement el : overwrites) {
            JsonObject ow = el.getAsJsonObject();
            if (ow.get("id").getAsString().equals(userId)) {
                perms &= ~Long.parseLong(ow.get("deny").getAsString());
                perms |= Long.parseLong(ow.get("allow").getAsString());
            }
        }
        return perms;
    }

    public static boolean has(long perms, long flag) {
        return perms == -1L || (perms & flag) == flag;
    }
}
