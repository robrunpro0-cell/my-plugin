package com.smp.core;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Sound;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;

import java.io.File;
import java.io.IOException;
import java.util.Set;

public final class HomeManager implements CommandExecutor {

    private final SmpPlugin plugin;
    private final RankManager ranks;
    private final File file;
    private final YamlConfiguration data;

    HomeManager(SmpPlugin plugin, RankManager ranks) {
        this.plugin = plugin;
        this.ranks = ranks;
        this.file = new File(plugin.getDataFolder(), "homes.yml");
        this.data = YamlConfiguration.loadConfiguration(file);
        for (String c : new String[]{"sethome", "home", "delhome", "homes"})
            plugin.getCommand(c).setExecutor(this);
    }

    void save() {
        try {
            data.save(file);
        } catch (IOException e) {
            plugin.getLogger().warning("Could not save homes.yml: " + e.getMessage());
        }
    }

    private void msg(Player p, String t, NamedTextColor c) {
        p.sendMessage(Component.text(t, c));
    }

    @Override
    public boolean onCommand(CommandSender s, Command cmd, String label, String[] a) {
        if (!(s instanceof Player p)) return true;
        String base = "homes." + p.getUniqueId();
        String name = a.length > 0 ? a[0].toLowerCase() : "home";
        ConfigurationSection sec = data.getConfigurationSection(base);
        Set<String> names = sec == null ? Set.of() : sec.getKeys(false);

        switch (cmd.getName().toLowerCase()) {
            case "sethome" -> {
                int max = ranks.rankFor(p.getUniqueId()).homes();
                if (!names.contains(name) && names.size() >= max) {
                    msg(p, "You can only have " + max + " homes. Use /delhome <name> first.", NamedTextColor.RED);
                    return true;
                }
                data.set(base + "." + name, p.getLocation());
                save();
                msg(p, "Home '" + name + "' set.", NamedTextColor.GREEN);
            }
            case "home" -> {
                Location loc = data.getLocation(base + "." + name);
                if (loc == null) { msg(p, "No home called '" + name + "'. Use /homes.", NamedTextColor.RED); return true; }
                p.teleport(loc);
                p.playSound(loc, Sound.ENTITY_ENDERMAN_TELEPORT, 1f, 1f);
                msg(p, "Welcome home.", NamedTextColor.GREEN);
            }
            case "delhome" -> {
                if (!names.contains(name)) { msg(p, "No home called '" + name + "'.", NamedTextColor.RED); return true; }
                data.set(base + "." + name, null);
                save();
                msg(p, "Home '" + name + "' deleted.", NamedTextColor.GREEN);
            }
            case "homes" -> msg(p, names.isEmpty() ? "You have no homes. Use /sethome." : "Homes: " + String.join(", ", names), NamedTextColor.GOLD);
            default -> { }
        }
        return true;
    }
}
