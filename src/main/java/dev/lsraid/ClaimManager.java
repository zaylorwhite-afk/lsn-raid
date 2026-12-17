package dev.lsraid;

import org.bukkit.inventory.Inventory;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.inventory.ItemStack;

import java.io.File;
import java.io.IOException;
import java.util.*;

/** Stores claims in memory (small) and persists them to claims.yml. */
public final class ClaimManager {
    public record Invite(UUID claimId, long expires) {}

    private final LifestealRaid plugin;
    private final File file;
    private final Map<UUID, Claim> claims = new LinkedHashMap<>();
    private final Map<String, Map<Long, Claim>> byChunk = new HashMap<>();
    private final Map<String, Claim> byChest = new HashMap<>();
    public final Map<UUID, Invite> invites = new HashMap<>();
    private boolean dirty;

    public ClaimManager(LifestealRaid plugin) {
        this.plugin = plugin;
        this.file = new File(plugin.getDataFolder(), "claims.yml");
    }

    // ---------------------------------------------------------------- lookup

    public Collection<Claim> all() {
        return claims.values();
    }

    public List<Claim> snapshot() {
        return new ArrayList<>(claims.values());
    }

    public Claim get(UUID id) {
        return id == null ? null : claims.get(id);
    }

    public Claim at(World w, int cx, int cz) {
        Map<Long, Claim> m = byChunk.get(w.getName());
        return m == null ? null : m.get(Util.chunkKey(cx, cz));
    }

    public Claim at(Location l) {
        return at(l.getWorld(), l.getBlockX() >> 4, l.getBlockZ() >> 4);
    }

    public Claim at(Block b) {
        return at(b.getWorld(), b.getX() >> 4, b.getZ() >> 4);
    }

    /** Claim whose Claim Chest (or fob beacon) is this block. */
    public Claim chestAt(Block b) {
        if (byChest.isEmpty()) return null;
        return byChest.get(Util.blockId(b));
    }

    public Set<UUID> membersOf(Claim c) {
        if (c.fob) {
            Claim p = get(c.parent);
            return p == null ? Collections.emptySet() : p.members;
        }
        return c.members;
    }

    public boolean isMember(Claim c, UUID u) {
        return membersOf(c).contains(u);
    }

    public Claim ofMember(UUID u) {
        for (Claim c : claims.values()) {
            if (!c.fob && c.members.contains(u)) return c;
        }
        return null;
    }

    public Claim fobOf(Claim parent) {
        for (Claim c : claims.values()) {
            if (c.fob && parent.id.equals(c.parent)) return c;
        }
        return null;
    }

    /** True when the claim has this artifact in its Claim Chest. */
    public boolean hasArtifact(Claim c, RaidItem type) {
        if (c == null || c.artifacts == null) return false;
        for (ItemStack is : c.artifacts.getContents()) {
            if (plugin.items.identify(is) == type) return true;
        }
        return false;
    }

    public int power(Claim c) {
        var cfg = plugin.getConfig();
        int p = c.members.size() * cfg.getInt("power.per-member", 10) + c.chunks.size() * cfg.getInt("power.per-chunk", 5);
        if (c.artifacts != null) {
            for (ItemStack is : c.artifacts.getContents()) {
                RaidItem t = plugin.items.identify(is);
                if (t == RaidItem.HERMES_ARTIFACT) p += cfg.getInt("power.legendary-artifact", 50);
                else if (t == RaidItem.FERTILIZER_ARTIFACT || t == RaidItem.SPELUNKER_ARTIFACT) p += cfg.getInt("power.common-artifact", 10);
            }
        }
        return p;
    }

    /** Leaderboard position by Power among all claims (1 = strongest; ties share a rank). */
    public int powerRank(Claim c) {
        int mine = power(c), rank = 1;
        for (Claim o : all()) {
            if (!o.fob && o != c && power(o) > mine) rank++;
        }
        return rank;
    }

    /** "<gold>8 <gray>(#2,283)" */
    public String powerText(Claim c) {
        return "<gold>" + power(c) + " <gray>(#" + String.format(java.util.Locale.US, "%,d", powerRank(c)) + ")";
    }

    // ---------------------------------------------------------------- mutate

    public void markDirty() {
        dirty = true;
    }

