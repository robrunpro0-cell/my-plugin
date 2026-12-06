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

import java.util.ArrayList;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/** Sidebar scoreboard plus tab-list header and footer. */
final class HudManager implements Listener {

    private static final LegacyComponentSerializer AMP = LegacyComponentSerializer.legacyAmpersand();
    private static final LegacyComponentSerializer SEC = LegacyComponentSerializer.legacySection();

    private final SmpPlugin plugin;
    private final RankManager ranks;
    private final Map<UUID, Scoreboard> boards = new HashMap<>();

    HudManager(SmpPlugin plugin, RankManager ranks) {
        this.plugin = plugin;
        this.ranks = ranks;
        Bukkit.getPluginManager().registerEvents(this, plugin);
        Bukkit.getScheduler().runTaskTimer(plugin, this::updateAll, 20L, 40L);
    }

    @EventHandler
    public void onJoin(PlayerJoinEvent e) {
        update(e.getPlayer());
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent e) {
        boards.remove(e.getPlayer().getUniqueId());
    }

    private void updateAll() {
        for (Player p : Bukkit.getOnlinePlayers()) update(p);
    }

    private void update(Player p) {
        Component title = AMP.deserialize(plugin.getConfig().getString("server-name", "My SMP"));
        Scoreboard sb = boards.computeIfAbsent(p.getUniqueId(), k -> Bukkit.getScoreboardManager().getNewScoreboard());
        Objective obj = sb.getObjective("hud");
        if (obj == null) {
            obj = sb.registerNewObjective("hud", Criteria.DUMMY, title);
            obj.setDisplaySlot(DisplaySlot.SIDEBAR);
        }
        for (String entry : new ArrayList<>(sb.getEntries())) sb.resetScores(entry);

        RankManager.Rank r = ranks.rankFor(p.getUniqueId());
        String rank = SEC.serialize(Component.text(r.display(), r.color()));
        int online = Bukkit.getOnlinePlayers().size();
        String[] lines = {
                " ",
                "\u00a77Rank: " + rank,
                "\u00a77Playtime: \u00a7f" + RankManager.fmt(ranks.minutes(p.getUniqueId())),
                "  ",
                "\u00a77Online: \u00a7a" + online,
                "   ",
                "\u00a78/spawn  /home  /playtime"
        };
        int score = lines.length;
        for (String line : lines) obj.getScore(line).setScore(score--);
        p.setScoreboard(sb);

        p.sendPlayerListHeaderAndFooter(
                title.append(Component.newline()).append(Component.text("Survival SMP", NamedTextColor.GRAY)),
                Component.text("Players online: " + online, NamedTextColor.GRAY));
    }
}
