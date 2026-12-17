package dev.lsraid;

import org.bukkit.*;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeInstance;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.block.data.type.Chest;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.*;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.scheduler.BukkitRunnable;
import org.bukkit.util.RayTraceResult;
import org.bukkit.util.Vector;

import java.io.File;
import java.io.IOException;
import java.util.*;

/**
 * Cannons: a chest block with an oversized invisible Interaction hitbox and a 4-line hologram.
 * Right-click with a Cannon Round to fire in the facing direction, shift-right-click to rotate,
 * hit it to damage it.
 */
public final class CannonManager {
    public static final class Cannon {
        final UUID id;
        UUID owner;
        String world;
        int x, y, z;
        BlockFace facing;
        double hp;
        long readyAt;
        UUID hitbox;

        Cannon(UUID id) {
            this.id = id;
        }

        String blockId() {
            return Util.blockId(world, x, y, z);
        }

        Location center() {
            World w = Bukkit.getWorld(world);
            return w == null ? null : new Location(w, x + 0.5, y + 0.5, z + 0.5);
        }
    }

    private static final BlockFace[] ROTATION = {BlockFace.NORTH, BlockFace.EAST, BlockFace.SOUTH, BlockFace.WEST};

    private final LifestealRaid plugin;
    private final File file;
    private final Map<UUID, Cannon> cannons = new LinkedHashMap<>();
    private final Map<String, Cannon> byBlock = new HashMap<>();
    private final Map<UUID, Cannon> byHitbox = new HashMap<>();
    private final NamespacedKey keyCannon;
    private boolean dirty;

    public CannonManager(LifestealRaid plugin) {
        this.plugin = plugin;
        this.file = new File(plugin.getDataFolder(), "cannons.yml");
        this.keyCannon = new NamespacedKey(plugin, "cannon_id");
    }

    // ---------------------------------------------------------------- config

    public double maxHp() {
        return plugin.getConfig().getDouble("cannon.health", 1000);
    }

    private long cooldownMs() {
        return plugin.getConfig().getLong("cannon.cooldown-seconds", 10) * 1000;
    }

    // ---------------------------------------------------------------- lookup

    public Cannon at(Block b) {
        return byBlock.isEmpty() ? null : byBlock.get(Util.blockId(b));
    }

    public Cannon byEntity(Entity e) {
        if (!(e instanceof Interaction)) return null;
        Cannon c = byHitbox.get(e.getUniqueId());
        if (c != null) return c;
        String s = e.getPersistentDataContainer().get(keyCannon, PersistentDataType.STRING);
        if (s == null) return null;
        try {
            return cannons.get(UUID.fromString(s));
        } catch (IllegalArgumentException ex) {
            return null;
        }
    }

    public boolean isCannonEntity(Entity e) {
        return e instanceof Interaction && e.getPersistentDataContainer().has(keyCannon, PersistentDataType.STRING);
    }

    /** Owner or a member of the owner's claim. */
    public boolean isTeam(Cannon c, UUID u) {
        if (c.owner.equals(u)) return true;
        Claim oc = plugin.claims.ofMember(c.owner);
        return oc != null && oc.members.contains(u);
    }

    // ---------------------------------------------------------------- place / remove

    /** Called from BlockPlaceEvent of a Cannon item. Returns false (with message) if not allowed. */
    public boolean place(Player p, Block b) {
        Claim c = plugin.claims.at(b);
        if (c != null && !plugin.claims.isMember(c, p.getUniqueId())) {
            Util.msg(p, "<red>Cannons must be placed outside enemy claims.");
            return false;
        }
        for (BlockFace f : new BlockFace[]{BlockFace.NORTH, BlockFace.SOUTH, BlockFace.EAST, BlockFace.WEST}) {
            Material m = b.getRelative(f).getType();
            if (m == Material.CHEST || m == Material.TRAPPED_CHEST) {
                Util.msg(p, "<red>Do not place a Cannon next to another chest.");
                return false;
            }
        }
        BlockFace facing = p.getFacing();
        if (facing == BlockFace.UP || facing == BlockFace.DOWN) facing = BlockFace.NORTH;
        Cannon can = new Cannon(UUID.randomUUID());
        can.owner = p.getUniqueId();
        can.world = b.getWorld().getName();
        can.x = b.getX();
        can.y = b.getY();
        can.z = b.getZ();
        can.facing = facing;
        can.hp = maxHp();
        cannons.put(can.id, can);
        byBlock.put(can.blockId(), can);
        dirty = true;
        final BlockFace face = facing;
        Bukkit.getScheduler().runTask(plugin, () -> {
            applyFacing(b, face);
            ensureHitbox(can);
        });
        Util.msg(p, "<green>Cannon placed. Right-click it with a Cannon Round to shoot, shift-right-click to rotate.");
        return true;
    }

