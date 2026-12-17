package dev.lsraid;

import org.bukkit.Material;

import java.util.List;

public enum RaidItem {
    CLAIM_CHEST("claim_chest", Material.CHEST, "<gold><bold>Claim Chest",
            "<gray>Place to claim this 16x16 chunk.", "<gray>Right-click it to manage your claim."),
    CREEPER_CHARGE("creeper_charge", Material.CREEPER_SPAWN_EGG, "<green><bold>Creeper Charge",
            "<gray>Right-click a block to arm it.", "<gray>Detonates in place after 2.5s.",
            "<gray>Clears sand and soft defenses.", "<gray>4 charges destroy a Claim Chest."),
    CANNON("cannon", Material.CHEST, "<red><bold>Cannon",
            "<gray>A powerful raid cannon that shoots fireballs in the direction it faces."),
    CANNON_ROUND("cannon_round", Material.FIRE_CHARGE, "<gold><bold>Cannon Round",
            "<gray>Ammo for a Cannon.", "<gray>Right-click a Cannon while holding this to shoot."),
    RAID_TNT("raid_tnt", Material.TNT, "<dark_red><bold>Raid TNT",
            "<gray>Breaches protected terrain inside claims.", "<gray>Detonates in place. Cannot be used in your own claim."),
    CLAIM_FINDER("claim_finder", Material.ENDER_EYE, "<aqua><bold>Claim Finder",
            "<gray>Tracks the nearest base, if within 15 chunks from you.",
            "<gray>If thrown inside a claim, it will locate the claim chest."),
    LOCKPICK("lockpick", Material.TRIPWIRE_HOOK, "<yellow><bold>Lockpick",
            "<gray>Right-click a wooden door, trapdoor or chest", "<gray>inside an enemy claim."),
    RAID_SPONGE("raid_sponge", Material.WET_SPONGE, "<blue><bold>Raid Sponge",
            "<gray>Clears water in a 5x5 area for 2 minutes."),
    RAID_CLAIM("raid_claim", Material.BEACON, "<light_purple><bold>Raid Claim",
            "<gray>Place near an enemy claim for a 24h base.", "<gray>Teammates use /raidclaim to teleport."),
    RAVAGER_RAM("ravager_ram", Material.RAVAGER_SPAWN_EGG, "<dark_red><bold>Ravager Ram",
            "<gray>A rideable ravager that breaks blocks in its path. Deals 2 HP damage per block."),
    HERMES_ARTIFACT("hermes_artifact", Material.FEATHER, "<gold><bold>Hermes Artifact",
            "<gold>Legendary", "<gray>Grants flight inside your claim.",
            "<gray>Disabled while in combat or during a raid.", "<gray>Put it in your Claim Chest's Artifacts."),
    FERTILIZER_ARTIFACT("fertilizer_artifact", Material.BONE_MEAL, "<green><bold>Fertilizer Artifact",
            "<white>Common", "<gray>Crops in your claim grow 2x faster.", "<gray>Put it in your Claim Chest's Artifacts."),
    SPELUNKER_ARTIFACT("spelunker_artifact", Material.GOLDEN_PICKAXE, "<aqua><bold>Spelunker Artifact",
            "<gray>Permanent Haste II when in claim", "", "<gray>Rarity: <white>Common",
            "<gray>Place artifacts in claim chest artifacts menu");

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

    public boolean isArtifact() {
        return this == HERMES_ARTIFACT || this == FERTILIZER_ARTIFACT || this == SPELUNKER_ARTIFACT;
    }

    public static RaidItem byName(String s) {
        if (s == null) return null;
        for (RaidItem r : values()) {
            if (r.id.equalsIgnoreCase(s) || r.name().equalsIgnoreCase(s)) return r;
        }
        return null;
    }
}
