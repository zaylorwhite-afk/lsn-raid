package dev.lsraid;

import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.OfflinePlayer;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabCompleter;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;

import java.util.*;

public final class Commands implements CommandExecutor, TabCompleter {
    private final LifestealRaid plugin;
    private final Map<UUID, Long> chestCooldown = new HashMap<>();

    public Commands(LifestealRaid plugin) {
        this.plugin = plugin;
    }

    @Override
    public boolean onCommand(CommandSender s, Command cmd, String label, String[] a) {
        switch (cmd.getName().toLowerCase()) {
            case "claimchest" -> claimChest(s);
            case "claim" -> claim(s, a);
            case "raidgive" -> raidGive(s, a);
            case "raidrecipes" -> {
                if (s instanceof Player p) plugin.gui.openRecipes(p);
                else Util.msg(s, "Players only.");
            }
            case "raidclaim" -> raidClaim(s);
            case "raidreload" -> {
                if (!s.hasPermission("lifestealraid.admin")) {
                    Util.msg(s, "<red>No permission.");
                    return true;
                }
                plugin.reloadConfig();
                plugin.raids.reloadHp();
                Util.msg(s, "<green>LifestealRaid config reloaded.");
            }
            case "raidconfig" -> raidConfig(s, a);
            default -> {
                return false;
            }
        }
        return true;
    }

    // ---------------------------------------------------------------- /claimchest

    private void claimChest(CommandSender s) {
        if (!(s instanceof Player p)) {
            Util.msg(s, "Players only.");
            return;
        }
        if (!p.hasPermission("lifestealraid.claimchest")) {
            Util.msg(p, "<red>You do not have permission.");
            return;
        }
        if (plugin.claims.ofMember(p.getUniqueId()) != null) {
            Util.msg(p, "<red>You are already part of a claim. Use /claim unclaim first.");
            return;
        }
        long now = System.currentTimeMillis();
        long cd = plugin.getConfig().getLong("claimchest.cooldown-seconds", 300) * 1000;
        Long last = chestCooldown.get(p.getUniqueId());
        if (last != null && now - last < cd) {
            Util.msg(p, "<red>Wait " + Util.fmt((cd - (now - last)) / 1000 + 1) + " before using /claimchest again.");
            return;
        }
        if (!plugin.economy.withdraw(p, plugin.getConfig().getDouble("claimchest.vault-cost", 0.0))) return;
        chestCooldown.put(p.getUniqueId(), now);
        give(p, plugin.items.create(RaidItem.CLAIM_CHEST, 1));
        Util.msg(p, "<green>You received a Claim Chest. Place it to claim the chunk.");
    }

    private void give(Player p, ItemStack it) {
        for (ItemStack left : p.getInventory().addItem(it).values()) {
            p.getWorld().dropItemNaturally(p.getLocation(), left);
        }
    }

    // ---------------------------------------------------------------- /claim

