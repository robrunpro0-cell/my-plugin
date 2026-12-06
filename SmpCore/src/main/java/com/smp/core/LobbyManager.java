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
import org.bukkit.scheduler.BukkitRunnable;
import org.bukkit.util.Transformation;
import org.bukkit.util.Vector;
import org.joml.AxisAngle4f;
import org.joml.Vector3f;

import java.io.File;
import java.io.IOException;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.UUID;

/**
 * The spawn city: an 81-block-wide circular plaza with a beacon spire, a floating ring,
 * a water moat with bridges, a flower garden, eight towers, four fountains, four gates,
 * lamp posts, launch pads and four player-skin NPC stations (guide, shop, wilderness, daily).
 * It is built over a few ticks so the server does not freeze.
 */
public final class LobbyManager implements Listener, CommandExecutor {

    private static final int R = 40;          // platform radius
    private static final int CLEAR_H = 28;    // how far above the floor is cleared
    private static final int[] SPOKES = {0, 45, 90, 135, 180, 225, 270, 315};
    private static final LegacyComponentSerializer AMP = LegacyComponentSerializer.legacyAmpersand();
    private static final Material[] FLOWERS = {
            Material.POPPY, Material.DANDELION, Material.CORNFLOWER, Material.AZURE_BLUET,
            Material.ALLIUM, Material.OXEYE_DAISY, Material.SHORT_GRASS, Material.SHORT_GRASS, Material.FERN};

    private final SmpPlugin plugin;
    private final NpcManager npcs;
    private final File file;
    private final YamlConfiguration data;
    private final NamespacedKey holoKey;
    private final Map<UUID, Long> padCooldown = new HashMap<>();
    private final Map<UUID, Long> noFall = new HashMap<>();
    private Location center; // middle of the plaza (the beacon column)
    private Location spawn;  // where players arrive
    private boolean building;
    private int tickCount;

    LobbyManager(SmpPlugin plugin, NpcManager npcs) {
        this.plugin = plugin;
        this.npcs = npcs;
        this.file = new File(plugin.getDataFolder(), "lobby.yml");
        this.data = YamlConfiguration.loadConfiguration(file);
        this.holoKey = new NamespacedKey(plugin, "lobby_holo");
        this.center = data.getLocation("center");
        this.spawn = data.getLocation("spawn");
        if (spawn == null) spawn = center;

        Bukkit.getPluginManager().registerEvents(this, plugin);
        plugin.getCommand("lobby").setExecutor(this);
        plugin.getCommand("spawn").setExecutor(this);

        if (center == null && plugin.getConfig().getBoolean("lobby.auto-build", true)) {
            Bukkit.getScheduler().runTask(plugin, this::autoBuild);
        }
        Bukkit.getScheduler().runTaskTimer(plugin, this::ambient, 20L, 5L);
    }

    // ------------------------------------------------------------------ geometry helpers

    private static int px(double r, double deg) {
        return (int) Math.round(r * Math.cos(Math.toRadians(deg)));
    }

    private static int pz(double r, double deg) {
        return (int) Math.round(r * Math.sin(Math.toRadians(deg)));
    }

    /** Point at radius r along angle deg, shifted sideways by off. */
    private static int sx(double r, double deg, double off) {
        double a = Math.toRadians(deg);
        return (int) Math.round(r * Math.cos(a) - off * Math.sin(a));
    }

    private static int sz(double r, double deg, double off) {
        double a = Math.toRadians(deg);
        return (int) Math.round(r * Math.sin(a) + off * Math.cos(a));
    }

    private static boolean onPath(int dx, int dz) {
        int ax = Math.abs(dx), az = Math.abs(dz);
        return ax <= 1 || az <= 1 || Math.abs(ax - az) <= 1; // 4 axes + 4 diagonals
    }

