package dev.lsraid;

import org.bukkit.*;
import org.bukkit.block.Block;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.entity.Ravager;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDeathEvent;
import org.bukkit.event.entity.EntityTargetEvent;
import org.bukkit.event.player.PlayerInteractEntityEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.util.Vector;

import java.util.*;

/**
 * Ravager Ram: a rideable ravager steered with the rider's movement keys. While moving forward it
 * damages the blocks in front of it and takes 2 HP damage for every block it breaks.
 */
public final class RavagerManager implements Listener {
    private record Ram(UUID entity, UUID owner, long expires) {}

    private final LifestealRaid plugin;
    private final NamespacedKey keyRam;
    private final Map<UUID, Ram> rams = new HashMap<>();
    private final Map<UUID, Long> shieldMsg = new HashMap<>();
    private long ticks;

    public RavagerManager(LifestealRaid plugin) {
        this.plugin = plugin;
        this.keyRam = new NamespacedKey(plugin, "ravager_ram");
    }

    public boolean isRam(Entity e) {
        return e instanceof Ravager && e.getPersistentDataContainer().has(keyRam, PersistentDataType.STRING);
    }

    private boolean isTeam(UUID owner, UUID u) {
        if (owner.equals(u)) return true;
        Claim oc = plugin.claims.ofMember(owner);
        return oc != null && oc.members.contains(u);
    }

    /** Right-click a block with the Ravager Ram egg. */
    public void spawn(Player p, Block at) {
        Location loc = at.getLocation().add(0.5, 0, 0.5);
        loc.setYaw(p.getLocation().getYaw());
        if (!plugin.raids.useCheck(p, loc, 4)) return;
        Ravager rv = at.getWorld().spawn(loc, Ravager.class, r -> {
            r.setPersistent(false);
            r.setRemoveWhenFarAway(false);
            r.setCanJoinRaid(false);
            r.setPatrolLeader(false);
            r.customName(Util.c("<dark_red>" + p.getName() + "'s Ravager Ram"));
            r.setCustomNameVisible(true);
            r.getPersistentDataContainer().set(keyRam, PersistentDataType.STRING, p.getUniqueId().toString());
        });
        Bukkit.getMobGoals().removeAllGoals(rv);
        rv.addPassenger(p);
        long life = plugin.getConfig().getLong("ravager-ram.lifetime-seconds", 300) * 1000;
        rams.put(rv.getUniqueId(), new Ram(rv.getUniqueId(), p.getUniqueId(), System.currentTimeMillis() + life));
        Util.consume(p, EquipmentSlot.HAND);
        Util.msg(p, "<green>Ravager Ram ready. Hold <white>W<green> to ram forward, sneak to dismount.");
    }

    /** Called every tick. */
    public void tick() {
        if (rams.isEmpty()) return;
        ticks++;
        long now = System.currentTimeMillis();
        double speed = plugin.getConfig().getDouble("ravager-ram.speed", 0.28);
        int interval = Math.max(1, plugin.getConfig().getInt("ravager-ram.break-interval-ticks", 8));
        for (Iterator<Ram> it = rams.values().iterator(); it.hasNext(); ) {
            Ram ram = it.next();
            Entity e = Bukkit.getEntity(ram.entity());
            if (!(e instanceof Ravager rv) || !rv.isValid() || rv.isDead()) {
                it.remove();
                continue;
            }
            if (now > ram.expires()) {
                rv.getWorld().spawnParticle(Particle.LARGE_SMOKE, rv.getLocation().add(0, 1, 0), 20, 0.6, 0.6, 0.6, 0.02);
                rv.eject();
                rv.remove();
                it.remove();
                continue;
            }
            Player rider = null;
            for (Entity pass : rv.getPassengers()) if (pass instanceof Player pl) rider = pl;
            if (rider == null) {
                Vector v = rv.getVelocity();
                rv.setVelocity(new Vector(0, v.getY(), 0));
                continue;
            }
            float yaw = rider.getLocation().getYaw();
            rv.setRotation(yaw, 0f);
            rv.setBodyYaw(yaw);
            Input in = rider.getCurrentInput();
            Vector dir = new Vector(-Math.sin(Math.toRadians(yaw)), 0, Math.cos(Math.toRadians(yaw)));
            Vector move = new Vector();
            if (in.isForward()) move.add(dir.clone().multiply(speed));
            if (in.isBackward()) move.add(dir.clone().multiply(-speed * 0.5));
            Vector v = rv.getVelocity();
            double vy = v.getY();
            if (in.isJump() && rv.isOnGround()) vy = 0.45;
            rv.setVelocity(new Vector(move.getX(), vy, move.getZ()));
            if (in.isForward() && ticks % interval == 0) ram(rv, rider, dir);
        }
    }

