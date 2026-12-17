package dev.lsraid;

import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.inventory.Inventory;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/** A team claim, or a temporary Raid Claim forward base (fob = true). */
public final class Claim {
    public enum Mode { AUTO, MANUAL }

    public final UUID id;
    public UUID owner;
    public final Set<UUID> members = new HashSet<>();
    public String world;
    public final Set<Long> chunks = new HashSet<>();

    /** Claim Chest block (or the beacon for a fob). */
    public int chestX, chestY, chestZ;
    public double chestHp = 100.0;

    public double charge;
    public Mode mode = Mode.AUTO;
    public boolean shieldActive;
    public long activateAt;   // manual warm-up end (epoch ms), 0 = none
    public long pendingAt;    // auto-activation time (epoch ms), 0 = none
    public long raidUntil;
    public long lastAlert;

    public boolean fob;
    public UUID parent;
    public long expires;

    /** Artifacts menu inside the Claim Chest (9 slots, shared by all viewers). */
    public Inventory artifacts;

    /** /raidteamchest for a claim, /raidclaimchest for a Raid Claim base (27 slots, created on first use). */
    public Inventory storage;

    /** Remaining HP of damaged blocks only. */
    public final Map<Long, Integer> damage = new HashMap<>();

    public Claim(UUID id, UUID owner) {
        this.id = id;
        this.owner = owner;
    }

    public Location chestLocation() {
        World w = Bukkit.getWorld(world);
        return w == null ? null : new Location(w, chestX, chestY, chestZ);
    }
}
