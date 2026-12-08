package cjs.DF_Plugin.upgrade.specialability.impl;

import cjs.DF_Plugin.DF_Main;
import cjs.DF_Plugin.upgrade.specialability.ISpecialAbility;
import org.bukkit.Bukkit;
import org.bukkit.NamespacedKey;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeInstance;
import org.bukkit.attribute.AttributeModifier;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.inventory.EquipmentSlotGroup;
import org.bukkit.inventory.ItemStack;
import org.bukkit.scheduler.BukkitRunnable;
import org.bukkit.scheduler.BukkitTask;

import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 10강 흉갑 능력 "보호막".
 *
 * 피해를 받지 않고 있으면 흡수 체력(노란 하트)이 2초마다 반 칸씩 차올라 최대 1줄(20, 하트 10칸)까지 늘어납니다.
 * 흡수 체력은 바닐라처럼 일반 체력보다 먼저 피해를 받아 줄어듭니다.
 * 피해를 받으면(흡수 체력이 막아낸 피해 포함) 30초 동안은 다시 차오르지 않습니다.
 *
 * (예전: 피해를 통째로 무효화하는 보호막 스택 4개)
 */
public class PassiveAbsorptionAbility implements ISpecialAbility, Listener {

    private static final String PATH = "upgrade.special-abilities.passive_absorption.details.";
    private static final NamespacedKey MAX_ABSORPTION_KEY = new NamespacedKey(DF_Main.getInstance(), "shield_max_absorption");

    // 프로필용·등록용 인스턴스가 따로 만들어지므로 상태는 공유합니다.
    private static final Map<UUID, BukkitTask> ACTIVE_TASKS = new ConcurrentHashMap<>();
    private static final Map<UUID, Long> LAST_DAMAGED = new ConcurrentHashMap<>();
    private static final Map<UUID, Long> LAST_GAIN = new ConcurrentHashMap<>();

    private final DF_Main plugin = DF_Main.getInstance();

    @Override
    public String getInternalName() {
        return "passive_absorption";
    }

    @Override
    public String getDisplayName() {
        return "§6보호막";
    }

    @Override
    public String getDescription() {
        return "§7피해를 받지 않으면 흡수 체력이 서서히 차올라 최대 1줄까지 늘어납니다.";
    }

    @Override
    public double getCooldown() {
        return 0.0;
    }

    @Override
    public int getMaxCharges() {
        return 0;
    }

    @Override
    public boolean showInActionBar() {
        return false; // 흡수 체력(노란 하트)으로 바로 보이므로 액션바에는 표시하지 않습니다.
    }

    @Override
    public void onEquip(Player player, ItemStack item) {
        UUID playerUUID = player.getUniqueId();
        if (ACTIVE_TASKS.containsKey(playerUUID)) return;

        plugin.getSpecialAbilityManager().setChargeVisibility(player, this, false);
        applyMaxAbsorption(player);

        BukkitTask task = new BukkitRunnable() {
            @Override
            public void run() {
                Player current = Bukkit.getPlayer(playerUUID);
                if (current == null || !current.isOnline()) {
                    cancel();
                    ACTIVE_TASKS.remove(playerUUID);
                    return;
                }
                if (current.isDead()) return;

                FileConfiguration config = plugin.getGameConfigManager().getConfig();
                double cap = config.getDouble(PATH + "max-absorption", 20.0);
                double regenAmount = config.getDouble(PATH + "regen-amount", 1.0); // 1.0 = 하트 반 칸
                long regenIntervalMillis = (long) (config.getDouble(PATH + "regen-interval-seconds", 2.0) * 1000);
                long delayMillis = (long) (config.getDouble(PATH + "regen-delay-seconds", 30.0) * 1000);

                Long lastDamaged = LAST_DAMAGED.get(playerUUID);
                if (lastDamaged != null && System.currentTimeMillis() - lastDamaged < delayMillis) return;

                applyMaxAbsorption(current); // 설정 변경 반영
                double absorption = current.getAbsorptionAmount();
                if (absorption >= cap) return; // 이미 가득 (황금사과 등으로 더 높으면 건드리지 않음)

                long now = System.currentTimeMillis();
                Long lastGain = LAST_GAIN.get(playerUUID);
                if (lastGain != null && now - lastGain < regenIntervalMillis) return;
                LAST_GAIN.put(playerUUID, now);

                double next = Math.min(cap, absorption + regenAmount); // 2초마다 하트 반 칸
                current.setAbsorptionAmount(next);
                if (next >= cap) {
                    current.getWorld().playSound(current.getLocation(), Sound.BLOCK_AMETHYST_BLOCK_CHIME, 0.6f, 1.6f);
                    current.getWorld().spawnParticle(Particle.WAX_ON, current.getLocation().add(0, 1, 0), 12, 0.4, 0.6, 0.4, 0.05);
                }
            }
        }.runTaskTimer(plugin, 5L, 5L);
        ACTIVE_TASKS.put(playerUUID, task);
    }

