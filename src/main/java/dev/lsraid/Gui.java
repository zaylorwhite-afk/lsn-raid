package dev.lsraid;

import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/** Claim Chest GUI and the read-only /raidrecipes GUI. */
public final class Gui implements Listener {
    public static final class ClaimHolder implements InventoryHolder {
        final UUID claimId;
        Inventory inv;

        ClaimHolder(UUID claimId) {
            this.claimId = claimId;
        }

        @Override
        public Inventory getInventory() {
            return inv;
        }
    }

    public static final class RecipeHolder implements InventoryHolder {
        final RaidItem item; // null = menu
        Inventory inv;

        RecipeHolder(RaidItem item) {
            this.item = item;
        }

        @Override
        public Inventory getInventory() {
            return inv;
        }
    }

    private static final int[] GRID_SLOTS = {1, 2, 3, 10, 11, 12, 19, 20, 21};

    private final LifestealRaid plugin;

    public Gui(LifestealRaid plugin) {
        this.plugin = plugin;
    }

    private ItemStack named(Material m, String name, List<String> lore) {
        ItemStack it = new ItemStack(m);
        ItemMeta meta = it.getItemMeta();
        meta.displayName(Util.c(name));
        List<net.kyori.adventure.text.Component> l = new ArrayList<>();
        for (String s : lore) l.add(Util.c(s));
        meta.lore(l);
        it.setItemMeta(meta);
        return it;
    }

    // ---------------------------------------------------------------- claim gui

    public void openClaim(Player p, Claim c) {
        ClaimHolder h = new ClaimHolder(c.id);
        Inventory inv = Bukkit.createInventory(h, 27, Util.c("<gold>Claim Chest"));
        h.inv = inv;
        fill(inv, c, p);
        p.openInventory(inv);
    }

    private void fill(Inventory inv, Claim c, Player p) {
        ItemStack pane = named(Material.GRAY_STAINED_GLASS_PANE, " ", List.of());
        for (int i = 0; i < inv.getSize(); i++) inv.setItem(i, pane);
        boolean owner = c.owner.equals(p.getUniqueId());
        int maxMembers = plugin.getConfig().getInt("claim.max-members", 8);
        int maxChunks = plugin.getConfig().getInt("expansion.max-chunks", 9);

        List<String> team = new ArrayList<>();
        team.add("<gray>Members (" + c.members.size() + "/" + maxMembers + "):");
        for (UUID u : c.members) {
            team.add("<white> - " + Util.name(u) + (u.equals(c.owner) ? " <gold>(owner)" : ""));
        }
        team.add("");
        team.add("<yellow>/claim invite [player]");
        team.add("<yellow>/claim accept");
        team.add("<yellow>/claim kick [player]");
        team.add(owner ? "<green>Click to show commands" : "<red>Only the owner can manage the team");
        inv.setItem(10, named(Material.WRITABLE_BOOK, "<aqua><bold>Team Management", team));

        int extra = c.chunks.size() - 1;
        List<String> exp = new ArrayList<>();
        exp.add("<gray>Chunks: <white>" + c.chunks.size() + "/" + maxChunks);
        exp.add("<gray>Next chunk cost: <yellow>" + plugin.economy.describe(extra));
        exp.add("");
        exp.add("<gray>Stand in a chunk next to your claim");
        exp.add("<gray>and click to claim it.");
        exp.add(owner ? "<green>Click to expand" : "<red>Owner only");
        inv.setItem(12, named(Material.GRASS_BLOCK, "<green><bold>Expand Claim", exp));

        List<String> sh = new ArrayList<>();
        sh.add("<gray>Mode: <white>" + (c.mode == Claim.Mode.AUTO ? "Automatic" : "Manual"));
        sh.add("<gray>Status: " + plugin.shields.statusText(c));
        sh.add("<gray>Charge: <white>" + Util.fmt((long) c.charge) + " / "
                + Util.fmt(plugin.getConfig().getLong("shield.max-charge-seconds", 86400)));
        sh.add("");
        sh.add("<gray>Auto: activates 15 min after the last member logs off.");
        sh.add("<gray>Manual: 15 min warm-up after you turn it on.");
        sh.add(owner ? "<green>Left-click: switch mode" : "<red>Owner only");
        if (owner) sh.add("<green>Right-click: turn on/off (manual)");
        inv.setItem(14, named(Material.SHIELD, "<light_purple><bold>Claim Shield", sh));

        List<String> info = new ArrayList<>();
        info.add("<gray>Claim Chest HP: <white>" + (int) Math.ceil(c.chestHp) + "%");
        info.add("<gray>Chunks: <white>" + c.chunks.size());
        info.add("<gray>Raid active: " + (plugin.raids.raidActive(c) ? "<red>YES" : "<green>no"));
        inv.setItem(16, named(Material.COMPASS, "<gold><bold>Claim Info", info));
    }

