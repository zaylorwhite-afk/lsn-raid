package dev.lsraid;

import org.bukkit.*;
import org.bukkit.block.Block;
import org.bukkit.block.CreatureSpawner;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.EntityType;
import org.bukkit.entity.Player;

import java.io.File;
import java.io.IOException;
import java.util.*;

/** Stacked spawners: a registry of spawner blocks with a mob type and a stack count, plus holograms. */
public final class SpawnerManager {
    public static final class Stack {
        final String world;
        final int x, y, z;
        EntityType type;
        int count;

        Stack(String world, int x, int y, int z, EntityType type, int count) {
            this.world = world;
            this.x = x;
            this.y = y;
            this.z = z;
            this.type = type;
            this.count = count;
        }
    }

    private final LifestealRaid plugin;
    private final File file;
    private final Map<String, Stack> stacks = new LinkedHashMap<>();
    private final Random random = new Random();
    private boolean dirty;

    public SpawnerManager(LifestealRaid plugin) {
        this.plugin = plugin;
        this.file = new File(plugin.getDataFolder(), "spawners.yml");
    }

    private int maxStack() {
        return plugin.getConfig().getInt("spawners.max-stack", 64);
    }

    public Stack at(Block b) {
        return stacks.get(Util.blockId(b));
    }

    /** Registered stack, or a 1x stack for a plain spawner block (e.g. a dungeon spawner). */
    private Stack stackOf(Block b) {
        Stack s = at(b);
        if (s != null) return s;
        if (b.getType() != Material.SPAWNER || !(b.getState() instanceof CreatureSpawner cs)) return null;
        EntityType t = cs.getSpawnedType();
        if (t == null) t = EntityType.PIG;
        return new Stack(b.getWorld().getName(), b.getX(), b.getY(), b.getZ(), t, 1);
    }

    private void apply(Block b, Stack s) {
        if (!(b.getState() instanceof CreatureSpawner cs)) return;
        cs.setSpawnedType(s.type);
        int per = plugin.getConfig().getInt("spawners.spawn-count-per-stack", 4);
        int cap = plugin.getConfig().getInt("spawners.max-spawn-count", 64);
        cs.setSpawnCount(Math.max(1, Math.min(cap, per * s.count)));
        cs.setMaxNearbyEntities(Math.max(6, Math.min(cap * 2, 6 * s.count)));
        cs.update(true, false);
    }

    /** A custom spawner item was placed as a new block. */
    public void placed(Block b, EntityType type) {
        Stack s = new Stack(b.getWorld().getName(), b.getX(), b.getY(), b.getZ(), type, 1);
        stacks.put(Util.blockId(b), s);
        dirty = true;
        Bukkit.getScheduler().runTask(plugin, () -> {
            if (b.getType() == Material.SPAWNER) apply(b, s);
            else stacks.remove(Util.blockId(b));
        });
    }

    /** Right-click an existing spawner with a spawner item. Returns true if it stacked. */
    public boolean tryStack(Player p, Block b, EntityType type) {
        Stack s = stackOf(b);
        if (s == null) return false;
        if (s.type != type) {
            p.sendActionBar(Util.c("<red>You can only stack " + Util.pretty(s.type) + " Spawners here."));
            return false;
        }
        if (s.count >= maxStack()) {
            p.sendActionBar(Util.c("<red>This spawner stack is full (" + maxStack() + "x)."));
            return false;
        }
        s.count++;
        stacks.put(Util.blockId(b), s);
        apply(b, s);
        dirty = true;
        p.sendActionBar(Util.c("<green>" + Util.pretty(s.type) + " (" + s.count + "x)"));
        p.playSound(b.getLocation(), Sound.BLOCK_ANVIL_USE, 0.5f, 1.6f);
        return true;
    }

