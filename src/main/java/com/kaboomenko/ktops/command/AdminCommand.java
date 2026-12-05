package com.kaboomenko.ktops.command;

import com.kaboomenko.ktops.KTopsPlugin;
import com.kaboomenko.ktops.collect.EconomyBridge;
import com.kaboomenko.ktops.config.Messages;
import com.kaboomenko.ktops.display.AbstractDisplay;
import com.kaboomenko.ktops.display.DisplayRegistry;
import com.kaboomenko.ktops.display.HologramDisplay;
import com.kaboomenko.ktops.display.StandDisplay;
import com.kaboomenko.ktops.top.TopType;
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder;
import net.kyori.adventure.text.minimessage.tag.resolver.TagResolver;
import org.bukkit.Location;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabExecutor;
import org.bukkit.entity.Player;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** /ktops — управление голограммами, стендами, импортом и перезагрузкой. */
public final class AdminCommand implements TabExecutor {

    private static final int MAX_PLACE = 100;
    private static final Pattern NAME = Pattern.compile("[A-Za-z0-9_-]{1,32}");
    private static final Pattern RANGE = Pattern.compile("(\\d{1,3})-(\\d{1,3})");
    private static final List<String> ROOT = List.of("reload", "holo", "stand", "import", "refresh", "info", "help");
    private static final List<String> DISPLAY_SUBS = List.of("create", "remove", "list", "tp", "move");

    private final KTopsPlugin plugin;

    public AdminCommand(KTopsPlugin plugin) {
        this.plugin = plugin;
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        Messages m = plugin.messages();
        if (args.length == 0) {
            m.sendList(sender, "admin.help");
            return true;
        }
        switch (args[0].toLowerCase(Locale.ROOT)) {
            case "reload" -> {
                plugin.reload();
                m.send(sender, "admin.reloaded");
            }
            case "holo", "hologram", "holograms" -> handleDisplay(sender, args, true);
            case "stand", "stands", "armorstand" -> handleDisplay(sender, args, false);
            case "import" -> {
                if (!plugin.importTask().start(sender)) {
                    m.send(sender, "admin.import-running");
                } else {
                    m.send(sender, "admin.import-started",
                            Placeholder.unparsed("count", Integer.toString(plugin.importTask().total())),
                            Placeholder.unparsed("batch", Integer.toString(plugin.settings().importBatchPerTick)));
                }
            }
            case "refresh" -> {
                plugin.balanceCollector().forceOfflineScan();
                m.send(sender, "admin.refresh-started");
            }
            case "info" -> sendInfo(sender);
            default -> m.sendList(sender, "admin.help");
        }
        return true;
    }

    private void sendInfo(CommandSender sender) {
        EconomyBridge eco = plugin.balanceCollector().economy();
        String economy = eco == null ? "нет" : eco.name() + (plugin.balanceCollector().isEssentialsHooked() ? " (+EssentialsX events)" : "");
        plugin.messages().sendList(sender, "admin.info",
                Placeholder.unparsed("version", plugin.getPluginMeta().getVersion()),
                Placeholder.unparsed("players", Integer.toString(plugin.topManager().recordCount())),
                Placeholder.unparsed("online", Integer.toString(plugin.onlineTicker().size())),
                Placeholder.unparsed("economy", economy),
                Placeholder.unparsed("holograms", Integer.toString(plugin.displayRegistry().count(HologramDisplay.KIND))),
                Placeholder.unparsed("stands", Integer.toString(plugin.displayRegistry().count(StandDisplay.KIND))),
                Placeholder.unparsed("dirty", Integer.toString(plugin.topManager().dirtyCount())));
        // Отдельным ключом: у обновившихся с 1.1.0 messages.yml без этой строки — её дефолт возьмётся из jar
        plugin.messages().sendList(sender, "admin.info-decor", Placeholder.unparsed("decor", decorStatus()));
    }

    private String decorStatus() {
        if (!plugin.settings().decorEnabled) {
            return "выключено (kdesign.enabled)";
        }
        if (!plugin.decor().active()) {
            return "нет LuckPerms";
        }
        return "LuckPerms" + (com.kaboomenko.ktops.hook.LuckPermsHook.kDesignPresent() ? " + kDesign" : "")
                + ", игроков в кэше: " + plugin.decor().size();
    }