    private static Material floor(int dx, int dz, double d) {
        if (d <= 2.5) return Material.GOLD_BLOCK;                       // under the beacon
        if (d <= 5.5) return Material.SMOOTH_QUARTZ;
        if (d <= 6.5) return Material.GOLD_BLOCK;
        if (d <= 9.5) {                                                  // sun rays
            int seg = (int) Math.floor(Math.atan2(dz, dx) / (Math.PI / 8));
            return Math.floorMod(seg, 2) == 0 ? Material.POLISHED_BLACKSTONE_BRICKS : Material.QUARTZ_BRICKS;
        }
        if (d <= 10.5) return Material.CHISELED_POLISHED_BLACKSTONE;
        if (d > 39.5) return Material.GILDED_BLACKSTONE;                 // outer edge
        if (d > 38.5) {                                                  // glowing rim
            int seg = (int) Math.floor(Math.atan2(dz, dx) / (Math.PI / 32));
            return Math.floorMod(seg, 2) == 0 ? Material.SEA_LANTERN : Material.CHISELED_POLISHED_BLACKSTONE;
        }
        if (d > 37.0) return Material.POLISHED_BLACKSTONE_BRICKS;
        boolean path = onPath(dx, dz);
        if (d > 33.0) return path ? Material.QUARTZ_BRICKS : Material.GRASS_BLOCK;      // garden
        if (d > 30.0) return path ? Material.QUARTZ_BRICKS : Material.WATER;            // moat + bridges
        if (d > 22.5 && d <= 24.5) return path ? Material.QUARTZ_BRICKS : Material.DARK_PRISMARINE;
        if (path) return Material.QUARTZ_BRICKS;
        return Math.floorMod(dx + dz, 2) == 0 ? Material.POLISHED_BLACKSTONE : Material.POLISHED_BLACKSTONE_BRICKS;
    }

    private static void set(World w, int x, int y, int z, Material m) {
        w.getBlockAt(x, y, z).setType(m, false);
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
        plugin.getLogger().info("Building the spawn city at " + x + ", " + (y + 1) + ", " + z + " ...");
        build(new Location(w, x, y, z), null);
    }

    /** Builds the lobby with its floor at base's block position, over several ticks. */
    void build(Location base, Player notify) {
        if (building) {
            if (notify != null) Msg.send(notify, "&cThe lobby is already being built.");
            return;
        }
        building = true;
        final World w = base.getWorld();
        final int cx = base.getBlockX(), cz = base.getBlockZ(), fy = base.getBlockY();
        final Random rnd = new Random(cx * 31L + cz);
        final int[] row = {-R - 1};

        new BukkitRunnable() {
            @Override
            public void run() {
                try {
                    for (int n = 0; n < 4 && row[0] <= R + 1; n++, row[0]++) {
                        buildRow(w, cx, cz, fy, row[0], rnd);
                    }
                    if (row[0] > R + 1) {
                        cancel();
                        decorate(w, cx, cz, fy);
                        finish(w, cx, cz, fy);
                        building = false;
                        plugin.getLogger().info("Spawn city built.");
                        if (notify != null && notify.isOnline()) {
                            notify.teleport(spawn);
                            Msg.send(notify, "&aThe spawn city is built and set as world spawn.");
                        }
                    }
                } catch (Throwable t) {
                    cancel();
                    building = false;
                    plugin.getLogger().severe("Lobby build failed: " + t);
                    t.printStackTrace();
                }
            }
        }.runTaskTimer(plugin, 1L, 1L);
    }

    private void buildRow(World w, int cx, int cz, int fy, int dx, Random rnd) {
        int minY = w.getMinHeight(), maxY = w.getMaxHeight() - 1;
        for (int dz = -R - 1; dz <= R + 1; dz++) {
            double d = Math.sqrt(dx * dx + dz * dz);
            if (d > R + 0.5) continue;
            int x = cx + dx, z = cz + dz;
            // clear everything above
            for (int y = fy + 1; y <= Math.min(fy + CLEAR_H, maxY); y++) {
                Block b = w.getBlockAt(x, y, z);
                if (!b.getType().isAir()) b.setType(Material.AIR, false);
            }
            // solid foundation below, down to the ground
            for (int y = fy - 1; y >= Math.max(fy - 30, minY); y--) {
                Block b = w.getBlockAt(x, y, z);
                if (b.getType().isSolid()) break;
                b.setType(Material.BLACKSTONE, false);
            }
            Material m = floor(dx, dz, d);
            set(w, x, fy, z, m);
            if (m == Material.WATER) {
                set(w, x, fy - 1, z, Material.SEA_LANTERN); // glowing moat
            } else if (m == Material.GRASS_BLOCK && rnd.nextInt(100) < 24) {
                set(w, x, fy + 1, z, FLOWERS[rnd.nextInt(FLOWERS.length)]);
            }
        }
    }