    /**
     * A member mined a spawner. Returns true if the block should stay (stack decreased) and the
     * break event must be cancelled.
     */
    public boolean mined(Player p, Block b) {
        Stack s = stackOf(b);
        if (s == null) return false;
        Location drop = b.getLocation().add(0.5, 0.5, 0.5);
        double chance = plugin.getConfig().getDouble("spawners.break-chance", 0.5);
        if (random.nextDouble() < chance) {
            b.getWorld().dropItemNaturally(drop, plugin.items.spawner(s.type, 1));
            p.sendMessage(Util.c("<green>You mined a " + Util.pretty(s.type) + " Spawner!"));
        } else {
            p.sendMessage(Util.c("<red>Spawner broke! Better luck next time!"));
            b.getWorld().playSound(drop, Sound.BLOCK_GLASS_BREAK, 1f, 0.7f);
        }
        if (s.count > 1) {
            s.count--;
            stacks.put(Util.blockId(b), s);
            apply(b, s);
            dirty = true;
            return true;
        }
        stacks.remove(Util.blockId(b));
        dirty = true;
        return false;
    }

    /** A raid explosion destroyed the spawner block. Drops are rolled per stacked spawner. */
    public void exploded(Block b) {
        Stack s = stackOf(b);
        stacks.remove(Util.blockId(b));
        dirty = true;
        if (s == null) return;
        double chance = plugin.getConfig().getDouble("spawners.explosion-drop-chance", 1.0);
        int n = 0;
        for (int i = 0; i < s.count; i++) if (random.nextDouble() < chance) n++;
        Location drop = b.getLocation().add(0.5, 0.5, 0.5);
        while (n > 0) {
            int k = Math.min(64, n);
            b.getWorld().dropItemNaturally(drop, plugin.items.spawner(s.type, k));
            n -= k;
        }
    }

    public void tick(Holograms holo) {
        for (Iterator<Map.Entry<String, Stack>> it = stacks.entrySet().iterator(); it.hasNext(); ) {
            Stack s = it.next().getValue();
            World w = Bukkit.getWorld(s.world);
            if (w == null || !w.isChunkLoaded(s.x >> 4, s.z >> 4)) continue;
            if (w.getBlockAt(s.x, s.y, s.z).getType() != Material.SPAWNER) {
                it.remove();
                dirty = true;
                continue;
            }
            holo.show("spawner:" + s.world + ";" + s.x + ";" + s.y + ";" + s.z,
                    new Location(w, s.x + 0.5, s.y + 1.4, s.z + 0.5),
                    Util.c("<yellow>" + Util.pretty(s.type) + " <gray>(<white>" + s.count + "x<gray>)"));
        }
    }

    // ---------------------------------------------------------------- persistence

    public void load() {
        stacks.clear();
        if (!file.exists()) return;
        YamlConfiguration y = YamlConfiguration.loadConfiguration(file);
        List<String> list = y.getStringList("spawners");
        for (String line : list) {
            try {
                String[] a = line.split(";");
                Stack s = new Stack(a[0], Integer.parseInt(a[1]), Integer.parseInt(a[2]), Integer.parseInt(a[3]),
                        EntityType.valueOf(a[4]), Integer.parseInt(a[5]));
                stacks.put(Util.blockId(s.world, s.x, s.y, s.z), s);
            } catch (Exception ex) {
                plugin.getLogger().warning("Skipping bad spawner entry " + line + ": " + ex);
            }
        }
    }

    public void saveIfDirty() {
        if (dirty) save();
    }

    public void save() {
        YamlConfiguration y = new YamlConfiguration();
        List<String> list = new ArrayList<>();
        for (Stack s : stacks.values()) {
            list.add(s.world + ";" + s.x + ";" + s.y + ";" + s.z + ";" + s.type.name() + ";" + s.count);
        }
        y.set("spawners", list);
        try {
            plugin.getDataFolder().mkdirs();
            y.save(file);
            dirty = false;
        } catch (IOException ex) {
            plugin.getLogger().severe("Could not save spawners.yml: " + ex);
        }
    }
}
