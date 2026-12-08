package cjs.DF_Plugin.events.game.settings;

import cjs.DF_Plugin.DF_Main;
import org.bukkit.configuration.file.FileConfiguration;

import java.io.File;

public class GameConfigManager {
    private final DF_Main plugin;
    private FileConfiguration config;

    public GameConfigManager(DF_Main plugin) {
        this.plugin = plugin;
        reloadConfig();
    }

    public void reloadConfig() {
        plugin.reloadConfig();
        this.config = plugin.getConfig();

        // 기본값 설정 및 파일에 없는 항목 추가
        config.options().copyDefaults(true);
        // Replace the legacy sea-level restriction with an adjustable, inclusive Y limit.
        config.set("pylon.installation.require-below-sea-level", null);
        // 구버전 균열 보상 목록(reward-weapons)은 reward-items로 대체되었습니다.
        config.set("events.rift.reward-weapons", null);
        // 원거리 무기 패치는 삭제되었습니다 (쇠뇌 속도는 레이저 샷이 담당).
        config.set("ranged-patch", null);
        config.addDefault("pylon.installation.max-height", 96);
        plugin.saveConfig();
    }

    public FileConfiguration getConfig() {
        return config;
    }

    public void save() {
        plugin.saveConfig();
    }

    public void resetToDefaults() {
        File configFile = new File(plugin.getDataFolder(), "config.yml");
        if (configFile.exists()) {
            if (!configFile.delete()) {
                plugin.getLogger().warning("[설정] config.yml 파일을 삭제할 수 없습니다. 수동으로 삭제 후 재시작해주세요.");
                return;
            }
        }
        plugin.saveDefaultConfig();
        reloadConfig();
    }
}