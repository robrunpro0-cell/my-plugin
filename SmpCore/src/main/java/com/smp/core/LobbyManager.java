package com.smp.core;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer;
import org.bukkit.Bukkit;
import org.bukkit.Color;
import org.bukkit.FireworkEffect;
import org.bukkit.GameRule;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.Tag;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Display;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Firework;
import org.bukkit.entity.Player;
import org.bukkit.entity.TextDisplay;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockExplodeEvent;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.EntityExplodeEvent;
import org.bukkit.event.entity.FoodLevelChangeEvent;
import org.bukkit.event.player.PlayerBucketEmptyEvent;
import org.bukkit.event.player.PlayerMoveEvent;
import org.bukkit.inventory.meta.FireworkMeta;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.util.Transformation;
import org.bukkit.util.Vector;
import org.joml.AxisAngle4f;
import org.joml.Vector3f;

import java.io.File;
import java.io.IOException;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Builds and runs the spawn lobby: a glowing quartz/blackstone platform with a beacon,
 * pillars, launch pads, a floating title, a greeter NPC, particles and spawn protection.
 */
public final class LobbyManager implements Listener, CommandExecutor {

    private static final int R = 16; // platform radius
    private static final LegacyComponentSerializer AMP = LegacyComponentSerializer.legacyAmpersand();

    private final SmpPlugin plugin;
    private final NpcManager npcs;
    private final File file;
    private final YamlConfiguration data;
    private final NamespacedKey holoKey;
    private final Map<UUID, Long> padCooldown = new HashMap<>();
    private final Map<UUID, Long> noFall = new HashMap<>();
    private Location center; // the spawn point, middle of the platform
    private int tickCount;

    LobbyManager(SmpPlugin plugin, NpcManager npcs) {
        this.plugin = plugin;
        this.npcs = npcs;
        this.file = new File(plugin.getDataFolder(), "lobby.yml");
        this.data = YamlConfiguration.loadConfiguration(file);
        this.holoKey = new NamespacedKey(plugin, "lobby_holo");
        this.center = data.getLocation("center");

        Bukkit.getPluginManager().registerEvents(this, plugin);
        plugin.getCommand("lobby").setExecutor(this);
        plugin.getCommand("spawn").setExecutor(this);

        if (center == null && plugin.getConfig().getBoolean("lobby.auto-build", true)) {
            Bukkit.getScheduler().runTask(plugin, this::autoBuild);
        }
        Bukkit.getScheduler().runTaskTimer(plugin, this::ambient, 20L, 5L);
    }

    // ------------------------------------------------------------------ building

    private void autoBuild() {
        World w = Bukkit.getWorlds().get(0);
        Location sp = w.getSpawnLocation();
        int x = sp.getBlockX(), z = sp.getBlockZ();
        int y = w.getHighestBlockYAt(x, z);
        while (y > w.getMinHeight() + 5) {
            Material m = w.getBlockAt(x, y, z).getType();
            if (m.isAir() || Tag.LEAVES.isTagged(m) || Tag.LOGS.isTagged(m)) y--;
            else break;
        }
        build(new Location(w, x, y, z));
        plugin.getLogger().info("Spawn lobby built at " + x + ", " + (y + 1) + ", " + z);
    }

    private static Material floor(int dx, int dz, double d) {
        if (Math.abs(dx) <= 1 && Math.abs(dz) <= 1) return Material.GOLD_BLOCK;      // beacon base
        if (d <= 4.5) return Material.SMOOTH_QUARTZ;                                  // inner circle
        if (d <= 5.5) return Material.GOLD_BLOCK;                                     // gold ring
        if (d > 15.5) return Material.GILDED_BLACKSTONE;                              // outer edge
        if (d > 14.5) {                                                               // glowing rim
            int seg = (int) Math.floor(Math.atan2(dz, dx) / (Math.PI / 16));
            return Math.floorMod(seg, 2) == 0 ? Material.SEA_LANTERN : Material.CHISELED_POLISHED_BLACKSTONE;
        }
        if (Math.abs(dx) <= 1 || Math.abs(dz) <= 1) return Material.QUARTZ_BRICKS;   // four paths
        return Math.floorMod(dx + dz, 2) == 0                                         // checkerboard
                ? Material.POLISHED_BLACKSTONE : Material.POLISHED_BLACKSTONE_BRICKS;
    }