    private void ram(Ravager rv, Player rider, Vector dir) {
        int dmg = plugin.getConfig().getInt("ravager-ram.block-damage", 10);
        double self = plugin.getConfig().getDouble("ravager-ram.damage-per-block", 2.0);
        Location base = rv.getLocation();
        Vector side = new Vector(-dir.getZ(), 0, dir.getX());
        World w = rv.getWorld();
        Set<Block> done = new HashSet<>();
        int broken = 0;
        for (double ahead = 1.6; ahead <= 2.4; ahead += 0.8) {
            for (int s = -1; s <= 1; s++) {
                for (int h = 0; h <= 2; h++) {
                    Location l = base.clone().add(dir.clone().multiply(ahead)).add(side.clone().multiply(s)).add(0, h + 0.1, 0);
                    Block b = l.getBlock();
                    if (!done.add(b) || b.isPassable() || plugin.raids.isProtectedBlock(b)) continue;
                    Claim c = plugin.claims.at(b);
                    if (c != null && (c.fob || plugin.claims.isMember(c, rider.getUniqueId()))) continue;
                    if (c != null && plugin.shields.isShielded(c)) {
                        long now = System.currentTimeMillis();
                        Long last = shieldMsg.get(rider.getUniqueId());
                        if (last == null || now - last > 3000) {
                            shieldMsg.put(rider.getUniqueId(), now);
                            plugin.raids.shieldMsg(rider, c);
                        }
                        continue;
                    }
                    if (c != null) plugin.raids.triggerRaid(c, rider, b.getLocation());
                    org.bukkit.block.data.BlockData before = b.getBlockData();
                    if (plugin.raids.damageBlock(c, b, dmg, false)) {
                        broken++;
                        w.spawnParticle(Particle.BLOCK, b.getLocation().add(0.5, 0.5, 0.5), 10, 0.3, 0.3, 0.3, 0, before);
                    } else {
                        w.spawnParticle(Particle.CRIT, b.getLocation().add(0.5, 0.5, 0.5), 4, 0.3, 0.3, 0.3, 0.05);
                    }
                }
            }
        }
        if (broken > 0) {
            w.playSound(rv.getLocation(), Sound.ENTITY_RAVAGER_ATTACK, 1f, 0.9f);
            rv.damage(self * broken);
        }
    }

    public void removeAll() {
        for (Ram r : rams.values()) {
            Entity e = Bukkit.getEntity(r.entity());
            if (e != null) {
                e.eject();
                e.remove();
            }
        }
        rams.clear();
    }

    @EventHandler(priority = EventPriority.NORMAL)
    public void onMount(PlayerInteractEntityEvent e) {
        if (!isRam(e.getRightClicked())) return;
        e.setCancelled(true);
        if (e.getHand() != EquipmentSlot.HAND) return;
        Ravager rv = (Ravager) e.getRightClicked();
        Ram ram = rams.get(rv.getUniqueId());
        Player p = e.getPlayer();
        if (ram == null || !isTeam(ram.owner(), p.getUniqueId())) {
            p.sendActionBar(Util.c("<red>This is not your Ravager Ram."));
            return;
        }
        if (rv.getPassengers().isEmpty()) rv.addPassenger(p);
    }

    @EventHandler(ignoreCancelled = true)
    public void onTarget(EntityTargetEvent e) {
        if (isRam(e.getEntity())) e.setCancelled(true);
    }

    @EventHandler
    public void onDeath(EntityDeathEvent e) {
        if (!isRam(e.getEntity())) return;
        e.getDrops().clear();
        e.setDroppedExp(0);
        rams.remove(e.getEntity().getUniqueId());
    }
}
