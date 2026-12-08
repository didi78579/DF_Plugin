package cjs.DF_Plugin.upgrade.specialability.impl;

import cjs.DF_Plugin.DF_Main;
import cjs.DF_Plugin.upgrade.specialability.ISpecialAbility;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.scheduler.BukkitRunnable;

/**
 * 10강 검 능력 "검무": 공격하면 상대의 무적 시간을 없앱니다.
 *
 * 10강 검도 강화 단계에 맞는 공격 속도(공격 쿨타임)를 그대로 가지므로,
 * 드래그 클릭으로 아무리 빨리 눌러도 쿨타임이 덜 찬 공격은 약하게 들어갑니다.
 * 대신 무적 시간 때문에 공격이 씹히지 않아, 쿨타임이 찰 때마다 온전히 피해가 들어갑니다.
 */
public class SwordDanceAbility implements ISpecialAbility {

    @Override
    public String getInternalName() {
        return "sword_dance";
    }

    @Override
    public String getDisplayName() {
        return "§b검무";
    }

    @Override
    public String getDescription() {
        return "§7공격 시 상대의 무적 시간을 무시합니다.";
    }

    @Override
    public double getCooldown() {
        return 0; // 패시브 능력이므로 쿨다운이 없습니다.
    }

    @Override
    public boolean showInActionBar() {
        return false;
    }

    @Override
    public void onDamageByEntity(EntityDamageByEntityEvent event, Player player, ItemStack item) {
        if (!(event.getEntity() instanceof LivingEntity target)) return;
        // 다음 틱에 대상의 무적 시간을 없애, 다음 공격이 무적 시간에 막히지 않게 합니다.
        new BukkitRunnable() {
            @Override
            public void run() {
                if (target.isValid() && !target.isDead()) {
                    target.setNoDamageTicks(0);
                }
            }
        }.runTaskLater(DF_Main.getInstance(), 1L);
    }
}
