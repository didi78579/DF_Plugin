package cjs.DF_Plugin.world;

import cjs.DF_Plugin.DF_Main;
import cjs.DF_Plugin.pylon.clan.Clan;
import cjs.DF_Plugin.util.GameRules;
import cjs.DF_Plugin.util.PluginUtils;
import org.bukkit.*;
import org.bukkit.entity.Player;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.logging.Level;

public class WorldManager {

    private final DF_Main plugin;

    public WorldManager(DF_Main plugin) {
        this.plugin = plugin;
    }

    /**
     * config.yml에 정의된 모든 월드 관련 설정을 불러와 적용합니다.
     */
    public void applyAllWorldSettings() {
        applyGameRules();
        applyWorldBorders();
    }

    /**
     * 모든 월드에 게임 규칙을 적용합니다.
     */
    private void applyGameRules() {
        for (World world : Bukkit.getWorlds()) {
            applyRulesToWorld(world);
        }
    }

    /**
     * 특정 월드에 게임 규칙과 난이도를 적용합니다.
     * @param world 규칙을 적용할 월드
     */
    public void applyRulesToWorld(World world) {
        boolean keepInventory = plugin.getGameConfigManager().getConfig().getBoolean("world.rules.keep-inventory", true);
        boolean locationInfoDisabled = plugin.getGameConfigManager().getConfig().getBoolean("world.rules.location-info-disabled", true);
        boolean phantomDisabled = plugin.getGameConfigManager().getConfig().getBoolean("world.rules.phantom-disabled", true);
        boolean locatorBarDisabled = plugin.getGameConfigManager().getConfig().getBoolean("world.rules.locator-bar-disabled", true);
        Difficulty difficulty;
        String difficultyName = plugin.getGameConfigManager().getConfig().getString("world.rules.difficulty", "HARD").toUpperCase();
        try {
            difficulty = Difficulty.valueOf(difficultyName);
        } catch (IllegalArgumentException e) {
            plugin.getLogger().warning("[월드 관리] Invalid difficulty '" + difficultyName + "' in config.yml. Defaulting to HARD.");
            difficulty = Difficulty.HARD;
        }

        if (GameRules.KEEP_INVENTORY != null) {
            world.setGameRule(GameRules.KEEP_INVENTORY, keepInventory);
        }
        if (GameRules.REDUCED_DEBUG_INFO != null) {
            world.setGameRule(GameRules.REDUCED_DEBUG_INFO, locationInfoDisabled);
        }
        if (GameRules.DO_INSOMNIA != null) {
            world.setGameRule(GameRules.DO_INSOMNIA, !phantomDisabled); // 팬텀 생성 여부 (true: 생성, false: 미생성)
        }
        world.setDifficulty(difficulty);

        if (GameRules.LOCATOR_BAR != null) {
            world.setGameRule(GameRules.LOCATOR_BAR, !locatorBarDisabled);
        }
    }

    /**
     * 월드 보더 크기를 적용합니다.
     */
    private void applyWorldBorders() {
        double overworldSize = plugin.getGameConfigManager().getConfig().getDouble("world.border.overworld-size", 20000);
        boolean endEnabled = plugin.getGameConfigManager().getConfig().getBoolean("world.border.end-enabled", true);
        double endSize = plugin.getGameConfigManager().getConfig().getDouble("world.border.end-size", 1000);

        for (World world : Bukkit.getWorlds()) {
            WorldBorder border = world.getWorldBorder();
            if (world.getEnvironment() == World.Environment.NORMAL) {
                border.setCenter(0, 0);
                border.setSize(overworldSize);
            } else if (world.getEnvironment() == World.Environment.THE_END) {
                border.setCenter(0, 0);
                border.setSize(endEnabled ? endSize : 60000000); // 활성화 시 설정값, 비활성화 시 최대
            }
        }
    }

