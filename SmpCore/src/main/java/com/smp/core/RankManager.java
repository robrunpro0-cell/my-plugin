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

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

public final class RankManager implements Listener, CommandExecutor {

    record Rank(String key, String display, int minutes, NamedTextColor color, int weight, String icon) {
        /** Icon + name, e.g. "★ Owner". */
        String label() {
            return icon.isEmpty() ? display : icon + " " + display;
        }
    }

    private final SmpPlugin plugin;
    private final File file;
    private final YamlConfiguration data;
    private final List<Rank> ladder = new ArrayList<>();
    private final Map<String, Rank> special = new LinkedHashMap<>();

    RankManager(SmpPlugin plugin) {
        this.plugin = plugin;
        this.file = new File(plugin.getDataFolder(), "players.yml");
        this.data = YamlConfiguration.loadConfiguration(file);
        loadRanks();
        Bukkit.getPluginManager().registerEvents(this, plugin);
        plugin.getCommand("rank").setExecutor(this);
        plugin.getCommand("playtime").setExecutor(this);
        // once a minute: add playtime, check for rank-ups
        Bukkit.getScheduler().runTaskTimer(plugin, this::tick, 1200L, 1200L);
    }

    private void loadRanks() {
        ConfigurationSection l = plugin.getConfig().getConfigurationSection("ladder");
        if (l != null) {
            for (String k : l.getKeys(false)) {
                ConfigurationSection s = l.getConfigurationSection(k);
                if (s == null) continue;
                ladder.add(new Rank(k, s.getString("display", k), s.getInt("minutes"),
                        color(s.getString("color", "white")),
                        s.getInt("weight", s.getInt("minutes")), s.getString("icon", "")));
            }
        }
        ladder.sort(Comparator.comparingInt(Rank::minutes));
        if (ladder.isEmpty()) ladder.add(new Rank("member", "Member", 0, NamedTextColor.GRAY, 0, ""));

        ConfigurationSection sp = plugin.getConfig().getConfigurationSection("special");
        if (sp != null) {
            for (String k : sp.getKeys(false)) {
                ConfigurationSection s = sp.getConfigurationSection(k);
                if (s == null) continue;
                special.put(k, new Rank(k, s.getString("display", k), 0,
                        color(s.getString("color", "white")),
                        s.getInt("weight", 100000 + special.size()), s.getString("icon", "")));
            }
        }
    }

    private static NamedTextColor color(String name) {
        NamedTextColor c = NamedTextColor.NAMES.value(name.toLowerCase());
        return c == null ? NamedTextColor.WHITE : c;
    }

    int minutes(UUID id) {
        return data.getInt("players." + id + ".minutes");
    }

    Rank rankFor(UUID id) {
        String ov = data.getString("players." + id + ".rank");
        if (ov != null) {
            Rank r = special.get(ov);
            if (r != null) return r;
            for (Rank l : ladder) if (l.key().equals(ov)) return l;
        }
        int m = minutes(id);
        Rank best = ladder.get(0);
        for (Rank r : ladder) if (m >= r.minutes()) best = r;
        return best;
    }

    void apply(Player p) {
        Rank r = rankFor(p.getUniqueId());
        int ping = p.getPing();
        p.playerListName(Component.text(r.label() + " ", r.color())
                .append(Component.text("» ", NamedTextColor.DARK_GRAY))
                .append(Component.text(p.getName(), NamedTextColor.WHITE))
                .append(Component.text("  " + ping + "ms", pingColor(ping))));
    }

    private static NamedTextColor pingColor(int ping) {
        if (ping < 80) return NamedTextColor.GREEN;
        if (ping < 160) return NamedTextColor.YELLOW;
        return NamedTextColor.RED;
    }

    private void tick() {
        for (Player p : Bukkit.getOnlinePlayers()) {
            UUID id = p.getUniqueId();
            Rank before = rankFor(id);
            data.set("players." + id + ".minutes", minutes(id) + 1);
            Rank after = rankFor(id);
            if (!before.key().equals(after.key())) {
                apply(p);
                Bukkit.broadcast(Component.text("★ ", NamedTextColor.GOLD)
                        .append(Component.text(p.getName(), NamedTextColor.WHITE))
                        .append(Component.text(" reached rank ", NamedTextColor.GRAY))
                        .append(Component.text("[" + after.display() + "]", after.color())));
                p.playSound(p.getLocation(), Sound.ENTITY_PLAYER_LEVELUP, 1f, 1f);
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

    @EventHandler
    public void onJoin(PlayerJoinEvent e) {
        Player p = e.getPlayer();
        apply(p);
        Component name = LegacyComponentSerializer.legacyAmpersand()
                .deserialize(plugin.getConfig().getString("server-name", "My SMP"));
        p.showTitle(Title.title(name, Component.text("Welcome, " + p.getName(), NamedTextColor.GRAY)));
        if (!p.hasPlayedBefore()) {
            e.joinMessage(Component.text("✦ Welcome ", NamedTextColor.GREEN)
                    .append(Component.text(p.getName(), NamedTextColor.WHITE))
                    .append(Component.text(" to the server for the first time!", NamedTextColor.GREEN)));
        } else {
            e.joinMessage(Component.text("+ ", NamedTextColor.GREEN)
                    .append(Component.text(p.getName(), NamedTextColor.WHITE)));
        }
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

    static String fmt(int minutes) {
        return (minutes / 60) + "h " + (minutes % 60) + "m";
    }

    @Override
    public boolean onCommand(CommandSender s, Command cmd, String label, String[] a) {
        if (cmd.getName().equalsIgnoreCase("playtime")) {
            if (!(s instanceof Player p)) return true;
            Rank r = rankFor(p.getUniqueId());
            p.sendMessage(Component.text("Playtime: ", NamedTextColor.GRAY)
                    .append(Component.text(fmt(minutes(p.getUniqueId())), NamedTextColor.WHITE))
                    .append(Component.text("  Rank: ", NamedTextColor.GRAY))
                    .append(Component.text(r.display(), r.color())));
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
        if (a.length >= 2 && a[0].equalsIgnoreCase("set") && a.length == 3) {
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
