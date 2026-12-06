package com.smp.core;

import org.bukkit.Bukkit;
import org.bukkit.HeightMap;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Sound;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;

import java.util.EnumSet;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;

/** /rtp - teleports a player to a random safe spot in the overworld. */
public final class RtpManager implements CommandExecutor {

    private static final Set<Material> BAD = EnumSet.of(
            Material.MAGMA_BLOCK, Material.CACTUS, Material.CAMPFIRE, Material.SOUL_CAMPFIRE);

    private final SmpPlugin plugin;
    private final Map<UUID, Long> cooldown = new HashMap<>();
    private final Set<UUID> searching = new HashSet<>();

    RtpManager(SmpPlugin plugin) {
        this.plugin = plugin;
        plugin.getCommand("rtp").setExecutor(this);
    }

    @Override
    public boolean onCommand(CommandSender s, Command cmd, String label, String[] a) {
        if (!(s instanceof Player p)) return true;
        World w = p.getWorld();
        if (w.getEnvironment() != World.Environment.NORMAL) {
            Msg.send(p, "&c/rtp only works in the overworld.");
            return true;
        }
        long now = System.currentTimeMillis();
        Long until = cooldown.get(p.getUniqueId());
        if (until != null && until > now) {
            long left = (until - now) / 1000;
            Msg.send(p, "&cYou can use /rtp again in &e" + (left / 60) + "m " + (left % 60) + "s&c.");
            return true;
        }
        if (!searching.add(p.getUniqueId())) return true;
        Msg.send(p, "&7Searching for a safe spot...");
        attempt(p, w, 15);
        return true;
    }

    private void attempt(Player p, World w, int tries) {
        if (!p.isOnline()) {
            searching.remove(p.getUniqueId());
            return;
        }
        if (tries <= 0) {
            searching.remove(p.getUniqueId());
            Msg.send(p, "&cCouldn't find a safe spot, try again.");
            return;
        }
        int r = plugin.getConfig().getInt("rtp.radius", 3000);
        ThreadLocalRandom rnd = ThreadLocalRandom.current();
        int x = rnd.nextInt(-r, r + 1);
        int z = rnd.nextInt(-r, r + 1);
        w.getChunkAtAsync(x >> 4, z >> 4).thenAccept(chunk ->
                Bukkit.getScheduler().runTask(plugin, () -> {
                    Location spot = safeSpot(w, x, z);
                    if (spot == null) {
                        attempt(p, w, tries - 1);
                        return;
                    }
                    searching.remove(p.getUniqueId());
                    if (!p.isOnline()) return;
                    p.teleport(spot);
                    long cd = plugin.getConfig().getInt("rtp.cooldown-minutes", 5) * 60_000L;
                    cooldown.put(p.getUniqueId(), System.currentTimeMillis() + cd);
                    p.playSound(spot, Sound.ENTITY_ENDERMAN_TELEPORT, 1f, 1f);
                    Msg.send(p, "&aTeleported to &e" + x + ", " + spot.getBlockY() + ", " + z + "&a.");
                }));
    }

    private Location safeSpot(World w, int x, int z) {
        int y = w.getHighestBlockYAt(x, z, HeightMap.MOTION_BLOCKING_NO_LEAVES);
        Block ground = w.getBlockAt(x, y, z);
        Material m = ground.getType();
        if (!m.isSolid() || BAD.contains(m)) return null;
        Block feet = ground.getRelative(BlockFace.UP);
        Block head = feet.getRelative(BlockFace.UP);
        if (!feet.isPassable() || feet.isLiquid() || !head.isPassable() || head.isLiquid()) return null;
        Location loc = new Location(w, x + 0.5, y + 1, z + 0.5);
        if (!w.getWorldBorder().isInside(loc)) return null;
        return loc;
    }
}
