package dev.lsraid;

import org.bukkit.*;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.block.BlockState;
import org.bukkit.block.Container;
import org.bukkit.block.data.Bisected;
import org.bukkit.block.data.BlockData;
import org.bukkit.block.data.Openable;
import org.bukkit.block.data.type.Door;
import org.bukkit.entity.ArmorStand;
import org.bukkit.entity.Player;
import org.bukkit.entity.TNTPrimed;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.inventory.PrepareItemCraftEvent;
import org.bukkit.event.player.PlayerInteractEntityEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.scheduler.BukkitRunnable;
import org.bukkit.util.Vector;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/** Right-click behaviour of raid items, the Cannon entity, and craft protection. */
public final class ItemListener implements Listener {
    private final LifestealRaid plugin;
    private final Map<UUID, Long> clickDedupe = new HashMap<>();
    private final Map<UUID, Long> cannonCd = new HashMap<>();
    private final Map<UUID, Long> finderCd = new HashMap<>();
    private final Map<UUID, Long> lockCd = new HashMap<>();

    public ItemListener(LifestealRaid plugin) {
        this.plugin = plugin;
    }

    @EventHandler(priority = EventPriority.NORMAL)
    public void onInteract(PlayerInteractEvent e) {
        ItemStack item = e.getItem();
        RaidItem ri = plugin.items.identify(item);
        if (ri == null) return;
        if (e.getHand() != EquipmentSlot.HAND) {
            if (ri == RaidItem.CREEPER_CHARGE || ri == RaidItem.CANNON || ri == RaidItem.CLAIM_FINDER) e.setCancelled(true);
            return;
        }
        Player p = e.getPlayer();
        Action a = e.getAction();
        boolean right = a == Action.RIGHT_CLICK_AIR || a == Action.RIGHT_CLICK_BLOCK;
        switch (ri) {
            case CREEPER_CHARGE -> {
                e.setCancelled(true);
                if (a == Action.RIGHT_CLICK_BLOCK) placeCreeper(p, e);
            }
            case CANNON -> {
                e.setCancelled(true);
                if (a == Action.RIGHT_CLICK_BLOCK) placeCannon(p, e);
            }
            case CLAIM_FINDER -> {
                e.setCancelled(true);
                if (right) useFinder(p);
            }
            case LOCKPICK -> {
                if (a == Action.RIGHT_CLICK_BLOCK) useLockpick(e, p, item);
            }
            default -> {
            }
        }
    }

    // ---------------------------------------------------------------- creeper charge

    private void placeCreeper(Player p, PlayerInteractEvent e) {
        Block t = e.getClickedBlock().getRelative(e.getBlockFace());
        Location l = t.getLocation().add(0.5, 0, 0.5);
        double radius = plugin.getConfig().getDouble("creeper-charge.radius", 8);
        if (!plugin.raids.useCheck(p, l, radius)) return;
        TNTPrimed tnt = l.getWorld().spawn(l, TNTPrimed.class);
        tnt.setFuseTicks(plugin.getConfig().getInt("creeper-charge.fuse-ticks", 50));
        tnt.getPersistentDataContainer().set(plugin.keyEnt, PersistentDataType.STRING, "creeper_charge");
        tnt.getPersistentDataContainer().set(plugin.keyOwner, PersistentDataType.STRING, p.getUniqueId().toString());
        Util.consume(p, EquipmentSlot.HAND);
    }

    // ---------------------------------------------------------------- cannon

    private void placeCannon(Player p, PlayerInteractEvent e) {
        Block target = e.getClickedBlock().getRelative(e.getBlockFace());
        if (!target.getType().isAir() && !target.isPassable()) {
            Util.msg(p, "<red>Not enough room for a Cannon here.");
            return;
        }
        Claim c = plugin.claims.at(target);
        if (c != null && !plugin.claims.isMember(c, p.getUniqueId())) {
            Util.msg(p, "<red>Cannons must be placed outside enemy claims.");
            return;
        }
        float yaw = Math.round(p.getLocation().getYaw() / 45f) * 45f;
        Location loc = target.getLocation().add(0.5, 0, 0.5);
        loc.setYaw(yaw);
        ArmorStand as = target.getWorld().spawn(loc, ArmorStand.class);
        as.setGravity(false);
        as.setArms(false);
        as.setBasePlate(false);
        as.setPersistent(true);
        as.setRotation(yaw, 0f);
        as.getEquipment().setHelmet(new ItemStack(Material.DISPENSER));
        as.setCustomNameVisible(true);
        double max = plugin.raids.cannonMaxHp();
        as.getPersistentDataContainer().set(plugin.keyEnt, PersistentDataType.STRING, "cannon");
        as.getPersistentDataContainer().set(plugin.keyOwner, PersistentDataType.STRING, p.getUniqueId().toString());
        as.getPersistentDataContainer().set(plugin.keyHp, PersistentDataType.DOUBLE, max);
        plugin.raids.updateCannonName(as, max);
        Util.consume(p, EquipmentSlot.HAND);
        Util.msg(p, "<green>Cannon placed. Right-click it with a Cannon Round to fire.");
    }

