package com.smp.core;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer;
import org.bukkit.Bukkit;
import org.bukkit.Color;
import org.bukkit.Location;
import org.bukkit.NamespacedKey;
import org.bukkit.World;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabCompleter;
import org.bukkit.entity.Display;
import org.bukkit.entity.Entity;
import org.bukkit.entity.TextDisplay;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.util.Transformation;
import org.joml.AxisAngle4f;
import org.joml.Vector3f;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** /top leaderboards in chat, plus live hologram boards at spawn that refresh every minute. */
public final class LeaderboardManager implements CommandExecutor, TabCompleter {

    enum Kind {
        COINS("coins", "&6&l★ RICHEST ★", "&6"),
        PLAYTIME("playtime", "&b&l★ MOST PLAYED ★", "&b"),
        KILLS("kills", "&c&l★ MOB SLAYERS ★", "&c"),
        PVP("pvp", "&4&l★ PVP LEGENDS ★", "&4");

        final String id;
        final String title;
        final String color;

        Kind(String id, String title, String color) {
            this.id = id;
            this.title = title;
            this.color = color;
        }

        static Kind of(String s) {
            for (Kind k : values()) if (k.id.equalsIgnoreCase(s)) return k;
            return null;
        }
    }

    private static final LegacyComponentSerializer AMP = LegacyComponentSerializer.legacyAmpersand();
    private static final int ROWS = 10;

    private final SmpPlugin plugin;
    private final EconomyManager eco;
    private final RankManager ranks;
    private final NamespacedKey boardKey;

    LeaderboardManager(SmpPlugin plugin, EconomyManager eco, RankManager ranks) {
        this.plugin = plugin;
        this.eco = eco;
        this.ranks = ranks;
        this.boardKey = new NamespacedKey(plugin, "lb_kind");
        plugin.getCommand("top").setExecutor(this);
        plugin.getCommand("top").setTabCompleter(this);
        Bukkit.getScheduler().runTaskTimer(plugin, this::refresh, 100L, 1200L);
    }

    // ---------------------------------------------------------------- data

    private Map<UUID, Integer> values(Kind k) {
        return switch (k) {
            case COINS -> eco.all("coins");
            case PLAYTIME -> ranks.allMinutes();
            case KILLS -> eco.all("mobkills");
            case PVP -> eco.all("pvpkills");
        };
    }

    private static String format(Kind k, int v) {
        return switch (k) {
            case COINS -> String.format("%,d", v);
            case PLAYTIME -> RankManager.fmt(v);
            default -> String.valueOf(v);
        };
    }

    private List<Map.Entry<UUID, Integer>> top(Kind k) {
        List<Map.Entry<UUID, Integer>> list = new ArrayList<>();
        for (Map.Entry<UUID, Integer> e : values(k).entrySet()) if (e.getValue() > 0) list.add(e);
        list.sort(Comparator.comparingInt((Map.Entry<UUID, Integer> e) -> e.getValue()).reversed());
        return list.size() > ROWS ? list.subList(0, ROWS) : list;
    }

    private static String place(int i) {
        return switch (i) {
            case 0 -> "&6&l1.";
            case 1 -> "&7&l2.";
            case 2 -> "&c&l3.";
            default -> "&8" + (i + 1) + ".";
        };
    }

    private List<String> lines(Kind k) {
        List<String> out = new ArrayList<>();
        List<Map.Entry<UUID, Integer>> top = top(k);
        for (int i = 0; i < ROWS; i++) {
            if (i < top.size()) {
                Map.Entry<UUID, Integer> e = top.get(i);
                out.add(place(i) + " &f" + eco.name(e.getKey()) + " &8» " + k.color + format(k, e.getValue()));
            } else {
                out.add("&8" + (i + 1) + ". &8---");
            }
        }
        return out;
    }

    // ---------------------------------------------------------------- holograms

    private Component render(Kind k) {
        Component text = AMP.deserialize(k.title).append(Component.newline())
                .append(AMP.deserialize("&8&m                    "));
        for (String line : lines(k)) text = text.append(Component.newline()).append(AMP.deserialize(line));
        return text;
    }

    void spawnBoard(Location loc, Kind k) {
        loc.getWorld().spawn(loc, TextDisplay.class, t -> {
            t.text(render(k));
            t.setBillboard(Display.Billboard.CENTER);
            t.setShadowed(true);
            t.setLineWidth(400);
            t.setDefaultBackground(false);
            t.setBackgroundColor(Color.fromARGB(120, 0, 0, 0));
            t.setAlignment(TextDisplay.TextAlignment.CENTER);
            t.setTransformation(new Transformation(new Vector3f(), new AxisAngle4f(),
                    new Vector3f(2f, 2f, 2f), new AxisAngle4f()));
            t.setPersistent(true);
            t.getPersistentDataContainer().set(boardKey, PersistentDataType.STRING, k.name());
        });
    }

    void removeBoardsNear(Location mid, double radius) {
        for (Entity e : mid.getWorld().getNearbyEntities(mid, radius, 60, radius)) {
            if (e instanceof TextDisplay && e.getPersistentDataContainer().has(boardKey, PersistentDataType.STRING)) {
                e.remove();
            }
        }
    }

    private void refresh() {
        for (World w : Bukkit.getWorlds()) {
            for (TextDisplay t : w.getEntitiesByClass(TextDisplay.class)) {
                String kind = t.getPersistentDataContainer().get(boardKey, PersistentDataType.STRING);
                if (kind == null) continue;
                try {
                    t.text(render(Kind.valueOf(kind)));
                } catch (IllegalArgumentException ignored) {
                    // unknown kind from an old version
                }
            }
        }
    }

    // ---------------------------------------------------------------- command

    @Override
    public boolean onCommand(CommandSender s, Command cmd, String label, String[] a) {
        Kind k = a.length == 0 ? Kind.COINS : Kind.of(a[0]);
        if (k == null) {
            Msg.send(s, "&cUse &e/top <coins|playtime|kills|pvp>");
            return true;
        }
        s.sendMessage(AMP.deserialize("&8&m      &r " + k.title + " &8&m      "));
        for (String line : lines(k)) s.sendMessage(AMP.deserialize(line));
        s.sendMessage(AMP.deserialize("&7Boards: &e/top coins&7, &e/top playtime&7, &e/top kills&7, &e/top pvp"));
        return true;
    }

    @Override
    public List<String> onTabComplete(CommandSender s, Command cmd, String label, String[] a) {
        return a.length == 1 ? List.of("coins", "playtime", "kills", "pvp") : List.of();
    }
}
