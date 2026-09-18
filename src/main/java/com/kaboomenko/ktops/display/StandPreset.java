package com.kaboomenko.ktops.display;

import io.papermc.paper.registry.RegistryAccess;
import io.papermc.paper.registry.RegistryKey;
import org.bukkit.Color;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.entity.ArmorStand;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemFlag;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ArmorMeta;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.inventory.meta.LeatherArmorMeta;
import org.bukkit.inventory.meta.trim.ArmorTrim;
import org.bukkit.inventory.meta.trim.TrimMaterial;
import org.bukkit.inventory.meta.trim.TrimPattern;
import org.bukkit.util.EulerAngle;
import org.slf4j.Logger;

import java.util.Locale;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/** Заранее собранный образ стенда: поза + предметы в слотах (кроме головы — она всегда игрока). */
public record StandPreset(Pose pose, ItemSpec chest, ItemSpec legs, ItemSpec boots, ItemSpec hand, ItemSpec offhand) {

    public record Pose(EulerAngle head, EulerAngle body, EulerAngle leftArm, EulerAngle rightArm,
                       EulerAngle leftLeg, EulerAngle rightLeg) {

        public static final Pose DEFAULT = new Pose(EulerAngle.ZERO, EulerAngle.ZERO, EulerAngle.ZERO,
                EulerAngle.ZERO, EulerAngle.ZERO, EulerAngle.ZERO);

        public static EulerAngle degrees(double x, double y, double z) {
            return new EulerAngle(Math.toRadians(x), Math.toRadians(y), Math.toRadians(z));
        }
    }

    public record ItemSpec(Material material, Color color, String trimPattern, String trimMaterial, boolean glint) {

        public static final ItemSpec NONE = new ItemSpec(null, null, null, null, false);
        private static final Set<String> WARNED_TRIMS = ConcurrentHashMap.newKeySet();

        public ItemStack build(Logger logger) {
            if (material == null || material.isAir()) {
                return null;
            }
            ItemStack item = new ItemStack(material);
            ItemMeta meta = item.getItemMeta();
            if (meta == null) {
                return item;
            }
            if (color != null && meta instanceof LeatherArmorMeta leather) {
                leather.setColor(color);
            }
            if (trimPattern != null && trimMaterial != null && meta instanceof ArmorMeta armor) {
                ArmorTrim trim = resolveTrim(logger);
                if (trim != null) {
                    armor.setTrim(trim);
                }
            }
            if (glint) {
                meta.setEnchantmentGlintOverride(Boolean.TRUE);
            }
            meta.addItemFlags(ItemFlag.HIDE_ATTRIBUTES, ItemFlag.HIDE_ARMOR_TRIM);
            item.setItemMeta(meta);
            return item;
        }

        private ArmorTrim resolveTrim(Logger logger) {
            String key = trimPattern.toLowerCase(Locale.ROOT) + ':' + trimMaterial.toLowerCase(Locale.ROOT);
            try {
                TrimPattern pattern = RegistryAccess.registryAccess().getRegistry(RegistryKey.TRIM_PATTERN)
                        .get(NamespacedKey.minecraft(trimPattern.toLowerCase(Locale.ROOT)));
                TrimMaterial mat = RegistryAccess.registryAccess().getRegistry(RegistryKey.TRIM_MATERIAL)
                        .get(NamespacedKey.minecraft(trimMaterial.toLowerCase(Locale.ROOT)));
                if (pattern == null || mat == null) {
                    if (WARNED_TRIMS.add(key)) {
                        logger.warn("Неизвестный trim '{}' в stands.yml — пропущен", key);
                    }
                    return null;
                }
                return new ArmorTrim(mat, pattern);
            } catch (Throwable t) {
                if (WARNED_TRIMS.add(key)) {
                    logger.warn("Не удалось применить trim '{}': {}", key, t.toString());
                }
                return null;
            }
        }
    }

    public void apply(ArmorStand stand, Logger logger) {
        Pose p = pose == null ? Pose.DEFAULT : pose;
        stand.setHeadPose(p.head());
        stand.setBodyPose(p.body());
        stand.setLeftArmPose(p.leftArm());
        stand.setRightArmPose(p.rightArm());
        stand.setLeftLegPose(p.leftLeg());
        stand.setRightLegPose(p.rightLeg());
        stand.setItem(EquipmentSlot.CHEST, build(chest, logger));
        stand.setItem(EquipmentSlot.LEGS, build(legs, logger));
        stand.setItem(EquipmentSlot.FEET, build(boots, logger));
        stand.setItem(EquipmentSlot.HAND, build(hand, logger));
        stand.setItem(EquipmentSlot.OFF_HAND, build(offhand, logger));
    }

    private static ItemStack build(ItemSpec spec, Logger logger) {
        return spec == null ? null : spec.build(logger);
    }
}