    private void applyFacing(Block b, BlockFace face) {
        if (b.getType() != Material.CHEST) return;
        if (b.getBlockData() instanceof Chest d) {
            d.setFacing(face);
            d.setType(Chest.Type.SINGLE);
            b.setBlockData(d, false);
        }
    }

    private void remove(Cannon c, boolean dropItem) {
        cannons.remove(c.id);
        byBlock.remove(c.blockId());
        if (c.hitbox != null) {
            byHitbox.remove(c.hitbox);
            Entity e = Bukkit.getEntity(c.hitbox);
            if (e != null) e.remove();
        }
        Location l = c.center();
        if (l != null && l.getWorld().isChunkLoaded(c.x >> 4, c.z >> 4)) {
            Block b = l.getBlock();
            if (b.getType() == Material.CHEST) b.setType(Material.AIR, false);
            if (dropItem) l.getWorld().dropItemNaturally(l, plugin.items.create(RaidItem.CANNON, 1));
        }
        dirty = true;
    }

    /** Owner team picks the cannon back up by breaking the chest. */
    public void pickUp(Cannon c) {
        remove(c, true);
    }

    private void destroy(Cannon c, Player by) {
        Location l = c.center();
        remove(c, false);
        if (l != null) {
            l.getWorld().spawnParticle(Particle.EXPLOSION, l, 3, 0.4, 0.4, 0.4, 0);
            l.getWorld().playSound(l, Sound.ENTITY_GENERIC_EXPLODE, 1f, 1f);
        }
        Player owner = Bukkit.getPlayer(c.owner);
        if (owner != null) Util.msg(owner, "<red>Your Cannon was destroyed" + (by != null ? " by " + by.getName() : "") + "!");
        if (by != null) Util.msg(by, "<green>Cannon destroyed!");
    }

    // ---------------------------------------------------------------- entities

    private void ensureHitbox(Cannon c) {
        Location center = c.center();
        if (center == null || !center.getWorld().isChunkLoaded(c.x >> 4, c.z >> 4)) return;
        if (c.hitbox != null) {
            Entity e = Bukkit.getEntity(c.hitbox);
            if (e != null && e.isValid()) return;
            byHitbox.remove(c.hitbox);
        }
        float w = (float) plugin.getConfig().getDouble("cannon.hitbox-width", 2.75);
        float h = (float) plugin.getConfig().getDouble("cannon.hitbox-height", 2.75);
        // Interaction boxes grow upward from their location: center the box on the chest.
        Location base = center.clone().subtract(0, h / 2.0, 0);
        Interaction in = center.getWorld().spawn(base, Interaction.class, i -> {
            i.setPersistent(false);
            i.setInteractionWidth(w);
            i.setInteractionHeight(h);
            i.setResponsive(true);
            i.getPersistentDataContainer().set(keyCannon, PersistentDataType.STRING, c.id.toString());
        });
        c.hitbox = in.getUniqueId();
        byHitbox.put(c.hitbox, c);
    }

    private String hpColor(double hp) {
        double max = plugin.getConfig().getDouble("cannon.health", 1000);
        if (hp > max * 2 / 3) return "<green>";
        if (hp > max / 3) return "<yellow>";
        return "<red>";
    }

    /** Called every second from the main tick, between holograms.begin() and end(). */
    public void tick(Holograms holo) {
        long now = System.currentTimeMillis();
        double h = plugin.getConfig().getDouble("cannon.hitbox-height", 2.75);
        for (Cannon c : new ArrayList<>(cannons.values())) {
            World w = Bukkit.getWorld(c.world);
            if (w == null || !w.isChunkLoaded(c.x >> 4, c.z >> 4)) continue;
            if (w.getBlockAt(c.x, c.y, c.z).getType() != Material.CHEST) {
                remove(c, false);
                continue;
            }
            ensureHitbox(c);
            String line3 = now < c.readyAt
                    ? "<yellow>" + ((c.readyAt - now) / 1000 + 1) + "s"
                    : "<yellow>Right-Click with Ammo to Shoot";
            String text = "<white><bold>Cannon</bold>\n"
                    + "<white>Health: " + hpColor(c.hp) + Util.num(c.hp) + "\n"
                    + line3 + "\n"
                    + "<yellow>Shift-Click to rotate";
            Location top = new Location(w, c.x + 0.5, c.y + 0.5 + h / 2.0 + 0.2, c.z + 0.5);
            holo.show("cannon:" + c.id, top, Util.c(text));
        }
    }

