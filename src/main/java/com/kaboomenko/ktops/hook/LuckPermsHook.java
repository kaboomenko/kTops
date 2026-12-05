package com.kaboomenko.ktops.hook;

import com.kaboomenko.ktops.decor.DecorCache;
import net.luckperms.api.LuckPerms;
import net.luckperms.api.cacheddata.CachedDataManager;
import net.luckperms.api.cacheddata.CachedMetaData;
import net.luckperms.api.event.EventSubscription;
import net.luckperms.api.event.user.UserDataRecalculateEvent;
import net.luckperms.api.model.user.User;
import org.bukkit.Bukkit;
import org.bukkit.plugin.Plugin;
import org.bukkit.plugin.RegisteredServiceProvider;

import java.util.UUID;
import java.util.concurrent.CompletableFuture;

/**
 * Ранги и титулы из kDesign. kDesign записывает ранг в префикс LuckPerms, а титул — в суффикс
 * (MiniMessage с цветами и градиентами, либо токен kLocalization), поэтому читаем их через
 * LuckPerms: так видны и офлайн-игроки, и изменения сразу после команд kDesign.
 * Без kDesign работают обычные префиксы/суффиксы LuckPerms.
 */
public final class LuckPermsHook {

    private LuckPermsHook() {
    }

    /** Источник для {@link DecorCache} или null, если LuckPerms не установлен. Главный поток. */
    public static DecorCache.Source create(Plugin plugin, DecorCache cache) {
        Plugin lp = Bukkit.getPluginManager().getPlugin("LuckPerms");
        if (lp == null || !lp.isEnabled()) {
            return null;
        }
        try {
            return Impl.create(plugin, cache);
        } catch (Throwable t) {
            plugin.getSLF4JLogger().warn("Не удалось подключиться к LuckPerms — ранги и титулы недоступны", t);
            return null;
        }
    }

    /** Есть ли kDesign (только для сообщения в логе и /ktops info). */
    public static boolean kDesignPresent() {
        Plugin kd = Bukkit.getPluginManager().getPlugin("kDesign");
        return kd != null && kd.isEnabled();
    }

    /** Отдельный класс: классы net.luckperms.* грузятся только при наличии LuckPerms. */
    private static final class Impl implements DecorCache.Source {
        private final LuckPerms luckPerms;
        private final EventSubscription<UserDataRecalculateEvent> subscription;

        private Impl(LuckPerms luckPerms, EventSubscription<UserDataRecalculateEvent> subscription) {
            this.luckPerms = luckPerms;
            this.subscription = subscription;
        }

        static Impl create(Plugin plugin, DecorCache cache) {
            RegisteredServiceProvider<LuckPerms> provider = Bukkit.getServicesManager().getRegistration(LuckPerms.class);
            if (provider == null) {
                return null;
            }
            LuckPerms lp = provider.getProvider();
            // Событие приходит при любом пересчёте данных игрока, в том числе после команд kDesign
            // и смены группы. Здесь (поток LuckPerms) только ставим отслеживаемого игрока в очередь:
            // данные прочитаются в главном потоке, в порядке изменений.
            EventSubscription<UserDataRecalculateEvent> sub = lp.getEventBus().subscribe(plugin,
                    UserDataRecalculateEvent.class,
                    event -> cache.accept(event.getUser().getUniqueId()));
            return new Impl(lp, sub);
        }

        @Override
        public DecorCache.Meta loaded(UUID uuid) {
            User user = luckPerms.getUserManager().getUser(uuid);
            return user == null ? null : meta(user.getCachedData());
        }

        @Override
        public CompletableFuture<DecorCache.Meta> load(UUID uuid) {
            return luckPerms.getUserManager().loadUser(uuid).thenApply(user -> meta(user.getCachedData()));
        }

        @Override
        public void close() {
            subscription.close();
        }

        private static DecorCache.Meta meta(CachedDataManager data) {
            CachedMetaData meta = data.getMetaData();
            return new DecorCache.Meta(meta.getPrefix(), meta.getSuffix());
        }
    }
}
