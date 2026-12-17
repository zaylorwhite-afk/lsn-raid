package dev.lsraid;

import org.bukkit.*;
import org.bukkit.block.Block;
import org.bukkit.block.BlockState;
import org.bukkit.block.Chest;
import org.bukkit.block.Container;
import org.bukkit.block.data.BlockData;
import org.bukkit.block.data.Levelled;
import org.bukkit.block.data.Waterlogged;
import org.bukkit.entity.ItemDisplay;
import org.bukkit.entity.Display;
import org.bukkit.entity.Player;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.scheduler.BukkitRunnable;
import org.bukkit.util.Transformation;
import org.joml.AxisAngle4f;
import org.joml.Vector3f;

import java.util.*;

/** Raid state, combat tags, custom block HP, physics-free charges, explosions and sponge zones. */
public final class RaidManager {
    private static final class SpongeZone {
        final String world;
        final int x, y, z;
        final long expires;
        final List<long[]> removedSources = new ArrayList<>();
        final List<long[]> unwaterlogged = new ArrayList<>();

        SpongeZone(String world, int x, int y, int z, long expires) {
            this.world = world;
            this.x = x;
            this.y = y;
            this.z = z;
            this.expires = expires;
        }
    }

    private static final Set<Material> UNBREAKABLE = EnumSet.of(
            Material.BEDROCK, Material.BARRIER, Material.STRUCTURE_VOID, Material.LIGHT,
            Material.COMMAND_BLOCK, Material.CHAIN_COMMAND_BLOCK, Material.REPEATING_COMMAND_BLOCK,
            Material.STRUCTURE_BLOCK, Material.JIGSAW, Material.END_PORTAL, Material.END_PORTAL_FRAME,
            Material.NETHER_PORTAL, Material.END_GATEWAY);

    private final LifestealRaid plugin;
    private final Map<UUID, Long> tags = new HashMap<>();
    private final List<SpongeZone> zones = new ArrayList<>();
    private final Map<Material, Integer> hpOverrides = new EnumMap<>(Material.class);
    private final Set<UUID> charges = new HashSet<>();
    private int defaultHp = 10;

    public RaidManager(LifestealRaid plugin) {
        this.plugin = plugin;
        reloadHp();
    }

    private final Set<Material> softBlocks = EnumSet.noneOf(Material.class);

    /** Re-reads block HP and the soft-block list from config (used by /raidreload and /raidconfig). */
    public void reloadHp() {
        softBlocks.clear();
        List<String> soft = plugin.getConfig().getStringList("creeper-charge.soft-blocks");
        if (soft.isEmpty()) soft = List.of("SAND", "RED_SAND", "GRAVEL", "SUSPICIOUS_SAND", "SUSPICIOUS_GRAVEL",
                "SOUL_SAND", "#concrete_powder");
        for (String k : soft) {
            if (k.startsWith("#")) {
                Tag<Material> tag = Bukkit.getTag(Tag.REGISTRY_BLOCKS, NamespacedKey.minecraft(k.substring(1).toLowerCase()), Material.class);
                if (tag != null) softBlocks.addAll(tag.getValues());
            } else {
                Material m = Material.matchMaterial(k);
                if (m != null) softBlocks.add(m);
            }
        }
        hpOverrides.clear();
        defaultHp = plugin.getConfig().getInt("block-hp.default", 10);
        var sec = plugin.getConfig().getConfigurationSection("block-hp.materials");
        if (sec != null) {
            for (String k : sec.getKeys(false)) {
                Material m = Material.matchMaterial(k);
                if (m != null) hpOverrides.put(m, sec.getInt(k));
            }
        }
    }

    // ---------------------------------------------------------------- combat tag

