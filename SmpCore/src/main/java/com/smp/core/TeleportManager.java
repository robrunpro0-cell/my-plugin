package com.smp.core;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.event.ClickEvent;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Sound;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.player.PlayerTeleportEvent;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/** /tpa, /tpaccept, /tpdeny and /back (also tells you where you died). */
public final class TeleportManager implements Listener, CommandExecutor {

    private static final long EXPIRE_MS = 60_000L;

    private final SmpPlugin plugin;
    private final Map<UUID, UUID> requests = new HashMap<>();   // target -> requester
    private final Map<UUID, Long> expiry = new HashMap<>();     // target -> expiry time
    private final Map<UUID, Location> back = new HashMap<>();
    private final Set<UUID> backing = new HashSet<>();

    TeleportManager(SmpPlugin plugin) {
        this.plugin = plugin;
        Bukkit.getPluginManager().registerEvents(this, plugin);
        for (String c : new String[]{"tpa", "tpaccept", "tpdeny", "back"}) plugin.getCommand(c).setExecutor(this);
    }

    @EventHandler
    public void onDeath(PlayerDeathEvent e) {
        Player p = e.getEntity();
        Location l = p.getLocation();
        back.put(p.getUniqueId(), l);
        Msg.send(p, "&cYou died at &f" + l.getBlockX() + ", " + l.getBlockY() + ", " + l.getBlockZ()
                + " &7(" + l.getWorld().getName() + ") &8- &7use &e/back &7to return.");
    }

    @EventHandler
    public void onTeleport(PlayerTeleportEvent e) {
        if (backing.contains(e.getPlayer().getUniqueId())) return;
        back.put(e.getPlayer().getUniqueId(), e.getFrom());
    }

    @Override
    public boolean onCommand(CommandSender s, Command cmd, String label, String[] a) {
        if (!(s instanceof Player p)) return true;
        UUID id = p.getUniqueId();
        switch (cmd.getName().toLowerCase()) {
            case "tpa" -> {
                Player t = a.length == 1 ? Bukkit.getPlayerExact(a[0]) : null;
                if (t == null) { Msg.send(p, "&cUse &e/tpa <player>&c (they must be online)."); return true; }
                if (t.equals(p)) { Msg.send(p, "&cYou can't teleport to yourself."); return true; }
                requests.put(t.getUniqueId(), id);
                expiry.put(t.getUniqueId(), System.currentTimeMillis() + EXPIRE_MS);
                Msg.send(p, "&7Teleport request sent to &e" + t.getName() + "&7. It expires in 60 seconds.");
                t.sendMessage(Msg.c("&e" + p.getName() + " &7wants to teleport to you. ")
                        .append(Component.text("[ACCEPT]", NamedTextColor.GREEN)
                                .clickEvent(ClickEvent.runCommand("/tpaccept")))
                        .append(Component.text(" "))
                        .append(Component.text("[DENY]", NamedTextColor.RED)
                                .clickEvent(ClickEvent.runCommand("/tpdeny"))));
                t.playSound(t.getLocation(), Sound.BLOCK_NOTE_BLOCK_PLING, 1f, 1.5f);
            }
            case "tpaccept" -> {
                UUID from = requests.remove(id);
                Long until = expiry.remove(id);
                Player r = from == null ? null : Bukkit.getPlayer(from);
                if (r == null || until == null || until < System.currentTimeMillis()) {
                    Msg.send(p, "&cYou have no pending teleport request.");
                    return true;
                }
                r.teleport(p.getLocation());
                r.playSound(r.getLocation(), Sound.ENTITY_ENDERMAN_TELEPORT, 1f, 1f);
                Msg.send(r, "&aTeleported to &e" + p.getName() + "&a.");
                Msg.send(p, "&aAccepted &e" + r.getName() + "&a's request.");
            }
            case "tpdeny" -> {
                UUID from = requests.remove(id);
                expiry.remove(id);
                if (from == null) { Msg.send(p, "&cYou have no pending teleport request."); return true; }
                Msg.send(p, "&7Request denied.");
                Player r = Bukkit.getPlayer(from);
                if (r != null) Msg.send(r, "&c" + p.getName() + " denied your teleport request.");
            }
            case "back" -> {
                Location l = back.get(id);
                if (l == null) { Msg.send(p, "&cNothing to go back to."); return true; }
                backing.add(id);
                Location here = p.getLocation();
                p.teleport(l);
                backing.remove(id);
                back.put(id, here); // /back again returns you
                p.playSound(l, Sound.ENTITY_ENDERMAN_TELEPORT, 1f, 1f);
                Msg.send(p, "&aTeleported back.");
            }
            default -> { }
        }
        return true;
    }
}
