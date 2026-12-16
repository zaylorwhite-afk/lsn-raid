package dev.lsraid;

import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Tag;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.block.data.Directional;
import org.bukkit.entity.*;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.*;
import org.bukkit.event.entity.EntityChangeBlockEvent;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityExplodeEvent;
import org.bukkit.event.hanging.HangingBreakByEntityEvent;
import org.bukkit.event.hanging.HangingBreakEvent;
import org.bukkit.event.player.*;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;

import java.util.List;
import java.util.UUID;

/** Claim protection, claim chest / fob / sponge / raid TNT placement, explosions, pistons, fluids. */
public final class BlockListener implements Listener {
    private static final BlockFace[] SIDES = {BlockFace.NORTH, BlockFace.SOUTH, BlockFace.EAST, BlockFace.WEST};

    private final LifestealRaid plugin;

    public BlockListener(LifestealRaid plugin) {
        this.plugin = plugin;
    }

    private ClaimManager cm() {
        return plugin.claims;
    }

    private boolean bypass(Player p) {
        return p.hasPermission("lifestealraid.bypass");
    }

    private void deny(Player p) {
        p.sendActionBar(Util.c("<red>This land is claimed!"));
    }

    private boolean isChestType(Material m) {
        return m == Material.CHEST || m == Material.TRAPPED_CHEST;
    }

    private boolean nextToChest(Block b) {
        for (BlockFace f : SIDES) {
            Block r = b.getRelative(f);
            if (isChestType(r.getType())) return true;
        }
        return false;
    }

    private boolean blockedUse(Material m) {
        String n = m.name();
        return n.endsWith("_BUCKET") || n.endsWith("_SPAWN_EGG") || n.endsWith("_AXE") || n.endsWith("_SHOVEL")
                || n.endsWith("_HOE") || n.contains("MINECART") || n.endsWith("_BOAT") || n.endsWith("_RAFT")
                || m == Material.FLINT_AND_STEEL || m == Material.FIRE_CHARGE || m == Material.ARMOR_STAND
                || m == Material.END_CRYSTAL || m == Material.BONE_MEAL;
    }

    // ---------------------------------------------------------------- placing

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onPlace(BlockPlaceEvent e) {
        Player p = e.getPlayer();
        Block b = e.getBlockPlaced();
        RaidItem ri = plugin.items.identify(e.getItemInHand());
        if (ri != null) {
            customPlace(e, p, b, ri);
            return;
        }
        Claim c = cm().at(b);
        if (c != null && !bypass(p) && !cm().isMember(c, p.getUniqueId())) {
            e.setCancelled(true);
            deny(p);
            return;
        }
        if (isChestType(b.getType()) && nextToChest(b)) {
            for (BlockFace f : SIDES) {
                Block r = b.getRelative(f);
                if (cm().chestAt(r) != null || plugin.cannons.at(r) != null) {
                    e.setCancelled(true);
                    Util.msg(p, "<red>You cannot place a chest next to a Claim Chest or Cannon.");
                    return;
                }
            }
        }
        if (c != null && !c.damage.isEmpty()) c.damage.remove(Util.pack(b.getX(), b.getY(), b.getZ()));
        EntityType st = plugin.items.spawnerType(e.getItemInHand());
        if (st != null && b.getType() == Material.SPAWNER) plugin.spawners.placed(b, st);
    }

    private void customPlace(BlockPlaceEvent e, Player p, Block b, RaidItem ri) {
        switch (ri) {
            case CLAIM_CHEST -> placeClaimChest(e, p, b);
            case RAID_TNT -> {
                e.setCancelled(true);
                Claim own = cm().at(b);
                if (own != null && !own.fob && cm().isMember(own, p.getUniqueId())) {
                    Util.msg(p, "<red>Raid TNT cannot be placed inside your own claim.");
                    return;
                }
                var cfg = plugin.getConfig();
                double radius = cfg.getDouble("raid-tnt.radius", 5);
                Location center = b.getLocation().add(0.5, 0.5, 0.5);
                if (!plugin.raids.useCheck(p, center, radius)) return;
                UUID sid = p.getUniqueId();
                Util.consume(p, e.getHand());
                plugin.raids.armCharge(p, b, Material.TNT, cfg.getInt("raid-tnt.fuse-ticks", 80), () ->
                        plugin.raids.detonate(Bukkit.getPlayer(sid), sid, center, radius, radius,
                                cfg.getInt("raid-tnt.block-damage", 20), false,
                                cfg.getDouble("raid-tnt.chest-damage-percent", 10), true));
            }
            case CANNON -> {
                if (!plugin.cannons.place(p, b)) e.setCancelled(true);
            }
            case RAID_SPONGE -> placeSponge(e, p, b);
            case RAID_CLAIM -> placeFob(e, p, b);
            default -> {
                e.setCancelled(true);
                Util.msg(p, "<red>That item cannot be placed.");
            }
        }
    }