    /** Tags the player for at least the given number of seconds. */
    public void tag(Player p, long secs) {
        long now = System.currentTimeMillis();
        long until = now + secs * 1000;
        Long old = tags.get(p.getUniqueId());
        if (old != null && old >= until) return;
        tags.put(p.getUniqueId(), until);
        if (old == null || old < now) {
            p.sendMessage(Util.c("<red>You are now in combat! Do not log out."));
            p.sendActionBar(Util.c("<red>Combat " + Util.time(secs)));
        }
        plugin.artifacts.revokeFlight(p, "<red>Hermes flight disabled: you are in combat.");
    }

    public void tagRaid(Player p) {
        tag(p, plugin.getConfig().getLong("combat.raid-tag-seconds", 300));
    }

    public void tagPvp(Player p) {
        tag(p, plugin.getConfig().getLong("combat.pvp-tag-seconds", 30));
    }

    public boolean isTagged(UUID u) {
        Long l = tags.get(u);
        return l != null && l > System.currentTimeMillis();
    }

    public long tagRemaining(UUID u) {
        Long l = tags.get(u);
        return l == null ? 0 : Math.max(0, (l - System.currentTimeMillis() + 999) / 1000);
    }

    public void untag(UUID u) {
        tags.remove(u);
    }

    // ---------------------------------------------------------------- raid state

    public boolean raidActive(Claim c) {
        return c.raidUntil > System.currentTimeMillis();
    }

    public void shieldMsg(Player p, Claim c) {
        if (p == null) return;
        Util.msg(p, "<red>That claim's shield is <green>Enabled<red>! <gray>Shield time left: <yellow>"
                + Util.fmt(plugin.shields.remainingSeconds(c)));
        p.playSound(p.getLocation(), Sound.BLOCK_NOTE_BLOCK_BASS, 1f, 0.6f);
    }

    public void triggerRaid(Claim c, Player raider, Location where) {
        long now = System.currentTimeMillis();
        boolean wasRaided = c.raidUntil > now;
        c.raidUntil = now + plugin.getConfig().getLong("raid.duration-seconds", 600) * 1000;
        plugin.claims.markDirty();

        if (raider != null) {
            tagRaid(raider);
            int glow = plugin.getConfig().getInt("raid.glow-seconds", 60) * 20;
            if (glow > 0) raider.addPotionEffect(new PotionEffect(PotionEffectType.GLOWING, glow, 0, false, false));
        }
        for (UUID u : plugin.claims.membersOf(c)) {
            Player m = Bukkit.getPlayer(u);
            if (m != null) {
                tagRaid(m);
                plugin.artifacts.revokeFlight(m, "<red>Hermes flight disabled: your claim is under raid.");
            }
        }
        long cd = plugin.getConfig().getLong("raid.alert-cooldown-seconds", 20) * 1000;
        if (!wasRaided || now - c.lastAlert >= cd) {
            c.lastAlert = now;
            alert(c, where, raider);
        }
    }

    private void alert(Claim c, Location where, Player raider) {
        String who = raider != null ? raider.getName() : "Unknown";
        for (UUID u : plugin.claims.membersOf(c)) {
            Player m = Bukkit.getPlayer(u);
            if (m == null) continue;
            m.playSound(m.getLocation(), Sound.ENTITY_WITHER_SPAWN, 0.6f, 1f);
            m.showTitle(net.kyori.adventure.title.Title.title(Util.c("<red><bold>RAID!"),
                    Util.c("<red>Your claim is under raid!")));
            m.sendMessage(Util.c("<red><bold>Your claim is under raid!"));
            Util.msg(m, "<gray>" + who + " is raiding near <yellow>"
                    + where.getBlockX() + ", " + where.getBlockY() + ", " + where.getBlockZ()
                    + " <gray>(" + where.getWorld().getName() + ")");
        }
    }

    // ---------------------------------------------------------------- range helpers

