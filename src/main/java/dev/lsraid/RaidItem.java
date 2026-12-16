package dev.lsraid;

import org.bukkit.Material;

import java.util.List;

public enum RaidItem {
    CLAIM_CHEST("claim_chest", Material.CHEST, "<gold><bold>Claim Chest",
            "<gray>Place to claim this 16x16 chunk.", "<gray>Right-click it to manage your team and shield."),
    CREEPER_CHARGE("creeper_charge", Material.CREEPER_SPAWN_EGG, "<green><bold>Creeper Charge",
            "<gray>Right-click a block to arm it.", "<gray>Detonates after 2.5s. Shreds soft blocks."),
    CANNON("cannon", Material.DISPENSER, "<red><bold>Cannon",
            "<gray>Place outside an enemy claim.", "<gray>Right-click it with a Cannon Round to fire."),
    CANNON_ROUND("cannon_round", Material.FIREWORK_STAR, "<gold><bold>Cannon Round",
            "<gray>Ammunition for a placed Cannon."),
    RAID_TNT("raid_tnt", Material.TNT, "<dark_red><bold>Raid TNT",
            "<gray>Damages blocks inside claims.", "<gray>Can drop mob spawners."),
    CLAIM_FINDER("claim_finder", Material.ENDER_EYE, "<aqua><bold>Claim Finder",
            "<gray>Right-click to find the nearest enemy claim.", "<gray>Inside a claim it points to the Claim Chest."),
    LOCKPICK("lockpick", Material.TRIPWIRE_HOOK, "<yellow><bold>Lockpick",
            "<gray>Right-click a wooden door, trapdoor or chest", "<gray>inside an enemy claim."),
    RAID_SPONGE("raid_sponge", Material.WET_SPONGE, "<blue><bold>Raid Sponge",
            "<gray>Place in or at the edge of a claim.", "<gray>Removes water and blocks flow for 2 minutes."),
    RAID_CLAIM("raid_claim", Material.BEACON, "<light_purple><bold>Raid Claim",
            "<gray>Place near an enemy claim for a 24h base.", "<gray>Teammates use /raidclaim to teleport.");

    public final String id;
    public final Material material;
    public final String display;
    public final List<String> lore;

    RaidItem(String id, Material material, String display, String... lore) {
        this.id = id;
        this.material = material;
        this.display = display;
        this.lore = List.of(lore);
    }

    public static RaidItem byName(String s) {
        if (s == null) return null;
        for (RaidItem r : values()) {
            if (r.id.equalsIgnoreCase(s) || r.name().equalsIgnoreCase(s)) return r;
        }
        return null;
    }
}
