package com.kaboomenko.ktops;

import com.kaboomenko.ktops.collect.BalanceCollector;
import com.kaboomenko.ktops.collect.ImportTask;
import com.kaboomenko.ktops.collect.KillTracker;
import com.kaboomenko.ktops.collect.OnlineTicker;
import com.kaboomenko.ktops.collect.PlayerListener;
import com.kaboomenko.ktops.collect.PlaytimeTracker;
import com.kaboomenko.ktops.command.AdminCommand;
import com.kaboomenko.ktops.command.TopCommand;
import com.kaboomenko.ktops.config.Messages;
import com.kaboomenko.ktops.config.Settings;
import com.kaboomenko.ktops.data.PlayerRecord;
import com.kaboomenko.ktops.data.RowSnapshot;
import com.kaboomenko.ktops.data.SqliteStorage;
import com.kaboomenko.ktops.decor.DecorCache;
import com.kaboomenko.ktops.display.DisplayRegistry;
import com.kaboomenko.ktops.display.DisplayUpdater;
import com.kaboomenko.ktops.display.HeadCache;
import com.kaboomenko.ktops.display.StandPresets;
import com.kaboomenko.ktops.hook.LuckPermsHook;
import com.kaboomenko.ktops.hook.PlaceholderApiHook;
import com.kaboomenko.ktops.top.TopManager;
import com.kaboomenko.ktops.top.Snapshot;
import com.kaboomenko.ktops.top.TopEntry;
import com.kaboomenko.ktops.top.TopPlaceholders;
import com.kaboomenko.ktops.top.TopType;
import com.kaboomenko.ktops.top.ValueFormatter;
import org.bukkit.NamespacedKey;
import org.bukkit.command.PluginCommand;
import org.bukkit.entity.Player;
import org.bukkit.plugin.IllegalPluginAccessException;
import org.bukkit.plugin.PluginManager;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.scheduler.BukkitScheduler;
import org.bukkit.scheduler.BukkitTask;

import java.io.File;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

public final class KTopsPlugin extends JavaPlugin {

    private NamespacedKey markerKey;
    private volatile Settings settings;
    private Messages messages;
    private SqliteStorage storage;
    private TopManager topManager;
    private ValueFormatter formatter;
    private BalanceCollector balanceCollector;
    private PlaytimeTracker playtimeTracker;
    private KillTracker killTracker;
    private OnlineTicker onlineTicker;
    private PlayerListener playerListener;
    private ImportTask importTask;
    private HeadCache headCache;
    private StandPresets standPresets;
    private DisplayRegistry displayRegistry;
    private DisplayUpdater displayUpdater;
    private final DecorCache decor = new DecorCache();
    private TopPlaceholders topPlaceholders;
    private long nextPlaceholderRefresh;
    private final List<BukkitTask> tasks = new ArrayList<>();

    @Override
    public void onEnable() {
        saveDefaultConfig();
        markerKey = new NamespacedKey(this, "display");
        settings = Settings.load(getConfig());
        logSettingsWarnings();
        messages = Messages.load(this);

        storage = new SqliteStorage(getSLF4JLogger(), new File(getDataFolder(), "data.db"));
        List<PlayerRecord> loaded;
        try {
            storage.open();
            loaded = storage.loadAll();
        } catch (Exception e) {
            getSLF4JLogger().error("Не удалось открыть базу данных — плагин отключён", e);
            storage.close();
            storage = null;
            getServer().getPluginManager().disablePlugin(this);
            return;
        }

        topManager = new TopManager(settings.commandDepth(), settings.hideZeroValues, settings.excludedNames, settings.excludedUuids);
        topManager.loadAll(loaded);
        getSLF4JLogger().info("Загружено записей игроков: {}", loaded.size());

        balanceCollector = new BalanceCollector(this);
        formatter = new ValueFormatter(settings, balanceCollector::economy);
        playtimeTracker = new PlaytimeTracker(this);
        killTracker = new KillTracker(this);
        onlineTicker = new OnlineTicker(this);
        playerListener = new PlayerListener(this);
        importTask = new ImportTask(this);
        headCache = new HeadCache(this);
        standPresets = StandPresets.load(this);
        displayRegistry = new DisplayRegistry(this);
        displayUpdater = new DisplayUpdater(this);

        PluginManager pm = getServer().getPluginManager();
        pm.registerEvents(playerListener, this);
        pm.registerEvents(killTracker, this);
        pm.registerEvents(balanceCollector, this);
        pm.registerEvents(displayRegistry, this);
        balanceCollector.hookEconomy();

        registerCommand("baltop", new TopCommand(this, TopType.BALANCE));
        registerCommand("killtop", new TopCommand(this, TopType.KILLS));
        registerCommand("onlinetop", new TopCommand(this, TopType.PLAYTIME));
        registerCommand("ktops", new AdminCommand(this));

        // /reload или горячее включение: игроки уже онлайн
        for (Player player : getServer().getOnlinePlayers()) {
            playerListener.handleJoin(player);
        }

        configureDecor();
        displayRegistry.load();
        displayRegistry.updateDepth();
        displayRegistry.spawnAll();
        // Лямбды читают поля при каждом вызове: после /ktops reload messages и settings заменяются
        topPlaceholders = new TopPlaceholders(topManager, (type, value) -> formatter.format(type, value),
                type -> messages.title(type), () -> messages.raw("top.line"), decor::get,
                () -> settings.decorDisplayFormat, place -> settings.placeColors.color(place),
                this::onlineUuids, settings.placeholderOptions());
        PlaceholderApiHook.register(this);
        startTasks();
        getSLF4JLogger().info("kTops включён");
    }