    public Set<Claim> claimsInRange(Location center, double range) {
        Set<Claim> out = new LinkedHashSet<>();
        World w = center.getWorld();
        int minCx = ((int) Math.floor(center.getX() - range)) >> 4;
        int maxCx = ((int) Math.floor(center.getX() + range)) >> 4;
        int minCz = ((int) Math.floor(center.getZ() - range)) >> 4;
        int maxCz = ((int) Math.floor(center.getZ() + range)) >> 4;
        for (int cx = minCx; cx <= maxCx; cx++) {
            for (int cz = minCz; cz <= maxCz; cz++) {
                Claim c = plugin.claims.at(w, cx, cz);
                if (c != null) out.add(c);
            }
        }
        return out;
    }

    /**
     * Called when a player uses a raid item at a location. Returns false (with a message) when every
     * enemy claim in range is shielded. Does not start a raid by itself.
     */
    public boolean useCheck(Player p, Location loc, double range) {
        boolean anyOpen = false;
        Claim shielded = null;
        boolean any = false;
        for (Claim c : claimsInRange(loc, range)) {
            if (c.fob || plugin.claims.isMember(c, p.getUniqueId())) continue;
            any = true;
            if (plugin.shields.isShielded(c)) shielded = c;
            else anyOpen = true;
        }
        if (any && !anyOpen) {
            shieldMsg(p, shielded);
            return false;
        }
        return true;
    }

    // ---------------------------------------------------------------- block HP

    public int maxHp(Material m) {
        return hpOverrides.getOrDefault(m, defaultHp);
    }

    public boolean isSoft(Material m) {
        return softBlocks.contains(m);
    }

    /** True for blocks raid tools must never break (bedrock, Claim Chests, cannons...). */
    public boolean isProtectedBlock(Block b) {
        Material t = b.getType();
        if (t.isAir() || b.isLiquid() || UNBREAKABLE.contains(t)) return true;
        return plugin.claims.chestAt(b) != null || plugin.cannons.at(b) != null;
    }

    /**
     * Applies raid damage to one block. Inside a claim, damage is tracked so blocks wear down over
     * several hits; outside claims only blocks whose HP is at most dmg break. Returns true if it broke.
     */
    public boolean damageBlock(Claim c, Block b, int dmg, boolean soft) {
        if (isProtectedBlock(b)) return false;
        Material t = b.getType();
        long key = Util.pack(b.getX(), b.getY(), b.getZ());
        if (soft && isSoft(t)) {
            if (c != null) c.damage.remove(key);
            destroyBlock(b);
            return true;
        }
        if (c == null) {
            if (maxHp(t) <= dmg) {
                destroyBlock(b);
                return true;
            }
            return false;
        }
        int hp = c.damage.getOrDefault(key, maxHp(t)) - dmg;
        if (hp <= 0) {
            c.damage.remove(key);
            destroyBlock(b);
            return true;
        }
        c.damage.put(key, hp);
        return false;
    }

    private void destroyBlock(Block b) {
        World w = b.getWorld();
        Location drop = b.getLocation().add(0.5, 0.5, 0.5);
        if (b.getType() == Material.SPAWNER) {
            plugin.spawners.exploded(b);
            b.setType(Material.AIR, false);
            return;
        }
        BlockState st = b.getState();
        if (st instanceof Container ct) {
            Inventory inv = (ct instanceof Chest ch) ? ch.getBlockInventory() : ct.getInventory();
            for (ItemStack i : inv.getContents()) {
                if (i != null && !i.getType().isAir()) w.dropItemNaturally(drop, i);
            }
            inv.clear();
        }
        b.setType(Material.AIR, true);
    }

    // ---------------------------------------------------------------- physics-free charges

