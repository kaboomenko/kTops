package com.kaboomenko.ktops.display;

import com.kaboomenko.ktops.KTopsPlugin;
import com.kaboomenko.ktops.top.TopType;
import org.bukkit.Bukkit;
import org.bukkit.Chunk;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.ArmorStand;
import org.bukkit.entity.Entity;
import org.bukkit.entity.TextDisplay;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.player.PlayerArmorStandManipulateEvent;
import org.bukkit.event.player.PlayerInteractAtEntityEvent;
import org.bukkit.event.world.EntitiesLoadEvent;
import org.bukkit.event.world.EntitiesUnloadEvent;
import org.bukkit.event.world.WorldLoadEvent;
import org.bukkit.event.world.WorldUnloadEvent;

import org.bukkit.configuration.InvalidConfigurationException;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Реестр дисплеев: displays.yml, индекс по чанкам, создание/удаление сущностей
 * при загрузке/выгрузке чанков, защита сущностей от игроков.
 */
public final class DisplayRegistry implements Listener {

    private static final String FILE = "displays.yml";

    private final KTopsPlugin plugin;
    private final File file;
    private final Map<String, AbstractDisplay> displays = new LinkedHashMap<>();
    private final Map<ChunkKey, List<AbstractDisplay>> byChunk = new HashMap<>();
    private final Map<TopType, List<AbstractDisplay>> byType = new EnumMap<>(TopType.class);
    private final Set<UUID> owned = new HashSet<>();

    public DisplayRegistry(KTopsPlugin plugin) {
        this.plugin = plugin;
        this.file = new File(plugin.getDataFolder(), FILE);
        for (TopType type : TopType.all()) {
            byType.put(type, new ArrayList<>());
        }
    }

    // ---------- загрузка / сохранение ----------

    public void load() {
        displays.clear();
        byChunk.clear();
        byType.values().forEach(List::clear);
        if (!file.exists()) {
            return;
        }
        YamlConfiguration config = new YamlConfiguration();
        try {
            config.load(file);
        } catch (IOException | InvalidConfigurationException e) {
            // Не затирать битый файл пустым реестром при следующем save(): сохраняем копию.
            File backup = new File(file.getParentFile(), FILE + ".broken");
            try {
                Files.copy(file.toPath(), backup.toPath(), StandardCopyOption.REPLACE_EXISTING);
            } catch (IOException copyError) {
                plugin.getSLF4JLogger().error("Не удалось сохранить копию повреждённого displays.yml", copyError);
            }
            plugin.getSLF4JLogger().error("displays.yml повреждён и не загружен (копия: {}). Исправьте файл и выполните /ktops reload",
                    backup.getName(), e);
            return;
        }
        loadSection(config.getConfigurationSection("holograms"), true);
        loadSection(config.getConfigurationSection("stands"), false);
        plugin.getSLF4JLogger().info("Загружено дисплеев: {}", displays.size());
    }

    private void loadSection(ConfigurationSection section, boolean holograms) {
        if (section == null) {
            return;
        }
        for (String name : section.getKeys(false)) {
            ConfigurationSection s = section.getConfigurationSection(name);
            if (s == null) {
                continue;
            }
            TopType type = TopType.parse(s.getString("type"));
            String world = s.getString("world");
            if (type == null || world == null) {
                plugin.getSLF4JLogger().warn("displays.yml: пропущен дисплей '{}' (нет type/world)", name);
                continue;
            }
            double x = s.getDouble("x");
            double y = s.getDouble("y");
            double z = s.getDouble("z");
            AbstractDisplay display;
            if (holograms) {
                display = new HologramDisplay(plugin, name, type, world, x, y, z, s.getInt("from", 1), s.getInt("to", 1));
            } else {
                display = new StandDisplay(plugin, name, type, world, x, y, z, (float) s.getDouble("yaw"), s.getInt("place", 1));
            }
            register(display);
        }
    }

    public void save() {
        YamlConfiguration config = new YamlConfiguration();
        for (AbstractDisplay d : displays.values()) {
            String section = d.kind().equals(HologramDisplay.KIND) ? "holograms" : "stands";
            d.save(config.createSection(section + "." + d.name()));
        }
        try {
            config.save(file);
        } catch (IOException e) {
            plugin.getSLF4JLogger().error("Не удалось сохранить displays.yml", e);
        }
    }

