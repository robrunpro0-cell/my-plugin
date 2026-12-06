# SmpCore
Survival SMP core plugin for Paper 1.21.11 (Java 21).

- Spawn city: an 81-block-wide plaza auto-built at world spawn on first start (beacon spire with floating ring, water moat and bridges, flower garden, 8 towers, 4 fountains, 4 gates, lamp posts, launch pads, floating title, fireworks, spawn protection). /lobby build rebuilds it where you stand. /spawn or /hub teleports there
- Player-style NPCs (Mannequins with real skins, invulnerable so they survive PvP): /npc create <id> <name>, /npc skin <id> <playername>, /npc say <id> <line>, /npc cmd <id> <command>, /npc desc, /npc move, /npc remove. The lobby has a Guide, Shopkeeper, Explorer (rtp) and Banker (daily)
- Ranks: auto by playtime + manual staff ranks. Tab list is sorted by rank with icons, colours and live ping; rank prefix also shows above heads and in chat
- Coins: /coins, /pay, /givecoins; earn by killing monsters and with /daily (streak bonus)
- Shop: /shop GUI
- /rtp random teleport with cooldown
- Random events every 45 min: Double XP, Double Coins, Blood Moon. Admins: /event <xp|coins|bloodmoon>
- Homes: /sethome /home /delhome /homes
- Sidebar scoreboard (rank, coins, playtime, online, active event) and tab header/footer with ping and TPS

Edit settings in plugins/SmpCore/config.yml
