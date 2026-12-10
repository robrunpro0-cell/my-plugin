package com.smp.core;

import org.bukkit.plugin.java.JavaPlugin;

public final class SmpPlugin extends JavaPlugin {

    private RankManager ranks;
    private NpcManager npcs;
    private HomeManager homes;
    private EventManager events;
    private EconomyManager economy;
    private LeaderboardManager boards;
    private LobbyManager lobby;
    private TeleportManager teleports;
    private HudManager hud;
    private ShopManager shop;
    private RtpManager rtp;

    @Override
    public void onEnable() {
        saveDefaultConfig();
        getDataFolder().mkdirs();
        ranks = new RankManager(this);
        npcs = new NpcManager(this);
        events = new EventManager(this);
        economy = new EconomyManager(this, events, ranks);
        ranks.setEconomy(economy);
        homes = new HomeManager(this, ranks);
        boards = new LeaderboardManager(this, economy, ranks);
        lobby = new LobbyManager(this, npcs, boards);
        teleports = new TeleportManager(this);
        hud = new HudManager(this, ranks, economy, events);
        shop = new ShopManager(this, economy);
        rtp = new RtpManager(this);
        getLogger().info("SmpCore enabled.");
    }

    @Override
    public void onDisable() {
        if (ranks != null) ranks.save();
        if (npcs != null) npcs.save();
        if (homes != null) homes.save();
        if (economy != null) economy.save();
    }
}
