package com.kaboomenko.ktops.display;

import com.kaboomenko.ktops.KTopsPlugin;
import com.kaboomenko.ktops.config.Settings;
import com.kaboomenko.ktops.decor.Decor;
import com.kaboomenko.ktops.decor.DecorCache;
import com.kaboomenko.ktops.decor.DecorText;
import com.kaboomenko.ktops.top.Snapshot;
import com.kaboomenko.ktops.top.TopEntry;
import com.kaboomenko.ktops.top.TopType;
import com.kaboomenko.ktops.top.ValueFormatter;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.JoinConfiguration;
import net.kyori.adventure.text.minimessage.MiniMessage;
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder;
import net.kyori.adventure.text.minimessage.tag.resolver.TagResolver;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.TextDisplay;

import java.util.ArrayList;
import java.util.List;

/** Голограмма — один TextDisplay на место или диапазон мест. Текст пересылается только при изменении. */
public final class HologramDisplay extends AbstractDisplay {

    public static final String KIND = "hologram";

    private final int from;
    private final int to;
    private TextDisplay entity;
    private String lastSignature;

    public HologramDisplay(KTopsPlugin plugin, String name, TopType type, String world, double x, double y, double z,
                           int from, int to) {
        super(plugin, name, type, world, x, y, z, 0.0F);
        this.from = Math.max(1, Math.min(from, to));
        this.to = Math.max(from, to);
    }

    @Override
    public String kind() {
        return KIND;
    }

    @Override
    public int fromPlace() {
        return from;
    }

    @Override
    public int toPlace() {
        return to;
    }

    @Override
    public boolean isSpawned() {
        return entity != null && entity.isValid();
    }

    @Override
    public void spawn(World w) {
        despawn();
        Location loc = new Location(w, x, y, z);
        Settings.TextStyle style = plugin.settings().hologramStyle;
        entity = w.spawn(loc, TextDisplay.class, e -> {
            DisplayStyles.applyText(e, style, plugin.markerKey());
            e.text(Component.empty());
        });
        plugin.displayRegistry().own(entity);
        lastSignature = null;
        render(currentSnapshot());
    }

    @Override
    public void despawn() {
        if (entity != null) {
            plugin.displayRegistry().disown(entity);
            if (entity.isValid()) {
                entity.remove();
            }
            entity = null;
        }
        lastSignature = null;
    }

    @Override
    public void onUnloaded() {
        if (entity != null) {
            plugin.displayRegistry().disown(entity);
        }
        entity = null;
        lastSignature = null;
    }

    @Override
    public void render(Snapshot snapshot) {
        if (!isSpawned()) {
            return;
        }
        ValueFormatter formatter = plugin.formatter();
        DecorCache decorCache = plugin.decor();
        boolean useDecor = plugin.settings().decorInDisplays && decorCache.active();
        int count = to - from + 1;
        String[] names = new String[count];
        String[] values = new String[count];
        Decor[] decors = new Decor[count];
        StringBuilder signature = new StringBuilder(count * 24);
        for (int i = 0; i < count; i++) {
            TopEntry entry = snapshot.entry(from + i);
            if (entry == null) {
                signature.append('\u0001');
            } else {
                names[i] = entry.name();
                values[i] = formatter.format(type, entry.value());
                decors[i] = useDecor ? decorCache.getNow(entry.uuid()) : Decor.EMPTY;
                signature.append(entry.name()).append('\u0000').append(values[i])
                        .append('\u0000').append(decors[i].stamp());
            }
            signature.append('\n');
        }
        String sig = signature.toString();
        if (sig.equals(lastSignature)) {
            return;
        }
        lastSignature = sig;
        entity.text(build(names, values, decors));
    }

    private Component build(String[] names, String[] values, Decor[] decors) {
        String displayFormat = plugin.settings().decorDisplayFormat;
        Settings.TextFormat format = plugin.settings().hologramFormat(type, from == to);
        MiniMessage mm = plugin.messages().mini();
        TagResolver top = Placeholder.component("top", plugin.messages().title(type));
        List<Component> lines = new ArrayList<>(format.header().size() + names.length + format.footer().size());
        for (String line : format.header()) {
            lines.add(mm.deserialize(line, top));
        }
        for (int i = 0; i < names.length; i++) {
            TagResolver place = Placeholder.unparsed("place", Integer.toString(from + i));
            if (names[i] == null) {
                lines.add(mm.deserialize(format.emptyLine(), top, place));
            } else {
                lines.add(mm.deserialize(format.line(), top, place,
                        DecorText.resolver(decors[i], names[i], displayFormat),
                        Placeholder.parsed("value", values[i])));
            }
        }
        for (String line : format.footer()) {
            lines.add(mm.deserialize(line, top));
        }
        return Component.join(JoinConfiguration.newlines(), lines);
    }

    @Override
    protected void saveExtra(ConfigurationSection section) {
        section.set("from", from);
        section.set("to", to);
    }
}