    @Override
    public void onDisable() {
        stopTasks();
        PlaceholderApiHook.unregister();
        decor.close();
        if (displayRegistry != null) {
            displayRegistry.despawnAll();
        }
        if (topManager != null) {
            long now = System.currentTimeMillis();
            for (Player player : getServer().getOnlinePlayers()) {
                PlayerRecord record = topManager.get(player.getUniqueId());
                if (record == null) {
                    continue;
                }
                playtimeTracker.finish(record, now);
                try {
                    balanceCollector.poll(player, record);
                } catch (Throwable ignored) {
                    // экономика уже могла выключиться
                }
                topManager.touchLastSeen(record, now);
            }
        }
        if (storage != null) {
            if (topManager != null) {
                List<RowSnapshot> rows = topManager.drainDirty();
                if (!rows.isEmpty()) {
                    getSLF4JLogger().info("Сохраняем записей: {}", rows.size());
                    // close() ниже дождётся выполнения; здесь только фиксируем результат в логе.
                    storage.saveAsync(rows).whenComplete((v, error) -> {
                        if (error != null) {
                            getSLF4JLogger().error("Финальное сохранение в SQLite не удалось, {} записей потеряно", rows.size(), error);
                        }
                    });
                }
            }
            storage.close();
            storage = null;
        }
    }

    /** /ktops reload: перечитать конфиги, пересоздать дисплеи, перезапустить задачи. */
    public void reload() {
        reloadConfig();
        settings = Settings.load(getConfig());
        logSettingsWarnings();
        messages = Messages.load(this);
        formatter.reload(settings);
        standPresets = StandPresets.load(this);
        topManager.applySettings(settings.hideZeroValues, settings.excludedNames, settings.excludedUuids);
        headCache.clear();
        balanceCollector.hookEconomy();
        configureDecor();
        // Перечитать displays.yml: сначала убрать сущности, иначе load() очистит реестр и они осиротеют.
        displayRegistry.despawnAll();
        displayRegistry.load();
        displayRegistry.updateDepth();
        displayRegistry.spawnAll();
        displayUpdater.reset();
        topPlaceholders.reload(settings.placeholderOptions());
        long now = System.currentTimeMillis();
        topPlaceholders.refresh(now); // сразу опубликовать новое состояние, не дожидаясь тика
        nextPlaceholderRefresh = now + settings.placeholdersCacheSeconds * 1000L;
        PlaceholderApiHook.register(this); // снимет регистрацию, если placeholders.enabled выключили
        stopTasks();
        startTasks();
    }

    /** Подключить/отключить ранги и титулы (LuckPerms, kDesign) по настройкам. */
    private void configureDecor() {
        if (!settings.decorEnabled) {
            decor.configure(null, settings.decorOptions());
            return;
        }
        if (decor.active()) {
            decor.options(settings.decorOptions());
            return;
        }
        decor.warnings(msg -> getSLF4JLogger().warn(msg));
        DecorCache.Source source = LuckPermsHook.create(this, decor);
        decor.configure(source, settings.decorOptions());
        if (source == null) {
            getSLF4JLogger().info("LuckPerms не найден — ранги и титулы в топах пустые, <display> показывает ник");
        } else {
            getSLF4JLogger().info("Ранги и титулы: префиксы/суффиксы LuckPerms{}",
                    LuckPermsHook.kDesignPresent() ? " (kDesign)" : "");
        }
    }

