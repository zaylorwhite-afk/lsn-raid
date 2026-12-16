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
import io.papermc.paper.event.player.PrePlayerAttackEntityEvent;
import org.bukkit.entity.*;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.inventory.PrepareItemCraftEvent;
import org.bukkit.event.player.PlayerInteractEntityEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.bukkit.scheduler.BukkitRunnable;
import org.bukkit.util.Transformation;
import org.joml.AxisAngle4f;
import org.joml.Vector3f;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/** Right-click behaviour of raid items, cannon hitboxes, spawner stacking and craft protection. */
public final class ItemListener implements Listener {
    private final LifestealRaid plugin;
    private final Map<UUID, Long> clickDedupe = new HashMap<>();
    private final Map<UUID, Long> finderCd = new HashMap<>();
    private final Map<UUID, Long> lockCd = new HashMap<>();

    public ItemListener(LifestealRaid plugin) {
        this.plugin = plugin;
    }

    @EventHandler(priority = EventPriority.NORMAL)
    public void onInteract(PlayerInteractEvent e) {
        Player p = e.getPlayer();
        Action a = e.getAction();
        Block clicked = e.getClickedBlock();

        // Right-clicking a Cannon chest acts like clicking its hitbox.
        if (a == Action.RIGHT_CLICK_BLOCK && clicked != null) {
            CannonManager.Cannon can = plugin.cannons.at(clicked);
            if (can != null) {
                e.setCancelled(true);
                if (e.getHand() == EquipmentSlot.HAND && !dedupe(p)) plugin.cannons.use(p, can);
                return;
            }
        }

        ItemStack item = e.getItem();
        // Spawner stacking: right-click a spawner with a custom spawner item.
        EntityType spawnerType = plugin.items.spawnerType(item);
        if (spawnerType != null && a == Action.RIGHT_CLICK_BLOCK && clicked != null
                && clicked.getType() == Material.SPAWNER && !p.isSneaking()) {
            e.setCancelled(true);
            if (e.getHand() != EquipmentSlot.HAND) return;
            Claim c = plugin.claims.at(clicked);
            if (c != null && !plugin.claims.isMember(c, p.getUniqueId()) && !p.hasPermission("lifestealraid.bypass")) {
                p.sendActionBar(Util.c("<red>This land is claimed!"));
                return;
            }
            if (plugin.spawners.tryStack(p, clicked, spawnerType)) Util.consume(p, EquipmentSlot.HAND);
            return;
        }

        RaidItem ri = plugin.items.identify(item);
        if (ri == null) return;
        if (e.getHand() != EquipmentSlot.HAND) {
            switch (ri) {
                case CREEPER_CHARGE, CANNON_ROUND, CLAIM_FINDER, RAVAGER_RAM -> e.setCancelled(true);
                default -> {
                }
            }
            return;
        }
        boolean right = a == Action.RIGHT_CLICK_AIR || a == Action.RIGHT_CLICK_BLOCK;
        switch (ri) {
            case CREEPER_CHARGE -> {
                e.setCancelled(true);
                if (a == Action.RIGHT_CLICK_BLOCK) placeCreeper(p, e);
            }
            case CANNON_ROUND -> {
                e.setCancelled(true);
                if (right) p.sendActionBar(Util.c("<gray>Right-click a Cannon to shoot."));
            }
            case CLAIM_FINDER -> {
                e.setCancelled(true);
                if (right) useFinder(p);
            }
            case RAVAGER_RAM -> {
                e.setCancelled(true);
                if (a == Action.RIGHT_CLICK_BLOCK) plugin.ravagers.spawn(p, clicked.getRelative(e.getBlockFace()));
            }
            case HERMES_ARTIFACT, FERTILIZER_ARTIFACT -> {
                if (right) e.setCancelled(true);
            }
            case LOCKPICK -> {
                if (a == Action.RIGHT_CLICK_BLOCK) useLockpick(e, p, item);
            }
            default -> {
            }
        }
    }