    private static void set(World w, int x, int y, int z, Material m) {
        w.getBlockAt(x, y, z).setType(m, false);
    }

    /** Builds the lobby with its floor at base's block position. */
    void build(Location base) {
        World w = base.getWorld();
        int cx = base.getBlockX(), cz = base.getBlockZ(), fy = base.getBlockY();
        int minY = w.getMinHeight(), maxY = w.getMaxHeight() - 1;

        for (int dx = -R - 1; dx <= R + 1; dx++) {
            for (int dz = -R - 1; dz <= R + 1; dz++) {
                double d = Math.sqrt(dx * dx + dz * dz);
                if (d > R + 0.5) continue;
                // clear the air above
                for (int y = fy + 1; y <= Math.min(fy + 16, maxY); y++) set(w, cx + dx, y, cz + dz, Material.AIR);
                // solid foundation below, down to the ground
                for (int y = fy - 1; y >= Math.max(fy - 14, minY); y--) {
                    Block b = w.getBlockAt(cx + dx, y, cz + dz);
                    if (b.getType().isSolid()) break;
                    b.setType(Material.BLACKSTONE, false);
                }
                set(w, cx + dx, fy, cz + dz, floor(dx, dz, d));
            }
        }

        // beacon with a light blue beam
        set(w, cx, fy + 1, cz, Material.BEACON);
        set(w, cx, fy + 2, cz, Material.LIGHT_BLUE_STAINED_GLASS);

        // four glowing pillars
        int[][] corners = {{8, 8}, {-8, 8}, {8, -8}, {-8, -8}};
        for (int[] c : corners) {
            int px = cx + c[0], pz = cz + c[1];
            set(w, px, fy + 1, pz, Material.CHISELED_QUARTZ_BLOCK);
            for (int y = fy + 2; y <= fy + 6; y++) set(w, px, y, pz, Material.QUARTZ_PILLAR);
            set(w, px, fy + 7, pz, Material.CHISELED_QUARTZ_BLOCK);
            set(w, px, fy + 8, pz, Material.SEA_LANTERN);
            set(w, px, fy + 9, pz, Material.END_ROD);
        }

        // launch pads (slime blocks on the paths)
        int[][] pads = {{10, 0}, {-10, 0}, {0, 10}, {0, -10}};
        for (int[] p : pads) set(w, cx + p[0], fy, cz + p[1], Material.SLIME_BLOCK);

        // floating title
        Location mid = new Location(w, cx + 0.5, fy + 1, cz + 0.5);
        for (Entity e : w.getNearbyEntities(mid, R + 2, 30, R + 2)) {
            if (e instanceof TextDisplay && e.getPersistentDataContainer().has(holoKey, PersistentDataType.BYTE)) e.remove();
        }
        spawnHolo(mid.clone().add(0, 5.5, 0));

        // save + make it the world spawn
        center = new Location(w, cx + 0.5, fy + 1, cz + 0.5, 0f, 0f);
        data.set("center", center);
        save();
        w.setSpawnLocation(cx, fy + 1, cz);
        w.setGameRule(GameRule.SPAWN_RADIUS, 0);

        // greeter NPC
        npcs.ensureNpc("guide", "&b&lGuide",
                new Location(w, cx + 0.5, fy + 1, cz + 5.5, 180f, 0f),
                List.of("Welcome to the server, %player%!",
                        "Step on the slime pads to launch across spawn.",
                        "Use /sethome to save your base and /home to return.",
                        "Play to rank up! Check your progress with /playtime.",
                        "Use /spawn any time to come back here."));
    }

