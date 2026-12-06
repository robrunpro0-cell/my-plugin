package com.smp.core;

import io.papermc.paper.datacomponent.item.ResolvableProfile;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.NamespacedKey;
import org.bukkit.Registry;
import org.bukkit.Sound;
import org.bukkit.World;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabCompleter;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Entity;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Mannequin;
import org.bukkit.entity.Player;
import org.bukkit.entity.Villager;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.player.PlayerInteractEntityEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.persistence.PersistentDataType;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Talking NPCs that look like real players (Mannequin entities with a player skin).
 * They are invulnerable and immovable, so they survive PvP, explosions and anything else.
 * An NPC can say lines in rotation and/or run a command for whoever right-clicks it.
 */
public final class NpcManager implements Listener, CommandExecutor, TabCompleter {

    private static final LegacyComponentSerializer AMP = LegacyComponentSerializer.legacyAmpersand();

    private final SmpPlugin plugin;
    private final NamespacedKey key;
    private final File file;
    private final YamlConfiguration data;
    private final Map<String, Integer> progress = new HashMap<>();
    private final Map<UUID, Long> clickCooldown = new HashMap<>();

    NpcManager(SmpPlugin plugin) {
        this.plugin = plugin;
        this.key = new NamespacedKey(plugin, "npc_id");
        this.file = new File(plugin.getDataFolder(), "npcs.yml");
        this.data = YamlConfiguration.loadConfiguration(file);
        Bukkit.getPluginManager().registerEvents(this, plugin);
        plugin.getCommand("npc").setExecutor(this);
        plugin.getCommand("npc").setTabCompleter(this);
    }

    void save() {
        try {
            data.save(file);
        } catch (IOException e) {
            plugin.getLogger().warning("Could not save npcs.yml: " + e.getMessage());
        }
    }

    // ------------------------------------------------------------------ spawning

    private static boolean validSkin(String name) {
        return name != null && name.matches("^[!-~]{1,16}$");
    }

    private static ResolvableProfile profile(String playerName) {
        return ResolvableProfile.resolvableProfile().name(playerName).build();
    }

    private LivingEntity spawnNpc(Location loc, String id) {
        String name = data.getString("npcs." + id + ".name", id);
        String skin = data.getString("npcs." + id + ".skin", "");
        String desc = data.getString("npcs." + id + ".desc", "&7Right-click to talk");
        return loc.getWorld().spawn(loc, Mannequin.class, m -> {
            m.setImmovable(true);
            m.setInvulnerable(true);
            m.setSilent(true);
            m.setPersistent(true);
            m.customName(AMP.deserialize(name));
            m.setCustomNameVisible(true);
            m.setDescription(desc.isEmpty() ? null : AMP.deserialize(desc));
            if (validSkin(skin)) m.setProfile(profile(skin));
            m.getPersistentDataContainer().set(key, PersistentDataType.STRING, id);
        });
    }

    private LivingEntity find(String id) {
        for (World w : Bukkit.getWorlds()) {
            for (LivingEntity e : w.getLivingEntities()) {
                String got = e.getPersistentDataContainer().get(key, PersistentDataType.STRING);
                if (id.equals(got)) return e;
            }
        }
        return null;
    }

    /**
     * Creates the NPC (keeping any edits you made to it if it already exists) and puts it at loc.
     * Used by the lobby builder.
     */
    void placeNpc(String id, String name, Location loc, List<String> lines, String command, String skin, String desc) {
        String base = "npcs." + id;
        if (!data.contains(base)) {
            data.set(base + ".name", name);
            data.set(base + ".lines", new ArrayList<>(lines));
            data.set(base + ".command", command == null ? "" : command);
            data.set(base + ".skin", skin == null ? "" : skin);
            data.set(base + ".desc", desc == null ? "" : desc);
        }
        LivingEntity existing = find(id);
        if (existing != null) existing.teleport(loc);
        else spawnNpc(loc, id);
        save();
    }

    // ------------------------------------------------------------------ interaction