    private void decorate(World w, int cx, int cz, int fy) {
        // ---- beacon spire
        set(w, cx, fy + 1, cz, Material.BEACON);
        set(w, cx, fy + 2, cz, Material.LIGHT_BLUE_STAINED_GLASS);

        // ---- four pillars holding a floating ring of light
        int[][] corners = {{4, 4}, {-4, 4}, {4, -4}, {-4, -4}};
        for (int[] c : corners) {
            int x = cx + c[0], z = cz + c[1];
            set(w, x, fy + 1, z, Material.CHISELED_QUARTZ_BLOCK);
            for (int y = fy + 2; y <= fy + 10; y++) set(w, x, y, z, Material.QUARTZ_PILLAR);
            set(w, x, fy + 11, z, Material.CHISELED_QUARTZ_BLOCK);
            set(w, x, fy + 12, z, Material.SEA_LANTERN);
        }
        for (int i = 0; i < 72; i++) {
            double deg = i * 5.0;
            set(w, cx + px(5.7, deg), fy + 12, cz + pz(5.7, deg),
                    i % 3 == 0 ? Material.SEA_LANTERN : Material.END_ROD);
        }

        // ---- eight tall towers in the garden
        for (int k = 0; k < 8; k++) {
            double deg = 22.5 + 45 * k;
            int tx = cx + px(35, deg), tz = cz + pz(35, deg);
            for (int ox = -1; ox <= 1; ox++) {
                for (int oz = -1; oz <= 1; oz++) {
                    for (int y = fy + 1; y <= fy + 3; y++) {
                        set(w, tx + ox, y, tz + oz, Material.POLISHED_BLACKSTONE_BRICKS);
                    }
                    set(w, tx + ox, fy + 20, tz + oz, Material.SMOOTH_QUARTZ);
                }
            }
            for (int y = fy + 4; y <= fy + 19; y++) set(w, tx, y, tz, Material.QUARTZ_PILLAR);
            set(w, tx, fy + 21, tz, Material.SEA_LANTERN);
            for (int y = fy + 22; y <= fy + 24; y++) set(w, tx, y, tz, Material.END_ROD);
        }

        // ---- lamp posts along the eight spokes
        double[] lampRadii = {12, 16, 20, 27};
        for (int a : SPOKES) {
            for (double r : lampRadii) {
                for (int side = -1; side <= 1; side += 2) {
                    int x = cx + sx(r, a, side * 3.0), z = cz + sz(r, a, side * 3.0);
                    set(w, x, fy + 1, z, Material.POLISHED_BLACKSTONE_BRICK_WALL);
                    set(w, x, fy + 2, z, Material.POLISHED_BLACKSTONE_BRICK_WALL);
                    set(w, x, fy + 3, z, side < 0 ? Material.LANTERN : Material.SOUL_LANTERN);
                }
            }
        }

        // ---- four fountains
        for (int k = 0; k < 4; k++) {
            double deg = 22.5 + 90 * k;
            int fx = cx + px(17, deg), fz = cz + pz(17, deg);
            for (int ox = -2; ox <= 2; ox++) {
                for (int oz = -2; oz <= 2; oz++) {
                    set(w, fx + ox, fy, fz + oz, Material.SMOOTH_QUARTZ);
                    boolean edge = Math.max(Math.abs(ox), Math.abs(oz)) == 2;
                    set(w, fx + ox, fy + 1, fz + oz, edge ? Material.CHISELED_QUARTZ_BLOCK : Material.WATER);
                }
            }
            set(w, fx, fy, fz, Material.SEA_LANTERN);
        }

        // ---- four gates at the ends of the main paths
        for (int a : new int[]{0, 90, 180, 270}) {
            for (int side = -1; side <= 1; side += 2) {
                int x = cx + sx(36, a, side * 3.0), z = cz + sz(36, a, side * 3.0);
                for (int y = fy + 1; y <= fy + 9; y++) set(w, x, y, z, Material.QUARTZ_PILLAR);
            }
            for (int off = -3; off <= 3; off++) {
                int x = cx + sx(36, a, off), z = cz + sz(36, a, off);
                Material beam = Math.abs(off) == 3 ? Material.GOLD_BLOCK
                        : off == 0 ? Material.SEA_LANTERN : Material.SMOOTH_QUARTZ;
                set(w, x, fy + 10, z, beam);
            }
        }

        // ---- launch pads on the eight spokes
        for (int a : SPOKES) set(w, cx + px(14, a), fy, cz + pz(14, a), Material.SLIME_BLOCK);

        // ---- pedestals for the four NPC stations
        for (int a : new int[]{0, 90, 180, 270}) {
            int nx = cx + px(8, a), nz = cz + pz(8, a);
            for (int ox = -1; ox <= 1; ox++) {
                for (int oz = -1; oz <= 1; oz++) set(w, nx + ox, fy, nz + oz, Material.SMOOTH_QUARTZ);
            }
            set(w, nx, fy, nz, Material.GOLD_BLOCK);
        }
    }

