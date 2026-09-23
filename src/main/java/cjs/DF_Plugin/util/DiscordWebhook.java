package cjs.DF_Plugin.util;

import cjs.DF_Plugin.DF_Main;
import org.bukkit.Bukkit;

import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;

public class DiscordWebhook {

    private static String WEBHOOK_URL = null;

    private DiscordWebhook() {
        // Private constructor to prevent instantiation
    }

    public static void sendMessage(String message) {
        if (WEBHOOK_URL == null) {
            WEBHOOK_URL = DF_Main.getInstance().getConfig().getString("integrations.discord-webhook-url");
            if (WEBHOOK_URL == null || WEBHOOK_URL.isEmpty()) {
                DF_Main.getInstance().getLogger().warning("Discord webhook URL is not configured. Messages will not be sent to Discord.");
                return;
            }
        }

        boolean alertsEnabled = DF_Main.getInstance().getConfig().getBoolean("integrations.discord-pylon-alerts-enabled", false);
        if (!alertsEnabled) {
            return;
        }

        Bukkit.getScheduler().runTaskAsynchronously(DF_Main.getInstance(), () -> {
            try {
                URL url = new URL(WEBHOOK_URL);
                HttpURLConnection connection = (HttpURLConnection) url.openConnection();
                connection.setRequestMethod("POST");
                connection.setRequestProperty("Content-Type", "application/json");
                connection.setDoOutput(true);

                String jsonPayload = "{"content": "" + message.replace(""", """) + ""}";

                try (OutputStream os = connection.getOutputStream()) {
                    byte[] input = jsonPayload.getBytes(StandardCharsets.UTF_8);
                    os.write(input, 0, input.length);
                }

                int responseCode = connection.getResponseCode();
                if (responseCode != HttpURLConnection.HTTP_NO_CONTENT && responseCode != HttpURLConnection.HTTP_OK) {
                    DF_Main.getInstance().getLogger().warning("Failed to send Discord message. Response code: " + responseCode);
                }
            } catch (Exception e) {
                DF_Main.getInstance().getLogger().severe("Error sending Discord message: " + e.getMessage());
                e.printStackTrace();
            }
        });
    }
}
