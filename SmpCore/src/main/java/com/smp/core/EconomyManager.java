package com.smp.core;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.Sound;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Enemy;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDeathEvent;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.inventory.ItemStack;

import java.io.File;
import java.io.IOException;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/** Coins, /pay, daily rewards with streaks, kill/death stats, and /stats. */
public final class EconomyManager implements Listener, CommandExecutor {

    private static final long DAY = 24L * 60 * 60 * 1000;

    private final SmpPlugin plugin;
    private final EventManager events;
    private final RankManager ranks;
    private final File file;
    private final YamlConfiguration data;
    private boolean dirty;

    EconomyManager(SmpPlugin plugin, EventManager events, RankManager ranks) {
        this.plugin = plugin;
        this.events = events;
        this.ranks = ranks;
        this.file = new File(plugin.getDataFolder(), "coins.yml");
        this.data = YamlConfiguration.loadConfiguration(file);
        Bukkit.getPluginManager().registerEvents(this, plugin);
        for (String c : new String[]{"coins", "pay", "givecoins", "daily", "stats"}) plugin.getCommand(c).setExecutor(this);
        Bukkit.getScheduler().runTaskTimer(plugin, () -> { if (dirty) save(); }, 1200L, 1200L);
    }

    // ---------------------------------------------------------------- data api

    int balance(UUID id) {
        return data.getInt("players." + id + ".coins");
    }

    void add(UUID id, int n) {
        data.set("players." + id + ".coins", balance(id) + n);
        dirty = true;
    }

    boolean take(UUID id, int n) {
        if (balance(id) < n) return false;
        data.set("players." + id + ".coins", balance(id) - n);
        dirty = true;
        return true;
    }

    int stat(UUID id, String field) {
        return data.getInt("players." + id + "." + field);
    }

    private void bump(UUID id, String field) {
        data.set("players." + id + "." + field, stat(id, field) + 1);
        dirty = true;
    }

    String name(UUID id) {
        String n = data.getString("players." + id + ".name");
        if (n != null) return n;
        n = Bukkit.getOfflinePlayer(id).getName();
        return n == null ? "Unknown" : n;
    }

    /** Every player's value for one stat field (coins, mobkills, pvpkills, deaths). */
    Map<UUID, Integer> all(String field) {
        Map<UUID, Integer> out = new HashMap<>();
        ConfigurationSection sec = data.getConfigurationSection("players");
        if (sec == null) return out;
        for (String k : sec.getKeys(false)) {
            try {
                out.put(UUID.fromString(k), sec.getInt(k + "." + field));
            } catch (IllegalArgumentException ignored) {
                // not a uuid key
            }
        }
        return out;
    }

    void save() {
        try {
            data.save(file);
            dirty = false;
        } catch (IOException e) {
            plugin.getLogger().warning("Could not save coins.yml: " + e.getMessage());
        }
    }

    static void give(Player p, ItemStack item) {
        p.getInventory().addItem(item).values()
                .forEach(left -> p.getWorld().dropItemNaturally(p.getLocation(), left));
    }

    // ---------------------------------------------------------------- events

    @EventHandler
    public void onJoin(PlayerJoinEvent e) {
        Player p = e.getPlayer();
        String base = "players." + p.getUniqueId();
        if (!data.contains(base + ".coins")) {
            data.set(base + ".coins", plugin.getConfig().getInt("economy.start-coins", 100));
        }
        data.set(base + ".name", p.getName());
        dirty = true;
        Bukkit.getScheduler().runTaskLater(plugin, () -> {
            if (p.isOnline() && dailyReady(p.getUniqueId())) {
                Msg.send(p, "&eYour daily reward is ready! Use &6/daily&e.");
            }
        }, 60L);
    }

    @EventHandler
    public void onKill(EntityDeathEvent e) {
        if (!(e.getEntity() instanceof Enemy)) return;
        Player killer = e.getEntity().getKiller();
        if (killer == null) return;
        double gain = plugin.getConfig().getInt("economy.kill-coins", 2);
        gain *= ranks.rankFor(killer.getUniqueId()).multiplier();
        if (events.doubleCoins()) gain *= 2;
        if (events.bloodMoon()) gain *= 3;
        int coins = Math.max(1, (int) Math.round(gain));
        add(killer.getUniqueId(), coins);
        bump(killer.getUniqueId(), "mobkills");
        killer.sendActionBar(Component.text("+" + coins + " coins", NamedTextColor.GOLD));
    }

    @EventHandler
    public void onPlayerDeath(PlayerDeathEvent e) {
        Player dead = e.getEntity();
        bump(dead.getUniqueId(), "deaths");
        Player killer = dead.getKiller();
        if (killer != null && !killer.equals(dead)) bump(killer.getUniqueId(), "pvpkills");
    }

    // ---------------------------------------------------------------- daily

    private boolean dailyReady(UUID id) {
        long last = data.getLong("players." + id + ".daily", 0L);
        return last == 0 || System.currentTimeMillis() - last >= DAY;
    }

    private static String fmtTime(long ms) {
        return (ms / 3_600_000L) + "h " + ((ms / 60_000L) % 60) + "m";
    }

