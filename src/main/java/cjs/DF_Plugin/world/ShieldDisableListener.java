package cjs.DF_Plugin.world;

import cjs.DF_Plugin.DF_Main;
import org.bukkit.Material;
import org.bukkit.Sound;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import io.papermc.paper.event.player.PrePlayerAttackEntityEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.util.Vector;

/**
 * 도끼로 막고 있는 방패를 치면 방패를 무력화합니다. (config: utility.axe-shield-disable-seconds, 0이면 끔)
 * 플러그인이 피해 수치를 다시 계산하면서 바닐라의 방패 무력화가 빠지는 경우가 있어 직접 처리합니다.
 */
public class ShieldDisableListener implements Listener {

    private final DF_Main plugin;

    public ShieldDisableListener(DF_Main plugin) {
        this.plugin = plugin;
    }

    /**
     * 공격하는 순간(피해 계산 전)에 처리합니다.
     * 방패로 완전히 막힌 공격은 피해 이벤트가 오지 않거나 취소된 채로 올 수 있어, 피해 이벤트에 의존하지 않습니다.
     */
    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onAxeAttack(PrePlayerAttackEntityEvent event) {
        if (!event.willAttack()) return;
        if (event.getAttacked() instanceof Player victim) tryDisable(event.getPlayer(), victim);
    }

    /** 피해 이벤트 쪽 (이미 처리됐으면 쿨타임이 걸려 있어 다시 하지 않음) */
    @EventHandler(priority = EventPriority.MONITOR)
    public void onAxeHitShield(EntityDamageByEntityEvent event) {
        if (event.getEntity() instanceof Player victim && event.getDamager() instanceof Player attacker) tryDisable(attacker, victim);
    }

    private void tryDisable(Player attacker, Player victim) {
        // 방패를 든 지 0.25초(5틱)가 지나야 실제로 막습니다. (isBlocking이 버전에 따라 다르게 동작할 수 있어 직접도 확인)
        boolean blocking = victim.isBlocking() || (victim.isHandRaised()
                && victim.getActiveItem().getType() == Material.SHIELD && victim.getHandRaisedTime() >= 5);
        if (!blocking) return;
        if (victim.getCooldown(Material.SHIELD) > 0) return; // 이미 무력화됨

        ItemStack weapon = attacker.getInventory().getItemInMainHand();
        if (!weapon.getType().name().endsWith("_AXE")) return;

        double seconds = plugin.getGameConfigManager().getConfig().getDouble("utility.axe-shield-disable-seconds", 5.0);
        if (seconds <= 0) return;

        // 방패는 앞쪽 공격만 막습니다. 뒤나 옆에서 친 것은 막힌 공격이 아니므로 무력화하지 않습니다.
        Vector facing = victim.getLocation().getDirection().setY(0);
        Vector toAttacker = attacker.getLocation().toVector().subtract(victim.getLocation().toVector()).setY(0);
        if (facing.lengthSquared() < 1e-6 || toAttacker.lengthSquared() < 1e-6) return;
        if (facing.normalize().dot(toAttacker.normalize()) <= 0) return;

        int ticks = (int) Math.round(seconds * 20);
        // 10강 도끼(방패 파괴)처럼 이미 더 긴 무력화가 걸려 있으면 줄이지 않습니다.
        if (victim.getCooldown(Material.SHIELD) < ticks) victim.setCooldown(Material.SHIELD, ticks);
        victim.clearActiveItem(); // 막기 자세를 풉니다.
        victim.getWorld().playSound(victim.getLocation(), Sound.ITEM_SHIELD_BREAK, 1.0f, 0.8f + (float) Math.random() * 0.4f);
    }
}
