package com.smp.core;

import io.papermc.paper.event.player.AsyncChatEvent;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer;
import net.kyori.adventure.title.Title;
import org.bukkit.Bukkit;
import org.bukkit.Sound;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Playtime ranks with perks (more homes, coin multiplier, daily bonus, rank-up rewards)
 * plus manual staff/donor ranks. Everything is configured in config.yml.
 */
public final class RankManager implements Listener, CommandExecutor {

    record Rank(String key, String display, int minutes, NamedTextColor color, int weight, String icon,
                int homes, double multiplier, int dailyBonus, int reward) {
        /** Icon + name, e.g. "★ Owner". */
        String label() {
            return icon.isEmpty() ? display : icon + " " + display;
        }
    }

    private static final LegacyComponentSerializer AMP = LegacyComponentSerializer.legacyAmpersand();

    private final SmpPlugin plugin;
    private final File file;
    private final YamlConfiguration data;
    private final List<Rank> ladder = new ArrayList<>();
    private final Map<String, Rank> special = new LinkedHashMap<>();
    private EconomyManager eco; // set after creation (for rank-up rewards)

    RankManager(SmpPlugin plugin) {
        this.plugin = plugin;
        this.file = new File(plugin.getDataFolder(), "players.yml");
        this.data = YamlConfiguration.loadConfiguration(file);
        loadRanks();
        Bukkit.getPluginManager().registerEvents(this, plugin);
        plugin.getCommand("rank").setExecutor(this);
        plugin.getCommand("ranks").setExecutor(this);
        plugin.getCommand("playtime").setExecutor(this);
        // once a minute: add playtime, check for rank-ups
        Bukkit.getScheduler().runTaskTimer(plugin, this::tick, 1200L, 1200L);
    }

    void setEconomy(EconomyManager eco) {
        this.eco = eco;
    }

    // ---------------------------------------------------------------- loading

    private Rank parse(String k, ConfigurationSection s, int minutes, int weight) {
        return new Rank(k, s.getString("display", k), minutes,
                color(s.getString("color", "white")), weight, s.getString("icon", ""),
                s.getInt("homes", plugin.getConfig().getInt("max-homes", 3)),
                s.getDouble("multiplier", 1.0), s.getInt("daily-bonus", 0), s.getInt("reward", 0));
    }

    private void loadRanks() {
        ConfigurationSection l = plugin.getConfig().getConfigurationSection("ladder");
        if (l != null) {
            for (String k : l.getKeys(false)) {
                ConfigurationSection s = l.getConfigurationSection(k);
                if (s == null) continue;
                ladder.add(parse(k, s, s.getInt("minutes"), s.getInt("weight", s.getInt("minutes"))));
            }
        }
        ladder.sort(Comparator.comparingInt(Rank::minutes));
        if (ladder.isEmpty()) ladder.add(new Rank("member", "Member", 0, NamedTextColor.GRAY, 0, "", 3, 1.0, 0, 0));

        ConfigurationSection sp = plugin.getConfig().getConfigurationSection("special");
        if (sp != null) {
            for (String k : sp.getKeys(false)) {
                ConfigurationSection s = sp.getConfigurationSection(k);
                if (s == null) continue;
                special.put(k, parse(k, s, 0, s.getInt("weight", 100000 + special.size())));
            }
        }
    }

    private static NamedTextColor color(String name) {
        NamedTextColor c = NamedTextColor.NAMES.value(name.toLowerCase());
        return c == null ? NamedTextColor.WHITE : c;
    }

    // ---------------------------------------------------------------- lookups

    int minutes(UUID id) {
        return data.getInt("players." + id + ".minutes");
    }

    Map<UUID, Integer> allMinutes() {
        Map<UUID, Integer> out = new HashMap<>();
        ConfigurationSection sec = data.getConfigurationSection("players");
        if (sec == null) return out;
        for (String k : sec.getKeys(false)) {
            try {
                out.put(UUID.fromString(k), sec.getInt(k + ".minutes"));
            } catch (IllegalArgumentException ignored) {
                // not a uuid key
            }
        }
        return out;
    }

    Rank ladderFor(int minutes) {
        Rank best = ladder.get(0);
        for (Rank r : ladder) if (minutes >= r.minutes()) best = r;
        return best;
    }

    /** The next playtime rank above this many minutes, or null at the top. */
    Rank nextLadder(int minutes) {
        for (Rank r : ladder) if (r.minutes() > minutes) return r;
        return null;
    }

