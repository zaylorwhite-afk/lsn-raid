package dev.lsraid;

import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.block.Block;
import org.bukkit.block.BlockState;
import org.bukkit.block.data.Ageable;
import org.bukkit.block.data.BlockData;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.BlockGrowEvent;
import org.bukkit.event.player.PlayerMoveEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;

import java.util.HashSet;
import java.util.Set;
import java.util.UUID;

/**
 * Hermes Artifact: flight for members inside their own claim, revoked in combat or during a raid.
 * Fertilizer Artifact: crops in the claim grow two stages per growth tick.
 * Spelunker Artifact: Haste II for members while inside their own claim.
 */
public final class ArtifactManager implements Listener {
    private final LifestealRaid plugin;
    /** Players whose flight was granted by Hermes (so admin/creative flight is never touched). */
    private final Set<UUID> granted = new HashSet<>();
    /** Players whose Haste was given by Spelunker. */
    private final Set<UUID> hasted = new HashSet<>();

    public ArtifactManager(LifestealRaid plugin) {
        this.plugin = plugin;
    }

    private boolean survival(Player p) {
        return p.getGameMode() == GameMode.SURVIVAL || p.getGameMode() == GameMode.ADVENTURE;
    }

    /** Why the player may not fly here, or null if Hermes flight is allowed. */
    private String denyReason(Player p) {
        Claim c = plugin.claims.at(p.getLocation());
        if (c == null || c.fob || !c.members.contains(p.getUniqueId())) return "";
        if (!plugin.claims.hasArtifact(c, RaidItem.HERMES_ARTIFACT)) return "";
        if (plugin.raids.isTagged(p.getUniqueId())) return "<red>Hermes flight disabled: you are in combat.";
        if (plugin.raids.raidActive(c)) return "<red>Hermes flight disabled: your claim is under raid.";
        return null;
    }

    public void revokeFlight(Player p, String msg) {
        if (!granted.remove(p.getUniqueId())) return;
        p.setFlying(false);
        p.setAllowFlight(false);
        if (msg != null && !msg.isEmpty()) p.sendMessage(Util.c(msg));
    }

    private void updateHaste(Player p) {
        Claim c = plugin.claims.at(p.getLocation());
        boolean want = c != null && !c.fob && c.members.contains(p.getUniqueId())
                && plugin.claims.hasArtifact(c, RaidItem.SPELUNKER_ARTIFACT);
        PotionEffect cur = p.getPotionEffect(PotionEffectType.HASTE);
        if (want) {
            // Don't overwrite a stronger or temporary Haste from somewhere else.
            if (cur != null && !hasted.contains(p.getUniqueId())) return;
            if (cur == null || cur.getAmplifier() != 1) {
                p.addPotionEffect(new PotionEffect(PotionEffectType.HASTE, PotionEffect.INFINITE_DURATION, 1, true, false, true));
            }
            hasted.add(p.getUniqueId());
        } else {
            clearHaste(p);
        }
    }

    private void clearHaste(Player p) {
        if (!hasted.remove(p.getUniqueId())) return;
        PotionEffect cur = p.getPotionEffect(PotionEffectType.HASTE);
        if (cur != null && cur.isInfinite() && cur.getAmplifier() == 1) p.removePotionEffect(PotionEffectType.HASTE);
    }

    private void update(Player p) {
        updateHaste(p);
        if (!survival(p)) {
            granted.remove(p.getUniqueId());
            return;
        }
        String reason = denyReason(p);
        boolean has = granted.contains(p.getUniqueId());
        if (reason == null && !has) {
            if (p.getAllowFlight()) return; // flight from another source
            granted.add(p.getUniqueId());
            p.setAllowFlight(true);
            p.sendActionBar(Util.c("<gold>Hermes flight enabled"));
        } else if (reason != null && has) {
            revokeFlight(p, reason.isEmpty() ? "<yellow>Hermes flight disabled: you left your claim." : reason);
        }
    }

    public void tick() {
        for (Player p : Bukkit.getOnlinePlayers()) update(p);
    }

    public void revokeAll() {
        for (UUID u : new HashSet<>(granted)) {
            Player p = Bukkit.getPlayer(u);
            if (p != null) revokeFlight(p, null);
        }
        granted.clear();
        for (UUID u : new HashSet<>(hasted)) {
            Player p = Bukkit.getPlayer(u);
            if (p != null) clearHaste(p);
        }
        hasted.clear();
    }

    @EventHandler(ignoreCancelled = true)
    public void onMove(PlayerMoveEvent e) {
        if ((e.getFrom().getBlockX() >> 4) == (e.getTo().getBlockX() >> 4)
                && (e.getFrom().getBlockZ() >> 4) == (e.getTo().getBlockZ() >> 4)) return;
        Player p = e.getPlayer();
        Bukkit.getScheduler().runTask(plugin, () -> update(p));
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent e) {
        revokeFlight(e.getPlayer(), null);
        clearHaste(e.getPlayer());
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onGrow(BlockGrowEvent e) {
        Block b = e.getBlock();
        Claim c = plugin.claims.at(b);
        if (c == null || !plugin.claims.hasArtifact(c, RaidItem.FERTILIZER_ARTIFACT)) return;
        BlockState ns = e.getNewState();
        BlockData d = ns.getBlockData();
        if (d instanceof Ageable a && a.getAge() < a.getMaximumAge()) {
            a.setAge(Math.min(a.getMaximumAge(), a.getAge() + 1));
            ns.setBlockData(a);
        }
    }
}
