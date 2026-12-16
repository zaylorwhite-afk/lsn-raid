package dev.lsraid;

import org.bukkit.*;
import org.bukkit.block.Block;
import org.bukkit.block.BlockState;
import org.bukkit.block.Chest;
import org.bukkit.block.Container;
import org.bukkit.block.CreatureSpawner;
import org.bukkit.block.data.BlockData;
import org.bukkit.block.data.Waterlogged;
import org.bukkit.entity.ArmorStand;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.entity.TNTPrimed;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.BlockStateMeta;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.scheduler.BukkitRunnable;
import org.bukkit.util.RayTraceResult;
import org.bukkit.util.Vector;

import java.util.*;

/** Raid state, combat tags, custom block HP, explosions, cannons and sponge zones. */
public final class RaidManager {
    private record SpongeZone(String world, int x, int y, int z, long expires) {}

    private static final Set<Material> UNBREAKABLE = EnumSet.of(
            Material.BEDROCK, Material.BARRIER, Material.STRUCTURE_VOID, Material.LIGHT,
            Material.COMMAND_BLOCK, Material.CHAIN_COMMAND_BLOCK, Material.REPEATING_COMMAND_BLOCK,
            Material.STRUCTURE_BLOCK, Material.JIGSAW, Material.END_PORTAL, Material.END_PORTAL_FRAME,
            Material.NETHER_PORTAL, Material.END_GATEWAY);

    private final LifestealRaid plugin;
    private final Map<UUID, Long> tags = new HashMap<>();
    private final List<SpongeZone> zones = new ArrayList<>();
    private final Map<Material, Integer> hpOverrides = new EnumMap<>(Material.class);
    private int defaultHp = 10;

    public RaidManager(LifestealRaid plugin) {
        this.plugin = plugin;
        reloadHp();
    }