    private void claim(CommandSender s, String[] a) {
        if (!(s instanceof Player p)) {
            Util.msg(s, "Players only.");
            return;
        }
        String sub = a.length == 0 ? "info" : a[0].toLowerCase();
        UUID me = p.getUniqueId();
        Claim mine = plugin.claims.ofMember(me);
        switch (sub) {
            case "info" -> info(p);
            case "invite" -> {
                if (mine == null || !mine.owner.equals(me)) {
                    Util.msg(p, "<red>Only a claim owner can invite players.");
                    return;
                }
                if (a.length < 2) {
                    Util.msg(p, "<red>Usage: /claim invite [player]");
                    return;
                }
                Player t = Bukkit.getPlayerExact(a[1]);
                if (t == null) {
                    Util.msg(p, "<red>That player is not online.");
                    return;
                }
                if (plugin.claims.ofMember(t.getUniqueId()) != null) {
                    Util.msg(p, "<red>That player is already in a claim.");
                    return;
                }
                if (mine.members.size() >= plugin.getConfig().getInt("claim.max-members", 8)) {
                    Util.msg(p, "<red>Your team is full.");
                    return;
                }
                plugin.claims.invites.put(t.getUniqueId(), new ClaimManager.Invite(mine.id, System.currentTimeMillis() + 60_000));
                Util.msg(p, "<green>Invited " + t.getName() + ".");
                Util.msg(t, "<green>" + p.getName() + " invited you to their claim. Type <yellow>/claim accept <green>within 60s.");
            }
            case "accept" -> {
                ClaimManager.Invite inv = plugin.claims.invites.get(me);
                if (inv == null || inv.expires() < System.currentTimeMillis()) {
                    plugin.claims.invites.remove(me);
                    Util.msg(p, "<red>You have no pending invite.");
                    return;
                }
                Claim c = plugin.claims.get(inv.claimId());
                plugin.claims.invites.remove(me);
                if (c == null) {
                    Util.msg(p, "<red>That claim no longer exists.");
                    return;
                }
                if (mine != null) {
                    Util.msg(p, "<red>You are already in a claim.");
                    return;
                }
                if (c.members.size() >= plugin.getConfig().getInt("claim.max-members", 8)) {
                    Util.msg(p, "<red>That team is full.");
                    return;
                }
                c.members.add(me);
                plugin.claims.markDirty();
                Util.msg(p, "<green>You joined " + Util.name(c.owner) + "'s claim.");
                for (UUID u : c.members) {
                    Player m = Bukkit.getPlayer(u);
                    if (m != null && !m.equals(p)) Util.msg(m, "<green>" + p.getName() + " joined the claim.");
                }
            }
            case "kick" -> {
                if (mine == null || !mine.owner.equals(me)) {
                    Util.msg(p, "<red>Only a claim owner can kick players.");
                    return;
                }
                if (a.length < 2) {
                    Util.msg(p, "<red>Usage: /claim kick [player]");
                    return;
                }
                UUID target = null;
                for (UUID u : mine.members) {
                    if (Util.name(u).equalsIgnoreCase(a[1])) target = u;
                }
                if (target == null) {
                    Util.msg(p, "<red>That player is not in your claim.");
                    return;
                }
                if (target.equals(me)) {
                    Util.msg(p, "<red>You cannot kick yourself. Use /claim unclaim.");
                    return;
                }
                mine.members.remove(target);
                plugin.claims.markDirty();
                Util.msg(p, "<green>Removed " + a[1] + " from your claim.");
                Player t = Bukkit.getPlayer(target);
                if (t != null) Util.msg(t, "<red>You were removed from the claim.");
            }
            case "leave" -> {
                if (mine == null) {
                    Util.msg(p, "<red>You are not in a claim.");
                    return;
                }
                if (mine.owner.equals(me)) {
                    Util.msg(p, "<red>Owners must use /claim unclaim.");
                    return;
                }
                mine.members.remove(me);
                plugin.claims.markDirty();
                Util.msg(p, "<green>You left the claim.");
            }
            case "unclaim" -> unclaim(p, mine);
            default -> Util.msg(p, "<gray>Usage: <yellow>/claim [info|invite|accept|kick|leave|unclaim]");
        }
    }

    private void info(Player p) {
        Claim c = plugin.claims.at(p.getLocation());
        int cx = p.getLocation().getBlockX() >> 4;
        int cz = p.getLocation().getBlockZ() >> 4;
        if (c == null) {
            Util.msg(p, "<gray>This chunk (" + cx + ", " + cz + ") is <green>unclaimed<gray>.");
            return;
        }
        boolean member = plugin.claims.isMember(c, p.getUniqueId());
        Util.msg(p, "<gold>Claim info" + (c.fob ? " (Raid Claim base)" : ""));
        Util.msg(p, "<gray>Leader: <white>" + Util.name(c.owner));
        if (!c.fob) {
            Util.msg(p, "<gray>Power: " + plugin.claims.powerText(c) + " <gray>| Claim Size: <white>" + c.chunks.size()
                    + " chunk" + (c.chunks.size() == 1 ? "" : "s") + " <gray>| Shield: " + plugin.shields.enabledText(c));
        }
        Util.msg(p, "<gray>Chunk: <white>X " + (cx * 16) + " to " + (cx * 16 + 15) + ", Z " + (cz * 16) + " to " + (cz * 16 + 15));
        if (c.fob) {
            Util.msg(p, "<gray>Expires in: <white>" + Util.fmt((c.expires - System.currentTimeMillis()) / 1000));
            return;
        }
        Util.msg(p, "<gray>Shield: " + plugin.shields.statusText(c) + " <gray>| Charge: <white>" + Util.fmt((long) c.charge)
                + " / " + Util.fmt(plugin.getConfig().getLong("shield.max-charge-seconds", 86400)));
        if (member) {
            Util.msg(p, "<gray>Claim Chest: <white>" + c.chestX + ", " + c.chestY + ", " + c.chestZ
                    + " <gray>(HP " + (int) Math.ceil(c.chestHp) + "%)");
            List<String> names = new ArrayList<>();
            for (UUID u : c.members) names.add(Util.name(u));
            Util.msg(p, "<gray>Team: <white>" + String.join(", ", names));
        }
    }