    /**
     * Arms a charge at a block position. Nothing physical is spawned: a glowing BlockDisplay marks the
     * spot, and after the fuse the blast happens exactly at that block's center.
     */
    public void armCharge(Player p, Block at, Material look, int fuse, Runnable onDetonate) {
        World w = at.getWorld();
        Location center = at.getLocation().add(0.5, 0.5, 0.5);
        float scale = look == Material.TNT ? 1.0f : 1.8f;
        ItemDisplay d = w.spawn(center, ItemDisplay.class, e -> {
            e.setPersistent(false);
            e.setItemStack(new ItemStack(look));
            e.setItemDisplayTransform(ItemDisplay.ItemDisplayTransform.NONE);
            e.setTransformation(new Transformation(new Vector3f(), new AxisAngle4f(),
                    new Vector3f(scale, scale, scale), new AxisAngle4f()));
            e.setGlowColorOverride(Color.RED);
            e.setBrightness(new Display.Brightness(15, 15));
        });
        charges.add(d.getUniqueId());
        w.playSound(center, look == Material.TNT ? Sound.ENTITY_TNT_PRIMED : Sound.ENTITY_CREEPER_PRIMED, 1f, 1f);
        new BukkitRunnable() {
            int left = fuse;

            @Override
            public void run() {
                if (left-- <= 0) {
                    cancel();
                    charges.remove(d.getUniqueId());
                    d.remove();
                    onDetonate.run();
                    return;
                }
                if (left % 5 == 0) d.setGlowing(!d.isGlowing());
                if (left % 4 == 0) w.spawnParticle(Particle.SMOKE, center.clone().add(0, 0.5, 0), 2, 0.1, 0.1, 0.1, 0.01);
            }
        }.runTaskTimer(plugin, 1L, 1L);
    }

    public void removeCharges() {
        for (UUID id : charges) {
            var e = Bukkit.getEntity(id);
            if (e != null) e.remove();
        }
        charges.clear();
    }

    // ---------------------------------------------------------------- explosions

    /**
     * Physics-free raid blast: no entity knockback, no falling blocks. Only affects blocks of
     * unshielded enemy claims (and wilderness blocks weak enough to break outright).
     * Returns false if it fizzled because of a shield.
     */
    public boolean detonate(Player src, UUID srcId, Location center, double radius, double hardRadius, int dmg,
                            boolean soft, double chestPct, boolean big) {
        World w = center.getWorld();
        List<Claim> targets = new ArrayList<>();
        Claim shielded = null;
        for (Claim c : claimsInRange(center, radius)) {
            if (c.fob) continue;
            if (srcId != null && plugin.claims.isMember(c, srcId)) continue;
            if (plugin.shields.isShielded(c)) {
                shielded = c;
                continue;
            }
            targets.add(c);
        }
        if (targets.isEmpty() && shielded != null) {
            if (src != null) shieldMsg(src, shielded);
            w.spawnParticle(Particle.SMOKE, center, 30, 0.6, 0.6, 0.6, 0.02);
            w.playSound(center, Sound.BLOCK_FIRE_EXTINGUISH, 1f, 1f);
            return false;
        }

        for (Claim c : targets) triggerRaid(c, src, center);

        boolean wilderness = plugin.getConfig().getBoolean("raid.damage-wilderness", true);
        int r = (int) Math.ceil(radius);
        int bx = center.getBlockX(), by = center.getBlockY(), bz = center.getBlockZ();
        double r2 = radius * radius;
        double h2 = Math.min(hardRadius, radius) * Math.min(hardRadius, radius);
        for (int dx = -r; dx <= r; dx++) {
            for (int dy = -r; dy <= r; dy++) {
                for (int dz = -r; dz <= r; dz++) {
                    int d2 = dx * dx + dy * dy + dz * dz;
                    if (d2 > r2) continue;
                    int x = bx + dx, y = by + dy, z = bz + dz;
                    if (y < w.getMinHeight() || y >= w.getMaxHeight()) continue;
                    if (!w.isChunkLoaded(x >> 4, z >> 4)) continue;
                    Block blk = w.getBlockAt(x, y, z);
                    // Outside the hard radius only soft (sand-type) blocks are affected.
                    if (d2 > h2 && !(soft && isSoft(blk.getType()))) continue;
                    Claim c = plugin.claims.at(w, x >> 4, z >> 4);
                    if (c == null) {
                        if (wilderness) damageBlock(null, blk, dmg, soft);
                        continue;
                    }
                    if (!targets.contains(c)) continue;
                    damageBlock(c, blk, dmg, soft);
                }
            }
        }

        for (Claim c : targets) {
            if (plugin.claims.get(c.id) == null || chestPct <= 0) continue;
            Location cl = c.chestLocation();
            if (cl == null || cl.getWorld() != w) continue;
            if (cl.clone().add(0.5, 0.5, 0.5).distance(center) > radius) continue;
            c.chestHp -= chestPct;
            if (c.chestHp <= 0.0001) {
                destroyClaim(c, src);
            } else if (src != null) {
                src.sendActionBar(Util.c("<red>Claim Chest damaged! <gray>" + (int) Math.ceil(c.chestHp) + "% left"));
            }
        }
        plugin.cannons.explosionDamage(center, radius, srcId, src);
        plugin.claims.markDirty();

        w.spawnParticle(big ? Particle.EXPLOSION_EMITTER : Particle.EXPLOSION, center, big ? 1 : 4, 0.5, 0.5, 0.5, 0);
        w.spawnParticle(Particle.LARGE_SMOKE, center, 30, radius / 3, radius / 3, radius / 3, 0.05);
        w.playSound(center, Sound.ENTITY_GENERIC_EXPLODE, 4f, big ? 0.7f : 1f);
        return true;
    }

