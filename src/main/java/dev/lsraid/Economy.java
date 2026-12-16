package dev.lsraid;

import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.OfflinePlayer;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.plugin.RegisteredServiceProvider;

import java.lang.reflect.Method;

/** Vault (via reflection, optional) or item based payments. */
public final class Economy {
    private final LifestealRaid plugin;
    private Object provider;
    private Method mHas;
    private Method mWithdraw;

    public Economy(LifestealRaid plugin) {
        this.plugin = plugin;
    }

    private boolean init() {
        if (provider != null) return true;
        try {
            Class<?> cls = Class.forName("net.milkbowl.vault.economy.Economy");
            RegisteredServiceProvider<?> r = Bukkit.getServicesManager().getRegistration(cls);
            if (r == null) return false;
            provider = r.getProvider();
            mHas = cls.getMethod("has", OfflinePlayer.class, double.class);
            mWithdraw = cls.getMethod("withdrawPlayer", OfflinePlayer.class, double.class);
            return true;
        } catch (Throwable t) {
            provider = null;
            return false;
        }
    }

    public boolean vaultAvailable() {
        return init();
    }

    private boolean useVault() {
        return plugin.getConfig().getString("expansion.currency", "ITEM").equalsIgnoreCase("VAULT");
    }

    public double vaultCost(int extra) {
        return plugin.getConfig().getDouble("expansion.vault-base-cost", 5000)
                + plugin.getConfig().getDouble("expansion.vault-increment", 2500) * extra;
    }

    public int itemCost(int extra) {
        return plugin.getConfig().getInt("expansion.item-base-cost", 8)
                + plugin.getConfig().getInt("expansion.item-increment", 4) * extra;
    }

    public Material itemType() {
        Material m = Material.matchMaterial(plugin.getConfig().getString("expansion.item", "DIAMOND"));
        return m == null ? Material.DIAMOND : m;
    }

    public String describe(int extra) {
        if (useVault()) return "$" + (long) vaultCost(extra);
        return itemCost(extra) + "x " + itemType().name();
    }

    /** Charge the player for an expansion. Sends the failure message itself. */
    public boolean tryPay(Player p, int extra) {
        if (useVault()) {
            double cost = vaultCost(extra);
            return withdraw(p, cost);
        }
        int amt = itemCost(extra);
        Material mat = itemType();
        ItemStack stack = new ItemStack(mat);
        if (!p.getInventory().containsAtLeast(stack, amt)) {
            Util.msg(p, "<red>You need " + amt + "x " + mat.name() + " to expand.");
            return false;
        }
        p.getInventory().removeItem(new ItemStack(mat, amt));
        return true;
    }

    /** Withdraw money through Vault. Cost <= 0 always succeeds. */
    public boolean withdraw(Player p, double cost) {
        if (cost <= 0) return true;
        if (!init()) {
            Util.msg(p, "<red>No Vault economy found on this server.");
            return false;
        }
        try {
            boolean has = (boolean) mHas.invoke(provider, p, cost);
            if (!has) {
                Util.msg(p, "<red>You need $" + (long) cost + ".");
                return false;
            }
            Object resp = mWithdraw.invoke(provider, p, cost);
            boolean ok = (boolean) resp.getClass().getMethod("transactionSuccess").invoke(resp);
            if (!ok) Util.msg(p, "<red>Payment failed.");
            return ok;
        } catch (Throwable t) {
            Util.msg(p, "<red>Economy error.");
            return false;
        }
    }
}