    private void unclaim(Player p, Claim mine) {
        if (mine == null || !mine.owner.equals(p.getUniqueId())) {
            Util.msg(p, "<red>Only a claim owner can unclaim.");
            return;
        }
        if (plugin.getConfig().getBoolean("claim.block-unclaim-during-raid", true)
                && (plugin.raids.raidActive(mine) || plugin.raids.isTagged(p.getUniqueId()))) {
            Util.msg(p, "<red>You cannot unclaim during a raid or while in combat.");
            return;
        }
        Location cl = mine.chestLocation();
        for (Claim f : plugin.claims.snapshot()) {
            if (f.fob && mine.id.equals(f.parent)) plugin.raids.removeFobBlock(f);
        }
        if (mine.storage != null) {
            new ArrayList<>(mine.storage.getViewers()).forEach(v -> v.closeInventory());
            for (ItemStack is : mine.storage.getContents()) {
                if (is != null && !is.getType().isAir()) give(p, is);
            }
            mine.storage.clear();
        }
        plugin.claims.remove(mine);
        if (cl != null && cl.getWorld() != null && cl.getBlock().getType() == org.bukkit.Material.CHEST) {
            cl.getBlock().setType(org.bukkit.Material.AIR, false);
        }
        give(p, plugin.items.create(RaidItem.CLAIM_CHEST, 1));
        if (mine.artifacts != null) {
            new ArrayList<>(mine.artifacts.getViewers()).forEach(v -> v.closeInventory());
            for (ItemStack is : mine.artifacts.getContents()) {
                if (is != null && !is.getType().isAir()) give(p, is);
            }
            mine.artifacts.clear();
        }
        Util.msg(p, "<green>Your claim was removed. Your Claim Chest, Artifacts and Team Chest were returned.");
    }

    // ---------------------------------------------------------------- /raidgive

    private void raidGive(CommandSender s, String[] a) {
        if (!s.hasPermission("lifestealraid.admin")) {
            Util.msg(s, "<red>No permission.");
            return;
        }
        if (a.length < 2) {
            Util.msg(s, "<red>Usage: /raidgive [player] [item] [amount]");
            return;
        }
        Player t = Bukkit.getPlayerExact(a[0]);
        if (t == null) {
            Util.msg(s, "<red>Player not online.");
            return;
        }
        RaidItem ri = RaidItem.byName(a[1]);
        org.bukkit.entity.EntityType spawnerType = spawnerArg(a[1]);
        if (ri == null && spawnerType != null) {
            int amt = 1;
            if (a.length >= 3) {
                try {
                    amt = Math.max(1, Math.min(2304, Integer.parseInt(a[2])));
                } catch (NumberFormatException ex) {
                    Util.msg(s, "<red>Invalid amount.");
                    return;
                }
            }
            while (amt > 0) {
                int n = Math.min(amt, 64);
                give(t, plugin.items.spawner(spawnerType, n));
                amt -= n;
            }
            Util.msg(s, "<green>Gave " + a[1] + " to " + t.getName() + ".");
            return;
        }
        if (ri == null) {
            Util.msg(s, "<red>Unknown item. Items: " + String.join(", ", itemNames()));
            return;
        }
        int amt = 1;
        if (a.length >= 3) {
            try {
                amt = Math.max(1, Math.min(2304, Integer.parseInt(a[2])));
            } catch (NumberFormatException ex) {
                Util.msg(s, "<red>Invalid amount.");
                return;
            }
        }
        while (amt > 0) {
            int n = (plugin.items.hasUses(ri) || ri.isArtifact()) ? 1 : Math.min(amt, 64);
            give(t, plugin.items.create(ri, n));
            amt -= n;
        }
        Util.msg(s, "<green>Gave " + a[1] + " to " + t.getName() + ".");
    }

    private static final List<String> SPAWNERS = List.of("iron_golem_spawner", "husk_spawner", "creeper_spawner",
            "cave_spider_spawner", "zombie_spawner", "skeleton_spawner", "spider_spawner", "blaze_spawner",
            "pig_spawner", "cow_spawner");

    /** "iron_golem_spawner" -> IRON_GOLEM */
    private org.bukkit.entity.EntityType spawnerArg(String s) {
        String l = s.toLowerCase();
        if (!l.endsWith("_spawner")) return null;
        try {
            org.bukkit.entity.EntityType t = org.bukkit.entity.EntityType.valueOf(
                    l.substring(0, l.length() - "_spawner".length()).toUpperCase());
            return t.isSpawnable() && t.isAlive() ? t : null;
        } catch (IllegalArgumentException ex) {
            return null;
        }
    }