    public void destroyClaim(Claim c, Player breaker) {
        Location cl = c.chestLocation();
        String owner = Util.name(c.owner);
        String by = breaker != null ? breaker.getName() : "raiders";
        Set<UUID> members = new HashSet<>(plugin.claims.membersOf(c));
        for (Claim f : plugin.claims.snapshot()) {
            if (f.fob && c.id.equals(f.parent)) removeFobBlock(f);
        }
        plugin.claims.remove(c);
        if (cl != null && cl.getWorld() != null) {
            Location mid = cl.clone().add(0.5, 0.5, 0.5);
            if (c.artifacts != null) {
                for (ItemStack is : c.artifacts.getContents()) {
                    if (is != null && !is.getType().isAir()) cl.getWorld().dropItemNaturally(mid, is);
                }
                c.artifacts.clear();
                new ArrayList<>(c.artifacts.getViewers()).forEach(v -> v.closeInventory());
            }
            Block cb = cl.getBlock();
            if (cb.getType() == Material.CHEST) cb.setType(Material.AIR, false);
            cl.getWorld().spawnParticle(Particle.EXPLOSION_EMITTER, mid, 1);
        }
        for (UUID u : members) {
            Player m = Bukkit.getPlayer(u);
            if (m != null) Util.msg(m, "<red><bold>Your Claim Chest was destroyed! Your base is no longer protected!");
        }
        Bukkit.broadcast(Util.c("<red><bold>RAID <gray>" + owner + "'s claim was destroyed by <white>" + by + "<gray>!"));
    }

    public void removeFobBlock(Claim fob) {
        Location l = fob.chestLocation();
        if (l != null && l.getWorld() != null && l.getBlock().getType() == Material.BEACON) {
            l.getBlock().setType(Material.AIR, false);
        }
    }

    // ---------------------------------------------------------------- sponge

