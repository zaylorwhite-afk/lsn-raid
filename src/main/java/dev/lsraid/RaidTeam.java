package dev.lsraid;

import io.papermc.paper.event.player.AsyncChatEvent;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.Material;
import org.bukkit.Sound;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.event.player.PlayerMoveEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.scheduler.BukkitTask;
import java.util.HashMap;
import java.util.Map;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Raid team commands. The raid team is the player's claim team.
 * /raidteam: team overview (members, combat, Raid Claim base, raids).
 * /raidteamchest: shared 27-slot team storage, kept with the claim.
 * /raidclaimchest: 27-slot storage at the Raid Claim base, usable inside it; moves to the team chest when the base expires.
 * /raidclaimchat [message]: one message to the team, or toggle team chat with no message.
 * /raidclaim: "Go to Claim" menu, teleport to your claim or Raid Claim base after a warmup.
 */
public final class RaidTeam implements CommandExecutor, Listener {
    private final LifestealRaid plugin;
    private final Set<UUID> chatToggled = ConcurrentHashMap.newKeySet();
    /** Pending "Go to Claim" teleports. */
    private final Map<UUID, BukkitTask> pending = new HashMap<>();

    private static final class GoToHolder implements InventoryHolder {
        Inventory inv;

        @Override
        public Inventory getInventory() {
            return inv;
        }
    }

    public RaidTeam(LifestealRaid plugin) {
        this.plugin = plugin;
    }

    @Override
    public boolean onCommand(CommandSender s, Command cmd, String label, String[] a) {
        if (!(s instanceof Player p)) {
            Util.msg(s, "Players only.");
            return true;
        }
        Claim team = plugin.claims.ofMember(p.getUniqueId());
        if (team == null) {
            Util.msg(p, "<red>You are not in a claim team. Place a Claim Chest or join one with /claim accept.");
            return true;
        }
        switch (cmd.getName().toLowerCase()) {
            case "raidteam" -> overview(p, team);
            case "raidteamchest" -> teamChest(p, team);
            case "raidclaimchest" -> claimChest(p, team);
            case "raidclaimchat" -> {
                if (a.length == 0) {
                    if (chatToggled.remove(p.getUniqueId())) {
                        Util.msg(p, "<yellow>Team chat <red>off<yellow>. Your messages go to public chat.");
                    } else {
                        chatToggled.add(p.getUniqueId());
                        Util.msg(p, "<yellow>Team chat <green>on<yellow>. Your messages only go to your team.");
                    }
                } else {
                    send(p, team, String.join(" ", a));
                }
            }
            default -> { }
        }
        return true;
    }

    private void overview(Player p, Claim team) {
        long now = System.currentTimeMillis();
        Util.msg(p, "<gold><bold>" + Util.name(team.owner) + "'s Raid Team");
        List<String> on = new ArrayList<>(), off = new ArrayList<>();
        for (UUID u : team.members) {
            Player m = Bukkit.getPlayer(u);
            String n = Util.name(u) + (u.equals(team.owner) ? " <gold>★" : "");
            if (m == null) {
                off.add("<gray>" + n);
            } else if (plugin.raids.isTagged(u)) {
                on.add("<red>" + n + " <gray>(Combat " + Util.time(plugin.raids.tagRemaining(u)) + ")");
            } else {
                on.add("<green>" + n);
            }
        }
        Util.msg(p, "<white>Online (" + on.size() + "): " + (on.isEmpty() ? "<gray>none" : String.join("<gray>, ", on)));
        if (!off.isEmpty()) Util.msg(p, "<white>Offline (" + off.size() + "): " + String.join("<gray>, ", off));
        Util.msg(p, "<white>Power: " + plugin.claims.powerText(team) + " <white>Shield: " + plugin.shields.enabledText(team));
        if (plugin.raids.raidActive(team)) {
            Util.msg(p, "<red><bold>Your claim is under raid! <gray>(" + Util.time((team.raidUntil - now) / 1000) + " left)");
        }
        Claim fob = plugin.claims.fobOf(team);
        if (fob == null) {
            Util.msg(p, "<white>Raid Claim: <gray>none");
        } else {
            Util.msg(p, "<white>Raid Claim: <yellow>" + fob.chestX + ", " + fob.chestY + ", " + fob.chestZ
                    + " <gray>(expires in " + Util.time((fob.expires - now) / 1000) + ")");
        }
        Util.msg(p, "<gray>/raidteamchest, /raidclaimchest, /raidclaimchat [message], /raidclaim");
    }