    private void finish(World w, int cx, int cz, int fy) {
        Location mid = new Location(w, cx + 0.5, fy + 1, cz + 0.5);

        // floating title (replace any old one)
        for (Entity e : w.getNearbyEntities(mid, R + 2, 45, R + 2)) {
            if (e instanceof TextDisplay && e.getPersistentDataContainer().has(holoKey, PersistentDataType.BYTE)) e.remove();
        }
        spawnHolo(mid.clone().add(0, 16, 0));

        center = mid.clone();
        spawn = new Location(w, cx + 0.5, fy + 1, cz + 12.5, 180f, 0f); // south side, facing the spire
        data.set("center", center);
        data.set("spawn", spawn);
        save();
        w.setSpawnLocation(spawn);
        w.setGameRule(GameRule.SPAWN_RADIUS, 0);

        placeNpcs(w, cx, cz, fy);
    }

    private void placeNpcs(World w, int cx, int cz, int fy) {
        String[] ids = {"shop", "guide", "rtp", "daily"};
        int[] angles = {0, 90, 180, 270};
        String[] names = {"&6&lShopkeeper", "&b&lGuide", "&a&lExplorer", "&e&lBanker"};
        String[] descs = {"&7Click to open the shop", "&7Click for tips", "&7Click for a random teleport", "&7Click for your daily reward"};
        String[] commands = {"shop", "", "rtp", "daily"};
        String[] defaultSkins = {"jeb_", "Notch", "Dinnerbone", "Grumm"};
        List<List<String>> lines = List.of(
                List.of("Welcome, %player%! Spend your coins on supplies."),
                List.of("Welcome to the server, %player%!",
                        "Step on the slime pads to launch across the city.",
                        "Use /sethome to save your base and /home to return.",
                        "Earn coins from monsters and /daily, then spend them at the shop.",
                        "Play to rank up! Check your progress with /playtime.",
                        "Use /spawn or /hub any time to come back here."),
                List.of("Ready for an adventure, %player%? Off you go!"),
                List.of("Here's your daily reward, %player%!"));
        for (int i = 0; i < 4; i++) {
            int ox = px(8, angles[i]), oz = pz(8, angles[i]);
            float yaw = (float) Math.toDegrees(Math.atan2(ox, -oz)); // face the spire
            Location loc = new Location(w, cx + ox + 0.5, fy + 1, cz + oz + 0.5, yaw, 0f);
            String skin = plugin.getConfig().getString("lobby.skins." + ids[i], defaultSkins[i]);
            npcs.placeNpc(ids[i], names[i], loc, lines.get(i), commands[i], skin, descs[i]);
        }
    }