    // ---------- реестр ----------

    private void register(AbstractDisplay d) {
        displays.put(d.name().toLowerCase(Locale.ROOT), d);
        byType.get(d.type()).add(d);
        byChunk.computeIfAbsent(d.chunkKey(), k -> new ArrayList<>(2)).add(d);
    }

    private void unregister(AbstractDisplay d) {
        displays.remove(d.name().toLowerCase(Locale.ROOT));
        byType.get(d.type()).remove(d);
        List<AbstractDisplay> list = byChunk.get(d.chunkKey());
        if (list != null) {
            list.remove(d);
            if (list.isEmpty()) {
                byChunk.remove(d.chunkKey());
            }
        }
    }

    public AbstractDisplay get(String name) {
        return displays.get(name.toLowerCase(Locale.ROOT));
    }

    public Collection<AbstractDisplay> all() {
        return Collections.unmodifiableCollection(displays.values());
    }

    public List<AbstractDisplay> byType(TopType type) {
        return byType.get(type);
    }

    public int count(String kind) {
        int n = 0;
        for (AbstractDisplay d : displays.values()) {
            if (d.kind().equals(kind)) {
                n++;
            }
        }
        return n;
    }

    public boolean add(AbstractDisplay d) {
        if (displays.containsKey(d.name().toLowerCase(Locale.ROOT))) {
            return false;
        }
        register(d);
        updateDepth();
        spawnIfLoaded(d);
        save();
        return true;
    }

    public boolean remove(String name) {
        AbstractDisplay d = get(name);
        if (d == null) {
            return false;
        }
        d.despawn();
        unregister(d);
        updateDepth();
        save();
        return true;
    }

    public void move(AbstractDisplay d, Location loc) {
        d.despawn();
        unregister(d);
        d.setLocation(loc);
        register(d);
        spawnIfLoaded(d);
        save();
    }

    /** Максимальное место, которое показывает какой-либо дисплей этого типа. */
    public int maxPlace(TopType type) {
        int max = 0;
        for (AbstractDisplay d : byType.get(type)) {
            max = Math.max(max, d.toPlace());
        }
        return max;
    }

    /** Глубина снапшота = max(нужно командам, нужно дисплеям). */
    public void updateDepth() {
        int commandDepth = plugin.settings().commandDepth();
        for (TopType type : TopType.all()) {
            plugin.topManager().setDepth(type, Math.max(commandDepth, maxPlace(type)));
        }
    }

    // ---------- сущности ----------

    void own(Entity entity) {
        owned.add(entity.getUniqueId());
    }

    void disown(Entity entity) {
        owned.remove(entity.getUniqueId());
    }

    private boolean isMarked(Entity entity) {
        return DisplayStyles.isMarked(entity, plugin.markerKey());
    }

    public void spawnIfLoaded(AbstractDisplay d) {
        if (d.isSpawned()) {
            return;
        }
        World w = Bukkit.getWorld(d.world());
        if (w == null) {
            return;
        }
        int cx = ((int) Math.floor(d.x())) >> 4;
        int cz = ((int) Math.floor(d.z())) >> 4;
        if (!w.isChunkLoaded(cx, cz)) {
            return;
        }
        Chunk chunk = w.getChunkAt(cx, cz);
        if (!chunk.isEntitiesLoaded()) {
            return;
        }
        try {
            d.spawn(w);
        } catch (RuntimeException e) {
            plugin.getSLF4JLogger().error("Не удалось создать дисплей '{}'", d.name(), e);
        }
    }

    /** Создать все дисплеи в уже загруженных чанках (при включении плагина). */
    public void spawnAll() {
        cleanupLeftovers();
        for (AbstractDisplay d : displays.values()) {
            spawnIfLoaded(d);
        }
    }

    public void despawnAll() {
        for (AbstractDisplay d : displays.values()) {
            d.despawn();
        }
    }

    /** Пересоздать все сущности (после reload — новые стили/пресеты). */
    public void respawnAll() {
        despawnAll();
        spawnAll();
    }