    @EventHandler(priority = EventPriority.NORMAL)
    public void onCannonClick(PlayerInteractEntityEvent e) {
        if (!(e.getRightClicked() instanceof ArmorStand as) || !plugin.raids.isCannon(as)) return;
        e.setCancelled(true);
        if (e.getHand() != EquipmentSlot.HAND) return;
        Player p = e.getPlayer();
        long now = System.currentTimeMillis();
        Long last = clickDedupe.put(p.getUniqueId(), now);
        if (last != null && now - last < 250) return;
        ItemStack hand = p.getInventory().getItemInMainHand();
        if (plugin.items.identify(hand) != RaidItem.CANNON_ROUND) {
            p.sendActionBar(Util.c("<red>Hold a Cannon Round to fire."));
            return;
        }
        long ready = cannonCd.getOrDefault(as.getUniqueId(), 0L);
        if (now < ready) {
            p.sendActionBar(Util.c("<red>Reloading... " + ((ready - now) / 1000 + 1) + "s"));
            return;
        }
        cannonCd.put(as.getUniqueId(), now + plugin.getConfig().getLong("cannon.cooldown-seconds", 5) * 1000);
        Util.consume(p, EquipmentSlot.HAND);
        plugin.raids.fireCannon(as, p);
    }

    @EventHandler(priority = EventPriority.NORMAL)
    public void onCannonDamage(EntityDamageEvent e) {
        if (!(e.getEntity() instanceof ArmorStand as) || !plugin.raids.isCannon(as)) return;
        e.setCancelled(true);
        switch (e.getCause()) {
            case ENTITY_ATTACK, ENTITY_SWEEP_ATTACK, PROJECTILE, BLOCK_EXPLOSION, ENTITY_EXPLOSION -> {
            }
            default -> {
                return;
            }
        }
        double hp = as.getPersistentDataContainer().getOrDefault(plugin.keyHp, PersistentDataType.DOUBLE,
                plugin.raids.cannonMaxHp()) - Math.max(1.0, e.getDamage());
        if (hp <= 0) {
            Location l = as.getLocation().add(0, 1, 0);
            as.getWorld().spawnParticle(Particle.EXPLOSION, l, 2);
            as.getWorld().playSound(l, Sound.ENTITY_GENERIC_EXPLODE, 1f, 1f);
            cannonCd.remove(as.getUniqueId());
            as.remove();
        } else {
            as.getPersistentDataContainer().set(plugin.keyHp, PersistentDataType.DOUBLE, hp);
            plugin.raids.updateCannonName(as, hp);
        }
    }

    // ---------------------------------------------------------------- claim finder

    private void useFinder(Player p) {
        UUID me = p.getUniqueId();
        long now = System.currentTimeMillis();
        Long cd = finderCd.get(me);
        if (cd != null && now < cd) return;
        finderCd.put(me, now + plugin.getConfig().getLong("claim-finder.cooldown-seconds", 3) * 1000);

        Claim here = plugin.claims.at(p.getLocation());
        if (here != null && !here.fob && !plugin.claims.isMember(here, me)) {
            if (plugin.shields.isShielded(here)) {
                plugin.raids.shieldMsg(p, here);
                return;
            }
            plugin.raids.triggerRaid(here, p, p.getLocation());
            Util.msg(p, "<aqua>Claim owner: <white>" + Util.name(here.owner));
            Util.msg(p, "<aqua>Shield: " + plugin.shields.statusText(here));
            Location chest = here.chestLocation();
            if (chest != null && chest.getWorld() == p.getWorld()) {
                Location eye = p.getEyeLocation();
                Vector dir = chest.clone().add(0.5, 0.5, 0.5).toVector().subtract(eye.toVector());
                double len = dir.length();
                if (len > 0.01) {
                    dir.normalize();
                    for (double d = 1.5; d <= Math.min(len, 14); d += 0.5) {
                        Location pt = eye.clone().add(dir.clone().multiply(d)).add(0, -0.4, 0);
                        p.getWorld().spawnParticle(Particle.END_ROD, pt, 1, 0, 0, 0, 0);
                    }
                }
                p.playSound(p.getLocation(), Sound.ENTITY_ENDER_EYE_LAUNCH, 1f, 1.2f);
            }
        } else {
            Claim best = null;
            double bestD = Double.MAX_VALUE;
            double tx = 0, tz = 0;
            for (Claim c : plugin.claims.all()) {
                if (c.fob || c.world == null || !c.world.equals(p.getWorld().getName())) continue;
                if (plugin.claims.isMember(c, me)) continue;
                for (long k : c.chunks) {
                    double cx = ((int) (k >> 32)) * 16 + 8;
                    double cz = ((int) k) * 16 + 8;
                    double d = Math.hypot(cx - p.getX(), cz - p.getZ());
                    if (d < bestD) {
                        bestD = d;
                        best = c;
                        tx = cx;
                        tz = cz;
                    }
                }
            }
            double range = plugin.getConfig().getDouble("claim-finder.range-blocks", 500);
            if (best == null || bestD > range) {
                Util.msg(p, "<red>No enemy claim found within " + (int) range + " blocks.");
            } else {
                final double dist = Math.max(1.0, bestD);
                Util.msg(p, "<aqua>Nearest enemy claim is about <white>" + (int) dist + " blocks <aqua>to the <white>"
                        + Util.compass(tx - p.getX(), tz - p.getZ()) + "<aqua>. Shield: " + plugin.shields.statusText(best));
                p.playSound(p.getLocation(), Sound.ENTITY_ENDER_EYE_LAUNCH, 1f, 1f);
                final Vector dir = new Vector(tx - p.getX(), 0, tz - p.getZ()).normalize();
                final Location start = p.getEyeLocation();
                new BukkitRunnable() {
                    final Location pos = start.clone();
                    int t = 0;

                    @Override
                    public void run() {
                        if (t++ >= 60 || pos.distance(start) > dist) {
                            cancel();
                            return;
                        }
                        pos.add(dir.clone().multiply(1.2));
                        pos.getWorld().spawnParticle(Particle.END_ROD, pos, 2, 0.05, 0.05, 0.05, 0.0);
                    }
                }.runTaskTimer(plugin, 1L, 1L);
            }
        }
        if (Math.random() < plugin.getConfig().getDouble("claim-finder.break-chance", 0.25)) {
            Util.consume(p, EquipmentSlot.HAND);
            Util.msg(p, "<red>Your Claim Finder shattered!");
        }
    }

