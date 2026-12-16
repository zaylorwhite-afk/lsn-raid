package dev.lsraid;

import net.kyori.adventure.text.Component;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.Recipe;
import org.bukkit.inventory.ShapedRecipe;
import org.bukkit.inventory.ShapelessRecipe;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataType;

import java.util.*;

/** Creates and identifies custom items (PersistentDataContainer tags) and registers recipes. */
public final class ItemManager {
    private final LifestealRaid plugin;
    public final NamespacedKey keyItem;
    public final NamespacedKey keyUses;
    private final Map<RaidItem, ItemStack[]> grids = new EnumMap<>(RaidItem.class);
    private final List<NamespacedKey> recipeKeys = new ArrayList<>();

    public ItemManager(LifestealRaid plugin) {
        this.plugin = plugin;
        this.keyItem = new NamespacedKey(plugin, "raid_item");
        this.keyUses = new NamespacedKey(plugin, "uses");
    }

    public int lockpickMaxUses() {
        return plugin.getConfig().getInt("lockpick.max-uses", 10);
    }

    public ItemStack create(RaidItem t, int amount) {
        ItemStack it = new ItemStack(t.material, Math.max(1, amount));
        ItemMeta m = it.getItemMeta();
        m.displayName(Util.c(t.display));
        List<Component> lore = new ArrayList<>();
        for (String l : t.lore) lore.add(Util.c(l));
        if (t == RaidItem.LOCKPICK) {
            int max = lockpickMaxUses();
            lore.add(Util.c("<yellow>Uses: " + max + "/" + max));
            m.getPersistentDataContainer().set(keyUses, PersistentDataType.INTEGER, max);
            m.setMaxStackSize(1);
        }
        m.lore(lore);
        m.setEnchantmentGlintOverride(true);
        m.getPersistentDataContainer().set(keyItem, PersistentDataType.STRING, t.id);
        it.setItemMeta(m);
        return it;
    }

    public RaidItem identify(ItemStack it) {
        if (it == null || it.getType().isAir() || !it.hasItemMeta()) return null;
        String id = it.getItemMeta().getPersistentDataContainer().get(keyItem, PersistentDataType.STRING);
        return id == null ? null : RaidItem.byName(id);
    }

    public int usesLeft(ItemStack it) {
        Integer u = it.getItemMeta().getPersistentDataContainer().get(keyUses, PersistentDataType.INTEGER);
        return u == null ? lockpickMaxUses() : u;
    }

    public ItemStack withUses(ItemStack it, int uses) {
        ItemStack c = it.clone();
        ItemMeta m = c.getItemMeta();
        m.getPersistentDataContainer().set(keyUses, PersistentDataType.INTEGER, uses);
        List<Component> lore = new ArrayList<>();
        for (String l : RaidItem.LOCKPICK.lore) lore.add(Util.c(l));
        lore.add(Util.c("<yellow>Uses: " + uses + "/" + lockpickMaxUses()));
        m.lore(lore);
        c.setItemMeta(m);
        return c;
    }

    /** 9 ingredient slots (row-major) of the recipe for display in /raidrecipes. */
    public ItemStack[] grid(RaidItem t) {
        return grids.get(t);
    }

    // ---------------------------------------------------------------- recipes

    public void registerRecipes() {
        shaped(RaidItem.CLAIM_CHEST, new String[]{"OEO", "DCD", "OEO"},
                'O', Material.OBSIDIAN, 'E', Material.ENDER_PEARL, 'D', Material.DIAMOND, 'C', Material.CHEST);
        shapeless(RaidItem.CREEPER_CHARGE, Material.GUNPOWDER, Material.TNT, Material.FIRE_CHARGE);
        shaped(RaidItem.CANNON, new String[]{" B ", "IDI", "III"},
                'B', Material.BLAZE_ROD, 'I', Material.IRON_BLOCK, 'D', Material.DISPENSER);
        shapeless(RaidItem.CANNON_ROUND, Material.FIRE_CHARGE,
                Material.BLAZE_POWDER, Material.BLAZE_POWDER, Material.BLAZE_POWDER, Material.BLAZE_POWDER,
                Material.IRON_BLOCK, Material.IRON_BLOCK, Material.IRON_BLOCK, Material.IRON_BLOCK);
        shapeless(RaidItem.RAID_TNT, Material.TNT, Material.GUNPOWDER, Material.GUNPOWDER, Material.OBSIDIAN);
        shapeless(RaidItem.CLAIM_FINDER, Material.ENDER_EYE, Material.COMPASS, Material.REDSTONE);
        shapeless(RaidItem.LOCKPICK, Material.TRIPWIRE_HOOK, Material.IRON_NUGGET, Material.IRON_NUGGET, Material.IRON_NUGGET);
        shapeless(RaidItem.RAID_SPONGE, Material.SPONGE, Material.PRISMARINE_SHARD, Material.PRISMARINE_SHARD);
        shapeless(RaidItem.RAID_CLAIM, Material.BEACON, Material.ENDER_PEARL, Material.ENDER_PEARL, Material.COMPASS);
    }

    public void unregisterRecipes() {
        for (NamespacedKey k : recipeKeys) {
            try {
                Bukkit.removeRecipe(k);
            } catch (Exception ignored) {
            }
        }
        recipeKeys.clear();
    }

    private void add(NamespacedKey key, Recipe r) {
        try {
            Bukkit.removeRecipe(key);
        } catch (Exception ignored) {
        }
        Bukkit.addRecipe(r);
        recipeKeys.add(key);
    }

    private void shaped(RaidItem t, String[] rows, Object... pairs) {
        NamespacedKey key = new NamespacedKey(plugin, t.id);
        ShapedRecipe r = new ShapedRecipe(key, create(t, 1));
        r.shape(rows);
        Map<Character, Material> map = new HashMap<>();
        for (int i = 0; i < pairs.length; i += 2) {
            char ch = (Character) pairs[i];
            Material m = (Material) pairs[i + 1];
            map.put(ch, m);
            r.setIngredient(ch, m);
        }
        ItemStack[] g = new ItemStack[9];
        for (int row = 0; row < 3; row++) {
            for (int col = 0; col < 3; col++) {
                Material m = map.get(rows[row].charAt(col));
                if (m != null) g[row * 3 + col] = new ItemStack(m);
            }
        }
        grids.put(t, g);
        add(key, r);
    }

    private void shapeless(RaidItem t, Material... mats) {
        NamespacedKey key = new NamespacedKey(plugin, t.id);
        ShapelessRecipe r = new ShapelessRecipe(key, create(t, 1));
        ItemStack[] g = new ItemStack[9];
        for (int i = 0; i < mats.length; i++) {
            r.addIngredient(mats[i]);
            g[i] = new ItemStack(mats[i]);
        }
        grids.put(t, g);
        add(key, r);
    }
}