    private void teamChest(Player p, Claim team) {
        if (!plugin.getConfig().getBoolean("raid-team.team-chest-in-combat", false) && plugin.raids.isTagged(p.getUniqueId())) {
            Util.msg(p, "<red>You cannot open the Team Chest while in combat ("
                    + Util.time(plugin.raids.tagRemaining(p.getUniqueId())) + " left).");
            return;
        }
        p.openInventory(Gui.storage(team));
    }

    private void claimChest(Player p, Claim team) {
        Claim fob = plugin.claims.fobOf(team);
        if (fob == null) {
            Util.msg(p, "<red>Your team has no active Raid Claim base.");
            return;
        }
        if (!plugin.getConfig().getBoolean("raid-team.claim-chest-anywhere", false)) {
            Claim here = plugin.claims.at(p.getLocation());
            if (here != fob) {
                Location l = fob.chestLocation();
                Util.msg(p, "<red>You must be inside your Raid Claim base to open its chest"
                        + (l == null ? "." : " <gray>(" + fob.chestX + ", " + fob.chestY + ", " + fob.chestZ + ")."));
                return;
            }
        }
        p.openInventory(Gui.storage(fob));
    }

    private void send(Player p, Claim team, String msg) {
        Component line = Util.c("<dark_red>[Raid Team] <red>" + p.getName() + "<gray>: <white>")
                .append(Component.text(msg));
        for (UUID u : team.members) {
            Player m = Bukkit.getPlayer(u);
            if (m != null) m.sendMessage(line);
        }
        Bukkit.getConsoleSender().sendMessage(line);
    }