    private void index(Claim c, int cx, int cz) {
        long key = Util.chunkKey(cx, cz);
        byChunk.computeIfAbsent(c.world, k -> new HashMap<>()).put(key, c);
        c.chunks.add(key);
    }

    public void addChunk(Claim c, World w, int cx, int cz) {
        index(c, cx, cz);
        dirty = true;
    }

    public Claim create(UUID owner, Block chest) {
        Claim c = new Claim(UUID.randomUUID(), owner);
        c.members.add(owner);
        c.world = chest.getWorld().getName();
        c.chestX = chest.getX();
        c.chestY = chest.getY();
        c.chestZ = chest.getZ();
        c.charge = plugin.getConfig().getDouble("claim.initial-shield-charge-seconds", 3600);
        c.artifacts = Gui.newArtifactInventory(c.id);
        claims.put(c.id, c);
        index(c, chest.getX() >> 4, chest.getZ() >> 4);
        byChest.put(Util.blockId(chest), c);
        dirty = true;
        return c;
    }

    public Claim createFob(Claim parent, Block beacon, long expires) {
        Claim c = new Claim(UUID.randomUUID(), parent.owner);
        c.fob = true;
        c.parent = parent.id;
        c.expires = expires;
        c.world = beacon.getWorld().getName();
        c.chestX = beacon.getX();
        c.chestY = beacon.getY();
        c.chestZ = beacon.getZ();
        claims.put(c.id, c);
        index(c, beacon.getX() >> 4, beacon.getZ() >> 4);
        byChest.put(Util.blockId(beacon), c);
        dirty = true;
        return c;
    }

    /** Removes the claim from all indexes (and its fobs). Does not touch world blocks. */
    public void remove(Claim c) {
        dumpStorage(c);
        Map<Long, Claim> m = byChunk.get(c.world);
        if (m != null) {
            for (Long k : c.chunks) {
                if (m.get(k) == c) m.remove(k);
            }
        }
        byChest.remove(Util.blockId(c.world, c.chestX, c.chestY, c.chestZ));
        claims.remove(c.id);
        if (!c.fob) {
            for (Claim f : new ArrayList<>(claims.values())) {
                if (f.fob && c.id.equals(f.parent)) remove(f);
            }
        }
        invites.values().removeIf(i -> i.claimId().equals(c.id));
        dirty = true;
    }

    /**
     * Empties a claim's storage before it is removed: a Raid Claim base moves its items into the
     * team chest (if the team still exists), anything else drops at the chest / beacon.
     */
    private void dumpStorage(Claim c) {
        if (c.storage == null) return;
        new ArrayList<>(c.storage.getViewers()).forEach(v -> v.closeInventory());
        List<ItemStack> left = new ArrayList<>();
        Claim parent = c.fob ? get(c.parent) : null;
        for (ItemStack is : c.storage.getContents()) {
            if (is == null || is.getType().isAir()) continue;
            if (parent != null) left.addAll(Gui.storage(parent).addItem(is).values());
            else left.add(is);
        }
        c.storage.clear();
        Location l = c.chestLocation();
        if (l != null && !left.isEmpty()) {
            Location mid = l.add(0.5, 0.5, 0.5);
            for (ItemStack is : left) l.getWorld().dropItemNaturally(mid, is);
        }
    }

    // ---------------------------------------------------------------- persistence