    /**
     * 가문 이름을 기반으로 안전한 월드 이름을 생성합니다.
     * 한글 등 비 ASCII 문자를 포함한 모든 가문 이름에 대해 고유하고 안전한 ID를 생성합니다.
     * @param clanName 원본 가문 이름
     * @return 해시 처리된 안전한 월드 이름 (e.g., clan_nether_a94a8fe5ccb19ba6)
     */
    private String getSanitizedClanWorldName(String clanName) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-1");
            byte[] hash = digest.digest(clanName.getBytes(StandardCharsets.UTF_8));
            StringBuilder hexString = new StringBuilder(2 * hash.length);
            for (byte b : hash) {
                String hex = Integer.toHexString(0xff & b);
                if (hex.length() == 1) {
                    hexString.append('0');
                }
                hexString.append(hex);
            }
            // 해시의 일부를 사용하여 폴더 이름이 너무 길어지는 것을 방지합니다.
            return "clan_nether_" + hexString.substring(0, 16);
        } catch (NoSuchAlgorithmException e) {
            plugin.getLogger().log(Level.SEVERE, "[월드 관리] SHA-1 알고리즘을 찾을 수 없어, 안전하지 않은 월드 이름으로 대체합니다.", e);
            // SHA-1을 사용할 수 없는 극단적인 경우에 대한 대체 로직
            return "clan_nether_" + clanName.toLowerCase().replaceAll("[^a-z0-9_]", "");
        }
    }

    /**
     * 클랜의 고유한 네더 월드 이름을 반환합니다.
     * @param clan 대상 클랜
     * @return 클랜 네더 월드 이름 (e.g., clan_nether_a94a8fe5ccb19ba6)
     */
    public String getClanNetherWorldName(Clan clan) {
        return getSanitizedClanWorldName(clan.getName());
    }

    /**
     * 지정된 클랜의 네더 월드를 가져오거나, 없으면 새로 생성합니다.
     * @param clan 대상 클랜
     * @return 클랜의 네더 월드
     */
    public World getOrCreateClanNether(Clan clan) {
        String worldName = getSanitizedClanWorldName(clan.getName());
        NamespacedKey worldKey = new NamespacedKey(plugin, worldName);
        World world = Bukkit.getWorld(worldKey);

        if (world == null) {
            plugin.getLogger().info("[월드 관리] 가문 '" + clan.getName() + "'을(를) 위한 지옥 월드를 생성합니다 (월드 ID: " + worldKey + ")");
            WorldCreator wc = new WorldCreator(worldKey);
            wc.environment(World.Environment.NETHER);
            world = wc.createWorld();
            if (world != null) {
                applyRulesToWorld(world);
                plugin.getLogger().info("[월드 관리] 지옥 월드를 성공적으로 생성했습니다: " + world.getName());
            } else {
                plugin.getLogger().severe("[월드 관리] 가문 '" + clan.getName() + "'의 지옥 월드 생성에 실패했습니다.");
            }
        }
        return world;
    }

    /**
     * 엔드 월드를 언로드하고 저장 폴더를 삭제합니다.
     */
    public boolean resetEndWorld() {
        World end = Bukkit.getWorld(NamespacedKey.minecraft("the_end"));
        if (end != null && (end.getEnvironment() != World.Environment.THE_END
                || !Bukkit.unloadWorld(end, false))) {
            plugin.getLogger().warning("[엔드 이벤트] 엔드 월드를 언로드할 수 없어 초기화하지 못했습니다.");
            return false;
        }

        Path container = Bukkit.getWorldContainer().toPath();
        // Paper 26.3 stores dimensions under the primary world's save directory.
        Path modernEnd = container.resolve(Bukkit.getWorlds().getFirst().getName())
                .resolve("dimensions").resolve("minecraft").resolve("the_end");
        Path legacyEnd = container.resolve(Bukkit.getWorlds().getFirst().getName() + "_the_end");
        Path endFolder = Files.exists(modernEnd) ? modernEnd : legacyEnd;
        if (Files.notExists(endFolder)) return true;

        try {
            if (!endFolder.toRealPath().equals(container.toRealPath().resolve(container.relativize(endFolder)).normalize())) {
                throw new IOException("Unexpected End save path: " + endFolder);
            }
            try (var paths = Files.walk(endFolder)) {
                for (Path path : paths.sorted(Comparator.reverseOrder()).toList()) {
                    Files.delete(path);
                }
            }
            plugin.getLogger().info("[엔드 이벤트] 엔드 월드 데이터를 초기화했습니다: " + endFolder);
            return true;
        } catch (IOException | java.io.UncheckedIOException e) {
            plugin.getLogger().log(Level.SEVERE, "[엔드 이벤트] 엔드 월드 데이터 초기화에 실패했습니다.", e);
            return false;
        }
    }

    /**
     * 플레이어를 가문 파일런 또는 서버 스폰 위치로 안전하게 이동시킵니다.
     * @param player 이동시킬 플레이어
     */
    public void teleportPlayerToSafety(Player player) {
        Clan clan = plugin.getClanManager().getClanByPlayer(player.getUniqueId());
        if (clan != null && !clan.getPylonLocations().isEmpty()) {
            String pylonLocStr = clan.getPylonLocations().keySet().stream().findFirst().orElse(null);
            if (pylonLocStr != null) {
                Location pylonLoc = PluginUtils.deserializeLocation(pylonLocStr);
                if (pylonLoc != null && pylonLoc.getWorld() != null
                        && pylonLoc.getWorld().getEnvironment() != World.Environment.THE_END) {
                    Location safeTeleportLoc = pylonLoc.getWorld().getHighestBlockAt(pylonLoc).getLocation().add(0.5, 1.5, 0.5);
                    if (player.teleport(safeTeleportLoc)) {
                        player.sendMessage("§a[귀환] §f안전한 장소(가문 파일런)로 이동했습니다.");
                        return;
                    }
                }
            }
        }
        // 가문 또는 파일런이 없는 경우 오버월드 스폰으로 이동
        World mainWorld = Bukkit.getWorlds().getFirst();
        if (mainWorld != null) {
            player.teleport(mainWorld.getSpawnLocation());
            player.sendMessage("§a[귀환] §f안전한 장소(스폰)로 이동했습니다.");
        } else {
            player.kickPlayer("안전한 귀환 장소를 찾을 수 없습니다. 서버 관리자에게 문의하세요.");
        }
    }
}