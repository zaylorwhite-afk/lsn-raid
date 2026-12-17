package dev.lsraid;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.TextDecoration;
import net.kyori.adventure.text.minimessage.MiniMessage;
import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.block.Block;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.EntityType;
import org.bukkit.entity.Player;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;

import java.util.UUID;

public final class Util {
    private static final MiniMessage MM = MiniMessage.miniMessage();

    private Util() {}

    /** MiniMessage text without the default italic. */
    public static Component c(String s) {
        return MM.deserialize(s).decoration(TextDecoration.ITALIC, false);
    }

    public static void msg(CommandSender to, String s) {
        to.sendMessage(MM.deserialize("<dark_gray>[<red>Raid<dark_gray>] <gray>" + s));
    }

    public static String name(UUID u) {
        String n = Bukkit.getOfflinePlayer(u).getName();
        return n != null ? n : u.toString().substring(0, 8);
    }

    public static String fmt(long sec) {
        if (sec <= 0) return "0s";
        long h = sec / 3600, m = (sec % 3600) / 60, s = sec % 60;
        if (h > 0) return h + "h " + m + "m";
        if (m > 0) return m + "m " + s + "s";
        return s + "s";
    }

    public static long chunkKey(int cx, int cz) {
        return ((long) cx << 32) | (cz & 0xFFFFFFFFL);
    }

    public static String blockId(String world, int x, int y, int z) {
        return world + ";" + x + ";" + y + ";" + z;
    }

    public static String blockId(Block b) {
        return blockId(b.getWorld().getName(), b.getX(), b.getY(), b.getZ());
    }

    /** Packs a block position into a long (26 bits x, 26 bits z, 12 bits y). */
    public static long pack(int x, int y, int z) {
        return ((long) (x & 0x3FFFFFF) << 38) | ((long) (z & 0x3FFFFFF) << 12) | ((y + 64) & 0xFFF);
    }

    public static int unpackX(long k) { return (int) (k >> 38); }
    public static int unpackZ(long k) { return (int) ((k << 26) >> 38); }
    public static int unpackY(long k) { return (int) (k & 0xFFF) - 64; }

    /** "IRON_GOLEM" -> "Iron Golem". */
    public static String pretty(EntityType t) {
        StringBuilder sb = new StringBuilder();
        for (String w : t.name().toLowerCase().split("_")) {
            if (w.isEmpty()) continue;
            if (sb.length() > 0) sb.append(' ');
            sb.append(Character.toUpperCase(w.charAt(0))).append(w.substring(1));
        }
        return sb.toString();
    }

    public static String compass(double dx, double dz) {
        String[] n = {"N", "NE", "E", "SE", "S", "SW", "W", "NW"};
        double deg = Math.toDegrees(Math.atan2(dx, -dz));
        if (deg < 0) deg += 360;
        return n[(int) Math.round(deg / 45.0) % 8];
    }

    /** Removes one item from the given hand slot (not in creative). */
    public static void consume(Player p, EquipmentSlot slot) {
        if (p.getGameMode() == GameMode.CREATIVE) return;
        ItemStack it = p.getInventory().getItem(slot);
        if (it == null) return;
        if (it.getAmount() <= 1) {
            p.getInventory().setItem(slot, null);
        } else {
            ItemStack copy = it.clone();
            copy.setAmount(it.getAmount() - 1);
            p.getInventory().setItem(slot, copy);
        }
    }

    /** 974 or 769.5: one decimal, dropped when it is zero. */
    public static String num(double v) {
        double r = Math.round(v * 10) / 10.0;
        return r == Math.floor(r) ? String.valueOf((long) r) : String.valueOf(r);
    }

    /** 53s, 2m 56s, 1h 5m */
    public static String time(long secs) {
        if (secs >= 3600) return (secs / 3600) + "h " + (secs % 3600 / 60) + "m";
        return secs >= 60 ? (secs / 60) + "m " + (secs % 60) + "s" : secs + "s";
    }
}
