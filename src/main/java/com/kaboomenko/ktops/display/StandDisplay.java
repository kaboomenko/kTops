package com.kaboomenko.ktops.display;

import com.kaboomenko.ktops.KTopsPlugin;
import com.kaboomenko.ktops.config.Settings;
import com.kaboomenko.ktops.decor.Decor;
import com.kaboomenko.ktops.decor.DecorText;
import com.kaboomenko.ktops.top.Snapshot;
import com.kaboomenko.ktops.top.TopEntry;
import com.kaboomenko.ktops.top.TopType;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.JoinConfiguration;
import net.kyori.adventure.text.minimessage.MiniMessage;
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder;
import net.kyori.adventure.text.minimessage.tag.resolver.TagResolver;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.ArmorStand;
import org.bukkit.entity.TextDisplay;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

/**
 * Маленький арморстенд с заранее собранным образом (поза + броня по типу топа и месту)
 * и головой игрока, занимающего это место. Не тикает, неуязвим, слоты заблокированы.
 */
public final class StandDisplay extends AbstractDisplay {

    public static final String KIND = "stand";

    private static final EquipmentSlot[] LOCKED_SLOTS = {
            EquipmentSlot.HAND, EquipmentSlot.OFF_HAND, EquipmentSlot.FEET,
            EquipmentSlot.LEGS, EquipmentSlot.CHEST, EquipmentSlot.HEAD
    };

    private final int place;
    private ArmorStand stand;
    private TextDisplay label;
    private UUID headUuid;
    private boolean headSet;
    private boolean headTextured;
    private long nextHeadRetry;
    private String labelSignature;

    public StandDisplay(KTopsPlugin plugin, String name, TopType type, String world, double x, double y, double z,
                        float yaw, int place) {
        super(plugin, name, type, world, x, y, z, yaw);
        this.place = Math.max(1, place);
    }

    @Override
    public String kind() {
        return KIND;
    }

    @Override
    public int fromPlace() {
        return place;
    }

    @Override
    public int toPlace() {
        return place;
    }

    public UUID headUuid() {
        return headUuid;
    }

    @Override
    public boolean isSpawned() {
        if (stand == null || !stand.isValid()) {
            return false;
        }
        // Подпись — отдельная сущность; если её убили (/kill), healAll пересоздаст стенд целиком.
        return !plugin.settings().stand.labelEnabled() || (label != null && label.isValid());
    }

    @Override
    public void spawn(World w) {
        despawn();
        Location loc = new Location(w, x, y, z, yaw, 0.0F);
        StandPreset preset = plugin.standPresets().get(type, place);
        stand = w.spawn(loc, ArmorStand.class, s -> {
            DisplayStyles.markBase(s, plugin.markerKey());
            s.setSmall(true);
            s.setArms(true);
            s.setBasePlate(false);
            s.setGravity(false);
            s.setMarker(false);
            s.setCanTick(false);
            s.setCustomNameVisible(false);
            for (EquipmentSlot slot : LOCKED_SLOTS) {
                for (ArmorStand.LockType lock : ArmorStand.LockType.values()) {
                    s.addEquipmentLock(slot, lock);
                }
            }
            preset.apply(s, plugin.getSLF4JLogger());
        });
        plugin.displayRegistry().own(stand);

        Settings.StandStyle style = plugin.settings().stand;
        if (style.labelEnabled()) {
            Location labelLoc = new Location(w, x, y + style.labelOffset(), z);
            label = w.spawn(labelLoc, TextDisplay.class, e -> {
                DisplayStyles.applyText(e, style.labelStyle(), plugin.markerKey());
                e.text(Component.empty());
            });
            plugin.displayRegistry().own(label);
        }
        headSet = false;
        headUuid = null;
        labelSignature = null;
        render(currentSnapshot());
    }