    public void load() {
        claims.clear();
        byChunk.clear();
        byChest.clear();
        if (!file.exists()) return;
        YamlConfiguration y = YamlConfiguration.loadConfiguration(file);
        ConfigurationSection root = y.getConfigurationSection("claims");
        if (root == null) return;
        for (String key : root.getKeys(false)) {
            try {
                ConfigurationSection s = root.getConfigurationSection(key);
                if (s == null) continue;
                Claim c = new Claim(UUID.fromString(key), UUID.fromString(s.getString("owner", "")));
                for (String m : s.getStringList("members")) c.members.add(UUID.fromString(m));
                c.world = s.getString("world");
                c.chestX = s.getInt("chest.x");
                c.chestY = s.getInt("chest.y");
                c.chestZ = s.getInt("chest.z");
                c.chestHp = s.getDouble("chest-hp", 100.0);
                c.charge = s.getDouble("charge", 0);
                c.mode = Claim.Mode.valueOf(s.getString("mode", "AUTO"));
                c.shieldActive = s.getBoolean("shield-active", false);
                c.activateAt = s.getLong("activate-at", 0);
                c.pendingAt = s.getLong("pending-at", 0);
                c.raidUntil = s.getLong("raid-until", 0);
                c.fob = s.getBoolean("fob", false);
                String par = s.getString("parent");
                if (par != null) c.parent = UUID.fromString(par);
                c.expires = s.getLong("expires", 0);
                if (!c.fob) {
                    c.artifacts = Gui.newArtifactInventory(c.id);
                    List<?> arts = s.getList("artifacts");
                    if (arts != null) {
                        for (int i = 0; i < arts.size() && i < c.artifacts.getSize(); i++) {
                            if (arts.get(i) instanceof ItemStack is) c.artifacts.setItem(i, is);
                        }
                    }
                }
                List<?> st = s.getList("storage");
                if (st != null) {
                    Inventory inv = Gui.storage(c);
                    for (int i = 0; i < st.size() && i < inv.getSize(); i++) {
                        if (st.get(i) instanceof ItemStack is) inv.setItem(i, is);
                    }
                }
                for (String d : s.getStringList("damage")) {
                    String[] a = d.split(":");
                    String[] p = a[0].split(",");
                    c.damage.put(Util.pack(Integer.parseInt(p[0]), Integer.parseInt(p[1]), Integer.parseInt(p[2])),
                            Integer.parseInt(a[1]));
                }
                claims.put(c.id, c);
                for (String ch : s.getStringList("chunks")) {
                    String[] p = ch.split(",");
                    index(c, Integer.parseInt(p[0]), Integer.parseInt(p[1]));
                }
                byChest.put(Util.blockId(c.world, c.chestX, c.chestY, c.chestZ), c);
            } catch (Exception ex) {
                plugin.getLogger().warning("Skipping bad claim entry " + key + ": " + ex);
            }
        }
    }

    public void saveIfDirty() {
        if (dirty) save();
    }

    public void save() {
        YamlConfiguration y = new YamlConfiguration();
        for (Claim c : claims.values()) {
            String p = "claims." + c.id + ".";
            y.set(p + "owner", c.owner.toString());
            List<String> mem = new ArrayList<>();
            for (UUID u : c.members) mem.add(u.toString());
            y.set(p + "members", mem);
            y.set(p + "world", c.world);
            List<String> ch = new ArrayList<>();
            for (Long k : c.chunks) ch.add((int) (k >> 32) + "," + (int) k.longValue());
            y.set(p + "chunks", ch);
            y.set(p + "chest.x", c.chestX);
            y.set(p + "chest.y", c.chestY);
            y.set(p + "chest.z", c.chestZ);
            y.set(p + "chest-hp", c.chestHp);
            y.set(p + "charge", c.charge);
            y.set(p + "mode", c.mode.name());
            y.set(p + "shield-active", c.shieldActive);
            y.set(p + "activate-at", c.activateAt);
            y.set(p + "pending-at", c.pendingAt);
            y.set(p + "raid-until", c.raidUntil);
            y.set(p + "fob", c.fob);
            if (c.parent != null) y.set(p + "parent", c.parent.toString());
            y.set(p + "expires", c.expires);
            if (c.artifacts != null) {
                List<ItemStack> arts = new ArrayList<>();
                for (ItemStack is : c.artifacts.getContents()) arts.add(is);
                y.set(p + "artifacts", arts);
            }
            if (c.storage != null && !c.storage.isEmpty()) {
                List<ItemStack> st = new ArrayList<>();
                for (ItemStack is : c.storage.getContents()) st.add(is);
                y.set(p + "storage", st);
            }
            List<String> dm = new ArrayList<>();
            for (Map.Entry<Long, Integer> e : c.damage.entrySet()) {
                long k = e.getKey();
                dm.add(Util.unpackX(k) + "," + Util.unpackY(k) + "," + Util.unpackZ(k) + ":" + e.getValue());
            }
            y.set(p + "damage", dm);
        }
        try {
            plugin.getDataFolder().mkdirs();
            y.save(file);
            dirty = false;
        } catch (IOException ex) {
            plugin.getLogger().severe("Could not save claims.yml: " + ex);
        }
    }
}
