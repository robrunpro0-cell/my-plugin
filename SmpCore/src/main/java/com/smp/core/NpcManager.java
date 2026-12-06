package com.smp.core;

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
import org.bukkit.entity.Player;
import org.bukkit.entity.Villager;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerInteractEntityEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.persistence.PersistentDataType;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

public final class NpcManager implements Listener, CommandExecutor, TabCompleter {

    private static final LegacyComponentSerializer AMP = LegacyComponentSerializer.legacyAmpersand();

    private final SmpPlugin plugin;
    private final NamespacedKey key;
    private final File file;
    private final YamlConfiguration data;
    // which line each player is on, per NPC
    private final Map<String, Integer> progress = new HashMap<>();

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


    private Villager spawnVillager(Location loc, String id, String name) {
        return loc.getWorld().spawn(loc, Villager.class, v -> {
            v.setAI(false);
            v.setInvulnerable(true);
            v.setSilent(true);
            v.setPersistent(true);
            v.setRemoveWhenFarAway(false);
            v.customName(AMP.deserialize(name));
            v.setCustomNameVisible(true);
            v.getPersistentDataContainer().set(key, PersistentDataType.STRING, id);
        });
    }

    /** Creates an NPC only if one with this id does not exist yet. */
    void ensureNpc(String id, String name, Location loc, List<String> lines) {
        if (data.contains("npcs." + id)) return;
        data.set("npcs." + id + ".name", name);
        data.set("npcs." + id + ".lines", new ArrayList<>(lines));
        Villager v = spawnVillager(loc, id, name);
        v.setProfession(Villager.Profession.LIBRARIAN);
        v.setVillagerLevel(5);
        save();
    }

    private Villager find(String id) {
        for (World w : Bukkit.getWorlds()) {
            for (Villager v : w.getEntitiesByClass(Villager.class)) {
                String got = v.getPersistentDataContainer().get(key, PersistentDataType.STRING);
                if (id.equals(got)) return v;
            }
        }
        return null;
    }

    @EventHandler
    public void onInteract(PlayerInteractEntityEvent e) {
        Entity en = e.getRightClicked();
        String id = en.getPersistentDataContainer().get(key, PersistentDataType.STRING);
        if (id == null) return;
        e.setCancelled(true); // never open the trade window
        if (e.getHand() != EquipmentSlot.HAND) return;

        Player p = e.getPlayer();
        List<String> lines = data.getStringList("npcs." + id + ".lines");
        String name = data.getString("npcs." + id + ".name", id);
        String line;
        if (lines.isEmpty()) {
            line = "...";
        } else {
            String k = p.getUniqueId() + ":" + id;
            int i = progress.getOrDefault(k, 0) % lines.size();
            line = lines.get(i);
            progress.put(k, i + 1);
        }
        line = line.replace("%player%", p.getName());
        p.sendMessage(AMP.deserialize(name)
                .append(Component.text(": ", NamedTextColor.DARK_GRAY))
                .append(AMP.deserialize("&f" + line)));
        p.playSound(en.getLocation(), Sound.ENTITY_VILLAGER_YES, 1f, 1f);
    }

    private static String join(String[] a, int from) {
        return String.join(" ", java.util.Arrays.copyOfRange(a, from, a.length));
    }

    private void msg(CommandSender s, String text, NamedTextColor c) {
        s.sendMessage(Component.text(text, c));
    }

