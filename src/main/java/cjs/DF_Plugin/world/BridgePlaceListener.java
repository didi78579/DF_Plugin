package cjs.DF_Plugin.world;

import cjs.DF_Plugin.DF_Main;
import org.bukkit.GameMode;
import org.bukkit.block.Block;
import org.bukkit.entity.Entity;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.BlockCanBuildEvent;
import org.bukkit.util.BoundingBox;

/**
 * 텔리브릿지(달리며 점프해서 발밑에 블록 놓기) 고스트 블럭 완화 (config: utility.telly-bridge-fix).
 *
 * 서버는 핑만큼 늦은 위치로 "플레이어가 아직 그 칸에 서 있다"고 판단해,
 * 자기 몸과 겹친다는 이유로 발밑 블록 설치를 거부합니다. 그러면 화면에는 놓였던 블록이 사라집니다.
 * 설치를 막는 것이 블록을 놓는 플레이어 자신뿐이고, 그 블록이 발밑(발 높이 이하)일 때만 허용합니다.
 */
public class BridgePlaceListener implements Listener {

    private final DF_Main plugin;

    public BridgePlaceListener(DF_Main plugin) {
        this.plugin = plugin;
    }

    @EventHandler(priority = EventPriority.HIGH)
    public void onCanBuild(BlockCanBuildEvent event) {
        if (event.isBuildable()) return;
        Player player = event.getPlayer();
        if (player == null || player.getGameMode() == GameMode.SPECTATOR) return;
        if (!plugin.getGameConfigManager().getConfig().getBoolean("utility.telly-bridge-fix", true)) return;

        Block block = event.getBlock();
        // 점프 중 발밑에 놓는 경우만 허용합니다.
        // (발이 블록 바닥보다 위에 떠 있어야 함. 땅에 선 채로 자기 다리·몸통 칸에 놓는 것은 그대로 막음)
        if (player.getLocation().getY() <= block.getY() + 0.05) return;
        // 블록이 설 수 없는 자리(공중에 꽃 등)라서 막힌 경우는 건드리지 않습니다.
        if (!event.getBlockData().isSupported(block)) return;

        BoundingBox box = BoundingBox.of(block);
        // 막는 것이 플레이어 자신뿐인지 확인 (다른 생물이 겹치면 그대로 막음)
        for (Entity entity : block.getWorld().getNearbyEntities(box)) {
            if (entity.equals(player)) continue;
            if (entity instanceof LivingEntity living && !(living instanceof Player p && p.getGameMode() == GameMode.SPECTATOR)) return;
            if (!(entity instanceof LivingEntity) && entity.isValid() && isSolidCollider(entity)) return;
        }
        if (!player.getBoundingBox().overlaps(box)) return; // 자기 몸 때문이 아니면 다른 이유이므로 건드리지 않음

        event.setBuildable(true);
    }

    /** 블록 설치를 막는 엔티티(보트·광산 수레 등) */
    private static boolean isSolidCollider(Entity entity) {
        return entity instanceof org.bukkit.entity.Boat || entity instanceof org.bukkit.entity.Minecart
                || entity instanceof org.bukkit.entity.Shulker;
    }
}