    // ---------------------------------------------------------------- lockpick

    private void useLockpick(PlayerInteractEvent e, Player p, ItemStack item) {
        Block b = e.getClickedBlock();
        Claim c = plugin.claims.at(b);
        if (c == null || c.fob || plugin.claims.isMember(c, p.getUniqueId())) return;
        if (plugin.claims.chestAt(b) != null) return;
        Material t = b.getType();
        boolean door = Tag.WOODEN_DOORS.isTagged(t) || Tag.WOODEN_TRAPDOORS.isTagged(t);
        boolean chest = t == Material.CHEST || t == Material.TRAPPED_CHEST || t == Material.BARREL;
        if (!door && !chest) return;
        e.setCancelled(true);
        if (plugin.shields.isShielded(c)) {
            plugin.raids.shieldMsg(p, c);
            return;
        }
        long now = System.currentTimeMillis();
        Long cd = lockCd.get(p.getUniqueId());
        if (cd != null && now < cd) return;
        lockCd.put(p.getUniqueId(), now + 800);

        plugin.raids.triggerRaid(c, p, b.getLocation());

        int uses = plugin.items.usesLeft(item) - 1;
        if (uses <= 0) {
            p.getInventory().setItemInMainHand(null);
            p.playSound(p.getLocation(), Sound.BLOCK_ANVIL_BREAK, 1f, 1.5f);
            Util.msg(p, "<red>Your lockpick broke.");
        } else {
            p.getInventory().setItemInMainHand(plugin.items.withUses(item, uses));
        }

        double chance = door ? plugin.getConfig().getDouble("lockpick.door-chance", 0.25)
                : plugin.getConfig().getDouble("lockpick.chest-chance", 0.20);
        if (Math.random() >= chance) {
            p.sendActionBar(Util.c("<red>The lockpick slips..."));
            return;
        }
        if (door) {
            BlockData d = b.getBlockData();
            if (d instanceof Openable o) {
                boolean open = !o.isOpen();
                o.setOpen(open);
                b.setBlockData(d, false);
                if (d instanceof Door dr) {
                    BlockFace f = dr.getHalf() == Bisected.Half.BOTTOM ? BlockFace.UP : BlockFace.DOWN;
                    Block other = b.getRelative(f);
                    if (other.getType() == t && other.getBlockData() instanceof Openable oo) {
                        oo.setOpen(open);
                        other.setBlockData(oo, false);
                    }
                }
                Sound s;
                if (Tag.WOODEN_TRAPDOORS.isTagged(t)) {
                    s = open ? Sound.BLOCK_WOODEN_TRAPDOOR_OPEN : Sound.BLOCK_WOODEN_TRAPDOOR_CLOSE;
                } else {
                    s = open ? Sound.BLOCK_WOODEN_DOOR_OPEN : Sound.BLOCK_WOODEN_DOOR_CLOSE;
                }
                b.getWorld().playSound(b.getLocation(), s, 1f, 1f);
            }
        } else {
            BlockState st = b.getState();
            if (st instanceof Container ct) {
                p.openInventory(ct.getInventory());
                p.playSound(p.getLocation(), Sound.BLOCK_CHEST_OPEN, 1f, 1f);
            }
        }
    }

    // ---------------------------------------------------------------- crafting

    /** Custom items cannot be used as ingredients for other recipes. */
    @EventHandler
    public void onPrepare(PrepareItemCraftEvent e) {
        ItemStack res = e.getInventory().getResult();
        if (res != null && plugin.items.identify(res) != null) return;
        for (ItemStack it : e.getInventory().getMatrix()) {
            if (plugin.items.identify(it) != null) {
                e.getInventory().setResult(null);
                return;
            }
        }
    }
}