    @Override
    public boolean onCommand(CommandSender s, Command cmd, String label, String[] a) {
        if (a.length == 0) {
            msg(s, "/npc create <id> <name> | say <id> <line> | clear <id> | rename <id> <name> | job <id> <profession> | move <id> | remove <id> | list", NamedTextColor.GRAY);
            return true;
        }
        String sub = a[0].toLowerCase();

        if (sub.equals("list")) {
            var sec = data.getConfigurationSection("npcs");
            msg(s, sec == null || sec.getKeys(false).isEmpty() ? "No NPCs yet." : "NPCs: " + String.join(", ", sec.getKeys(false)), NamedTextColor.GOLD);
            return true;
        }
        if (a.length < 2) { msg(s, "Missing NPC id.", NamedTextColor.RED); return true; }
        String id = a[1].toLowerCase();

        switch (sub) {
            case "create" -> {
                if (!(s instanceof Player p)) { msg(s, "Players only.", NamedTextColor.RED); return true; }
                if (data.contains("npcs." + id)) { msg(s, "That id already exists.", NamedTextColor.RED); return true; }
                String name = a.length > 2 ? join(a, 2) : "&e" + id;
                data.set("npcs." + id + ".name", name);
                data.set("npcs." + id + ".lines", new ArrayList<String>(List.of("Hello, %player%!")));
                spawnVillager(p.getLocation(), id, name);
                save();
                msg(s, "NPC '" + id + "' created. Add lines with /npc say " + id + " <text>", NamedTextColor.GREEN);
            }
            case "say" -> {
                if (!data.contains("npcs." + id)) { msg(s, "No such NPC.", NamedTextColor.RED); return true; }
                if (a.length < 3) { msg(s, "Give a line of text. Use %player% for the player's name.", NamedTextColor.RED); return true; }
                List<String> lines = new ArrayList<>(data.getStringList("npcs." + id + ".lines"));
                lines.add(join(a, 2));
                data.set("npcs." + id + ".lines", lines);
                save();
                msg(s, "Added line #" + lines.size() + ".", NamedTextColor.GREEN);
            }
            case "clear" -> {
                if (!data.contains("npcs." + id)) { msg(s, "No such NPC.", NamedTextColor.RED); return true; }
                data.set("npcs." + id + ".lines", new ArrayList<String>());
                save();
                msg(s, "Cleared lines.", NamedTextColor.GREEN);
            }
            case "rename" -> {
                Villager v = find(id);
                if (v == null || a.length < 3) { msg(s, "NPC not found (is its chunk loaded?) or no name given.", NamedTextColor.RED); return true; }
                String name = join(a, 2);
                data.set("npcs." + id + ".name", name);
                v.customName(AMP.deserialize(name));
                save();
                msg(s, "Renamed.", NamedTextColor.GREEN);
            }
            case "job" -> {
                Villager v = find(id);
                if (v == null || a.length < 3) { msg(s, "NPC not found (is its chunk loaded?) or no profession given.", NamedTextColor.RED); return true; }
                Villager.Profession prof = Registry.VILLAGER_PROFESSION.get(NamespacedKey.minecraft(a[2].toLowerCase()));
                if (prof == null) { msg(s, "Try: farmer, librarian, cleric, armorer, butcher, cartographer, fisherman, mason, shepherd, toolsmith, weaponsmith, nitwit, none", NamedTextColor.RED); return true; }
                v.setProfession(prof);
                v.setVillagerLevel(5);
                msg(s, "Job set.", NamedTextColor.GREEN);
            }
            case "move" -> {
                if (!(s instanceof Player p)) { msg(s, "Players only.", NamedTextColor.RED); return true; }
                Villager v = find(id);
                if (v == null) { msg(s, "NPC not found (is its chunk loaded?).", NamedTextColor.RED); return true; }
                v.teleport(p.getLocation());
                msg(s, "Moved.", NamedTextColor.GREEN);
            }
            case "remove" -> {
                Villager v = find(id);
                if (v != null) v.remove();
                data.set("npcs." + id, null);
                save();
                msg(s, "Removed.", NamedTextColor.GREEN);
            }
            default -> msg(s, "Unknown subcommand.", NamedTextColor.RED);
        }
        return true;
    }

    @Override
    public List<String> onTabComplete(CommandSender s, Command cmd, String label, String[] a) {
        if (a.length == 1) return List.of("create", "say", "clear", "rename", "job", "move", "remove", "list");
        if (a.length == 2 && !a[0].equalsIgnoreCase("create")) {
            var sec = data.getConfigurationSection("npcs");
            return sec == null ? List.of() : new ArrayList<>(sec.getKeys(false));
        }
        return List.of();
    }
}