    private void handleDisplay(CommandSender sender, String[] args, boolean hologram) {
        Messages m = plugin.messages();
        DisplayRegistry registry = plugin.displayRegistry();
        if (args.length < 2) {
            m.sendList(sender, "admin.help");
            return;
        }
        String sub = args[1].toLowerCase(Locale.ROOT);
        String kind = hologram ? HologramDisplay.KIND : StandDisplay.KIND;
        switch (sub) {
            case "list" -> {
                List<AbstractDisplay> list = new ArrayList<>();
                for (AbstractDisplay d : registry.all()) {
                    if (d.kind().equals(kind)) {
                        list.add(d);
                    }
                }
                if (list.isEmpty()) {
                    m.send(sender, "admin.list-empty");
                    return;
                }
                sender.sendMessage(m.get("admin.list-header", Placeholder.unparsed("count", Integer.toString(list.size()))));
                for (AbstractDisplay d : list) {
                    sender.sendMessage(m.get("admin.list-line", describe(d)));
                }
            }
            case "create", "add" -> {
                if (!(sender instanceof Player player)) {
                    m.send(sender, "players-only");
                    return;
                }
                if (args.length < 5) {
                    m.sendList(sender, "admin.help");
                    return;
                }
                String name = args[2];
                if (!NAME.matcher(name).matches()) {
                    m.send(sender, "admin.invalid-name");
                    return;
                }
                TopType type = TopType.parse(args[3]);
                if (type == null) {
                    m.send(sender, "admin.invalid-type", Placeholder.unparsed("input", args[3]));
                    return;
                }
                int[] range = parseRange(args[4], hologram);
                if (range == null) {
                    m.send(sender, "admin.invalid-place", Placeholder.unparsed("input", args[4]));
                    return;
                }
                if (registry.get(name) != null) {
                    m.send(sender, "admin.name-exists", Placeholder.unparsed("name", name));
                    return;
                }
                Location loc = placement(player, hologram);
                AbstractDisplay display = hologram
                        ? new HologramDisplay(plugin, name, type, loc.getWorld().getName(), loc.getX(), loc.getY(), loc.getZ(), range[0], range[1])
                        : new StandDisplay(plugin, name, type, loc.getWorld().getName(), loc.getX(), loc.getY(), loc.getZ(), loc.getYaw(), range[0]);
                if (!registry.add(display)) {
                    m.send(sender, "admin.name-exists", Placeholder.unparsed("name", name));
                    return;
                }
                if (hologram) {
                    m.send(sender, "admin.holo-created", Placeholder.unparsed("name", name),
                            Placeholder.component("type", m.title(type)),
                            Placeholder.unparsed("from", Integer.toString(range[0])),
                            Placeholder.unparsed("to", Integer.toString(range[1])));
                } else {
                    m.send(sender, "admin.stand-created", Placeholder.unparsed("name", name),
                            Placeholder.component("type", m.title(type)),
                            Placeholder.unparsed("place", Integer.toString(range[0])));
                }
            }
            case "remove", "delete", "del" -> {
                if (args.length < 3) {
                    m.sendList(sender, "admin.help");
                    return;
                }
                AbstractDisplay d = registry.get(args[2]);
                if (d == null || !d.kind().equals(kind)) {
                    m.send(sender, "admin.not-found", Placeholder.unparsed("name", args[2]));
                    return;
                }
                registry.remove(d.name());
                m.send(sender, "admin.removed", Placeholder.unparsed("name", d.name()));
            }
            case "tp", "teleport" -> {
                if (!(sender instanceof Player player)) {
                    m.send(sender, "players-only");
                    return;
                }
                if (args.length < 3) {
                    m.sendList(sender, "admin.help");
                    return;
                }
                AbstractDisplay d = registry.get(args[2]);
                if (d == null || !d.kind().equals(kind)) {
                    m.send(sender, "admin.not-found", Placeholder.unparsed("name", args[2]));
                    return;
                }
                Location loc = d.location();
                if (loc == null) {
                    m.send(sender, "admin.world-missing", Placeholder.unparsed("name", d.name()));
                    return;
                }
                player.teleportAsync(loc);
                m.send(sender, "admin.teleported", Placeholder.unparsed("name", d.name()));
            }
            case "move", "here" -> {
                if (!(sender instanceof Player player)) {
                    m.send(sender, "players-only");
                    return;
                }
                if (args.length < 3) {
                    m.sendList(sender, "admin.help");
                    return;
                }
                AbstractDisplay d = registry.get(args[2]);
                if (d == null || !d.kind().equals(kind)) {
                    m.send(sender, "admin.not-found", Placeholder.unparsed("name", args[2]));
                    return;
                }
                registry.move(d, placement(player, hologram));
                m.send(sender, "admin.moved", Placeholder.unparsed("name", d.name()));
            }
            default -> m.sendList(sender, "admin.help");
        }
    }