    Rank rankFor(UUID id) {
        String ov = data.getString("players." + id + ".rank");
        if (ov != null) {
            Rank r = special.get(ov);
            if (r != null) return r;
            for (Rank l : ladder) if (l.key().equals(ov)) return l;
        }
        return ladderFor(minutes(id));
    }

    static String fmt(int minutes) {
        return (minutes / 60) + "h " + (minutes % 60) + "m";
    }

    // ---------------------------------------------------------------- tab name

    void apply(Player p) {
        Rank r = rankFor(p.getUniqueId());
        int ping = p.getPing();
        p.playerListName(Component.text(r.label(), r.color())
                .append(Component.text(" | ", NamedTextColor.DARK_GRAY))
                .append(Component.text(p.getName(), NamedTextColor.WHITE))
                .append(Component.text("  " + ping + "ms", pingColor(ping))));
    }

    private static NamedTextColor pingColor(int ping) {
        if (ping < 80) return NamedTextColor.GREEN;
        if (ping < 160) return NamedTextColor.YELLOW;
        return NamedTextColor.RED;
    }

    // ---------------------------------------------------------------- playtime tick

    private void tick() {
        for (Player p : Bukkit.getOnlinePlayers()) {
            UUID id = p.getUniqueId();
            Rank before = ladderFor(minutes(id));
            data.set("players." + id + ".minutes", minutes(id) + 1);
            Rank after = ladderFor(minutes(id));
            if (!before.key().equals(after.key())) {
                apply(p);
                Bukkit.broadcast(Msg.c("&6★ &f" + p.getName() + " &7reached rank ")
                        .append(Component.text(after.label(), after.color())));
                p.showTitle(Title.title(AMP.deserialize("&6&lRANK UP!"),
                        Component.text(after.label(), after.color())));
                p.playSound(p.getLocation(), Sound.UI_TOAST_CHALLENGE_COMPLETE, 1f, 1f);
                if (eco != null && after.reward() > 0) {
                    eco.add(id, after.reward());
                    Msg.send(p, "&6+" + after.reward() + " coins &7rank-up reward! Check &e/ranks &7for your new perks.");
                }
            }
        }
        save();
    }

    void save() {
        try {
            data.save(file);
        } catch (IOException e) {
            plugin.getLogger().warning("Could not save players.yml: " + e.getMessage());
        }
    }

    // ---------------------------------------------------------------- join / quit / chat

    @EventHandler
    public void onJoin(PlayerJoinEvent e) {
        Player p = e.getPlayer();
        apply(p);
        Component name = AMP.deserialize(plugin.getConfig().getString("server-name", "My SMP"));
        p.showTitle(Title.title(name, AMP.deserialize("&7Welcome, &f" + p.getName())));
        if (!p.hasPlayedBefore()) {
            e.joinMessage(AMP.deserialize("&8[&a+&8] &f" + p.getName() + " &7joined for the first time! &eWelcome to ")
                    .append(name).append(AMP.deserialize("&e!")));
        } else {
            e.joinMessage(AMP.deserialize("&8[&a+&8] &7" + p.getName()));
        }
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent e) {
        e.quitMessage(AMP.deserialize("&8[&c-&8] &7" + e.getPlayer().getName()));
    }

    @EventHandler
    public void onChat(AsyncChatEvent e) {
        Rank r = rankFor(e.getPlayer().getUniqueId());
        e.renderer((source, displayName, message, viewer) ->
                Component.text(r.label() + " ", r.color())
                        .append(displayName.color(NamedTextColor.WHITE))
                        .append(Component.text(" » ", NamedTextColor.DARK_GRAY))
                        .append(message.color(NamedTextColor.GRAY)));
    }

    // ---------------------------------------------------------------- commands