    /** Проверка «живости» сущностей: если что-то удалили (/kill и т.п.) — пересоздать. */
    public void healAll() {
        for (AbstractDisplay d : displays.values()) {
            if (!d.isSpawned()) {
                spawnIfLoaded(d);
            }
        }
    }

    public void refreshHeads(UUID uuid) {
        for (AbstractDisplay d : displays.values()) {
            if (d instanceof StandDisplay stand && uuid.equals(stand.headUuid())) {
                stand.onHeadLoaded(uuid);
            }
        }
    }

    /**
     * Убрать помеченные сущности, оставшиеся от предыдущего запуска (страховка). Сущности non-persistent,
     * поэтому достаточно проверить загруженные чанки, в которых есть наши дисплеи.
     */
    private void cleanupLeftovers() {
        int removed = 0;
        for (Map.Entry<ChunkKey, List<AbstractDisplay>> entry : byChunk.entrySet()) {
            ChunkKey key = entry.getKey();
            World w = Bukkit.getWorld(key.world());
            if (w == null || entry.getValue().isEmpty()) {
                continue;
            }
            AbstractDisplay any = entry.getValue().get(0);
            int cx = ((int) Math.floor(any.x())) >> 4;
            int cz = ((int) Math.floor(any.z())) >> 4;
            if (!w.isChunkLoaded(cx, cz)) {
                continue;
            }
            Chunk chunk = w.getChunkAt(cx, cz);
            if (!chunk.isEntitiesLoaded()) {
                continue;
            }
            for (Entity e : chunk.getEntities()) {
                if ((e instanceof ArmorStand || e instanceof TextDisplay) && isMarked(e) && !owned.contains(e.getUniqueId())) {
                    e.remove();
                    removed++;
                }
            }
        }
        if (removed > 0) {
            plugin.getSLF4JLogger().info("Удалено устаревших сущностей дисплеев: {}", removed);
        }
    }

    // ---------- события ----------

    @EventHandler
    public void onEntitiesLoad(EntitiesLoadEvent event) {
        for (Entity e : event.getEntities()) {
            if ((e instanceof ArmorStand || e instanceof TextDisplay) && isMarked(e) && !owned.contains(e.getUniqueId())) {
                e.remove();
            }
        }
        List<AbstractDisplay> list = byChunk.get(ChunkKey.of(event.getChunk()));
        if (list == null) {
            return;
        }
        World w = event.getWorld();
        for (AbstractDisplay d : list) {
            if (!d.isSpawned()) {
                try {
                    d.spawn(w);
                } catch (RuntimeException ex) {
                    plugin.getSLF4JLogger().error("Не удалось создать дисплей '{}'", d.name(), ex);
                }
            }
        }
    }

    @EventHandler
    public void onEntitiesUnload(EntitiesUnloadEvent event) {
        List<AbstractDisplay> list = byChunk.get(ChunkKey.of(event.getChunk()));
        if (list == null) {
            return;
        }
        for (AbstractDisplay d : list) {
            d.onUnloaded();
        }
    }

    @EventHandler
    public void onWorldLoad(WorldLoadEvent event) {
        String worldName = event.getWorld().getName();
        for (AbstractDisplay d : displays.values()) {
            if (worldName.equals(d.world())) {
                spawnIfLoaded(d);
            }
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onWorldUnload(WorldUnloadEvent event) {
        String worldName = event.getWorld().getName();
        for (AbstractDisplay d : displays.values()) {
            if (worldName.equals(d.world())) {
                d.onUnloaded();
            }
        }
    }

    @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = true)
    public void onManipulate(PlayerArmorStandManipulateEvent event) {
        if (plugin.settings().stand.protect() && isMarked(event.getRightClicked())) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = true)
    public void onInteract(PlayerInteractAtEntityEvent event) {
        if (plugin.settings().stand.protect() && isMarked(event.getRightClicked())) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = true)
    public void onDamage(EntityDamageEvent event) {
        if (plugin.settings().stand.protect() && isMarked(event.getEntity())) {
            event.setCancelled(true);
        }
    }
}
