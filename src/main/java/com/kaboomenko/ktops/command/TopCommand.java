package com.kaboomenko.ktops.command;

import com.kaboomenko.ktops.KTopsPlugin;
import com.kaboomenko.ktops.config.Messages;
import com.kaboomenko.ktops.config.Settings;
import com.kaboomenko.ktops.data.PlayerRecord;
import com.kaboomenko.ktops.decor.Decor;
import com.kaboomenko.ktops.decor.DecorText;
import com.kaboomenko.ktops.top.Snapshot;
import com.kaboomenko.ktops.top.TopEntry;
import com.kaboomenko.ktops.top.TopType;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.JoinConfiguration;
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder;
import net.kyori.adventure.text.minimessage.tag.resolver.TagResolver;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabExecutor;
import org.bukkit.entity.Player;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** /baltop, /killtop, /onlinetop [страница]. Страницы кэшируются по версии топа. */
public final class TopCommand implements TabExecutor {

    private final KTopsPlugin plugin;
    private final TopType type;
    private final Map<Integer, Component> pageCache = new HashMap<>();
    private long cachedVersion = -1L;
    private long cachedDecorVersion = -1L;

    public TopCommand(KTopsPlugin plugin, TopType type) {
        this.plugin = plugin;
        this.type = type;
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        Messages messages = plugin.messages();
        Settings settings = plugin.settings();
        if (!enabled(settings)) {
            messages.send(sender, type == TopType.BALANCE && settings.balanceEnabled ? "top.balance-unavailable" : "top.disabled");
            return true;
        }
        int page = 1;
        if (args.length > 0) {
            try {
                page = Integer.parseInt(args[0]);
            } catch (NumberFormatException e) {
                messages.send(sender, "top.invalid-page");
                return true;
            }
        }
        Snapshot snapshot = plugin.topManager().snapshot(type);
        int total = Math.min(snapshot.size(), settings.commandDepth());
        if (total == 0) {
            messages.send(sender, "top.empty");
            return true;
        }
        int pages = (total + settings.pageSize - 1) / settings.pageSize;
        if (page < 1 || page > pages) {
            messages.send(sender, "top.no-page",
                    Placeholder.unparsed("page", Integer.toString(page)),
                    Placeholder.unparsed("pages", Integer.toString(pages)));
            return true;
        }
        boolean useDecor = DecorText.uses(messages.raw("top.line"));
        long decorVersion = useDecor ? plugin.decor().version() : 0L;
        if (snapshot.version() != cachedVersion || decorVersion != cachedDecorVersion) {
            pageCache.clear();
            cachedVersion = snapshot.version();
        }
        int finalPage = page;
        Component body = pageCache.computeIfAbsent(page, p -> buildPage(snapshot, finalPage, pages, settings, messages));
        // После сборки: getNow мог сам поднять версию, прочитав онлайн-игроков этой страницы
        cachedDecorVersion = useDecor ? plugin.decor().version() : 0L;
        sender.sendMessage(body);

        if (settings.showYourPlace && sender instanceof Player player) {
            int place = plugin.topManager().placeOf(type, player.getUniqueId());
            PlayerRecord record = plugin.topManager().get(player.getUniqueId());
            if (place > 0 && record != null) {
                messages.send(sender, "top.your-place",
                        Placeholder.unparsed("place", Integer.toString(place)),
                        Placeholder.parsed("value", plugin.formatter().format(type, type.value(record))));
            } else {
                messages.send(sender, "top.not-ranked");
            }
        }
        return true;
    }

    private boolean enabled(Settings settings) {
        return switch (type) {
            case BALANCE -> settings.balanceEnabled && plugin.balanceCollector().isAvailable();
            case KILLS -> settings.killsEnabled;
            case PLAYTIME -> settings.playtimeEnabled;
        };
    }

    private Component buildPage(Snapshot snapshot, int page, int pages, Settings settings, Messages messages) {
        TagResolver top = Placeholder.component("top", messages.title(type));
        List<Component> lines = new ArrayList<>(settings.pageSize + 2);
        lines.add(messages.get("top.header", top,
                Placeholder.unparsed("page", Integer.toString(page)),
                Placeholder.unparsed("pages", Integer.toString(pages))));
        int start = (page - 1) * settings.pageSize;
        int end = Math.min(snapshot.size(), Math.min(start + settings.pageSize, settings.commandDepth()));
        // Онлайн-игроки читаются сразу; офлайн, которых ещё нет в кэше, догрузятся к следующему вызову
        boolean useDecor = DecorText.uses(messages.raw("top.line"));
        for (int i = start; i < end; i++) {
            TopEntry entry = snapshot.entries().get(i);
            Decor decor = useDecor ? plugin.decor().getNow(entry.uuid()) : Decor.EMPTY;
            lines.add(messages.get("top.line", top,
                    Placeholder.unparsed("place", Integer.toString(entry.place())),
                    DecorText.resolver(decor, entry.name(), settings.decorDisplayFormat),
                    Placeholder.parsed("value", plugin.formatter().format(type, entry.value()))));
        }
        if (page < pages) {
            lines.add(messages.get("top.footer", top,
                    Placeholder.unparsed("command", type.command()),
                    Placeholder.unparsed("next", Integer.toString(page + 1))));
        }
        return Component.join(JoinConfiguration.newlines(), lines);
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command command, String alias, String[] args) {
        if (args.length != 1) {
            return List.of();
        }
        Settings settings = plugin.settings();
        int total = Math.min(plugin.topManager().snapshot(type).size(), settings.commandDepth());
        int pages = Math.max(1, (total + settings.pageSize - 1) / settings.pageSize);
        List<String> out = new ArrayList<>(pages);
        for (int i = 1; i <= pages; i++) {
            String s = Integer.toString(i);
            if (s.startsWith(args[0])) {
                out.add(s);
            }
        }
        return out;
    }
}
