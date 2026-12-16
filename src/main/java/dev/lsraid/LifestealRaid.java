package dev.lsraid;

import org.bukkit.NamespacedKey;
import org.bukkit.command.PluginCommand;
import org.bukkit.plugin.PluginManager;
import org.bukkit.plugin.java.JavaPlugin;

import java.util.List;

public final class LifestealRaid extends JavaPlugin {
    public ClaimManager claims;
    public ItemManager items;
    public ShieldManager shields;
    public RaidManager raids;
    public Economy economy;
    public Gui gui;

    /** Entity PDC keys: type of tagged entity (cannon / creeper_charge / raid_tnt), owner UUID, cannon HP. */
    public NamespacedKey keyEnt;
    public NamespacedKey keyOwner;
    public NamespacedKey keyHp;

    @Override
    public void onEnable() {
        saveDefaultConfig();
        keyEnt = new NamespacedKey(this, "ent_type");
        keyOwner = new NamespacedKey(this, "owner");
        keyHp = new NamespacedKey(this, "hp");

        items = new ItemManager(this);
        claims = new ClaimManager(this);
        claims.load();
        shields = new ShieldManager(this);
        raids = new RaidManager(this);
        economy = new Economy(this);
        gui = new Gui(this);
        items.registerRecipes();
        shields.initAfterLoad();

        PluginManager pm = getServer().getPluginManager();
        pm.registerEvents(new BlockListener(this), this);
        pm.registerEvents(new ItemListener(this), this);
        pm.registerEvents(new PlayerListener(this), this);
        pm.registerEvents(gui, this);

        Commands cmds = new Commands(this);
        for (String n : List.of("claimchest", "claim", "raidgive", "raidrecipes", "raidclaim")) {
            PluginCommand pc = getCommand(n);
            if (pc != null) {
                pc.setExecutor(cmds);
                pc.setTabCompleter(cmds);
            }
        }

        getServer().getScheduler().runTaskTimer(this, () -> {
            shields.tick();
            raids.tick();
        }, 20L, 20L);
        getServer().getScheduler().runTaskTimer(this, () -> claims.saveIfDirty(), 1200L, 1200L);
        getLogger().info("LifestealRaid enabled with " + claims.all().size() + " claims.");
    }

    @Override
    public void onDisable() {
        if (claims != null) claims.save();
        if (items != null) items.unregisterRecipes();
    }
}