    private List<String> itemNames() {
        List<String> l = new ArrayList<>();
        for (RaidItem r : RaidItem.values()) l.add(r.id);
        l.addAll(SPAWNERS);
        return l;
    }

    // ---------------------------------------------------------------- /raidconfig

    private void raidConfig(CommandSender s, String[] a) {
        if (!s.hasPermission("lifestealraid.admin")) {
            Util.msg(s, "<red>No permission.");
            return;
        }
        if (a.length == 0) {
            Util.msg(s, "<gray>Usage: <yellow>/raidconfig <setting> [value]  <gray>e.g. /raidconfig creeper-charge.radius 6");
            return;
        }
        String key = a[0];
        var cfg = plugin.getConfig();
        if (!cfg.contains(key) || cfg.isConfigurationSection(key)) {
            Util.msg(s, "<red>Unknown setting: " + key);
            return;
        }
        Object cur = cfg.get(key);
        if (a.length == 1) {
            Util.msg(s, "<yellow>" + key + " <gray>= <white>" + cur);
            return;
        }
        String raw = String.join(" ", Arrays.copyOfRange(a, 1, a.length));
        Object val;
        try {
            if (cur instanceof Integer || cur instanceof Long) val = Integer.parseInt(raw);
            else if (cur instanceof Number) val = Double.parseDouble(raw);
            else if (cur instanceof Boolean) {
                if (!raw.equalsIgnoreCase("true") && !raw.equalsIgnoreCase("false")) throw new NumberFormatException();
                val = Boolean.parseBoolean(raw);
            } else if (cur instanceof List<?>) {
                List<String> l = new ArrayList<>();
                for (String part : raw.split("[,\\s]+")) if (!part.isEmpty()) l.add(part);
                val = l;
            } else val = raw;
        } catch (NumberFormatException ex) {
            Util.msg(s, "<red>" + key + " needs a " + (cur instanceof Boolean ? "true/false" : "number") + " value.");
            return;
        }
        cfg.set(key, val);
        plugin.saveConfig();
        plugin.raids.reloadHp();
        Util.msg(s, "<green>Set <yellow>" + key + " <green>to <white>" + val + "<green>. Saved.");
    }

    // ---------------------------------------------------------------- /raidclaim

    private void raidClaim(CommandSender s) {
        if (!(s instanceof Player p)) {
            Util.msg(s, "Players only.");
            return;
        }
        Claim mine = plugin.claims.ofMember(p.getUniqueId());
        Claim fob = mine == null ? null : plugin.claims.fobOf(mine);
        if (fob == null) {
            Util.msg(p, "<red>Your team has no active Raid Claim base.");
            return;
        }
        if (plugin.raids.isTagged(p.getUniqueId())) {
            Util.msg(p, "<red>You cannot teleport while in combat (" + plugin.raids.tagRemaining(p.getUniqueId()) + "s).");
            return;
        }
        Location l = fob.chestLocation();
        if (l == null) return;
        p.teleport(l.add(0.5, 1, 0.5));
        Util.msg(p, "<green>Teleported to your Raid Claim base.");
    }

    // ---------------------------------------------------------------- tab

    @Override
    public List<String> onTabComplete(CommandSender s, Command cmd, String label, String[] a) {
        String n = cmd.getName().toLowerCase();
        List<String> out = new ArrayList<>();
        if (n.equals("claim")) {
            if (a.length == 1) out.addAll(List.of("info", "invite", "accept", "kick", "leave", "unclaim"));
            else if (a.length == 2 && (a[0].equalsIgnoreCase("invite") || a[0].equalsIgnoreCase("kick"))) {
                for (Player p : Bukkit.getOnlinePlayers()) out.add(p.getName());
            }
        } else if (n.equals("raidconfig")) {
            if (a.length == 1) {
                for (String k : plugin.getConfig().getKeys(true)) {
                    if (!plugin.getConfig().isConfigurationSection(k)) out.add(k);
                }
            } else if (a.length == 2 && plugin.getConfig().contains(a[0])) {
                out.add(String.valueOf(plugin.getConfig().get(a[0])));
            }
        } else if (n.equals("raidgive")) {
            if (a.length == 1) for (Player p : Bukkit.getOnlinePlayers()) out.add(p.getName());
            else if (a.length == 2) out.addAll(itemNames());
        }
        String last = a.length == 0 ? "" : a[a.length - 1].toLowerCase();
        out.removeIf(x -> !x.toLowerCase().startsWith(last));
        return out;
    }
}