    @EventHandler
    public void onInteract(PlayerInteractEntityEvent e) {
        Entity en = e.getRightClicked();
        String id = en.getPersistentDataContainer().get(key, PersistentDataType.STRING);
        if (id == null) return;
        e.setCancelled(true); // never open a trade window or dialog
        if (e.getHand() != EquipmentSlot.HAND) return;

        Player p = e.getPlayer();
        long now = System.currentTimeMillis();
        if (clickCooldown.getOrDefault(p.getUniqueId(), 0L) > now) return;
        clickCooldown.put(p.getUniqueId(), now + 600);

        List<String> lines = data.getStringList("npcs." + id + ".lines");
        String name = data.getString("npcs." + id + ".name", id);
        if (!lines.isEmpty()) {
            String k = p.getUniqueId() + ":" + id;
            int i = progress.getOrDefault(k, 0) % lines.size();
            progress.put(k, i + 1);
            String line = lines.get(i).replace("%player%", p.getName());
            p.sendMessage(AMP.deserialize(name)
                    .append(Component.text(": ", NamedTextColor.DARK_GRAY))
                    .append(AMP.deserialize("&f" + line)));
        }
        p.playSound(en.getLocation(), Sound.ENTITY_VILLAGER_YES, 1f, 1f);

        String cmd = data.getString("npcs." + id + ".command", "");
        if (!cmd.isEmpty()) {
            Bukkit.getScheduler().runTask(plugin, () -> p.performCommand(cmd));
        }
    }

    /** NPCs survive everything: PvP, explosions, fall damage, lava. */
    @EventHandler
    public void onDamage(EntityDamageEvent e) {
        if (e.getEntity().getPersistentDataContainer().has(key, PersistentDataType.STRING)) {
            e.setCancelled(true);
        }
    }

    // ------------------------------------------------------------------ commands

    private static String join(String[] a, int from) {
        return String.join(" ", Arrays.copyOfRange(a, from, a.length));
    }

    private void msg(CommandSender s, String text) {
        Msg.send(s, text);
    }

