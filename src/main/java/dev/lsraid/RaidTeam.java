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
 */
public final class RaidTeam implements CommandExecutor, Listener {
    private final LifestealRaid plugin;
    private final Set<UUID> chatToggled = ConcurrentHashMap.newKeySet();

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
    }
}