    private void placeClaimChest(BlockPlaceEvent e, Player p, Block b) {
        UUID me = p.getUniqueId();
        if (plugin.getConfig().getStringList("disabled-worlds").contains(b.getWorld().getName())) {
            e.setCancelled(true);
            Util.msg(p, "<red>Claims are disabled in this world.");
            return;
        }
        if (cm().ofMember(me) != null) {
            e.setCancelled(true);
            Util.msg(p, "<red>You are already part of a claim.");
            return;
        }
        if (cm().at(b) != null) {
            e.setCancelled(true);
            Util.msg(p, "<red>This chunk is already claimed.");
            return;
        }
        if (nextToChest(b)) {
            e.setCancelled(true);
            Util.msg(p, "<red>Do not place the Claim Chest next to another chest.");
            return;
        }
        cm().create(me, b);
        Util.msg(p, "<green>Chunk claimed! Right-click the Claim Chest to manage your team and shield.");
        p.sendActionBar(Util.c("<green>Claim created"));
    }

    private void placeSponge(BlockPlaceEvent e, Player p, Block b) {
        Claim target = cm().at(b);
        if (target != null && target.fob) target = null;
        if (target == null) {
            outer:
            for (int dx = -1; dx <= 1; dx++) {
                for (int dz = -1; dz <= 1; dz++) {
                    Claim c = cm().at(b.getWorld(), (b.getX() + dx) >> 4, (b.getZ() + dz) >> 4);
                    if (c != null && !c.fob) {
                        target = c;
                        break outer;
                    }
                }
            }
        }
        if (target == null) {
            e.setCancelled(true);
            Util.msg(p, "<red>Place the Raid Sponge inside or on the edge of a claim.");
            return;
        }
        if (!cm().isMember(target, p.getUniqueId())) {
            if (plugin.shields.isShielded(target)) {
                e.setCancelled(true);
                plugin.raids.shieldMsg(p, target);
                return;
            }
            plugin.raids.triggerRaid(target, p, b.getLocation());
        }
        plugin.raids.addSpongeZone(b);
    }

    private void placeFob(BlockPlaceEvent e, Player p, Block b) {
        Claim mine = cm().ofMember(p.getUniqueId());
        if (mine == null) {
            e.setCancelled(true);
            Util.msg(p, "<red>You need a claim to use a Raid Claim.");
            return;
        }
        if (cm().fobOf(mine) != null) {
            e.setCancelled(true);
            Util.msg(p, "<red>Your team already has a Raid Claim base.");
            return;
        }
        if (cm().at(b) != null) {
            e.setCancelled(true);
            Util.msg(p, "<red>Place the Raid Claim in an unclaimed chunk.");
            return;
        }
        int maxDist = plugin.getConfig().getInt("raid-claim.max-distance-chunks", 4);
        int bcx = b.getX() >> 4, bcz = b.getZ() >> 4;
        boolean near = false;
        for (Claim c : cm().all()) {
            if (c.fob || c == mine || !b.getWorld().getName().equals(c.world)) continue;
            for (long k : c.chunks) {
                int cx = (int) (k >> 32);
                int cz = (int) k;
                if (Math.max(Math.abs(cx - bcx), Math.abs(cz - bcz)) <= maxDist) {
                    near = true;
                    break;
                }
            }
            if (near) break;
        }
        if (!near) {
            e.setCancelled(true);
            Util.msg(p, "<red>Place the Raid Claim within " + maxDist + " chunks of an enemy claim.");
            return;
        }
        long hours = plugin.getConfig().getLong("raid-claim.duration-hours", 24);
        cm().createFob(mine, b, System.currentTimeMillis() + hours * 3_600_000L);
        Util.msg(p, "<green>Raid Claim base created for " + hours + "h. Teammates can use /raidclaim.");
    }

