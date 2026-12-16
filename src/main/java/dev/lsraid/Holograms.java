package dev.lsraid;

import net.kyori.adventure.text.Component;
import org.bukkit.Bukkit;
import org.bukkit.Color;
import org.bukkit.Location;
import org.bukkit.entity.Display;
import org.bukkit.entity.Entity;
import org.bukkit.entity.TextDisplay;

import java.util.*;

/**
 * Non-persistent TextDisplay holograms keyed by a string. Every second the managers call
 * {@link #begin()}, then {@link #show} for each hologram that should exist, then {@link #end()},
 * which removes holograms that were not shown. Holograms are never saved with the chunk, so
 * they are recreated after restarts and chunk reloads without leaving duplicates behind.
 */
public final class Holograms {
    private final Map<String, UUID> ids = new HashMap<>();
    private final Map<String, Component> texts = new HashMap<>();
    private final Set<String> seen = new HashSet<>();

    public void begin() {
        seen.clear();
    }

    public void show(String key, Location loc, Component text) {
        seen.add(key);
        if (loc.getWorld() == null || !loc.getWorld().isChunkLoaded(loc.getBlockX() >> 4, loc.getBlockZ() >> 4)) return;
        UUID id = ids.get(key);
        Entity e = id == null ? null : Bukkit.getEntity(id);
        if (e instanceof TextDisplay td && td.isValid()) {
            if (td.getLocation().distanceSquared(loc) > 0.01) td.teleport(loc);
            if (!text.equals(texts.get(key))) {
                td.text(text);
                texts.put(key, text);
            }
            return;
        }
        TextDisplay td = loc.getWorld().spawn(loc, TextDisplay.class, d -> {
            d.setPersistent(false);
            d.setBillboard(Display.Billboard.CENTER);
            d.setShadowed(true);
            d.setBackgroundColor(Color.fromARGB(64, 0, 0, 0));
            d.setViewRange(0.5f);
            d.text(text);
        });
        ids.put(key, td.getUniqueId());
        texts.put(key, text);
    }

    public void end() {
        for (Iterator<Map.Entry<String, UUID>> it = ids.entrySet().iterator(); it.hasNext(); ) {
            Map.Entry<String, UUID> e = it.next();
            if (seen.contains(e.getKey())) continue;
            Entity en = Bukkit.getEntity(e.getValue());
            if (en != null) en.remove();
            texts.remove(e.getKey());
            it.remove();
        }
    }

    public void removeAll() {
        for (UUID id : ids.values()) {
            Entity en = Bukkit.getEntity(id);
            if (en != null) en.remove();
        }
        ids.clear();
        texts.clear();
    }
}