    /**
     * Кого держать в кэше рангов/титулов: все игроки срезов топов не вытесняются, а игроки на
     * местах, которые показывают голограммы и стенды, ещё и перечитываются раз в refresh-minutes
     * (остальные — только пока их запрашивают плейсхолдеры или /baltop).
     */
    private DecorCache.Pins decorPins() {
        Set<UUID> inTop = new HashSet<>();
        Set<UUID> shown = new HashSet<>();
        for (TopType type : TopType.all()) {
            Snapshot snapshot = topManager.snapshot(type);
            for (TopEntry entry : snapshot.entries()) {
                inTop.add(entry.uuid());
            }
            if (!settings.decorInDisplays) {
                continue;
            }
            for (var display : displayRegistry.byType(type)) {
                for (int place = display.fromPlace(); place <= display.toPlace(); place++) {
                    TopEntry entry = snapshot.entry(place);
                    if (entry == null) {
                        break;
                    }
                    shown.add(entry.uuid());
                }
            }
        }
        return new DecorCache.Pins(shown, inTop);
    }

    /** UUID онлайн-игроков для пересчёта их мест в плейсхолдерах. */
    private Collection<UUID> onlineUuids() {
        Collection<? extends Player> players = getServer().getOnlinePlayers();
        List<UUID> out = new ArrayList<>(players.size());
        for (Player player : players) {
            out.add(player.getUniqueId());
        }
        return out;
    }

    private void logSettingsWarnings() {
        for (String warning : settings.warnings) {
            getSLF4JLogger().warn("config.yml: {}", warning);
        }
    }

    private void startTasks() {
        BukkitScheduler scheduler = getServer().getScheduler();
        tasks.add(scheduler.runTaskTimer(this, this::tick, 1L, 1L));
        tasks.add(scheduler.runTaskTimer(this, displayUpdater::tick, settings.refreshTicks, settings.refreshTicks));
        long saveTicks = settings.saveIntervalSeconds * 20L;
        tasks.add(scheduler.runTaskTimer(this, this::flushDirty, saveTicks, saveTicks));
    }

    private void stopTasks() {
        for (BukkitTask task : tasks) {
            task.cancel();
        }
        tasks.clear();
    }

    /** Одна задача на тик: батчи онлайна, оффлайн-скан балансов, головы, импорт, кэш плейсхолдеров. */
    private void tick() {
        long now = System.currentTimeMillis();
        onlineTicker.tick(now);
        balanceCollector.tickOffline(now);
        headCache.tick(now);
        importTask.tick();
        decor.tick(now, this::decorPins);
        if (now >= nextPlaceholderRefresh) {
            nextPlaceholderRefresh = now + settings.placeholdersCacheSeconds * 1000L;
            topPlaceholders.refresh(now);
        }
    }

    private void flushDirty() {
        List<RowSnapshot> rows = topManager.drainDirty();
        if (rows.isEmpty()) {
            return;
        }
        storage.saveAsync(rows).whenComplete((v, error) -> {
            if (error != null) {
                if (!isEnabled()) {
                    getSLF4JLogger().error("Ошибка сохранения в SQLite при выключении, {} записей потеряно", rows.size(), error);
                    return;
                }
                getSLF4JLogger().error("Ошибка сохранения в SQLite, записи будут повторены", error);
                try {
                    getServer().getScheduler().runTask(this, () -> topManager.requeueDirty(rows));
                } catch (IllegalPluginAccessException ignored) {
                    // плагин выключился между проверкой и планированием
                }
            }
        });
    }

    private void registerCommand(String name, org.bukkit.command.TabExecutor executor) {
        PluginCommand command = getCommand(name);
        if (command == null) {
            getSLF4JLogger().error("Команда {} не объявлена в plugin.yml", name);
            return;
        }
        command.setExecutor(executor);
        command.setTabCompleter(executor);
    }

    // ---- доступ к компонентам ----

    public NamespacedKey markerKey() { return markerKey; }
    public Settings settings() { return settings; }
    public Messages messages() { return messages; }
    public SqliteStorage storage() { return storage; }
    public TopManager topManager() { return topManager; }
    public ValueFormatter formatter() { return formatter; }
    public BalanceCollector balanceCollector() { return balanceCollector; }
    public PlaytimeTracker playtimeTracker() { return playtimeTracker; }
    public KillTracker killTracker() { return killTracker; }
    public OnlineTicker onlineTicker() { return onlineTicker; }
    public ImportTask importTask() { return importTask; }
    public HeadCache headCache() { return headCache; }
    public StandPresets standPresets() { return standPresets; }
    public DisplayRegistry displayRegistry() { return displayRegistry; }
    public DisplayUpdater displayUpdater() { return displayUpdater; }
    public TopPlaceholders topPlaceholders() { return topPlaceholders; }
    public DecorCache decor() { return decor; }
}
