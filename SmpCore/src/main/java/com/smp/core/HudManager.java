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
 * Sidebar scoreboard, a tab list sorted by rank (highest first), rank prefixes above
 * players' heads, and a tab header/footer with ping and TPS.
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
        Component title = AMP.deserialize(plugin.getConfig().getString("server-name", "My SMP"));
        Scoreboard sb = boards.computeIfAbsent(p.getUniqueId(), k -> Bukkit.getScoreboardManager().getNewScoreboard());

        // ---- ranks in tab + above heads
        syncTeams(sb);
        ranks.apply(p); // tab name with rank, icon and ping

        // ---- sidebar
        Objective obj = sb.getObjective("hud");
        if (obj == null) {
            obj = sb.registerNewObjective("hud", Criteria.DUMMY, title);
            obj.setDisplaySlot(DisplaySlot.SIDEBAR);
        }
        for (String entry : new ArrayList<>(sb.getEntries())) {
            if (sb.getEntryTeam(entry) == null) sb.resetScores(entry); // keep team members, reset sidebar lines
        }

        RankManager.Rank r = ranks.rankFor(p.getUniqueId());
        String rank = SEC.serialize(Component.text(r.label(), r.color()));
        int online = Bukkit.getOnlinePlayers().size();

        List<String> lines = new ArrayList<>();
        lines.add(" ");
        lines.add(leg("&7Rank: ") + rank);
        lines.add(leg("&7Coins: &6" + eco.balance(p.getUniqueId())));
        lines.add(leg("&7Playtime: &f") + RankManager.fmt(ranks.minutes(p.getUniqueId())));
        lines.add("  ");
        lines.add(leg("&7Online: &a" + online));
        String ev = events.activeLabel();
        if (ev != null) {
            lines.add("   ");
            lines.add(leg("&7Event: " + ev));
        }
        lines.add("    ");
        lines.add(leg("&8/spawn  /shop  /daily"));

        int score = lines.size();
        for (String line : lines) obj.getScore(line).setScore(score--);
        p.setScoreboard(sb);

        // ---- tab header + footer
        double tps = Math.min(20.0, Bukkit.getTPS()[0]);
        Component header = title
                .append(Component.newline())
                .append(Component.text("Survival SMP", NamedTextColor.GRAY))
                .append(Component.newline());
        Component footer = Component.newline()
                .append(Component.text("Online ", NamedTextColor.GRAY))
                .append(Component.text(String.valueOf(online), NamedTextColor.GREEN))
                .append(Component.text("   Ping ", NamedTextColor.GRAY))
                .append(Component.text(p.getPing() + "ms", NamedTextColor.YELLOW))
                .append(Component.text("   TPS ", NamedTextColor.GRAY))
                .append(Component.text(String.format("%.1f", tps), tps >= 18 ? NamedTextColor.GREEN : NamedTextColor.RED));
        p.sendPlayerListHeaderAndFooter(header, footer);
    }
}
