package dev.lsraid;

import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.player.PlayerCommandPreprocessEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;

import java.util.HashSet;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;

/** Shield login/logout hooks and combat tag enforcement. */
public final class PlayerListener implements Listener {
    private final LifestealRaid plugin;

    public PlayerListener(LifestealRaid plugin) {
        this.plugin = plugin;
    }

    @EventHandler
    public void onJoin(PlayerJoinEvent e) {
        plugin.shields.onJoin(e.getPlayer());
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent e) {
        Player p = e.getPlayer();
        UUID id = p.getUniqueId();
        if (plugin.raids.isTagged(id) && !Bukkit.isStopping() && e.getReason() != PlayerQuitEvent.QuitReason.KICKED) {
            plugin.raids.untag(id);
            Bukkit.broadcast(Util.c("<red>" + p.getName() + " logged out during combat and dropped their items!"));
            p.setHealth(0.0);
        }
        plugin.raids.untag(id);
        plugin.shields.onQuit(p);
    }

    @EventHandler
    public void onDeath(PlayerDeathEvent e) {
        plugin.raids.untag(e.getPlayer().getUniqueId());
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onCommand(PlayerCommandPreprocessEvent e) {
        Player p = e.getPlayer();
        if (!plugin.raids.isTagged(p.getUniqueId()) || p.hasPermission("lifestealraid.combatbypass")) return;
        String msg = e.getMessage();
        if (msg.length() < 2) return;
        String label = msg.substring(1).trim().toLowerCase(Locale.ROOT).split("\\s+")[0];
        int colon = label.indexOf(':');
        if (colon >= 0) label = label.substring(colon + 1);
        Set<String> blocked = new HashSet<>();
        for (String s : plugin.getConfig().getStringList("raid.blocked-commands")) blocked.add(s.toLowerCase(Locale.ROOT));
        if (blocked.contains(label)) {
            e.setCancelled(true);
            Util.msg(p, "<red>You cannot use that command while in combat (" + plugin.raids.tagRemaining(p.getUniqueId()) + "s left).");
        }
    }
}