    @Override
    public void onCleanup(Player player) {
        BukkitTask task = ACTIVE_TASKS.remove(player.getUniqueId());
        if (task != null) task.cancel();
        LAST_DAMAGED.remove(player.getUniqueId());
        LAST_GAIN.remove(player.getUniqueId());
        plugin.getSpecialAbilityManager().setChargeVisibility(player, this, false);

        // 보호막으로 늘려 둔 최대 흡수량을 되돌리고, 넘치는 흡수 체력은 잘라냅니다.
        AttributeInstance maxAbsorption = player.getAttribute(Attribute.MAX_ABSORPTION);
        if (maxAbsorption != null) {
            maxAbsorption.removeModifier(MAX_ABSORPTION_KEY);
            if (player.getAbsorptionAmount() > maxAbsorption.getValue()) {
                player.setAbsorptionAmount(maxAbsorption.getValue());
            }
        }
    }

    /** 흡수 체력이 cap까지 찰 수 있도록 최대 흡수량 속성을 늘립니다. */
    private void applyMaxAbsorption(Player player) {
        AttributeInstance maxAbsorption = player.getAttribute(Attribute.MAX_ABSORPTION);
        if (maxAbsorption == null) return;
        double cap = plugin.getGameConfigManager().getConfig().getDouble(PATH + "max-absorption", 20.0);
        AttributeModifier existing = maxAbsorption.getModifier(MAX_ABSORPTION_KEY);
        if (existing != null && existing.getAmount() == cap) return;
        if (existing != null) maxAbsorption.removeModifier(MAX_ABSORPTION_KEY);
        maxAbsorption.addTransientModifier(new AttributeModifier(MAX_ABSORPTION_KEY, cap, AttributeModifier.Operation.ADD_NUMBER, EquipmentSlotGroup.ANY));
    }

    /** 쉴드 브레이커 등으로 보호막을 깨뜨립니다: 흡수 체력을 없애고 재생 대기를 다시 시작합니다. */
    public static void breakShield(Player player) {
        player.setAbsorptionAmount(0);
        if (ACTIVE_TASKS.containsKey(player.getUniqueId())) {
            LAST_DAMAGED.put(player.getUniqueId(), System.currentTimeMillis());
        }
    }

    /** 피해를 받으면 재생을 잠시 멈춥니다. 피해 흡수 자체는 바닐라 흡수 체력이 처리합니다. */
    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onPlayerDamage(EntityDamageEvent event) {
        if (!(event.getEntity() instanceof Player player)) return;
        if (!ACTIVE_TASKS.containsKey(player.getUniqueId())) return;
        // 흡수 체력이 피해를 전부 막아 실제 체력이 안 깎여도(최종 피해 0) 피해를 받은 것으로 봅니다.
        if (event.getDamage() <= 0) return;
        LAST_DAMAGED.put(player.getUniqueId(), System.currentTimeMillis());
    }
}