    public void removeEntities() {
        for (Cannon c : cannons.values()) {
            if (c.hitbox == null) continue;
            Entity e = Bukkit.getEntity(c.hitbox);
            if (e != null) e.remove();
        }
        byHitbox.clear();
    }

    // ---------------------------------------------------------------- use

    /** Right-click on the cannon (hitbox or chest block). */
    public void use(Player p, Cannon c) {
        if (plugin.getConfig().getBoolean("cannon.team-only", true) && !isTeam(c, p.getUniqueId())) {
            p.sendActionBar(Util.c("<red>This is not your cannon."));
            return;
        }
        if (p.isSneaking()) {
            int i = 0;
            for (int k = 0; k < ROTATION.length; k++) if (ROTATION[k] == c.facing) i = k;
            c.facing = ROTATION[(i + 1) % ROTATION.length];
            World w = Bukkit.getWorld(c.world);
            if (w != null) applyFacing(w.getBlockAt(c.x, c.y, c.z), c.facing);
            dirty = true;
            p.sendActionBar(Util.c("<yellow>Cannon now faces <white>" + c.facing.name()));
            p.playSound(p.getLocation(), Sound.BLOCK_PISTON_EXTEND, 0.6f, 1.4f);
            return;
        }
        ItemStack hand = p.getInventory().getItemInMainHand();
        if (plugin.items.identify(hand) != RaidItem.CANNON_ROUND) {
            p.sendActionBar(Util.c("<red>Hold a Cannon Round to shoot."));
            return;
        }
        long now = System.currentTimeMillis();
        if (now < c.readyAt) {
            p.sendMessage(Util.c("<red>You can't shoot now."));
            return;
        }
        c.readyAt = now + cooldownMs();
        Util.consume(p, EquipmentSlot.HAND);
        fire(c, p);
    }

    /** Melee hit on the hitbox. */
    public void hit(Player p, Cannon c) {
        if (isTeam(c, p.getUniqueId())) {
            p.sendActionBar(Util.c("<yellow>Break the chest to pick up your cannon."));
            return;
        }
        double base = 1.0;
        AttributeInstance ai = p.getAttribute(Attribute.ATTACK_DAMAGE);
        if (ai != null) base = ai.getValue();
        double dmg = Math.max(1.0, base * p.getAttackCooldown()
                * plugin.getConfig().getDouble("cannon.melee-multiplier", 3.0));
        Location l = c.center();
        if (l != null) {
            l.getWorld().playSound(l, Sound.BLOCK_ANVIL_LAND, 0.5f, 1.6f);
            l.getWorld().spawnParticle(Particle.CRIT, l.clone().add(0, 0.5, 0), 8, 0.3, 0.3, 0.3, 0.1);
        }
        damage(c, dmg, p);
    }

    public void damage(Cannon c, double dmg, Player by) {
        c.hp -= dmg;
        dirty = true;
        if (c.hp <= 0) destroy(c, by);
    }

    /** Raid explosions damage cannons that do not belong to the source's team. */
    public void explosionDamage(Location center, double radius, UUID source, Player src) {
        double dmg = plugin.getConfig().getDouble("cannon.explosion-damage", 150);
        if (dmg <= 0) return;
        for (Cannon c : new ArrayList<>(cannons.values())) {
            if (!c.world.equals(center.getWorld().getName())) continue;
            if (source != null && isTeam(c, source)) continue;
            Location l = c.center();
            if (l != null && l.distanceSquared(center) <= (radius + 1) * (radius + 1)) damage(c, dmg, src);
        }
    }

    // ---------------------------------------------------------------- firing

