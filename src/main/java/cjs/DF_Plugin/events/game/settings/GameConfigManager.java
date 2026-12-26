package cjs.DF_Plugin.events.game.settings;

import cjs.DF_Plugin.DF_Main;
import org.bukkit.configuration.file.FileConfiguration;

import java.io.File;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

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
        migrateBalance(config);
        plugin.saveConfig();
    }

    /**
     * 이미 저장된 config.yml의 옛 기본값을 새 기본값으로 한 번만 바꿉니다.
     * 관리자가 직접 바꾼 값은 건드리지 않고, 적용 후에는 config-revision으로 다시 실행되지 않게 합니다.
     */
    static void migrateBalance(FileConfiguration config) {
        if (config.contains("config-revision", true)) return;

        String harpoonDamage = "upgrade.special-abilities.harpoon.details.reference-damage";
        if (config.getDouble(harpoonDamage) == 88.5) config.set(harpoonDamage, 95.6);

        // 균열 보상 활·쇠뇌에 밀어내기 II 추가
        List<String> rewards = new ArrayList<>(config.getStringList("events.rift.reward-items"));
        boolean changed = false;
        for (int i = 0; i < rewards.size(); i++) {
            String entry = rewards.get(i).trim();
            String type = entry.split("\\s+")[0].toUpperCase(Locale.ROOT);
            if ((type.equals("BOW") || type.equals("CROSSBOW")) && !entry.contains("punch:")) {
                rewards.set(i, entry + " punch:2");
                changed = true;
            }
        }
        if (changed) config.set("events.rift.reward-items", rewards);
        config.set("config-revision", 1);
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