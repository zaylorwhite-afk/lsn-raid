package dev.lsraid;

import org.bukkit.Bukkit;
import org.bukkit.entity.Player;

import java.util.UUID;

public final class ShieldManager {
    private final LifestealRaid plugin;
    private long lastTick = System.currentTimeMillis();

    public ShieldManager(LifestealRaid plugin) {
        this.plugin = plugin;
    }

    public boolean isShielded(Claim c) {
        return !c.fob && c.shieldActive;
    }

    public long remainingSeconds(Claim c) {
        return (long) Math.ceil(c.charge);
    }

    public boolean anyMemberOnline(Claim c, UUID exclude) {
        for (UUID u : plugin.claims.membersOf(c)) {
            if (u.equals(exclude)) continue;
            if (Bukkit.getPlayer(u) != null) return true;
        }
        return false;
    }

    private void notifyMembers(Claim c, String msg) {
        for (UUID u : plugin.claims.membersOf(c)) {
            Player p = Bukkit.getPlayer(u);
            if (p != null) Util.msg(p, msg);
        }
    }

    public String statusText(Claim c) {
        long now = System.currentTimeMillis();
        if (c.shieldActive) return "<green>ACTIVE <gray>(" + Util.fmt(remainingSeconds(c)) + " left)";
        if (c.activateAt > now) return "<yellow>WARMING UP <gray>(" + Util.fmt((c.activateAt - now) / 1000) + ")";
        if (c.pendingAt > now) return "<yellow>PENDING <gray>(auto in " + Util.fmt((c.pendingAt - now) / 1000) + ")";
        return "<red>INACTIVE";
    }

    /** Extra Claim Chest hologram line while the shield is counting down to activation, else "". */
    public String hologramLine(Claim c) {
        if (c.fob || c.shieldActive || c.charge <= 0) return "";
        long now = System.currentTimeMillis();
        long at = c.activateAt > now ? c.activateAt : c.pendingAt > now ? c.pendingAt : 0;
        if (at == 0) return "";
        return "\n<white>Activates In: <yellow>" + Util.time((at - now + 999) / 1000);
    }

    /** "Enabled" / "Disabled", as shown by the Claim Finder and claim info. */
    public String enabledText(Claim c) {
        return isShielded(c) ? "<green>Enabled" : "<blue>Disabled";
    }

    /** Called when the server starts: automatic shields restart their countdown. */
    public void initAfterLoad() {
        long delay = plugin.getConfig().getLong("shield.auto-delay-seconds", 900) * 1000;
        long now = System.currentTimeMillis();
        for (Claim c : plugin.claims.all()) {
            if (c.fob) continue;
            if (c.mode == Claim.Mode.AUTO && !c.shieldActive && c.pendingAt == 0) c.pendingAt = now + delay;
        }
    }

    public void tick() {
        long now = System.currentTimeMillis();
        double dt = Math.min(5.0, Math.max(0.0, (now - lastTick) / 1000.0));
        lastTick = now;
        double max = plugin.getConfig().getDouble("shield.max-charge-seconds", 86400);
        double rate = plugin.getConfig().getDouble("shield.charge-rate-per-second", 4.0);
        long repairMs = plugin.getConfig().getLong("block-hp.repair-after-seconds", 1800) * 1000;

        for (Claim c : plugin.claims.all()) {
            if (c.fob) continue;
            boolean online = anyMemberOnline(c, null);

            if (c.shieldActive) {
                c.charge -= dt;
                if (c.charge <= 0) {
                    c.charge = 0;
                    c.shieldActive = false;
                    notifyMembers(c, "<red>Your claim shield ran out of charge.");
                }
            } else {
                if (c.activateAt > 0 && now >= c.activateAt) {
                    c.activateAt = 0;
                    if (c.charge > 0) {
                        c.shieldActive = true;
                        notifyMembers(c, "<green>Your claim shield is now active.");
                    }
                }
                if (c.mode == Claim.Mode.AUTO && c.pendingAt > 0 && now >= c.pendingAt) {
                    c.pendingAt = 0;
                    if (!online && c.charge > 0) c.shieldActive = true;
                }
                if (online && c.charge < max) {
                    c.charge = Math.min(max, c.charge + rate / Math.max(1, c.members.size()) * dt);
                }
            }

            if (!c.damage.isEmpty() && now - c.raidUntil > repairMs) {
                c.damage.clear();
            }
        }
        plugin.claims.markDirty();
    }

    public void onJoin(Player p) {
        for (Claim c : plugin.claims.all()) {
            if (c.fob || !c.members.contains(p.getUniqueId())) continue;
            if (c.mode == Claim.Mode.AUTO) {
                c.pendingAt = 0;
                if (c.shieldActive) {
                    c.shieldActive = false;
                    Util.msg(p, "<yellow>Your automatic claim shield was deactivated.");
                }
            }
        }
        plugin.claims.markDirty();
    }

    public void onQuit(Player p) {
        long delay = plugin.getConfig().getLong("shield.auto-delay-seconds", 900) * 1000;
        long now = System.currentTimeMillis();
        for (Claim c : plugin.claims.all()) {
            if (c.fob || !c.members.contains(p.getUniqueId())) continue;
            if (c.mode == Claim.Mode.AUTO && !c.shieldActive && !anyMemberOnline(c, p.getUniqueId())) {
                c.pendingAt = now + delay;
            }
        }
        plugin.claims.markDirty();
    }

    public void setMode(Claim c, Claim.Mode m) {
        c.mode = m;
        c.shieldActive = false;
        c.activateAt = 0;
        c.pendingAt = 0;
        plugin.claims.markDirty();
    }

    /** Manual mode on/off. Returns a message for the player. */
    public String toggleManual(Claim c) {
        if (c.mode != Claim.Mode.MANUAL) return "<red>Switch to Manual mode first.";
        if (c.shieldActive || c.activateAt > 0) {
            c.shieldActive = false;
            c.activateAt = 0;
            plugin.claims.markDirty();
            return "<yellow>Shield turned off.";
        }
        if (c.charge <= 0) return "<red>Your shield has no charge.";
        if (plugin.getConfig().getBoolean("shield.block-activation-during-raid", true) && plugin.raids.raidActive(c)) {
            return "<red>You cannot activate the shield during a raid.";
        }
        long warm = plugin.getConfig().getLong("shield.warmup-seconds", 900);
        c.activateAt = System.currentTimeMillis() + warm * 1000;
        plugin.claims.markDirty();
        return "<green>Shield warming up. Active in " + Util.fmt(warm) + ".";
    }
}