    @Override
    public void despawn() {
        if (stand != null) {
            plugin.displayRegistry().disown(stand);
            if (stand.isValid()) {
                stand.remove();
            }
            stand = null;
        }
        if (label != null) {
            plugin.displayRegistry().disown(label);
            if (label.isValid()) {
                label.remove();
            }
            label = null;
        }
        headSet = false;
        labelSignature = null;
    }

    @Override
    public void onUnloaded() {
        if (stand != null) {
            plugin.displayRegistry().disown(stand);
        }
        if (label != null) {
            plugin.displayRegistry().disown(label);
        }
        stand = null;
        label = null;
        headSet = false;
        labelSignature = null;
    }

    @Override
    public void render(Snapshot snapshot) {
        if (!isSpawned()) {
            return;
        }
        TopEntry entry = snapshot.entry(place);
        UUID uuid = entry == null ? null : entry.uuid();
        boolean needHead = !headSet
                || !Objects.equals(uuid, headUuid)
                || (uuid != null && !headTextured && headRetryDue(uuid, System.currentTimeMillis()));
        if (needHead) {
            applyHead(entry);
        }
        if (label != null && label.isValid()) {
            String value = entry == null ? null : plugin.formatter().format(type, entry.value());
            Decor decor = entry == null || !plugin.settings().decorInDisplays ? Decor.EMPTY
                    : plugin.decor().getNow(entry.uuid());
            String signature = entry == null ? "\u0001"
                    : entry.name() + '\u0000' + value + '\u0000' + decor.stamp();
            if (!signature.equals(labelSignature)) {
                labelSignature = signature;
                label.text(buildLabel(entry, value, decor));
            }
        }
    }

    private void applyHead(TopEntry entry) {
        ItemStack item;
        if (entry == null) {
            item = new ItemStack(plugin.settings().stand.emptyHead());
            headTextured = true;
            headUuid = null;
        } else {
            HeadCache.Result result = plugin.headCache().head(entry.uuid(), entry.name());
            item = result.item();
            headTextured = result.textured();
            headUuid = entry.uuid();
            if (!headTextured) {
                // Повторить попытку получить скин после кулдауна неудачных запросов.
                nextHeadRetry = System.currentTimeMillis() + plugin.settings().headRetryMinutes * 60_000L;
            }
        }
        headSet = true;
        stand.setItem(EquipmentSlot.HEAD, item);
    }

    private boolean headRetryDue(UUID uuid, long now) {
        HeadCache cache = plugin.headCache();
        return cache.hasTextures(uuid) || (now >= nextHeadRetry && cache.canRetry(uuid, now));
    }

    /** Вызывается периодически независимо от изменений топа: повторить запрос скина после кулдауна. */
    void retryHeadIfDue(long now) {
        if (headSet && headUuid != null && !headTextured && isSpawned() && headRetryDue(headUuid, now)) {
            headSet = false;
            render(currentSnapshot());
        }
    }

    /** Скин игрока на этом месте подгрузился — переставить голову. */
    void onHeadLoaded(UUID uuid) {
        if (isSpawned() && uuid.equals(headUuid)) {
            headSet = false;
            render(currentSnapshot());
        }
    }

    private Component buildLabel(TopEntry entry, String value, Decor decor) {
        Settings.StandStyle style = plugin.settings().stand;
        MiniMessage mm = plugin.messages().mini();
        TagResolver top = Placeholder.component("top", plugin.messages().title(type));
        TagResolver placeTag = Placeholder.unparsed("place", Integer.toString(place));
        List<String> template = entry == null ? style.labelEmptyLines() : style.labelLines();
        List<Component> lines = new ArrayList<>(template.size());
        for (String line : template) {
            if (entry == null) {
                lines.add(mm.deserialize(line, top, placeTag));
            } else {
                lines.add(mm.deserialize(line, top, placeTag,
                        DecorText.resolver(decor, entry.name(), plugin.settings().decorDisplayFormat),
                        Placeholder.parsed("value", value)));
            }
        }
        return Component.join(JoinConfiguration.newlines(), lines);
    }

    @Override
    protected void saveExtra(ConfigurationSection section) {
        section.set("place", place);
    }
}
