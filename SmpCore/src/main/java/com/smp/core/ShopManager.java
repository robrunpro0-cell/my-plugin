package com.smp.core;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.TextDecoration;
import net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.Sound;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;

import java.util.ArrayList;
import java.util.List;

/** The /shop GUI where players spend coins. */
public final class ShopManager implements Listener, CommandExecutor {

    private static final LegacyComponentSerializer AMP = LegacyComponentSerializer.legacyAmpersand();

    record Entry(int slot, Material mat, int amount, String name, int price) {}

    // Edit prices and items here.
    private static final List<Entry> ENTRIES = List.of(
            new Entry(10, Material.BREAD, 16, "Bread x16", 20),
            new Entry(11, Material.COOKED_BEEF, 16, "Steak x16", 40),
            new Entry(12, Material.TORCH, 64, "Torches x64", 30),
            new Entry(13, Material.IRON_INGOT, 16, "Iron x16", 80),
            new Entry(14, Material.GOLDEN_APPLE, 1, "Golden Apple", 200),
            new Entry(15, Material.ENDER_PEARL, 4, "Ender Pearls x4", 300),
            new Entry(16, Material.FIREWORK_ROCKET, 16, "Rockets x16", 60),
            new Entry(19, Material.NAME_TAG, 1, "Name Tag", 150),
            new Entry(20, Material.DIAMOND, 1, "Diamond", 250),
            new Entry(21, Material.SADDLE, 1, "Saddle", 400));

    static final class ShopHolder implements InventoryHolder {
        private Inventory inv;

        @Override
        public Inventory getInventory() {
            return inv;
        }
    }

    private final EconomyManager eco;

    ShopManager(SmpPlugin plugin, EconomyManager eco) {
        this.eco = eco;
        Bukkit.getPluginManager().registerEvents(this, plugin);
        plugin.getCommand("shop").setExecutor(this);
    }

    private static ItemStack icon(Material m, int amount, String name, List<String> lore) {
        ItemStack it = new ItemStack(m, amount);
        ItemMeta meta = it.getItemMeta();
        meta.displayName(AMP.deserialize(name).decoration(TextDecoration.ITALIC, false));
        if (lore != null) {
            List<Component> out = new ArrayList<>();
            for (String l : lore) out.add(AMP.deserialize(l).decoration(TextDecoration.ITALIC, false));
            meta.lore(out);
        }
        it.setItemMeta(meta);
        return it;
    }

    private ItemStack coinItem(Player p) {
        return icon(Material.GOLD_INGOT, 1, "&6Your coins: " + eco.balance(p.getUniqueId()),
                List.of("&7Earn more with /daily and monster kills"));
    }

    private void open(Player p) {
        ShopHolder holder = new ShopHolder();
        Inventory inv = Bukkit.createInventory(holder, 27, AMP.deserialize("&6&lSMP Shop"));
        holder.inv = inv;
        ItemStack pane = icon(Material.GRAY_STAINED_GLASS_PANE, 1, " ", null);
        for (int i = 0; i < 27; i++) inv.setItem(i, pane);
        for (Entry e : ENTRIES) {
            inv.setItem(e.slot(), icon(e.mat(), e.amount(), "&e" + e.name(),
                    List.of("&7Price: &6" + e.price() + " coins", "&8Click to buy")));
        }
        inv.setItem(4, coinItem(p));
        p.openInventory(inv);
    }

    @Override
    public boolean onCommand(CommandSender s, Command cmd, String label, String[] a) {
        if (s instanceof Player p) open(p);
        return true;
    }

    @EventHandler
    public void onClick(InventoryClickEvent e) {
        Inventory top = e.getView().getTopInventory();
        if (!(top.getHolder() instanceof ShopHolder)) return;
        e.setCancelled(true);
        if (!(e.getWhoClicked() instanceof Player p)) return;
        if (e.getClickedInventory() != top) return;
        int slot = e.getSlot();
        for (Entry en : ENTRIES) {
            if (en.slot() == slot) {
                buy(p, en, top);
                return;
            }
        }
    }

    @EventHandler
    public void onDrag(InventoryDragEvent e) {
        if (e.getView().getTopInventory().getHolder() instanceof ShopHolder) e.setCancelled(true);
    }

    private void buy(Player p, Entry en, Inventory top) {
        if (!eco.take(p.getUniqueId(), en.price())) {
            Msg.send(p, "&cYou need &6" + en.price() + " coins &cfor that.");
            p.playSound(p.getLocation(), Sound.ENTITY_VILLAGER_NO, 1f, 1f);
            return;
        }
        EconomyManager.give(p, new ItemStack(en.mat(), en.amount()));
        p.playSound(p.getLocation(), Sound.ENTITY_EXPERIENCE_ORB_PICKUP, 1f, 1f);
        Msg.send(p, "&aBought &e" + en.name() + " &afor &6" + en.price() + " coins&a.");
        top.setItem(4, coinItem(p));
    }
}