    private void spawnHolo(Location loc) {
        loc.getWorld().spawn(loc, TextDisplay.class, t -> {
            Component name = AMP.deserialize(plugin.getConfig().getString("server-name", "My SMP"));
            t.text(name
                    .append(Component.newline())
                    .append(Component.text("Survival SMP", NamedTextColor.GRAY))
                    .append(Component.newline())
                    .append(Component.text("Play to rank up!", NamedTextColor.GREEN)));
            t.setBillboard(Display.Billboard.CENTER);
            t.setShadowed(true);
            t.setDefaultBackground(false);
            t.setBackgroundColor(Color.fromARGB(0, 0, 0, 0));
            t.setAlignment(TextDisplay.TextAlignment.CENTER);
            t.setTransformation(new Transformation(new Vector3f(), new AxisAngle4f(),
                    new Vector3f(3f, 3f, 3f), new AxisAngle4f()));
            t.setPersistent(true);
            t.getPersistentDataContainer().set(holoKey, PersistentDataType.BYTE, (byte) 1);
        });
    }

    private void save() {
        try {
            data.save(file);
        } catch (IOException e) {
            plugin.getLogger().warning("Could not save lobby.yml: " + e.getMessage());
        }
    }

    // ------------------------------------------------------------------ ambience

    private void ambient() {
        if (center == null) return;
        World w = center.getWorld();
        if (w == null || w.getPlayers().isEmpty()) return;
        tickCount++;
        if (tickCount % 480 == 0) fireworkShow(w); // about every 2 minutes
        double cx = center.getX(), cz = center.getZ(), base = center.getY();

        // spinning sparkle spiral around the gold ring
        for (int k = 0; k < 4; k++) {
            double ang = tickCount * 0.25 + k * Math.PI / 2;
            double y = base + (tickCount % 24) * 0.15;
            w.spawnParticle(Particle.END_ROD, cx + Math.cos(ang) * 5.0, y, cz + Math.sin(ang) * 5.0, 1, 0, 0, 0, 0);
        }
        // sparks over the launch pads
        int[][] pads = {{10, 0}, {-10, 0}, {0, 10}, {0, -10}};
        for (int[] p : pads) {
            w.spawnParticle(Particle.END_ROD, cx + p[0], base + 0.3, cz + p[1], 2, 0.25, 0.1, 0.25, 0.03);
        }
    }

    private void fireworkShow(World w) {
        for (int i = 0; i < 4; i++) {
            double ang = i * Math.PI / 2;
            Location l = center.clone().add(Math.cos(ang) * 6, 1, Math.sin(ang) * 6);
            w.spawn(l, Firework.class, fw -> {
                FireworkMeta m = fw.getFireworkMeta();
                m.addEffect(FireworkEffect.builder()
                        .with(FireworkEffect.Type.BALL_LARGE)
                        .withColor(Color.YELLOW, Color.ORANGE, Color.WHITE)
                        .withFade(Color.RED)
                        .flicker(true)
                        .build());
                m.setPower(1);
                fw.setFireworkMeta(m);
            });
        }
    }

    // ------------------------------------------------------------------ protection + pads

    private boolean inLobby(Location l) {
        if (center == null || l.getWorld() == null || !l.getWorld().equals(center.getWorld())) return false;
        double r = plugin.getConfig().getDouble("lobby.protect-radius", 24);
        double dx = l.getX() - center.getX(), dz = l.getZ() - center.getZ();
        return dx * dx + dz * dz <= r * r;
    }

    private boolean blocked(Player p, Location l) {
        if (p.hasPermission("smp.admin") || !inLobby(l)) return false;
        p.sendActionBar(Component.text("Spawn is protected.", NamedTextColor.RED));
        return true;
    }

    @EventHandler
    public void onBreak(BlockBreakEvent e) {
        if (blocked(e.getPlayer(), e.getBlock().getLocation())) e.setCancelled(true);
    }

    @EventHandler
    public void onPlace(BlockPlaceEvent e) {
        if (blocked(e.getPlayer(), e.getBlock().getLocation())) e.setCancelled(true);
    }

    @EventHandler
    public void onBucket(PlayerBucketEmptyEvent e) {
        if (blocked(e.getPlayer(), e.getBlock().getLocation())) e.setCancelled(true);
    }