    private void reloadHp() {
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

    public void tag(Player p) {
        long secs = plugin.getConfig().getLong("raid.combat-tag-seconds", 180);
        long now = System.currentTimeMillis();
        Long old = tags.put(p.getUniqueId(), now + secs * 1000);
        if (old == null || old < now) Util.msg(p, "<red>You are in combat for " + secs + "s. Teleport commands are blocked.");
    }

    public boolean isTagged(UUID u) {
        Long l = tags.get(u);
        return l != null && l > System.currentTimeMillis();
    }

    public long tagRemaining(UUID u) {
        Long l = tags.get(u);
        return l == null ? 0 : Math.max(0, (l - System.currentTimeMillis()) / 1000);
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
        Util.msg(p, "<red>That claim is shielded! <gray>Shield time left: <yellow>"
                + Util.fmt(plugin.shields.remainingSeconds(c)));
        p.playSound(p.getLocation(), Sound.BLOCK_NOTE_BLOCK_BASS, 1f, 0.6f);
    }

    public void triggerRaid(Claim c, Player raider, Location where) {
        long now = System.currentTimeMillis();
        boolean wasRaided = c.raidUntil > now;
        c.raidUntil = now + plugin.getConfig().getLong("raid.duration-seconds", 600) * 1000;
        plugin.claims.markDirty();

        if (raider != null) {
            tag(raider);
            int glow = plugin.getConfig().getInt("raid.glow-seconds", 60) * 20;
            raider.addPotionEffect(new PotionEffect(PotionEffectType.GLOWING, glow, 0, false, false));
        }
        for (UUID u : plugin.claims.membersOf(c)) {
            Player m = Bukkit.getPlayer(u);
            if (m != null) tag(m);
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
            m.sendActionBar(Util.c("<red><bold>YOUR CLAIM IS BEING RAIDED!"));
            Util.msg(m, "<red>Raid alert! <gray>" + who + " is raiding near <yellow>"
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
     * enemy claim in range is shielded. Otherwise starts the raid state on unshielded enemy claims.
     */
    public boolean useCheck(Player p, Location loc, double range) {
        List<Claim> near = new ArrayList<>();
        for (Claim c : claimsInRange(loc, range)) {
            if (!c.fob && !plugin.claims.isMember(c, p.getUniqueId())) near.add(c);
        }
        if (near.isEmpty()) return true;
        Claim shielded = null;
        boolean anyOpen = false;
        for (Claim c : near) {
            if (plugin.shields.isShielded(c)) shielded = c;
            else anyOpen = true;
        }
        if (!anyOpen) {
            shieldMsg(p, shielded);
            return false;
        }
        for (Claim c : near) {
            if (!plugin.shields.isShielded(c)) triggerRaid(c, p, loc);
        }
        return true;
    }

    // ---------------------------------------------------------------- block HP

    public int maxHp(Material m) {
        return hpOverrides.getOrDefault(m, defaultHp);
    }

    public boolean isSoft(Material m) {
        return m == Material.SAND || m == Material.RED_SAND || m == Material.GRAVEL
                || m == Material.COBBLESTONE || m == Material.MOSSY_COBBLESTONE
                || m == Material.DIRT || m == Material.COARSE_DIRT
                || Tag.PLANKS.isTagged(m) || Tag.LOGS.isTagged(m) || Tag.WOODEN_DOORS.isTagged(m)
                || Tag.WOODEN_TRAPDOORS.isTagged(m) || Tag.WOODEN_FENCES.isTagged(m);
    }

    private void damageBlock(Claim c, Block b, int dmg, boolean soft) {
        Material t = b.getType();
        if (t.isAir() || b.isLiquid() || UNBREAKABLE.contains(t)) return;
        if (plugin.claims.chestAt(b) != null) return;
        long key = Util.pack(b.getX(), b.getY(), b.getZ());
        if (soft && isSoft(t)) {
            c.damage.remove(key);
            destroyBlock(b, false);
            return;
        }
        int hp = c.damage.getOrDefault(key, maxHp(t)) - dmg;
        if (hp <= 0) {
            c.damage.remove(key);
            destroyBlock(b, true);
        } else {
            c.damage.put(key, hp);
        }
    }

    private void destroyBlock(Block b, boolean physics) {
        World w = b.getWorld();
        Location drop = b.getLocation().add(0.5, 0.5, 0.5);
        BlockState st = b.getState();
        if (st instanceof CreatureSpawner) {
            ItemStack spawner = new ItemStack(Material.SPAWNER);
            try {
                if (spawner.getItemMeta() instanceof BlockStateMeta bm) {
                    bm.setBlockState(st);
                    spawner.setItemMeta(bm);
                }
            } catch (Exception ignored) {
                spawner = new ItemStack(Material.SPAWNER);
            }
            w.dropItemNaturally(drop, spawner);
            b.setType(Material.AIR, false);
            return;
        }
        if (st instanceof Container ct) {
            Inventory inv = (ct instanceof Chest ch) ? ch.getBlockInventory() : ct.getInventory();
            for (ItemStack i : inv.getContents()) {
                if (i != null && !i.getType().isAir()) w.dropItemNaturally(drop, i);
            }
            inv.clear();
        }
        b.setType(Material.AIR, physics);
    }

    // ---------------------------------------------------------------- explosions

    /**
     * Custom explosion that only affects blocks of unshielded enemy claims.
     * Returns false if it fizzled because of a shield.
     */
    public boolean detonate(Player src, UUID srcId, Location center, double radius, int dmg,
                            boolean soft, double chestPct, float vfx) {
        World w = center.getWorld();
        double chestRadius = plugin.getConfig().getDouble("claim-chest.chest-damage-radius", 5);
        double range = Math.max(radius, chestRadius);

        List<Claim> targets = new ArrayList<>();
        Claim shielded = null;
        for (Claim c : claimsInRange(center, range)) {
            if (c.fob) continue;
            if (srcId != null && plugin.claims.isMember(c, srcId)) continue;
            if (plugin.shields.isShielded(c)) {
                shielded = c;
                continue;
            }
            targets.add(c);
        }

        if (targets.isEmpty()) {
            if (shielded != null) {
                if (src != null) shieldMsg(src, shielded);
                w.spawnParticle(Particle.SMOKE, center, 20, 0.5, 0.5, 0.5, 0.02);
                return false;
            }
            if (vfx > 0) w.createExplosion(center, vfx, false, false);
            return true;
        }

        for (Claim c : targets) triggerRaid(c, src, center);

        int r = (int) Math.ceil(radius);
        int bx = center.getBlockX(), by = center.getBlockY(), bz = center.getBlockZ();
        double r2 = radius * radius;
        for (int dx = -r; dx <= r; dx++) {
            for (int dy = -r; dy <= r; dy++) {
                for (int dz = -r; dz <= r; dz++) {
                    if (dx * dx + dy * dy + dz * dz > r2) continue;
                    int x = bx + dx, y = by + dy, z = bz + dz;
                    if (y < w.getMinHeight() || y >= w.getMaxHeight()) continue;
                    if (!w.isChunkLoaded(x >> 4, z >> 4)) continue;
                    Claim c = plugin.claims.at(w, x >> 4, z >> 4);
                    if (c == null || !targets.contains(c)) continue;
                    damageBlock(c, w.getBlockAt(x, y, z), dmg, soft);
                }
            }
        }

        Location centerChest;
        for (Claim c : targets) {
            if (plugin.claims.get(c.id) == null) continue;
            Location cl = c.chestLocation();
            if (cl == null || cl.getWorld() != w || chestPct <= 0) continue;
            centerChest = cl.clone().add(0.5, 0.5, 0.5);
            if (centerChest.distance(center) > chestRadius) continue;
            c.chestHp -= chestPct;
            if (c.chestHp <= 0.0001) {
                destroyClaim(c, src);
            } else if (src != null) {
                src.sendActionBar(Util.c("<red>Claim Chest damaged! <gray>" + (int) Math.ceil(c.chestHp) + "% left"));
            }
        }
        plugin.claims.markDirty();

        if (vfx > 0) w.createExplosion(center, vfx, false, false);
        return true;
    }

    /** Called from the EntityExplodeEvent of a tagged primed TNT. */
    public void detonateEntity(TNTPrimed t, String type) {
        String o = t.getPersistentDataContainer().get(plugin.keyOwner, PersistentDataType.STRING);
        UUID u = null;
        try {
            if (o != null) u = UUID.fromString(o);
        } catch (IllegalArgumentException ignored) {
        }
        Player src = u == null ? null : Bukkit.getPlayer(u);
        Location l = t.getLocation();
        var cfg = plugin.getConfig();
        if (type.equals("creeper_charge")) {
            detonate(src, u, l, cfg.getDouble("creeper-charge.radius", 8), cfg.getInt("creeper-charge.block-damage", 15),
                    true, cfg.getDouble("creeper-charge.chest-damage-percent", 25), 3f);
        } else {
            detonate(src, u, l, cfg.getDouble("raid-tnt.radius", 3), cfg.getInt("raid-tnt.block-damage", 20),
                    false, cfg.getDouble("raid-tnt.chest-damage-percent", 10), 3f);
        }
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
            Block cb = cl.getBlock();
            if (cb.getType() == Material.CHEST) cb.setType(Material.AIR, false);
            cl.getWorld().spawnParticle(Particle.EXPLOSION, cl.clone().add(0.5, 0.5, 0.5), 3);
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

    // ---------------------------------------------------------------- cannon

    public boolean isCannon(Entity e) {
        return e instanceof ArmorStand
                && e.getPersistentDataContainer().has(plugin.keyEnt, PersistentDataType.STRING);
    }

    public double cannonMaxHp() {
        return plugin.getConfig().getDouble("cannon.health", 40);
    }

    public void updateCannonName(ArmorStand as, double hp) {
        as.customName(Util.c("<red>Cannon <gray>(" + (int) Math.ceil(hp) + "/" + (int) cannonMaxHp() + ")"));
    }

    public void fireCannon(ArmorStand cannon, Player shooter) {
        World w = cannon.getWorld();
        Vector dir = new Location(w, 0, 0, 0, cannon.getLocation().getYaw(), 0f).getDirection().normalize();
        Location start = cannon.getLocation().add(0, 1.3, 0).add(dir.clone().multiply(0.8));
        double speed = plugin.getConfig().getDouble("cannon.speed", 1.5);
        int maxTicks = (int) Math.ceil(plugin.getConfig().getDouble("cannon.range-blocks", 64) / speed);
        UUID sid = shooter.getUniqueId();
        w.playSound(start, Sound.ENTITY_GENERIC_EXPLODE, 1f, 1.4f);
        w.spawnParticle(Particle.SMOKE, start, 15, 0.2, 0.2, 0.2, 0.02);

        new BukkitRunnable() {
            final Location pos = start.clone();
            int ticks = 0;

            @Override
            public void run() {
                if (ticks++ > maxTicks || !w.isChunkLoaded(pos.getBlockX() >> 4, pos.getBlockZ() >> 4)) {
                    cancel();
                    return;
                }
                RayTraceResult hit = w.rayTraceBlocks(pos, dir, speed, FluidCollisionMode.NEVER, true);
                if (hit != null) {
                    cancel();
                    Location impact = hit.getHitPosition().toLocation(w);
                    var cfg = plugin.getConfig();
                    detonate(Bukkit.getPlayer(sid), sid, impact, cfg.getDouble("cannon.radius", 4),
                            cfg.getInt("cannon.block-damage", 30), false,
                            cfg.getDouble("cannon.chest-damage-percent", 15), 2.5f);
                    return;
                }
                pos.add(dir.clone().multiply(speed));
                w.spawnParticle(Particle.FLAME, pos, 2, 0.03, 0.03, 0.03, 0.0);
                w.spawnParticle(Particle.SMOKE, pos, 1, 0.03, 0.03, 0.03, 0.0);
            }
        }.runTaskTimer(plugin, 1L, 1L);
    }

    // ---------------------------------------------------------------- sponge

    public void addSpongeZone(Block b) {
        long ms = plugin.getConfig().getLong("raid-sponge.duration-seconds", 120) * 1000;
        zones.add(new SpongeZone(b.getWorld().getName(), b.getX(), b.getY(), b.getZ(), System.currentTimeMillis() + ms));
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
                        t.setType(Material.AIR, false);
                    } else {
                        BlockData d = t.getBlockData();
                        if (d instanceof Waterlogged wl && wl.isWaterlogged()) {
                            wl.setWaterlogged(false);
                            t.setBlockData(wl, false);
                        }
                    }
                }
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
            if (z.world().equals(wn) && Math.abs(b.getX() - z.x()) <= r
                    && Math.abs(b.getY() - z.y()) <= r && Math.abs(b.getZ() - z.z()) <= r) return true;
        }
        return false;
    }

    // ---------------------------------------------------------------- periodic

    public void tick() {
        long now = System.currentTimeMillis();

        for (Iterator<Map.Entry<UUID, Long>> it = tags.entrySet().iterator(); it.hasNext(); ) {
            Map.Entry<UUID, Long> e = it.next();
            if (e.getValue() <= now) {
                it.remove();
                Player p = Bukkit.getPlayer(e.getKey());
                if (p != null) p.sendActionBar(Util.c("<green>You are no longer in combat."));
            }
        }

        for (Iterator<SpongeZone> it = zones.iterator(); it.hasNext(); ) {
            SpongeZone z = it.next();
            if (z.expires() > now) continue;
            it.remove();
            World w = Bukkit.getWorld(z.world());
            if (w != null && w.isChunkLoaded(z.x() >> 4, z.z() >> 4)) {
                Block b = w.getBlockAt(z.x(), z.y(), z.z());
                if (b.getType() == Material.WET_SPONGE || b.getType() == Material.SPONGE) b.setType(Material.AIR, false);
            }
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
}