    private void spawnHolo(Location loc) {
        loc.getWorld().spawn(loc, TextDisplay.class, t -> {
            Component name = AMP.deserialize(plugin.getConfig().getString("server-name", "My SMP"));
            t.text(name
                    .append(Component.newline())
                    .append(Component.text("Survival SMP", NamedTextColor.GRAY))
                    .append(Component.newline())
                    .append(Component.text("Play, earn, rank up!", NamedTextColor.GREEN)));
            t.setBillboard(Display.Billboard.CENTER);
            t.setShadowed(true);
            t.setDefaultBackground(false);
            t.setBackgroundColor(Color.fromARGB(0, 0, 0, 0));
            t.setAlignment(TextDisplay.TextAlignment.CENTER);
            t.setTransformation(new Transformation(new Vector3f(), new AxisAngle4f(),
                    new Vector3f(4f, 4f, 4f), new AxisAngle4f()));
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
        if (center == null || building) return;
        World w = center.getWorld();
        if (w == null || w.getPlayers().isEmpty()) return;
        tickCount++;
        if (tickCount % 480 == 0) fireworkShow(w); // about every 2 minutes

        double cx = center.getX(), cz = center.getZ(), base = center.getY();

        // sparkle spiral climbing around the beacon
        for (int k = 0; k < 4; k++) {
            double ang = tickCount * 0.25 + k * Math.PI / 2;
            double y = base + (tickCount % 40) * 0.3;
            w.spawnParticle(Particle.END_ROD, cx + Math.cos(ang) * 6.5, y, cz + Math.sin(ang) * 6.5, 1, 0, 0, 0, 0);
        }
        // glitter on the floating ring
        for (int k = 0; k < 4; k++) {
            double ang = Math.random() * Math.PI * 2;
            w.spawnParticle(Particle.END_ROD, cx + Math.cos(ang) * 5.7, base + 11.5, cz + Math.sin(ang) * 5.7, 1, 0, 0.2, 0, 0.01);
        }
        // sparks over launch pads
        for (int a : SPOKES) {
            w.spawnParticle(Particle.END_ROD, cx + px(14, a), base + 0.3, cz + pz(14, a), 2, 0.25, 0.1, 0.25, 0.03);
        }
        // fountain spray
        for (int k = 0; k < 4; k++) {
            double deg = 22.5 + 90 * k;
            w.spawnParticle(Particle.CLOUD, cx + px(17, deg), base + 1.6, cz + pz(17, deg), 3, 0.3, 0.3, 0.3, 0.02);
        }
        // sparkle on tower tops
        if (tickCount % 3 == 0) {
            for (int k = 0; k < 8; k++) {
                double deg = 22.5 + 45 * k;
                w.spawnParticle(Particle.END_ROD, cx + px(35, deg), base + 24, cz + pz(35, deg), 1, 0.2, 0.3, 0.2, 0.01);
            }
        }
    }

    private void fireworkShow(World w) {
        for (int k = 0; k < 8; k++) {
            double deg = 22.5 + 45 * k;
            Location l = center.clone().add(px(10, deg), 1, pz(10, deg));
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
        double r = plugin.getConfig().getDouble("lobby.protect-radius", 56);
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
        noFall.put(p.getUniqueId(), now + 12000);

        Vector dir = to.getDirection().setY(0);
        if (dir.lengthSquared() < 0.01) dir = new Vector(0, 0, 0);
        else dir.normalize().multiply(2.0);
        p.setVelocity(dir.setY(1.5));
        p.playSound(p.getLocation(), Sound.ENTITY_FIREWORK_ROCKET_LAUNCH, 1f, 1f);
        p.getWorld().spawnParticle(Particle.CLOUD, p.getLocation(), 25, 0.3, 0.1, 0.3, 0.05);
    }

    // ------------------------------------------------------------------ commands

    @Override
    public boolean onCommand(CommandSender s, Command cmd, String label, String[] a) {
        if (cmd.getName().equalsIgnoreCase("spawn")) {
            if (!(s instanceof Player p)) return true;
            if (spawn == null) {
                Msg.send(p, "&cNo spawn city has been built yet.");
                return true;
            }
            p.teleport(spawn);
            p.playSound(spawn, Sound.ENTITY_ENDERMAN_TELEPORT, 1f, 1f);
            return true;
        }

        // /lobby build  |  /lobby set
        if (!(s instanceof Player p)) {
            s.sendMessage("Players only.");
            return true;
        }
        if (a.length >= 1 && a[0].equalsIgnoreCase("build")) {
            Location l = p.getLocation();
            l.setY(l.getBlockY() - 1); // the block you stand on becomes the plaza floor
            Msg.send(p, "&eBuilding the spawn city around you (replaces an 81x81 area, takes a few seconds)...");
            build(l, p);
            return true;
        }
        if (a.length >= 1 && a[0].equalsIgnoreCase("set")) {
            spawn = p.getLocation();
            data.set("spawn", spawn);
            save();
            p.getWorld().setSpawnLocation(spawn);
            Msg.send(p, "&aSpawn point set here.");
            return true;
        }
        Msg.send(p, "&7/lobby build - build the spawn city where you stand | /lobby set - move the spawn point only");
        return true;
    }
}