    private void daily(Player p) {
        UUID id = p.getUniqueId();
        String base = "players." + id;
        long now = System.currentTimeMillis();
        long last = data.getLong(base + ".daily", 0L);
        if (last != 0) {
            long since = now - last;
            if (since < DAY) {
                Msg.send(p, "&cYour next daily reward is ready in &e" + fmtTime(DAY - since) + "&c.");
                return;
            }
            if (since > 2 * DAY) data.set(base + ".streak", 0);
        }
        int streak = Math.min(7, data.getInt(base + ".streak") + 1);
        data.set(base + ".streak", streak);
        int bonus = ranks.rankFor(id).dailyBonus();
        int reward = plugin.getConfig().getInt("economy.daily-coins", 100) + streak * 20 + bonus;
        add(id, reward);
        data.set(base + ".daily", now);
        dirty = true;
        p.playSound(p.getLocation(), Sound.ENTITY_PLAYER_LEVELUP, 1f, 1f);
        Msg.send(p, "&aDaily reward: &6" + reward + " coins &7(day &e" + streak + "&7 streak"
                + (bonus > 0 ? ", &e+" + bonus + " &7rank bonus" : "") + "&7)");
        if (streak == 7) {
            give(p, new ItemStack(Material.GOLDEN_APPLE));
            Msg.send(p, "&dMax streak bonus: a golden apple!");
        }
    }

    // ---------------------------------------------------------------- commands

    private static Integer parse(String s) {
        try {
            return Integer.parseInt(s);
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private void showStats(CommandSender to, Player t) {
        UUID id = t.getUniqueId();
        RankManager.Rank r = ranks.rankFor(id);
        int pvp = stat(id, "pvpkills"), deaths = stat(id, "deaths");
        String kd = deaths == 0 ? String.valueOf(pvp) : String.format("%.2f", pvp / (double) deaths);
        to.sendMessage(Msg.c("&8&m      &r &6&l" + t.getName() + "'s stats &8&m      "));
        to.sendMessage(Component.text("Rank: ", NamedTextColor.GRAY).append(Component.text(r.label(), r.color())));
        to.sendMessage(Msg.c("&7Coins &6" + String.format("%,d", balance(id)) + " &8| &7Playtime &f" + RankManager.fmt(ranks.minutes(id))));
        to.sendMessage(Msg.c("&7Mobs killed &c" + stat(id, "mobkills") + " &8| &7Players killed &4" + pvp
                + " &8| &7Deaths &8" + deaths + " &8| &7K/D &f" + kd));
        to.sendMessage(Msg.c("&7Daily streak &e" + data.getInt("players." + id + ".streak")
                + " &8| &7Homes &f" + r.homes() + " &8| &7Coin multiplier &fx" + String.format("%.1f", r.multiplier())));
    }

    @Override
    public boolean onCommand(CommandSender s, Command cmd, String label, String[] a) {
        switch (cmd.getName().toLowerCase()) {
            case "coins" -> {
                if (a.length >= 1) {
                    Player t = Bukkit.getPlayerExact(a[0]);
                    if (t == null) {
                        Msg.send(s, "&cThat player must be online.");
                    } else {
                        Msg.send(s, "&e" + t.getName() + " &7has &6" + String.format("%,d", balance(t.getUniqueId())) + " coins&7.");
                    }
                } else if (s instanceof Player p) {
                    Msg.send(p, "&7You have &6" + String.format("%,d", balance(p.getUniqueId())) + " coins&7.");
                } else {
                    Msg.send(s, "&cSpecify a player.");
                }
            }
            case "stats" -> {
                Player t = a.length >= 1 ? Bukkit.getPlayerExact(a[0]) : (s instanceof Player p ? p : null);
                if (t == null) Msg.send(s, "&cUse &e/stats [online player]");
                else showStats(s, t);
            }
            case "daily" -> {
                if (s instanceof Player p) daily(p);
            }
            case "pay" -> {
                if (!(s instanceof Player p)) return true;
                Integer amount = a.length == 2 ? parse(a[1]) : null;
                Player t = a.length == 2 ? Bukkit.getPlayerExact(a[0]) : null;
                if (amount == null || t == null) {
                    Msg.send(p, "&cUse &e/pay <player> <amount>&c (the player must be online).");
                } else if (t.equals(p)) {
                    Msg.send(p, "&cYou can't pay yourself.");
                } else if (amount < 1) {
                    Msg.send(p, "&cAmount must be at least 1.");
                } else if (!take(p.getUniqueId(), amount)) {
                    Msg.send(p, "&cYou don't have that many coins.");
                } else {
                    add(t.getUniqueId(), amount);
                    Msg.send(p, "&7You sent &6" + amount + " coins &7to &e" + t.getName() + "&7.");
                    Msg.send(t, "&e" + p.getName() + " &7sent you &6" + amount + " coins&7.");
                }
            }
            case "givecoins" -> {
                Integer amount = a.length == 2 ? parse(a[1]) : null;
                Player t = a.length == 2 ? Bukkit.getPlayerExact(a[0]) : null;
                if (amount == null || t == null) {
                    Msg.send(s, "&cUse &e/givecoins <player> <amount>");
                } else {
                    add(t.getUniqueId(), amount);
                    Msg.send(s, "&7Gave &6" + amount + " coins &7to &e" + t.getName() + "&7.");
                }
            }
            default -> { }
        }
        return true;
    }
}