    private void expand(Player p, Claim c) {
        if (!c.owner.equals(p.getUniqueId())) {
            Util.msg(p, "<red>Only the claim owner can expand it.");
            return;
        }
        int max = plugin.getConfig().getInt("expansion.max-chunks", 9);
        if (c.chunks.size() >= max) {
            Util.msg(p, "<red>Your claim is at the maximum size (" + max + " chunks).");
            return;
        }
        if (!p.getWorld().getName().equals(c.world)) {
            Util.msg(p, "<red>You must be in the same world as your claim.");
            return;
        }
        int cx = p.getLocation().getBlockX() >> 4;
        int cz = p.getLocation().getBlockZ() >> 4;
        if (plugin.claims.at(p.getWorld(), cx, cz) != null) {
            Util.msg(p, "<red>Stand in an unclaimed chunk next to your claim.");
            return;
        }
        boolean adjacent = c.chunks.contains(Util.chunkKey(cx + 1, cz)) || c.chunks.contains(Util.chunkKey(cx - 1, cz))
                || c.chunks.contains(Util.chunkKey(cx, cz + 1)) || c.chunks.contains(Util.chunkKey(cx, cz - 1));
        if (!adjacent) {
            Util.msg(p, "<red>That chunk is not next to your claim.");
            return;
        }
        if (!plugin.economy.tryPay(p, c.chunks.size() - 1)) return;
        plugin.claims.addChunk(c, p.getWorld(), cx, cz);
        Util.msg(p, "<green>Claimed chunk " + cx + ", " + cz + ". Your claim is now " + c.chunks.size() + " chunks.");
    }

    // ---------------------------------------------------------------- recipe gui

    public void openRecipes(Player p) {
        RecipeHolder h = new RecipeHolder(null);
        Inventory inv = Bukkit.createInventory(h, 27, Util.c("<gold>Raid Recipes"));
        h.inv = inv;
        RaidItem[] all = RaidItem.values();
        for (int i = 0; i < all.length && i < 9; i++) {
            ItemStack it = plugin.items.create(all[i], 1);
            inv.setItem(9 + i, it);
        }
        p.openInventory(inv);
    }

    private void openRecipe(Player p, RaidItem t) {
        RecipeHolder h = new RecipeHolder(t);
        Inventory inv = Bukkit.createInventory(h, 27, Util.c("<gold>Recipe: " + t.id));
        h.inv = inv;
        ItemStack[] g = plugin.items.grid(t);
        for (int i = 0; i < 9; i++) {
            if (g != null && g[i] != null) inv.setItem(GRID_SLOTS[i], g[i].clone());
        }
        inv.setItem(14, named(Material.ARROW, "<gray>crafts", List.of()));
        inv.setItem(16, plugin.items.create(t, 1));
        inv.setItem(26, named(Material.BARRIER, "<red>Back", List.of()));
        p.openInventory(inv);
    }

    // ---------------------------------------------------------------- events

    @EventHandler
    public void onClick(InventoryClickEvent e) {
        Inventory top = e.getView().getTopInventory();
        InventoryHolder holder = top.getHolder(false);
        if (holder instanceof ClaimHolder ch) {
            e.setCancelled(true);
            if (e.getClickedInventory() != top) return;
            if (!(e.getWhoClicked() instanceof Player p)) return;
            Claim c = plugin.claims.get(ch.claimId);
            if (c == null) {
                p.closeInventory();
                return;
            }
            boolean owner = c.owner.equals(p.getUniqueId());
            switch (e.getSlot()) {
                case 10 -> {
                    p.closeInventory();
                    Util.msg(p, "<aqua>Team commands: <yellow>/claim invite [player]<gray>, <yellow>/claim accept<gray>, <yellow>/claim kick [player]");
                    return;
                }
                case 12 -> expand(p, c);
                case 14 -> {
                    if (!owner) {
                        Util.msg(p, "<red>Only the claim owner can change the shield.");
                    } else if (e.isRightClick()) {
                        Util.msg(p, plugin.shields.toggleManual(c));
                    } else {
                        Claim.Mode next = c.mode == Claim.Mode.AUTO ? Claim.Mode.MANUAL : Claim.Mode.AUTO;
                        plugin.shields.setMode(c, next);
                        Util.msg(p, "<green>Shield mode set to " + (next == Claim.Mode.AUTO ? "Automatic" : "Manual") + ".");
                    }
                }
                default -> {
                    return;
                }
            }
            fill(top, c, p);
            return;
        }
        if (holder instanceof RecipeHolder rh) {
            e.setCancelled(true);
            if (e.getClickedInventory() != top) return;
            if (!(e.getWhoClicked() instanceof Player p)) return;
            if (rh.item == null) {
                int slot = e.getSlot();
                RaidItem[] all = RaidItem.values();
                if (slot >= 9 && slot < 9 + all.length) openRecipe(p, all[slot - 9]);
            } else if (e.getSlot() == 26) {
                openRecipes(p);
            }
        }
    }

    @EventHandler
    public void onDrag(InventoryDragEvent e) {
        InventoryHolder holder = e.getView().getTopInventory().getHolder(false);
        if (holder instanceof ClaimHolder || holder instanceof RecipeHolder) e.setCancelled(true);
    }
}