    private TagResolver[] describe(AbstractDisplay d) {
        Messages m = plugin.messages();
        return new TagResolver[] {
                Placeholder.unparsed("name", d.name()),
                Placeholder.component("kind", m.get(d.kind().equals(HologramDisplay.KIND) ? "admin.kind-hologram" : "admin.kind-stand")),
                Placeholder.component("type", m.title(d.type())),
                Placeholder.unparsed("from", Integer.toString(d.fromPlace())),
                Placeholder.unparsed("to", Integer.toString(d.toPlace())),
                Placeholder.unparsed("world", d.world()),
                Placeholder.unparsed("x", Long.toString(Math.round(d.x()))),
                Placeholder.unparsed("y", Long.toString(Math.round(d.y()))),
                Placeholder.unparsed("z", Long.toString(Math.round(d.z())))
        };
    }

    private Location placement(Player player, boolean hologram) {
        Location loc = player.getLocation().clone();
        if (plugin.settings().snapToBlockCenter) {
            loc.setX(Math.floor(loc.getX()) + 0.5D);
            loc.setZ(Math.floor(loc.getZ()) + 0.5D);
        }
        if (hologram) {
            loc.add(0.0D, plugin.settings().hologramCreateYOffset, 0.0D);
        }
        return loc;
    }

    /** "3" -> [3,3]; "1-10" -> [1,10] (только для голограмм). */
    private static int[] parseRange(String input, boolean allowRange) {
        Matcher matcher = RANGE.matcher(input);
        if (allowRange && matcher.matches()) {
            int from = Integer.parseInt(matcher.group(1));
            int to = Integer.parseInt(matcher.group(2));
            if (from < 1 || to < from || to > MAX_PLACE) {
                return null;
            }
            return new int[] {from, to};
        }
        try {
            int place = Integer.parseInt(input);
            if (place < 1 || place > MAX_PLACE) {
                return null;
            }
            return new int[] {place, place};
        } catch (NumberFormatException e) {
            return null;
        }
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command command, String alias, String[] args) {
        if (args.length == 1) {
            return filter(ROOT, args[0]);
        }
        String root = args[0].toLowerCase(Locale.ROOT);
        boolean holo = root.startsWith("holo");
        boolean stand = root.startsWith("stand") || root.equals("armorstand");
        if (!holo && !stand) {
            return List.of();
        }
        if (args.length == 2) {
            return filter(DISPLAY_SUBS, args[1]);
        }
        String sub = args[1].toLowerCase(Locale.ROOT);
        if (args.length == 3 && (sub.equals("remove") || sub.equals("tp") || sub.equals("move"))) {
            String kind = holo ? HologramDisplay.KIND : StandDisplay.KIND;
            List<String> names = new ArrayList<>();
            for (AbstractDisplay d : plugin.displayRegistry().all()) {
                if (d.kind().equals(kind)) {
                    names.add(d.name());
                }
            }
            return filter(names, args[2]);
        }
        if (sub.equals("create")) {
            if (args.length == 3) {
                return List.of("<имя>");
            }
            if (args.length == 4) {
                List<String> types = new ArrayList<>();
                for (TopType t : TopType.all()) {
                    types.add(t.id());
                }
                return filter(types, args[3]);
            }
            if (args.length == 5) {
                return filter(holo ? List.of("1", "2", "3", "1-5", "1-10") : List.of("1", "2", "3", "4", "5"), args[4]);
            }
        }
        return List.of();
    }

    private static List<String> filter(List<String> options, String prefix) {
        String p = prefix.toLowerCase(Locale.ROOT);
        List<String> out = new ArrayList<>();
        for (String o : options) {
            if (o.toLowerCase(Locale.ROOT).startsWith(p)) {
                out.add(o);
            }
        }
        return out;
    }
}
