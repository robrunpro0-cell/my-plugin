package com.smp.core;

import net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer;
import net.kyori.adventure.title.Title;
import org.bukkit.Bukkit;
import org.bukkit.World;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabCompleter;
import org.bukkit.entity.Player;
import org.bukkit.entity.Zombie;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.CreatureSpawnEvent;
import org.bukkit.event.player.PlayerExpChangeEvent;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;

import java.util.List;
import java.util.concurrent.ThreadLocalRandom;

/** Random server events: Double XP, Double Coins and Blood Moon. */
public final class EventManager implements Listener, CommandExecutor, TabCompleter {

    private static final LegacyComponentSerializer AMP = LegacyComponentSerializer.legacyAmpersand();
    private static final List<String> IDS = List.of("xp", "coins", "bloodmoon");

    private final SmpPlugin plugin;
    private boolean xp, coins, blood;
    private long xpEnd, coinsEnd, bloodEnd;

    EventManager(SmpPlugin plugin) {
        this.plugin = plugin;
        Bukkit.getPluginManager().registerEvents(this, plugin);
        plugin.getCommand("event").setExecutor(this);
        plugin.getCommand("event").setTabCompleter(this);

        long interval = Math.max(1, plugin.getConfig().getLong("events.interval-minutes", 45)) * 60L * 20L;
        Bukkit.getScheduler().runTaskTimer(plugin, this::randomEvent, interval, interval);
        Bukkit.getScheduler().runTaskTimer(plugin, this::tick, 200L, 200L);
    }

    boolean doubleCoins() {
        return coins;
    }

    boolean bloodMoon() {
        return blood;
    }

    /** Colour-coded name of what is running right now, or null. */
    String activeLabel() {
        if (blood) return "&4Blood Moon";
        if (xp && coins) return "&bDouble XP &7+ &6Coins";
        if (xp) return "&bDouble XP";
        if (coins) return "&6Double Coins";
        return null;
    }

    private void randomEvent() {
        if (Bukkit.getOnlinePlayers().isEmpty()) return;
        start(IDS.get(ThreadLocalRandom.current().nextInt(IDS.size())));
    }

    private void announce(String big, String small, String chat) {
        Msg.broadcast(chat);
        Title t = Title.title(AMP.deserialize(big), AMP.deserialize(small));
        for (Player p : Bukkit.getOnlinePlayers()) p.showTitle(t);
    }

    boolean start(String id) {
        long now = System.currentTimeMillis();
        switch (id) {
            case "xp" -> {
                xp = true;
                xpEnd = now + 10 * 60_000L;
                announce("&b&lDOUBLE XP", "&7for 10 minutes",
                        "&b&lDOUBLE XP &7for the next &e10 minutes&7!");
            }
            case "coins" -> {
                coins = true;
                coinsEnd = now + 10 * 60_000L;
                announce("&6&lDOUBLE COINS", "&7for 10 minutes",
                        "&6&lDOUBLE COINS &7from monster kills for &e10 minutes&7!");
            }
            case "bloodmoon" -> {
                blood = true;
                bloodEnd = now + 5 * 60_000L;
                World w = Bukkit.getWorlds().get(0);
                w.setTime(18000);
                w.setStorm(true);
                w.setThundering(true);
                announce("&4&lBLOOD MOON", "&7Survive. Earn triple coins.",
                        "&4&lBLOOD MOON &7rises! Zombies are faster, but monsters pay &6triple coins&7. Lasts &e5 minutes&7.");
            }
            default -> {
                return false;
            }
        }
        return true;
    }

    private void tick() {
        long now = System.currentTimeMillis();
        if (xp && now > xpEnd) {
            xp = false;
            Msg.broadcast("&7Double XP has ended.");
        }
        if (coins && now > coinsEnd) {
            coins = false;
            Msg.broadcast("&7Double Coins has ended.");
        }
        if (blood && now > bloodEnd) {
            blood = false;
            World w = Bukkit.getWorlds().get(0);
            w.setStorm(false);
            w.setThundering(false);
            w.setTime(0);
            Msg.broadcast("&7The Blood Moon fades. Dawn breaks.");
        }
    }

    @EventHandler
    public void onExp(PlayerExpChangeEvent e) {
        if (xp) e.setAmount(e.getAmount() * 2);
    }

    @EventHandler
    public void onSpawn(CreatureSpawnEvent e) {
        if (blood && e.getEntity() instanceof Zombie z) {
            z.addPotionEffect(new PotionEffect(PotionEffectType.SPEED, 20 * 60 * 10, 1));
        }
    }

    @Override
    public boolean onCommand(CommandSender s, Command cmd, String label, String[] a) {
        if (a.length != 1 || !start(a[0].toLowerCase())) {
            Msg.send(s, "&cUse &e/event <xp|coins|bloodmoon>");
        }
        return true;
    }

    @Override
    public List<String> onTabComplete(CommandSender s, Command cmd, String label, String[] a) {
        return a.length == 1 ? IDS : List.of();
    }
}