    private void fire(Cannon c, Player shooter) {
        Location center = c.center();
        if (center == null) return;
        World w = center.getWorld();
        Vector dir = c.facing.getDirection().normalize();
        Location start = center.clone().add(dir.clone().multiply(1.6)).add(0, 0.3, 0);
        double speed = plugin.getConfig().getDouble("cannon.speed", 2.0);
        int maxTicks = (int) Math.ceil(plugin.getConfig().getDouble("cannon.range-blocks", 80) / speed);
        UUID sid = shooter.getUniqueId();
        w.playSound(start, Sound.ENTITY_GENERIC_EXPLODE, 1f, 1.6f);
        w.playSound(start, Sound.ENTITY_BLAZE_SHOOT, 1f, 0.8f);
        w.spawnParticle(Particle.LARGE_SMOKE, start, 15, 0.2, 0.2, 0.2, 0.05);
        w.spawnParticle(Particle.FLAME, start, 15, 0.2, 0.2, 0.2, 0.05);

        ItemDisplay ball = w.spawn(start, ItemDisplay.class, d -> {
            d.setPersistent(false);
            d.setItemStack(new ItemStack(Material.FIRE_CHARGE));
            d.setBillboard(Display.Billboard.CENTER);
            d.setTeleportDuration(1);
            d.setBrightness(new Display.Brightness(15, 15));
        });

        new BukkitRunnable() {
            final Location pos = start.clone();
            int ticks = 0;

            @Override
            public void run() {
                if (ticks++ > maxTicks || !w.isChunkLoaded(pos.getBlockX() >> 4, pos.getBlockZ() >> 4)) {
                    ball.remove();
                    cancel();
                    return;
                }
                RayTraceResult hit = w.rayTrace(pos, dir, speed, FluidCollisionMode.NEVER, true, 0.4,
                        e -> e instanceof LivingEntity && !e.getUniqueId().equals(sid) && !(e instanceof ArmorStand));
                if (hit != null) {
                    ball.remove();
                    cancel();
                    Location impact = hit.getHitPosition().toLocation(w);
                    if (hit.getHitBlock() != null) impact.subtract(dir.clone().multiply(0.3));
                    impact(sid, impact);
                    return;
                }
                pos.add(dir.clone().multiply(speed));
                ball.teleport(pos);
                w.spawnParticle(Particle.FLAME, pos, 6, 0.12, 0.12, 0.12, 0.01);
                w.spawnParticle(Particle.LARGE_SMOKE, pos, 2, 0.1, 0.1, 0.1, 0.0);
                if (ticks % 3 == 0) w.spawnParticle(Particle.LAVA, pos, 1, 0, 0, 0, 0);
            }
        }.runTaskTimer(plugin, 1L, 1L);
    }

    private void impact(UUID sid, Location impact) {
        var cfg = plugin.getConfig();
        Player src = Bukkit.getPlayer(sid);
        double radius = cfg.getDouble("cannon.radius", 4.5);
        plugin.raids.detonate(src, sid, impact, radius, radius, cfg.getInt("cannon.block-damage", 30), false,
                cfg.getDouble("cannon.chest-damage-percent", 15), true);
        double ed = cfg.getDouble("cannon.entity-damage", 6.0);
        if (ed > 0) {
            for (Entity e : impact.getWorld().getNearbyEntities(impact, radius, radius, radius)) {
                if (!(e instanceof LivingEntity le) || e.getUniqueId().equals(sid) || e instanceof ArmorStand) continue;
                if (e instanceof Player tp && src != null) {
                    Claim sc = plugin.claims.ofMember(sid);
                    if (sc != null && sc.members.contains(tp.getUniqueId())) continue;
                }
                if (src != null) le.damage(ed, src);
                else le.damage(ed);
            }
        }
    }

    // ---------------------------------------------------------------- persistence

    public void load() {
        cannons.clear();
        byBlock.clear();
        if (!file.exists()) return;
        YamlConfiguration y = YamlConfiguration.loadConfiguration(file);
        ConfigurationSection root = y.getConfigurationSection("cannons");
        if (root == null) return;
        for (String key : root.getKeys(false)) {
            try {
                ConfigurationSection s = root.getConfigurationSection(key);
                if (s == null) continue;
                Cannon c = new Cannon(UUID.fromString(key));
                c.owner = UUID.fromString(s.getString("owner", ""));
                c.world = s.getString("world");
                c.x = s.getInt("x");
                c.y = s.getInt("y");
                c.z = s.getInt("z");
                c.facing = BlockFace.valueOf(s.getString("facing", "NORTH"));
                c.hp = s.getDouble("hp", maxHp());
                cannons.put(c.id, c);
                byBlock.put(c.blockId(), c);
            } catch (Exception ex) {
                plugin.getLogger().warning("Skipping bad cannon entry " + key + ": " + ex);
            }
        }
    }

    public void saveIfDirty() {
        if (dirty) save();
    }

    public void save() {
        YamlConfiguration y = new YamlConfiguration();
        for (Cannon c : cannons.values()) {
            String p = "cannons." + c.id + ".";
            y.set(p + "owner", c.owner.toString());
            y.set(p + "world", c.world);
            y.set(p + "x", c.x);
            y.set(p + "y", c.y);
            y.set(p + "z", c.z);
            y.set(p + "facing", c.facing.name());
            y.set(p + "hp", c.hp);
        }
        try {
            plugin.getDataFolder().mkdirs();
            y.save(file);
            dirty = false;
        } catch (IOException ex) {
            plugin.getLogger().severe("Could not save cannons.yml: " + ex);
        }
    }
}