    @EventHandler
    public void onPvp(EntityDamageByEntityEvent e) {
        if (e.getEntity() instanceof Player && e.getDamager() instanceof Player && inLobby(e.getEntity().getLocation())) {
            e.setCancelled(true);
        }
    }

    @EventHandler
    public void onFall(EntityDamageEvent e) {
        if (!(e.getEntity() instanceof Player p) || e.getCause() != EntityDamageEvent.DamageCause.FALL) return;
        long until = noFall.getOrDefault(p.getUniqueId(), 0L);
        if (System.currentTimeMillis() < until || inLobby(p.getLocation())) e.setCancelled(true);
    }

    @EventHandler
    public void onHunger(FoodLevelChangeEvent e) {
        if (e.getEntity() instanceof Player p && inLobby(p.getLocation())) e.setCancelled(true);
    }

    @EventHandler
    public void onExplode(EntityExplodeEvent e) {
        e.blockList().removeIf(b -> inLobby(b.getLocation()));
    }

    @EventHandler
    public void onBlockExplode(BlockExplodeEvent e) {
        e.blockList().removeIf(b -> inLobby(b.getLocation()));
    }

    @EventHandler
    public void onMove(PlayerMoveEvent e) {
        Location to = e.getTo();
        if (center == null || to == null) return;
        Location from = e.getFrom();
        if (from.getBlockX() == to.getBlockX() && from.getBlockY() == to.getBlockY() && from.getBlockZ() == to.getBlockZ()) return;
        if (to.getBlock().getRelative(BlockFace.DOWN).getType() != Material.SLIME_BLOCK) return;
        if (!inLobby(to)) return;

        Player p = e.getPlayer();
        long now = System.currentTimeMillis();
        if (padCooldown.getOrDefault(p.getUniqueId(), 0L) > now) return;
        padCooldown.put(p.getUniqueId(), now + 1500);
        noFall.put(p.getUniqueId(), now + 10000);

        Vector dir = to.getDirection().setY(0);
        if (dir.lengthSquared() < 0.01) dir = new Vector(0, 0, 0);
        else dir.normalize().multiply(1.6);
        p.setVelocity(dir.setY(1.3));
        p.playSound(p.getLocation(), Sound.ENTITY_FIREWORK_ROCKET_LAUNCH, 1f, 1f);
        p.getWorld().spawnParticle(Particle.CLOUD, p.getLocation(), 20, 0.3, 0.1, 0.3, 0.05);
    }

    // ------------------------------------------------------------------ commands

    @Override
    public boolean onCommand(CommandSender s, Command cmd, String label, String[] a) {
        if (cmd.getName().equalsIgnoreCase("spawn")) {
            if (!(s instanceof Player p)) return true;
            if (center == null) {
                p.sendMessage(Component.text("No spawn lobby has been built yet.", NamedTextColor.RED));
                return true;
            }
            p.teleport(center);
            p.playSound(center, Sound.ENTITY_ENDERMAN_TELEPORT, 1f, 1f);
            return true;
        }

        // /lobby build  |  /lobby set
        if (!(s instanceof Player p)) {
            s.sendMessage("Players only.");
            return true;
        }
        if (a.length >= 1 && a[0].equalsIgnoreCase("build")) {
            Location l = p.getLocation();
            l.setY(l.getBlockY() - 1); // the block you stand on becomes the lobby floor
            p.sendMessage(Component.text("Building the lobby around you (this replaces a 33x33 area)...", NamedTextColor.YELLOW));
            build(l);
            p.teleport(center);
            p.sendMessage(Component.text("Lobby built and set as world spawn.", NamedTextColor.GREEN));
            return true;
        }
        if (a.length >= 1 && a[0].equalsIgnoreCase("set")) {
            center = p.getLocation();
            data.set("center", center);
            save();
            p.getWorld().setSpawnLocation(center);
            p.sendMessage(Component.text("Spawn point set here.", NamedTextColor.GREEN));
            return true;
        }
        p.sendMessage(Component.text("/lobby build - build the lobby where you stand | /lobby set - set spawn point only", NamedTextColor.GRAY));
        return true;
    }
}