    public void addSpongeZone(Block b) {
        long ms = plugin.getConfig().getLong("raid-sponge.duration-seconds", 120) * 1000;
        SpongeZone zone = new SpongeZone(b.getWorld().getName(), b.getX(), b.getY(), b.getZ(), System.currentTimeMillis() + ms);
        zones.add(zone);
        int r = plugin.getConfig().getInt("raid-sponge.radius", 2);
        World w = b.getWorld();
        for (int dx = -r; dx <= r; dx++) {
            for (int dy = -r; dy <= r; dy++) {
                for (int dz = -r; dz <= r; dz++) {
                    int x = b.getX() + dx, y = b.getY() + dy, z = b.getZ() + dz;
                    if (y < w.getMinHeight() || y >= w.getMaxHeight() || !w.isChunkLoaded(x >> 4, z >> 4)) continue;
                    Block t = w.getBlockAt(x, y, z);
                    Material m = t.getType();
                    if (m == Material.WATER || m == Material.SEAGRASS || m == Material.TALL_SEAGRASS
                            || m == Material.KELP || m == Material.KELP_PLANT) {
                        boolean source = m != Material.WATER
                                || (t.getBlockData() instanceof Levelled lv && lv.getLevel() == 0);
                        if (source) zone.removedSources.add(new long[]{x, y, z});
                        t.setType(Material.AIR, false);
                    } else {
                        BlockData d = t.getBlockData();
                        if (d instanceof Waterlogged wl && wl.isWaterlogged()) {
                            wl.setWaterlogged(false);
                            t.setBlockData(wl, false);
                            zone.unwaterlogged.add(new long[]{x, y, z});
                        }
                    }
                }
            }
        }
    }

    private void expireZone(SpongeZone z) {
        World w = Bukkit.getWorld(z.world);
        if (w == null || !w.isChunkLoaded(z.x >> 4, z.z >> 4)) return;
        Block b = w.getBlockAt(z.x, z.y, z.z);
        if (b.getType() == Material.WET_SPONGE || b.getType() == Material.SPONGE) b.setType(Material.AIR, false);
        if (!plugin.getConfig().getBoolean("raid-sponge.restore-water", true)) return;
        for (long[] p : z.removedSources) {
            Block t = w.getBlockAt((int) p[0], (int) p[1], (int) p[2]);
            if (t.getType().isAir()) t.setType(Material.WATER, true);
        }
        for (long[] p : z.unwaterlogged) {
            Block t = w.getBlockAt((int) p[0], (int) p[1], (int) p[2]);
            if (t.getBlockData() instanceof Waterlogged wl && !wl.isWaterlogged()) {
                wl.setWaterlogged(true);
                t.setBlockData(wl, true);
            }
        }
    }

    public boolean hasZones() {
        return !zones.isEmpty();
    }

    public boolean inSpongeZone(Block b) {
        int r = plugin.getConfig().getInt("raid-sponge.radius", 2);
        String wn = b.getWorld().getName();
        for (SpongeZone z : zones) {
            if (z.world.equals(wn) && Math.abs(b.getX() - z.x) <= r
                    && Math.abs(b.getY() - z.y) <= r && Math.abs(b.getZ() - z.z) <= r) return true;
        }
        return false;
    }

    // ---------------------------------------------------------------- periodic (every second)

    public void tick() {
        long now = System.currentTimeMillis();

        for (Iterator<Map.Entry<UUID, Long>> it = tags.entrySet().iterator(); it.hasNext(); ) {
            Map.Entry<UUID, Long> e = it.next();
            Player p = Bukkit.getPlayer(e.getKey());
            if (e.getValue() <= now) {
                it.remove();
                if (p != null) p.sendActionBar(Util.c("<green>You are no longer in combat."));
            } else if (p != null) {
                p.sendActionBar(Util.c("<red>Combat " + Util.time((e.getValue() - now + 999) / 1000)));
            }
        }

        for (Iterator<SpongeZone> it = zones.iterator(); it.hasNext(); ) {
            SpongeZone z = it.next();
            if (z.expires > now) continue;
            it.remove();
            expireZone(z);
        }

        for (Claim c : plugin.claims.snapshot()) {
            if (!c.fob || c.expires > now) continue;
            removeFobBlock(c);
            Claim parent = plugin.claims.get(c.parent);
            plugin.claims.remove(c);
            if (parent != null) {
                for (UUID u : parent.members) {
                    Player m = Bukkit.getPlayer(u);
                    if (m != null) Util.msg(m, "<yellow>Your Raid Claim base has expired.");
                }
            }
        }
    }

    /** On shutdown: put back water for active sponge zones. */
    public void restoreAllZones() {
        for (SpongeZone z : zones) expireZone(z);
        zones.clear();
    }
}
