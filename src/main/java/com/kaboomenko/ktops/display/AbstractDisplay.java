package com.kaboomenko.ktops.display;

import com.kaboomenko.ktops.KTopsPlugin;
import com.kaboomenko.ktops.top.Snapshot;
import com.kaboomenko.ktops.top.TopType;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.configuration.ConfigurationSection;

/**
 * Дисплей топа, привязанный к точке мира. Сущности не сохраняются в чанк: они создаются заново
 * при загрузке чанка и при старте плагина, а при выгрузке чанка исчезают сами.
 */
public abstract class AbstractDisplay {

    protected final KTopsPlugin plugin;
    protected final String name;
    protected final TopType type;
    protected String world;
    protected double x;
    protected double y;
    protected double z;
    protected float yaw;

    protected AbstractDisplay(KTopsPlugin plugin, String name, TopType type, String world, double x, double y, double z, float yaw) {
        this.plugin = plugin;
        this.name = name;
        this.type = type;
        this.world = world;
        this.x = x;
        this.y = y;
        this.z = z;
        this.yaw = yaw;
    }

    public String name() { return name; }
    public TopType type() { return type; }
    public String world() { return world; }
    public double x() { return x; }
    public double y() { return y; }
    public double z() { return z; }
    public float yaw() { return yaw; }

    /** "hologram" или "stand" — ключ секции в displays.yml и сообщений. */
    public abstract String kind();

    public abstract int fromPlace();

    public abstract int toPlace();

    public abstract boolean isSpawned();

    /** Создать сущности. Чанк должен быть загружен вместе с сущностями. */
    public abstract void spawn(World world);

    /** Удалить сущности из мира. */
    public abstract void despawn();

    /** Чанк выгружен — сущности уже исчезли, сбрасываем ссылки. */
    public abstract void onUnloaded();

    /** Обновить содержимое по срезу топа. Ничего не делает, если ничего не изменилось. */
    public abstract void render(Snapshot snapshot);

    protected abstract void saveExtra(ConfigurationSection section);

    void setLocation(Location loc) {
        this.world = loc.getWorld().getName();
        this.x = loc.getX();
        this.y = loc.getY();
        this.z = loc.getZ();
        this.yaw = loc.getYaw();
    }

    public Location location() {
        World w = Bukkit.getWorld(world);
        return w == null ? null : new Location(w, x, y, z, yaw, 0.0F);
    }

    public ChunkKey chunkKey() {
        return ChunkKey.of(world, x, z);
    }

    public void save(ConfigurationSection section) {
        section.set("type", type.id());
        section.set("world", world);
        section.set("x", x);
        section.set("y", y);
        section.set("z", z);
        section.set("yaw", (double) yaw);
        saveExtra(section);
    }

    protected Snapshot currentSnapshot() {
        return plugin.topManager().snapshot(type);
    }
}