    // ---------------------------------------------------------------- breaking

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onBreak(BlockBreakEvent e) {
        Player p = e.getPlayer();
        Block b = e.getBlock();
        UUID me = p.getUniqueId();
        CannonManager.Cannon can = plugin.cannons.at(b);
        if (can != null) {
            if (plugin.cannons.isTeam(can, me) || bypass(p)) {
                e.setCancelled(true);
                plugin.cannons.pickUp(can);
                Util.msg(p, "<yellow>Cannon picked up.");
            } else {
                e.setCancelled(true);
                p.sendActionBar(Util.c("<red>Attack the cannon to damage it."));
            }
            return;
        }
        Claim chest = cm().chestAt(b);
        if (chest != null) {
            if (chest.fob && cm().isMember(chest, me)) {
                cm().remove(chest);
                e.setDropItems(false);
                Util.msg(p, "<yellow>Your Raid Claim base was removed.");
                return;
            }
            e.setCancelled(true);
            if (!chest.fob && cm().isMember(chest, me)) Util.msg(p, "<red>Use /claim unclaim to remove your Claim Chest.");
            else Util.msg(p, "<red>This block can only be destroyed with raid explosives.");
            return;
        }
        Claim c = cm().at(b);
        if (c != null && !bypass(p)) {
            if (!cm().isMember(c, me)) {
                e.setCancelled(true);
                deny(p);
                return;
            }
            if (b.getType() == Material.SPAWNER && plugin.raids.raidActive(c)) {
                e.setCancelled(true);
                Util.msg(p, "<red>Spawners cannot be broken during a raid.");
                return;
            }
        }
        if (c != null && !c.damage.isEmpty()) c.damage.remove(Util.pack(b.getX(), b.getY(), b.getZ()));
        if (b.getType() == Material.SPAWNER && p.getGameMode() != GameMode.CREATIVE) {
            e.setExpToDrop(0);
            e.setDropItems(false);
            if (plugin.spawners.mined(p, b)) e.setCancelled(true);
        }
    }