    private void showRanks(Player p) {
        UUID id = p.getUniqueId();
        int m = minutes(id);
        Rank cur = rankFor(id);
        Rank lad = ladderFor(m);
        Rank next = nextLadder(m);

        p.sendMessage(AMP.deserialize("&8&m        &r &6&lRANKS &8&m        "));
        p.sendMessage(AMP.deserialize("&7You are ").append(Component.text(cur.label(), cur.color()))
                .append(AMP.deserialize(" &8| &7Playtime &f" + fmt(m))));
        if (next != null) {
            double frac = Math.max(0, Math.min(1, (m - lad.minutes()) / (double) (next.minutes() - lad.minutes())));
            int filled = (int) Math.round(frac * 20);
            p.sendMessage(AMP.deserialize("&7Next: ").append(Component.text(next.label(), next.color()))
                    .append(AMP.deserialize(" &7in &e" + fmt(next.minutes() - m))));
            p.sendMessage(AMP.deserialize("&8[&a" + "|".repeat(filled) + "&7" + "|".repeat(20 - filled)
                    + "&8] &f" + (int) Math.round(frac * 100) + "%"));
        } else {
            p.sendMessage(AMP.deserialize("&6You have reached the highest playtime rank!"));
        }
        p.sendMessage(AMP.deserialize("&8&m                              "));
        for (Rank r : ladder) {
            boolean here = r.key().equals(lad.key());
            p.sendMessage(Component.text(here ? "▶ " : "  ", NamedTextColor.GOLD)
                    .append(Component.text(r.label(), r.color()))
                    .append(AMP.deserialize(" &8- &f" + fmt(r.minutes())
                            + " &8| &7homes &f" + r.homes()
                            + " &7coins &fx" + String.format("%.1f", r.multiplier())
                            + " &7daily &f+" + r.dailyBonus()
                            + " &7reward &f+" + r.reward())));
        }
        if (!special.isEmpty()) {
            Component line = AMP.deserialize("&7Special ranks: ");
            boolean first = true;
            for (Rank r : special.values()) {
                if (!first) line = line.append(Component.text(", ", NamedTextColor.DARK_GRAY));
                line = line.append(Component.text(r.label(), r.color()));
                first = false;
            }
            p.sendMessage(line);
        }
    }

    @Override
    public boolean onCommand(CommandSender s, Command cmd, String label, String[] a) {
        String name = cmd.getName().toLowerCase();
        if (name.equals("playtime")) {
            if (!(s instanceof Player p)) return true;
            Rank r = rankFor(p.getUniqueId());
            p.sendMessage(Component.text("Playtime: ", NamedTextColor.GRAY)
                    .append(Component.text(fmt(minutes(p.getUniqueId())), NamedTextColor.WHITE))
                    .append(Component.text("  Rank: ", NamedTextColor.GRAY))
                    .append(Component.text(r.label(), r.color())));
            return true;
        }
        if (name.equals("ranks")) {
            if (s instanceof Player p) showRanks(p);
            return true;
        }

        // /rank
        if (a.length == 0 || a[0].equalsIgnoreCase("list")) {
            s.sendMessage(Component.text("Ladder (auto, by playtime):", NamedTextColor.GOLD));
            for (Rank r : ladder)
                s.sendMessage(Component.text(" " + r.key() + " - " + fmt(r.minutes()), r.color()));
            s.sendMessage(Component.text("Special (manual): " + String.join(", ", special.keySet()), NamedTextColor.GOLD));
            return true;
        }
        if (!s.hasPermission("smp.admin")) {
            s.sendMessage(Component.text("No permission.", NamedTextColor.RED));
            return true;
        }
        if (a.length == 3 && a[0].equalsIgnoreCase("set")) {
            Player t = Bukkit.getPlayerExact(a[1]);
            if (t == null) { s.sendMessage(Component.text("Player must be online.", NamedTextColor.RED)); return true; }
            String key = a[2].toLowerCase();
            boolean known = special.containsKey(key) || ladder.stream().anyMatch(r -> r.key().equals(key));
            if (!known) { s.sendMessage(Component.text("Unknown rank. Use /rank list", NamedTextColor.RED)); return true; }
            data.set("players." + t.getUniqueId() + ".rank", key);
            apply(t);
            save();
            s.sendMessage(Component.text("Set " + t.getName() + " to " + key, NamedTextColor.GREEN));
            return true;
        }
        if (a.length == 2 && a[0].equalsIgnoreCase("clear")) {
            Player t = Bukkit.getPlayerExact(a[1]);
            if (t == null) { s.sendMessage(Component.text("Player must be online.", NamedTextColor.RED)); return true; }
            data.set("players." + t.getUniqueId() + ".rank", null);
            apply(t);
            save();
            s.sendMessage(Component.text("Cleared manual rank for " + t.getName(), NamedTextColor.GREEN));
            return true;
        }
        s.sendMessage(Component.text("Usage: /rank <list | set <player> <rank> | clear <player>>", NamedTextColor.RED));
        return true;
    }
}