    private boolean dedupe(Player p) {
        long now = System.currentTimeMillis();
        Long last = clickDedupe.put(p.getUniqueId(), now);
        return last != null && now - last < 200;
    }

    // ---------------------------------------------------------------- creeper charge

    private void placeCreeper(Player p, PlayerInteractEvent e) {
        Block t = e.getClickedBlock().getRelative(e.getBlockFace());
        if (!t.isPassable()) {
            Util.msg(p, "<red>No room for a Creeper Charge here.");
            return;
        }
        var cfg = plugin.getConfig();
        double radius = cfg.getDouble("creeper-charge.radius", 8);
        if (!plugin.raids.useCheck(p, t.getLocation().add(0.5, 0.5, 0.5), radius)) return;
        UUID sid = p.getUniqueId();
        Util.consume(p, EquipmentSlot.HAND);
        plugin.raids.armCharge(p, t, Material.CREEPER_HEAD, cfg.getInt("creeper-charge.fuse-ticks", 50), () ->
                plugin.raids.detonate(Bukkit.getPlayer(sid), sid, t.getLocation().add(0.5, 0.5, 0.5), radius,
                        cfg.getDouble("creeper-charge.hard-radius", 3), cfg.getInt("creeper-charge.block-damage", 10), true,
                        cfg.getDouble("creeper-charge.chest-damage-percent", 25), true));
    }

    // ---------------------------------------------------------------- cannon hitbox

    @EventHandler(priority = EventPriority.NORMAL)
    public void onHitboxClick(PlayerInteractEntityEvent e) {
        CannonManager.Cannon can = plugin.cannons.byEntity(e.getRightClicked());
        if (can == null) {
            if (plugin.cannons.isCannonEntity(e.getRightClicked())) e.setCancelled(true);
            return;
        }
        e.setCancelled(true);
        if (e.getHand() != EquipmentSlot.HAND || dedupe(e.getPlayer())) return;
        plugin.cannons.use(e.getPlayer(), can);
    }

    @EventHandler(priority = EventPriority.NORMAL)
    public void onHitboxAttack(PrePlayerAttackEntityEvent e) {
        CannonManager.Cannon can = plugin.cannons.byEntity(e.getAttacked());
        if (can == null) return;
        e.setCancelled(true);
        plugin.cannons.hit(e.getPlayer(), can);
    }

    // ---------------------------------------------------------------- claim finder

    private void info(Player p, Claim c) {
        p.sendMessage(Util.c("<gold><bold>" + Util.name(c.owner) + "'s Claim"));
        p.sendMessage(Util.c("<gray>Leader: <white>" + Util.name(c.owner)));
        p.sendMessage(Util.c("<gray>Power: <white>" + plugin.claims.power(c)));
        p.sendMessage(Util.c("<gray>Claim Size: <white>" + c.chunks.size() + " chunk" + (c.chunks.size() == 1 ? "" : "s")));
        p.sendMessage(Util.c("<gray>Shield: " + plugin.shields.enabledText(c)));
    }