    // ---------------------------------------------------------------- interaction

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onInteract(PlayerInteractEvent e) {
        Block b = e.getClickedBlock();
        if (b == null) return;
        Player p = e.getPlayer();
        UUID me = p.getUniqueId();
        Action a = e.getAction();

        if (a == Action.RIGHT_CLICK_BLOCK) {
            Claim cc = cm().chestAt(b);
            if (cc != null && !cc.fob) {
                boolean member = cm().isMember(cc, me);
                if (member && p.isSneaking() && !p.getInventory().getItemInMainHand().getType().isAir()) return;
                e.setCancelled(true);
                if (e.getHand() != EquipmentSlot.HAND) return;
                if (member) plugin.gui.openClaim(p, cc);
                else Util.msg(p, "<red>This is someone else's Claim Chest.");
                return;
            }
        }
        if (bypass(p)) return;
        Claim c = cm().at(b);
        if (c == null || cm().isMember(c, me)) return;
        if (a == Action.PHYSICAL) {
            e.setCancelled(true);
            return;
        }
        if (a != Action.RIGHT_CLICK_BLOCK) return;
        ItemStack hand = e.getItem();
        if (b.getType().isInteractable() || (hand != null && blockedUse(hand.getType()))) {
            e.setCancelled(true);
            deny(p);
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onEntityInteract(PlayerInteractEntityEvent e) {
        Entity en = e.getRightClicked();
        if (en instanceof Player || plugin.cannons.isCannonEntity(en) || plugin.ravagers.isRam(en)) return;
        Player p = e.getPlayer();
        if (bypass(p)) return;
        Claim c = cm().at(en.getLocation());
        if (c == null || cm().isMember(c, p.getUniqueId())) return;
        e.setCancelled(true);
        deny(p);
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onArmorStand(PlayerArmorStandManipulateEvent e) {
        Player p = e.getPlayer();
        if (bypass(p)) return;
        Claim c = cm().at(e.getRightClicked().getLocation());
        if (c != null && !cm().isMember(c, p.getUniqueId())) {
            e.setCancelled(true);
            deny(p);
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onDamage(EntityDamageByEntityEvent e) {
        Entity victim = e.getEntity();
        Entity d = e.getDamager();
        Player attacker = null;
        if (d instanceof Player pl) attacker = pl;
        else if (d instanceof Projectile pr && pr.getShooter() instanceof Player sp) attacker = sp;
        if (attacker == null || bypass(attacker)) return;
        if (victim instanceof Player && !plugin.getConfig().getBoolean("protection.protect-players", false)) return;
        Claim c = cm().at(victim.getLocation());
        if (c == null || cm().isMember(c, attacker.getUniqueId())) return;
        e.setCancelled(true);
        deny(attacker);
    }

    /** PvP damage combat-tags both players. */
    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onPvp(EntityDamageByEntityEvent e) {
        if (!(e.getEntity() instanceof Player victim)) return;
        Entity d = e.getDamager();
        Player attacker = null;
        if (d instanceof Player pl) attacker = pl;
        else if (d instanceof Projectile pr && pr.getShooter() instanceof Player sp) attacker = sp;
        else if (d instanceof TNTPrimed t && t.getSource() instanceof Player sp) attacker = sp;
        if (attacker == null || attacker.equals(victim)) return;
        plugin.raids.tagPvp(attacker);
        plugin.raids.tagPvp(victim);
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onHanging(HangingBreakEvent e) {
        Claim c = cm().at(e.getEntity().getLocation());
        if (c == null) return;
        if (e instanceof HangingBreakByEntityEvent be) {
            Entity r = be.getRemover();
            Player p = null;
            if (r instanceof Player pl) p = pl;
            else if (r instanceof Projectile pr && pr.getShooter() instanceof Player sp) p = sp;
            if (p != null && (bypass(p) || cm().isMember(c, p.getUniqueId()))) return;
            e.setCancelled(true);
        } else if (e.getCause() == HangingBreakEvent.RemoveCause.EXPLOSION) {
            e.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onBucketEmpty(PlayerBucketEmptyEvent e) {
        bucket(e.getPlayer(), e.getBlock(), e);
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onBucketFill(PlayerBucketFillEvent e) {
        bucket(e.getPlayer(), e.getBlock(), e);
    }

    private void bucket(Player p, Block b, org.bukkit.event.Cancellable e) {
        if (bypass(p)) return;
        Claim c = cm().at(b);
        if (c != null && !cm().isMember(c, p.getUniqueId())) {
            e.setCancelled(true);
            deny(p);
        }
    }

    @EventHandler(ignoreCancelled = true)
    public void onDispense(BlockDispenseEvent e) {
        if (plugin.items.identify(e.getItem()) != null) e.setCancelled(true);
    }

    // ---------------------------------------------------------------- explosions

    @EventHandler(priority = EventPriority.HIGH)
    public void onEntityExplode(EntityExplodeEvent e) {
        e.blockList().removeIf(b -> cm().at(b) != null || plugin.cannons.at(b) != null);
    }

    @EventHandler(priority = EventPriority.HIGH)
    public void onBlockExplode(BlockExplodeEvent e) {
        e.blockList().removeIf(b -> cm().at(b) != null || plugin.cannons.at(b) != null);
    }

    @EventHandler(ignoreCancelled = true)
    public void onEntityChangeBlock(EntityChangeBlockEvent e) {
        Entity en = e.getEntity();
        if ((en instanceof Enderman || en instanceof Wither) && cm().at(e.getBlock()) != null) e.setCancelled(true);
    }

    // ---------------------------------------------------------------- fire, fluids, pistons

    @EventHandler(ignoreCancelled = true)
    public void onBurn(BlockBurnEvent e) {
        if (cm().at(e.getBlock()) != null) e.setCancelled(true);
    }

    @EventHandler(ignoreCancelled = true)
    public void onIgnite(BlockIgniteEvent e) {
        switch (e.getCause()) {
            case SPREAD, LAVA, LIGHTNING, EXPLOSION -> {
                if (cm().at(e.getBlock()) != null) e.setCancelled(true);
            }
            default -> {
            }
        }
    }

    @EventHandler(ignoreCancelled = true)
    public void onFlow(BlockFromToEvent e) {
        Block to = e.getToBlock();
        if (plugin.raids.hasZones() && plugin.raids.inSpongeZone(to)) {
            e.setCancelled(true);
            return;
        }
        Block from = e.getBlock();
        if ((from.getX() >> 4) == (to.getX() >> 4) && (from.getZ() >> 4) == (to.getZ() >> 4)) return;
        Claim tc = cm().at(to);
        if (tc != null && tc != cm().at(from)) e.setCancelled(true);
    }

    @EventHandler(ignoreCancelled = true)
    public void onPistonExtend(BlockPistonExtendEvent e) {
        if (pistonBlocked(e.getBlock(), true, e.getBlocks())) e.setCancelled(true);
    }

    @EventHandler(ignoreCancelled = true)
    public void onPistonRetract(BlockPistonRetractEvent e) {
        if (pistonBlocked(e.getBlock(), false, e.getBlocks())) e.setCancelled(true);
    }

    private boolean pistonBlocked(Block piston, boolean extend, List<Block> moved) {
        if (!(piston.getBlockData() instanceof Directional dir)) return false;
        BlockFace face = dir.getFacing();
        BlockFace move = extend ? face : face.getOppositeFace();
        Claim pc = cm().at(piston);
        if (extend) {
            Claim head = cm().at(piston.getRelative(face));
            if (head != null && head != pc) return true;
        }
        for (Block b : moved) {
            Claim src = cm().at(b);
            Claim dst = cm().at(b.getRelative(move));
            if (src != dst) return true;
        }
        return false;
    }
}
