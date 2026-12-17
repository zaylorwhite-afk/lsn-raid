package dev.lsraid;

import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.command.PluginCommand;
import org.bukkit.plugin.PluginManager;
import org.bukkit.plugin.java.JavaPlugin;

import java.util.List;

public final class LifestealRaid extends JavaPlugin {
    public ClaimManager claims;
    public ItemManager items;
    public ShieldManager shields;
    public RaidManager raids;
    public RaidTeam team;
    public CannonManager cannons;
    public SpawnerManager spawners;
    public ArtifactManager artifacts;
    public RavagerManager ravagers;
    public Economy economy;
    public Gui gui;
    public final Holograms holograms = new Holograms();

    @Override
    public void onEnable() {
        saveDefaultConfig();

        items = new ItemManager(this);
        claims = new ClaimManager(this);
        claims.load();
        cannons = new CannonManager(this);
        cannons.load();
        spawners = new SpawnerManager(this);
        spawners.load();
        shields = new ShieldManager(this);
        raids = new RaidManager(this);
        artifacts = new ArtifactManager(this);
        ravagers = new RavagerManager(this);
        economy = new Economy(this);
        gui = new Gui(this);
        items.registerRecipes();
        shields.initAfterLoad();

        PluginManager pm = getServer().getPluginManager();
        pm.registerEvents(new BlockListener(this), this);
        pm.registerEvents(new ItemListener(this), this);
        pm.registerEvents(new PlayerListener(this), this);
        pm.registerEvents(gui, this);
        pm.registerEvents(artifacts, this);
        pm.registerEvents(ravagers, this);

        team = new RaidTeam(this);
        pm.registerEvents(team, this);
        for (String n : List.of("raidteam", "raidteamchest", "raidclaimchest", "raidclaimchat")) {
            PluginCommand pc = getCommand(n);
            if (pc != null) pc.setExecutor(team);
        }

        Commands cmds = new Commands(this);
        for (String n : List.of("claimchest", "claim", "raidgive", "raidrecipes", "raidclaim", "raidconfig", "raidreload")) {
            PluginCommand pc = getCommand(n);
            if (pc != null) {
                pc.setExecutor(cmds);
                pc.setTabCompleter(cmds);
            }
        }

        getServer().getScheduler().runTaskTimer(this, () -> {
            shields.tick();
            raids.tick();
            artifacts.tick();
            holograms.begin();
            claimHolograms();
            cannons.tick(holograms);
            spawners.tick(holograms);
            holograms.end();
        }, 20L, 20L);
        getServer().getScheduler().runTaskTimer(this, () -> ravagers.tick(), 1L, 1L);
        getServer().getScheduler().runTaskTimer(this, () -> {
            claims.saveIfDirty();
            cannons.saveIfDirty();
            spawners.saveIfDirty();
        }, 1200L, 1200L);
        getLogger().info("LifestealRaid enabled with " + claims.all().size() + " claims.");
    }

    private void claimHolograms() {
        for (Claim c : claims.all()) {
            if (c.fob) continue;
            Location l = c.chestLocation();
            if (l == null) continue;
            World w = l.getWorld();
            if (!w.isChunkLoaded(c.chestX >> 4, c.chestZ >> 4)) continue;
            holograms.show("claim:" + c.id, l.clone().add(0.5, 1.35, 0.5), Util.c("<gold><bold>Claim Chest" + shields.hologramLine(c)));
        }
    }

    @Override
    public void onDisable() {
        holograms.removeAll();
        if (cannons != null) {
            cannons.removeEntities();
            cannons.save();
        }
        if (spawners != null) spawners.save();
        if (ravagers != null) ravagers.removeAll();
        if (artifacts != null) artifacts.revokeAll();
        if (raids != null) {
            raids.removeCharges();
            raids.restoreAllZones();
        }
        if (team != null) team.cancelAll();
        if (claims != null) claims.save();
        if (items != null) items.unregisterRecipes();
    }
}