    private void useFinder(Player p) {
        UUID me = p.getUniqueId();
        long now = System.currentTimeMillis();
        Long cd = finderCd.get(me);
        if (cd != null && now < cd) return;
        finderCd.put(me, now + plugin.getConfig().getLong("claim-finder.cooldown-seconds", 3) * 1000);

        ItemStack hand = p.getInventory().getItemInMainHand();
        int uses = plugin.items.usesLeft(hand);
        if (uses <= 0) {
            p.sendMessage(Util.c("<red>You have no more uses for this item."));
            return;
        }

        Claim here = plugin.claims.at(p.getLocation());
        if (here != null && !here.fob) {
            Location chest = here.chestLocation();
            if (chest == null || chest.getWorld() != p.getWorld()) return;
            info(p, here);
            highlightChest(p, chest);
            p.playSound(p.getLocation(), Sound.ENTITY_ENDER_EYE_LAUNCH, 1f, 1.2f);
        } else {
            int range = plugin.getConfig().getInt("claim-finder.range-chunks", 15);
            int pcx = p.getLocation().getBlockX() >> 4, pcz = p.getLocation().getBlockZ() >> 4;
            Claim best = null;
            double bestD = Double.MAX_VALUE;
            double tx = 0, tz = 0;
            for (Claim c : plugin.claims.all()) {
                if (c.fob || c.world == null || !c.world.equals(p.getWorld().getName())) continue;
                if (plugin.claims.isMember(c, me)) continue;
                for (long k : c.chunks) {
                    int cx = (int) (k >> 32), cz = (int) k;
                    if (Math.max(Math.abs(cx - pcx), Math.abs(cz - pcz)) > range) continue;
                    double x = cx * 16 + 8, z = cz * 16 + 8;
                    double d = Math.hypot(x - p.getX(), z - p.getZ());
                    if (d < bestD) {
                        bestD = d;
                        best = c;
                        tx = x;
                        tz = z;
                    }
                }
            }
            if (best == null) {
                p.sendMessage(Util.c("<red>No bases found within " + range + " chunks."));
                return;
            }
            Location eye = p.getEyeLocation();
            Location target = new Location(p.getWorld(), tx, eye.getY(), tz);
            p.getWorld().spawn(eye, EnderSignal.class, s -> {
                s.setTargetLocation(target);
                s.setDropItem(false);
                s.setItem(new ItemStack(Material.ENDER_EYE));
            });
            p.playSound(p.getLocation(), Sound.ENTITY_ENDER_EYE_LAUNCH, 1f, 1f);
            info(p, best);
            p.sendMessage(Util.c("<gray>Distance: <white>~" + (int) bestD + " blocks <gray>(" + Util.compass(tx - p.getX(), tz - p.getZ()) + ")"));
        }
        p.getInventory().setItemInMainHand(plugin.items.withUses(hand, uses - 1));
    }

    /** Glowing marker + distance tag on the Claim Chest, only visible to this player, through walls. */
    private void highlightChest(Player p, Location chest) {
        World w = chest.getWorld();
        int seconds = plugin.getConfig().getInt("claim-finder.highlight-seconds", 15);
        BlockDisplay box = w.spawn(chest.clone().add(-0.01, -0.01, -0.01), BlockDisplay.class, d -> {
            d.setPersistent(false);
            d.setVisibleByDefault(false);
            d.setBlock(Material.YELLOW_STAINED_GLASS.createBlockData());
            d.setTransformation(new Transformation(new Vector3f(), new AxisAngle4f(),
                    new Vector3f(1.02f, 1.02f, 1.02f), new AxisAngle4f()));
            d.setGlowing(true);
            d.setGlowColorOverride(Color.ORANGE);
            d.setBrightness(new Display.Brightness(15, 15));
            d.setViewRange(4f);
        });
        Location tagLoc = chest.clone().add(0.5, 1.6, 0.5);
        TextDisplay tag = w.spawn(tagLoc, TextDisplay.class, d -> {
            d.setPersistent(false);
            d.setVisibleByDefault(false);
            d.setBillboard(Display.Billboard.CENTER);
            d.setSeeThrough(true);
            d.setShadowed(true);
            d.setViewRange(4f);
            d.text(Util.c("<gold>claimchest <white>[" + (int) p.getLocation().distance(tagLoc) + "m]"));
        });
        p.showEntity(plugin, box);
        p.showEntity(plugin, tag);
        new BukkitRunnable() {
            int left = seconds;

            @Override
            public void run() {
                if (left-- <= 0 || !p.isOnline() || p.getWorld() != w) {
                    box.remove();
                    tag.remove();
                    cancel();
                    return;
                }
                tag.text(Util.c("<gold>claimchest <white>[" + (int) p.getLocation().distance(tagLoc) + "m]"));
            }
        }.runTaskTimer(plugin, 0L, 20L);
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