    @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = true)
    public void onChat(AsyncChatEvent e) {
        Player p = e.getPlayer();
        if (!chatToggled.contains(p.getUniqueId())) return;
        e.setCancelled(true);
        String text = PlainTextComponentSerializer.plainText().serialize(e.message());
        // Claim data is not thread-safe: look the team up on the main thread.
        Bukkit.getScheduler().runTask(plugin, () -> {
            Claim team = plugin.claims.ofMember(p.getUniqueId());
            if (team == null) {
                chatToggled.remove(p.getUniqueId());
                Util.msg(p, "<red>You are no longer in a team. Team chat turned off; please resend your message.");
                return;
            }
            send(p, team, text);
        });
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent e) {
        chatToggled.remove(e.getPlayer().getUniqueId());
        cancelTeleport(e.getPlayer().getUniqueId(), null);
    }

    // ---------------------------------------------------------------- Go to Claim

    private static ItemStack named(Material m, String name, List<String> lore) {
        ItemStack is = new ItemStack(m);
        ItemMeta meta = is.getItemMeta();
        meta.displayName(Util.c("<!italic>" + name));
        List<Component> l = new ArrayList<>();
        for (String x : lore) l.add(Util.c("<!italic>" + x));
        meta.lore(l);
        is.setItemMeta(meta);
        return is;
    }

    public void openGoTo(Player p) {
        Claim team = plugin.claims.ofMember(p.getUniqueId());
        if (team == null) {
            Util.msg(p, "<red>You are not in a claim team. Place a Claim Chest or join one with /claim accept.");
            return;
        }
        long now = System.currentTimeMillis();
        GoToHolder h = new GoToHolder();
        Inventory inv = Bukkit.createInventory(h, 27, Util.c("Go to Claim"));
        h.inv = inv;
        ItemStack pane = named(Material.GRAY_STAINED_GLASS_PANE, " ", List.of());
        for (int i = 0; i < 27; i++) inv.setItem(i, pane);

        inv.setItem(11, named(Material.CHEST, "<gold><bold>" + Util.name(team.owner) + "'s Claim", List.of(
                "<gray>Location: <white>" + team.chestX + ", " + team.chestY + ", " + team.chestZ,
                "<gray>Shield: " + plugin.shields.enabledText(team),
                "",
                "<yellow>→ Click to teleport")));

        Claim fob = plugin.claims.fobOf(team);
        if (fob == null) {
            inv.setItem(15, named(Material.GRAY_DYE, "<red><bold>No Raid Claim", List.of(
                    "<gray>Place a Raid Claim near an enemy",
                    "<gray>claim to make a raid base.")));
        } else {
            inv.setItem(15, named(Material.BEACON, "<light_purple><bold>Raid Claim", List.of(
                    "<gray>Location: <white>" + fob.chestX + ", " + fob.chestY + ", " + fob.chestZ,
                    "<gray>Expires In: <white>" + Util.time(Math.max(0, (fob.expires - now) / 1000)),
                    "",
                    "<yellow>→ Click to teleport")));
        }
        inv.setItem(22, named(Material.BARRIER, "<red>Go Back", List.of()));
        p.openInventory(inv);
    }

    @EventHandler
    public void onMenuClick(InventoryClickEvent e) {
        if (!(e.getView().getTopInventory().getHolder(false) instanceof GoToHolder)) return;
        e.setCancelled(true);
        if (e.getClickedInventory() != e.getView().getTopInventory()) return;
        if (!(e.getWhoClicked() instanceof Player p)) return;
        Claim team = plugin.claims.ofMember(p.getUniqueId());
        switch (e.getSlot()) {
            case 11 -> {
                p.closeInventory();
                if (team != null) startTeleport(p, team, "your claim");
            }
            case 15 -> {
                Claim fob = team == null ? null : plugin.claims.fobOf(team);
                if (fob == null) return;
                p.closeInventory();
                startTeleport(p, fob, "your Raid Claim");
            }
            case 22 -> p.closeInventory();
            default -> { }
        }
    }

    @EventHandler
    public void onMenuDrag(InventoryDragEvent e) {
        if (e.getView().getTopInventory().getHolder(false) instanceof GoToHolder) e.setCancelled(true);
    }

    private void startTeleport(Player p, Claim target, String what) {
        UUID id = p.getUniqueId();
        if (plugin.raids.isTagged(id)) {
            Util.msg(p, "<red>You cannot teleport while in combat (" + Util.time(plugin.raids.tagRemaining(id)) + " left).");
            return;
        }
        cancelTeleport(id, null);
        double warm = plugin.getConfig().getDouble("raid-team.teleport-warmup-seconds", 10);
        long end = System.currentTimeMillis() + (long) (warm * 1000);
        UUID targetId = target.id;
        pending.put(id, Bukkit.getScheduler().runTaskTimer(plugin, () -> {
            Claim c = plugin.claims.get(targetId);
            if (!p.isOnline() || c == null) {
                cancelTeleport(id, c == null ? "<red>Teleport cancelled: that claim no longer exists." : null);
                return;
            }
            if (plugin.raids.isTagged(id)) {
                cancelTeleport(id, "<red>Teleport cancelled: you are in combat.");
                return;
            }
            long left = end - System.currentTimeMillis();
            if (left > 0) {
                p.sendActionBar(Util.c("<green>Teleporting in <white>" + String.format(java.util.Locale.US, "%.1f", left / 1000.0) + " <green>seconds"));
                return;
            }
            BukkitTask t = pending.remove(id);
            if (t != null) t.cancel();
            Location l = c.chestLocation();
            if (l == null) return;
            p.teleport(l.add(0.5, 1, 0.5));
            p.playSound(p.getLocation(), Sound.ENTITY_ENDERMAN_TELEPORT, 1f, 1f);
            p.sendActionBar(Util.c("<green>Teleported to " + what + "."));
        }, 0L, 2L));
        Util.msg(p, "<green>Teleporting to " + what + " in " + Util.num(warm) + " seconds. Don't move or take damage.");
    }

    private void cancelTeleport(UUID id, String msg) {
        BukkitTask t = pending.remove(id);
        if (t == null) return;
        t.cancel();
        Player p = Bukkit.getPlayer(id);
        if (p != null && msg != null) {
            p.sendMessage(Util.c(msg));
            p.sendActionBar(Util.c(msg));
        }
    }

    @EventHandler(ignoreCancelled = true)
    public void onMove(PlayerMoveEvent e) {
        if (pending.isEmpty() || !pending.containsKey(e.getPlayer().getUniqueId())) return;
        if (e.getFrom().getBlockX() == e.getTo().getBlockX() && e.getFrom().getBlockY() == e.getTo().getBlockY()
                && e.getFrom().getBlockZ() == e.getTo().getBlockZ()) return;
        cancelTeleport(e.getPlayer().getUniqueId(), "<red>Teleport cancelled: you moved.");
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onDamage(EntityDamageEvent e) {
        if (e.getEntity() instanceof Player p && pending.containsKey(p.getUniqueId())) {
            cancelTeleport(p.getUniqueId(), "<red>Teleport cancelled: you took damage.");
        }
    }

    public void cancelAll() {
        for (BukkitTask t : pending.values()) t.cancel();
        pending.clear();
    }
}
