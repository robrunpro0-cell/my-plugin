package com.smp.core;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.scoreboard.Criteria;
import org.bukkit.scoreboard.DisplaySlot;
import org.bukkit.scoreboard.Objective;
import org.bukkit.scoreboard.Scoreboard;
import org.bukkit.scoreboard.Team;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * The look of the server: a clean sidebar, a tab list sorted by rank with a styled header and
 * footer, rank prefixes and health hearts under player names.
 */
final class HudManager implements Listener {

    private static final LegacyComponentSerializer AMP = LegacyComponentSerializer.legacyAmpersand();
    private static final LegacyComponentSerializer SEC = LegacyComponentSerializer.legacySection();

    private final SmpPlugin plugin;
    private final RankManager ranks;
    private final EconomyManager eco;
    private final EventManager events;
    private final Map<UUID, Scoreboard> boards = new HashMap<>();

    HudManager(SmpPlugin plugin, RankManager ranks, EconomyManager eco, EventManager events) {
        this.plugin = plugin;
        this.ranks = ranks;
        this.eco = eco;
        this.events = events;
        Bukkit.getPluginManager().registerEvents(this, plugin);
        Bukkit.getScheduler().runTaskTimer(plugin, this::updateAll, 20L, 40L);
    }

    @EventHandler
    public void onJoin(PlayerJoinEvent e) {
        // refresh everyone shortly so the newcomer is sorted into every tab list
        Bukkit.getScheduler().runTaskLater(plugin, this::updateAll, 5L);
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent e) {
        boards.remove(e.getPlayer().getUniqueId());
    }

    private void updateAll() {
        for (Player p : Bukkit.getOnlinePlayers()) update(p);
    }

    private static String leg(String amp) {
        return SEC.serialize(AMP.deserialize(amp));
    }

    private static String teamName(RankManager.Rank r) {
        // tab lists sort by team name: higher weight sorts first
        String n = String.format("%06d_%s", Math.max(0, 999999 - r.weight()), r.key());
        return n.length() > 16 ? n.substring(0, 16) : n;
    }

    private void syncTeams(Scoreboard sb) {
        for (Player t : Bukkit.getOnlinePlayers()) {
            RankManager.Rank r = ranks.rankFor(t.getUniqueId());
            String name = teamName(r);
            Team team = sb.getTeam(name);
            if (team == null) {
                team = sb.registerNewTeam(name);
                team.color(NamedTextColor.WHITE);
            }
            team.prefix(Component.text(r.label() + " ", r.color()));
            Team current = sb.getEntryTeam(t.getName());
            if (current != team) {
                if (current != null) current.removeEntry(t.getName());
                team.addEntry(t.getName());
            }
        }
        // drop players who left
        for (Team tm : sb.getTeams()) {
            for (String entry : new HashSet<>(tm.getEntries())) {
                if (Bukkit.getPlayerExact(entry) == null) tm.removeEntry(entry);
            }
        }
    }

    private void update(Player p) {
        UUID id = p.getUniqueId();
        Component title = AMP.deserialize(plugin.getConfig().getString("server-name", "My SMP"));
        Scoreboard sb = boards.computeIfAbsent(id, k -> Bukkit.getScoreboardManager().getNewScoreboard());

        // ---- rank sorting in tab + prefix above heads
        syncTeams(sb);
        ranks.apply(p);

        // ---- hearts under the name
        if (sb.getObjective("hp") == null) {
            Objective hp = sb.registerNewObjective("hp", Criteria.HEALTH, Component.text("❤", NamedTextColor.RED));
            hp.setDisplaySlot(DisplaySlot.BELOW_NAME);
        }

        // ---- sidebar
        Objective obj = sb.getObjective("hud");
        if (obj == null) {
            obj = sb.registerNewObjective("hud", Criteria.DUMMY, title);
            obj.setDisplaySlot(DisplaySlot.SIDEBAR);
        }
        for (String entry : new ArrayList<>(sb.getEntries())) {
            if (sb.getEntryTeam(entry) == null) sb.resetScores(entry);
        }

        RankManager.Rank r = ranks.rankFor(id);
        int online = Bukkit.getOnlinePlayers().size();
        String ip = plugin.getConfig().getString("server-ip", "");

        List<String> lines = new ArrayList<>();
        lines.add(leg("&8&m" + " ".repeat(24)));
        lines.add(leg("&8» &7Rank&8: ") + SEC.serialize(Component.text(r.label(), r.color())));
        lines.add(leg("&8» &7Coins&8: &6" + String.format("%,d", eco.balance(id))));
        lines.add(leg("&8» &7Time&8: &f" + RankManager.fmt(ranks.minutes(id))));
        lines.add(leg("&8» &7Kills&8: &c" + eco.stat(id, "mobkills") + " &8/ &4" + eco.stat(id, "pvpkills")));
        lines.add(" ");
        lines.add(leg("&8» &7Online&8: &a" + online));
        String ev = events.activeLabel();
        if (ev != null) lines.add(leg("&8» &7Event&8: " + ev));
        lines.add("  ");
        lines.add(leg("&8&m" + " ".repeat(25)));
        lines.add(ip.isEmpty()
                ? leg("&7Welcome to " + plugin.getConfig().getString("server-name", "the server"))
                : leg("&e" + ip));

        int score = lines.size();
        for (String line : lines) obj.getScore(line).setScore(score--);
        p.setScoreboard(sb);

        // ---- tab header + footer
        double tps = Math.min(20.0, Bukkit.getTPS()[0]);
        int ping = p.getPing();
        Component header = Component.newline()
                .append(AMP.deserialize("&6&l✦ ")).append(title).append(AMP.deserialize(" &6&l✦"))
                .append(Component.newline())
                .append(AMP.deserialize("&7Survival &8• &7Economy &8• &7Events"))
                .append(Component.newline());
        Component footer = Component.newline()
                .append(AMP.deserialize("&7Online &a" + online + " &8| &7Ping "))
                .append(Component.text(ping + "ms", ping < 80 ? NamedTextColor.GREEN : ping < 160 ? NamedTextColor.YELLOW : NamedTextColor.RED))
                .append(AMP.deserialize(" &8| &7TPS "))
                .append(Component.text(String.format("%.1f", tps), tps >= 18 ? NamedTextColor.GREEN : NamedTextColor.RED))
                .append(Component.newline())
                .append(AMP.deserialize("&e/ranks &8• &e/top &8• &e/shop &8• &e/daily"));
        if (!ip.isEmpty()) {
            footer = footer.append(Component.newline()).append(AMP.deserialize("&6" + ip));
        }
        footer = footer.append(Component.newline());
        p.sendPlayerListHeaderAndFooter(header, footer);
    }
}