    @Override
    public boolean onCommand(CommandSender s, Command cmd, String label, String[] a) {
        if (a.length == 0) {
            msg(s, "&7/npc create <id> <name> | say <id> <line> | clear <id> | rename <id> <name> | skin <id> <playername> | desc <id> <text> | cmd <id> <command|none> | job <id> <profession> | move <id> | remove <id> | list");
            return true;
        }
        String sub = a[0].toLowerCase();

        if (sub.equals("list")) {
            var sec = data.getConfigurationSection("npcs");
            msg(s, sec == null || sec.getKeys(false).isEmpty() ? "&6No NPCs yet." : "&6NPCs: &f" + String.join(", ", sec.getKeys(false)));
            return true;
        }
        if (a.length < 2) {
            msg(s, "&cMissing NPC id.");
            return true;
        }
        String id = a[1].toLowerCase();
        String base = "npcs." + id;

        switch (sub) {
            case "create" -> {
                if (!(s instanceof Player p)) { msg(s, "&cPlayers only."); return true; }
                if (data.contains(base)) { msg(s, "&cThat id already exists."); return true; }
                String name = a.length > 2 ? join(a, 2) : "&e" + id;
                data.set(base + ".name", name);
                data.set(base + ".lines", new ArrayList<String>(List.of("Hello, %player%!")));
                data.set(base + ".command", "");
                data.set(base + ".skin", "");
                data.set(base + ".desc", "&7Right-click to talk");
                spawnNpc(p.getLocation(), id);
                save();
                msg(s, "&aNPC '" + id + "' created. Give it a player skin with &e/npc skin " + id + " <playername>&a, and lines with &e/npc say " + id + " <text>");
            }
            case "say" -> {
                if (!data.contains(base)) { msg(s, "&cNo such NPC."); return true; }
                if (a.length < 3) { msg(s, "&cGive a line of text. Use %player% for the player's name."); return true; }
                List<String> lines = new ArrayList<>(data.getStringList(base + ".lines"));
                lines.add(join(a, 2));
                data.set(base + ".lines", lines);
                save();
                msg(s, "&aAdded line #" + lines.size() + ".");
            }
            case "clear" -> {
                if (!data.contains(base)) { msg(s, "&cNo such NPC."); return true; }
                data.set(base + ".lines", new ArrayList<String>());
                save();
                msg(s, "&aCleared lines.");
            }
            case "rename" -> {
                LivingEntity v = find(id);
                if (v == null || a.length < 3) { msg(s, "&cNPC not found (is its chunk loaded?) or no name given."); return true; }
                String name = join(a, 2);
                data.set(base + ".name", name);
                v.customName(AMP.deserialize(name));
                save();
                msg(s, "&aRenamed.");
            }
            case "skin" -> {
                LivingEntity v = find(id);
                if (v == null || a.length < 3) { msg(s, "&cNPC not found (is its chunk loaded?) or no player name given."); return true; }
                if (!validSkin(a[2])) { msg(s, "&cThat isn't a valid Minecraft username."); return true; }
                if (v instanceof Mannequin m) {
                    m.setProfile(profile(a[2]));
                    data.set(base + ".skin", a[2]);
                    save();
                    msg(s, "&aSkin set to &e" + a[2] + "&a. (Needs an online-mode server to fetch the skin.)");
                } else {
                    msg(s, "&cOnly player-style NPCs can have skins.");
                }
            }
            case "desc" -> {
                LivingEntity v = find(id);
                if (v == null || a.length < 3) { msg(s, "&cNPC not found (is its chunk loaded?) or no text given. Use 'none' to hide it."); return true; }
                String text = join(a, 2);
                boolean none = text.equalsIgnoreCase("none");
                data.set(base + ".desc", none ? "" : text);
                if (v instanceof Mannequin m) m.setDescription(none ? null : AMP.deserialize(text));
                save();
                msg(s, "&aDescription updated.");
            }
            case "cmd" -> {
                if (!data.contains(base) || a.length < 3) { msg(s, "&cUse &e/npc cmd <id> <command without slash | none>"); return true; }
                String c = join(a, 2);
                if (c.equalsIgnoreCase("none")) c = "";
                if (c.startsWith("/")) c = c.substring(1);
                data.set(base + ".command", c);
                save();
                msg(s, c.isEmpty() ? "&aCommand removed." : "&aClicking this NPC now runs &e/" + c + "&a for the player.");
            }
            case "job" -> {
                LivingEntity v = find(id);
                if (!(v instanceof Villager vil) || a.length < 3) { msg(s, "&cOnly villager NPCs have jobs."); return true; }
                Villager.Profession prof = Registry.VILLAGER_PROFESSION.get(NamespacedKey.minecraft(a[2].toLowerCase()));
                if (prof == null) { msg(s, "&cUnknown profession."); return true; }
                vil.setProfession(prof);
                msg(s, "&aJob set.");
            }
            case "move" -> {
                if (!(s instanceof Player p)) { msg(s, "&cPlayers only."); return true; }
                LivingEntity v = find(id);
                if (v == null) { msg(s, "&cNPC not found (is its chunk loaded?)."); return true; }
                v.teleport(p.getLocation());
                msg(s, "&aMoved.");
            }
            case "remove" -> {
                LivingEntity v = find(id);
                if (v != null) v.remove();
                data.set(base, null);
                save();
                msg(s, "&aRemoved.");
            }
            default -> msg(s, "&cUnknown subcommand.");
        }
        return true;
    }

    @Override
    public List<String> onTabComplete(CommandSender s, Command cmd, String label, String[] a) {
        if (a.length == 1) return List.of("create", "say", "clear", "rename", "skin", "desc", "cmd", "job", "move", "remove", "list");
        if (a.length == 2 && !a[0].equalsIgnoreCase("create")) {
            var sec = data.getConfigurationSection("npcs");
            return sec == null ? List.of() : new ArrayList<>(sec.getKeys(false));
        }
        return List.of();
    }
}
