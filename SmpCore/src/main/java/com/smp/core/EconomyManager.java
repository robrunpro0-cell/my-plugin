package com.smp.core;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.Sound;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Enemy;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDeathEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.inventory.ItemStack;

import java.io.File;
import java.io.IOException;
import java.util.UUID;

/** Coins, /pay, daily rewards with streaks, and coin rewards for killing monsters. */
public final class EconomyManager implements Listener, CommandExecutor {

    private static final long DAY = 24L * 60 * 60 * 1000;

    private final SmpPlugin plugin;
    private final EventManager events;
    private final File file;
    private final YamlConfiguration data;
    private boolean dirty;

    EconomyManager(SmpPlugin plugin, EventManager events) {
        this.plugin = plugin;
        this.events = events;
        this.file = new File(plugin.getDataFolder(), "coins.yml");
        this.data = YamlConfiguration.loadConfiguration(file);
        Bukkit.getPluginManager().registerEvents(this, plugin);
        for (String c : new String[]{"coins", "pay", "givecoins", "daily"}) plugin.getCommand(c).setExecutor(this);
        Bukkit.getScheduler().runTaskTimer(plugin, () -> { if (dirty) save(); }, 1200L, 1200L);
    }

    // ---------------------------------------------------------------- balance api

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
        String path = "players." + p.getUniqueId() + ".coins";
        if (!data.contains(path)) {
            data.set(path, plugin.getConfig().getInt("economy.start-coins", 100));
            dirty = true;
        }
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
        int gain = plugin.getConfig().getInt("economy.kill-coins", 2);
        if (events.doubleCoins()) gain *= 2;
        if (events.bloodMoon()) gain *= 3;
        add(killer.getUniqueId(), gain);
        killer.sendActionBar(Component.text("+" + gain + " coins", NamedTextColor.GOLD));
    }

    // ---------------------------------------------------------------- daily

    private boolean dailyReady(UUID id) {
        long last = data.getLong("players." + id + ".daily", 0L);
        return last == 0 || System.currentTimeMillis() - last >= DAY;
    }

    private static String fmt(long ms) {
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
                Msg.send(p, "&cYour next daily reward is ready in &e" + fmt(DAY - since) + "&c.");
                return;
            }
            if (since > 2 * DAY) data.set(base + ".streak", 0);
        }
        int streak = Math.min(7, data.getInt(base + ".streak") + 1);
        data.set(base + ".streak", streak);
        int reward = plugin.getConfig().getInt("economy.daily-coins", 100) + streak * 20;
        add(id, reward);
        data.set(base + ".daily", now);
        dirty = true;
        p.playSound(p.getLocation(), Sound.ENTITY_PLAYER_LEVELUP, 1f, 1f);
        Msg.send(p, "&aDaily reward: &6" + reward + " coins &7(day &e" + streak + "&7 streak)");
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

    @Override
    public boolean onCommand(CommandSender s, Command cmd, String label, String[] a) {
        switch (cmd.getName().toLowerCase()) {
            case "coins" -> {
                if (a.length >= 1) {
                    Player t = Bukkit.getPlayerExact(a[0]);
                    if (t == null) {
                        Msg.send(s, "&cThat player must be online.");
                    } else {
                        Msg.send(s, "&e" + t.getName() + " &7has &6" + balance(t.getUniqueId()) + " coins&7.");
                    }
                } else if (s instanceof Player p) {
                    Msg.send(p, "&7You have &6" + balance(p.getUniqueId()) + " coins&7.");
                } else {
                    Msg.send(s, "&cSpecify a player.");
                }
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
