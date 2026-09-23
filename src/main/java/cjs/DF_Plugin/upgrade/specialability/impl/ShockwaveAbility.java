package cjs.DF_Plugin.upgrade.specialability.impl;

import cjs.DF_Plugin.DF_Main;
import cjs.DF_Plugin.upgrade.specialability.ISpecialAbility;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.block.Block;
import org.bukkit.entity.Entity;
import org.bukkit.entity.FallingBlock;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.event.player.PlayerSwapHandItemsEvent;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.util.Vector;

import java.util.ArrayList;
import java.util.List;

public class ShockwaveAbility implements ISpecialAbility {

    @Override
    public String getInternalName() {
        return "shockwave";
    }

    @Override
    public String getDisplayName() {
        return "충격파";
    }

    @Override
    public String getDescription() {
        return "§7전방으로 충격파를 발산하여 블록을 날리고 적에게 구속 효과를 부여합니다.";
    }

    @Override
    public int getCooldown() {
        return 15;
    }

    @Override
    public void onSwapHand(PlayerSwapHandItemsEvent event, Player player) {
        if (DF_Main.getInstance().getSpecialAbilityManager().isOnCooldown(player, this)) {
            return;
        }

        event.setCancelled(true);
        DF_Main.getInstance().getSpecialAbilityManager().setCooldown(player, this);

        Location eyeLocation = player.getEyeLocation();
        Vector direction = eyeLocation.getDirection();
        player.getWorld().playSound(eyeLocation, Sound.ENTITY_WARDEN_SONIC_BOOM, 1.0f, 1.0f);

        // 부채꼴 범위 내 엔티티 및 블록 감지
        List<Entity> affectedEntities = new ArrayList<>();
        List<Block> affectedBlocks = new ArrayList<>();
        double range = 15.0;
        double angle = 60.0; // 부채꼴 각도

        for (double i = 0; i < range; i += 0.5) {
            for (double j = -angle / 2; j <= angle / 2; j += 5) {
                Vector rotatedDirection = direction.clone().rotateAroundY(Math.toRadians(j));
                Location checkLoc = eyeLocation.clone().add(rotatedDirection.multiply(i));

                // 파티클 생성
                player.getWorld().spawnParticle(Particle.SONIC_BOOM, checkLoc, 1, 0, 0, 0, 0);

                // 블록 감지
                Block block = checkLoc.getBlock();
                if (!block.isPassable() && !block.isLiquid() && block.getType() != Material.BEDROCK && block.getType() != Material.BARRIER) {
                    if (!affectedBlocks.contains(block)) {
                        affectedBlocks.add(block);
                    }
                }

                // 엔티티 감지
                for (Entity entity : player.getWorld().getNearbyEntities(checkLoc, 1, 1, 1)) {
                    if (entity instanceof LivingEntity && !entity.equals(player) && !affectedEntities.contains(entity)) {
                        affectedEntities.add(entity);
                    }
                }
            }
        }

        // 블록 날리기
        for (Block block : affectedBlocks) {
            if (Math.random() < 0.3) { // 30% 확률로 블록 날리기
                FallingBlock fallingBlock = player.getWorld().spawnFallingBlock(block.getLocation(), block.getBlockData());
                block.setType(Material.AIR);
                Vector knockbackDir = fallingBlock.getLocation().toVector().subtract(eyeLocation.toVector()).normalize().setY(0.5);
                fallingBlock.setVelocity(knockbackDir.multiply(1.2));
            }
        }

        // 플레이어 날리기 및 효과 적용
        for (Entity entity : affectedEntities) {
            LivingEntity livingEntity = (LivingEntity) entity;
            Vector knockbackDir = livingEntity.getLocation().toVector().subtract(eyeLocation.toVector()).normalize().setY(0.5);
            livingEntity.setVelocity(knockbackDir.multiply(2.0));
            livingEntity.addPotionEffect(new PotionEffect(PotionEffectType.SLOWNESS, 40, 2)); // 구속 3 (Slowness 3)
        }
    }
}