package net.luminary.scene;

import net.luminary.light.LuminaryLight;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * A named set of lights switched on and off together. Each member can carry a look: how the light
 * looked when it was added or the scene was last captured ({@link LuminaryLight#sceneSnapshotOf}),
 * which activating the scene brings back. A member with no look (from a scene saved before looks
 * existed) comes back to the level a deactivate remembered.
 */
public class LuminaryScene {

    private final UUID id;
    private String name;
    private boolean active;
    private final List<UUID> lightIds;
    /** Each member's stored look, by light id; a member may have none. */
    private final Map<UUID, LuminaryLight> looks = new LinkedHashMap<>();
    private int fadeInTicks = 0;
    private int timeTriggerTick = -1; // -1 = disabled, 0-23999 = auto-activate at this world time of day

    /** An inactive scene with no lights, no fade-in and no time trigger. Not registered anywhere. */
    public LuminaryScene(UUID id, String name) {
        this.id = id;
        this.name = name;
        this.active = false;
        this.lightIds = new ArrayList<>();
    }

    /** The scene's id, which never changes. */
    public UUID getId() { return id; }
    /** The name as given; {@link SceneManager#findByName} matches it ignoring case. */
    public String getName() { return name; }
    /** Renames the scene without checking for a clash; does not mark scenes dirty or sync. */
    public void setName(String name) { this.name = name; }
    /** Whether the scene is on; several scenes can be on at once. */
    public boolean isActive() { return active; }
    /** Sets the flag only: the lights are not changed, and scenes are not marked dirty or synced. */
    public void setActive(boolean active) { this.active = active; }
    /** The member light ids, live and changeable; removed lights can still be listed. */
    public List<UUID> getLightIds() { return lightIds; }
    /** Read-only live view of the member light ids. */
    public List<UUID> getLightIdsView() { return Collections.unmodifiableList(lightIds); }
    /** Default fade-in in ticks, used when an activate gives none; 0 is instant. */
    public int getFadeInTicks() { return fadeInTicks; }
    /** Default fade-in in ticks; below 0 is stored as 0 (instant). */
    public void setFadeInTicks(int ticks) { this.fadeInTicks = Math.max(0, ticks); }
    /** Time of day that activates the scene, 0 to 23999, or -1 for no trigger. */
    public int getTimeTriggerTick() { return timeTriggerTick; }
    /** Time of day that activates the scene, clamped to 23999; below 0 stores -1, no trigger. */
    public void setTimeTriggerTick(int tick) { this.timeTriggerTick = (tick < 0) ? -1 : Math.min(tick, 23999); }

    /**
     * Adds a member at the end without storing a look; false when it is already a member.
     * {@link SceneManager#addLight} also stores the look.
     */
    public boolean addLight(UUID lightId) {
        if (lightIds.contains(lightId)) return false;
        lightIds.add(lightId);
        return true;
    }

    /** Removes a member and its stored look; false when it was not a member. */
    public boolean removeLight(UUID lightId) {
        looks.remove(lightId);
        return lightIds.remove(lightId);
    }

    /** The member's stored look, or null for none. */
    public LuminaryLight getLook(UUID lightId) { return looks.get(lightId); }
    /** Stores a member's look; null removes it. */
    public void setLook(UUID lightId, LuminaryLight look) {
        if (look == null) looks.remove(lightId); else looks.put(lightId, look);
    }
    /** Read-only view of the stored looks, by light id. */
    public Map<UUID, LuminaryLight> getLooksView() { return Collections.unmodifiableMap(looks); }
}
