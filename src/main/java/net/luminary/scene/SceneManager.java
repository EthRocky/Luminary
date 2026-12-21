package net.luminary.scene;

import net.luminary.light.LightManager;
import net.luminary.light.LuminaryLight;
import java.util.*;
import java.util.stream.Collectors;

/**
 * The server's registry of named scenes, plus the sequence that {@code /luminary scene sequence}
 * steps through.
 *
 * <p>One instance per running server: {@code LuminaryMod.onServerStarted} creates it with
 * {@link #init} and loads {@code scenes.json} into it, and {@code LuminaryMod.onServerStopping}
 * saves it and calls {@link #clear}. {@link #get} is null with no server running. Not thread safe:
 * server thread only.
 *
 * <p>Scene changes set the dirty flag, and {@code LuminaryMod}'s server tick saves
 * {@code scenes.json} within about ten seconds. The sequence and the scene it last stepped to are
 * saved with the scenes ({@link SceneSerializer}), and changing them sets the flag too. The scene
 * blend ({@link #setBlend}) is kept here in memory only: it is not saved, and changing it sets no
 * flag. Nothing here sends scene or blend packets: callers send
 * {@code LuminaryPackets.sendSyncScenes} after a scene change and {@code sendBlendOverrides} after
 * a blend. {@link #activate} only sets the active flag; {@link #activateWithFade},
 * {@link #deactivate}, {@link #deactivateWithFade}, {@link #crossfade}, {@link #sequenceNext} and
 * {@link #sequencePrev} also change the scene's lights. Those skip locked lights, keeping their
 * names for {@link #takeLockedSkipped}, and pass every light they change through
 * {@link LightManager#markUpdated}, which syncs and saves it.
 */
public class SceneManager {

    private static SceneManager instance;

    private final Map<UUID, LuminaryScene> scenes = new LinkedHashMap<>();
    private boolean dirty = false;

    // The sequence and its cursor: saved with the scenes (SceneSerializer) and counted as dirty, not synced.
    private final List<UUID> sceneSequence = new ArrayList<>();
    private int sequenceIndex = -1;

    // Names of the locked lights the scene changes since clearLockedSkipped() left alone, for the
    // commands to report. Memory only.
    private final Set<String> lockedSkipped = new LinkedHashSet<>();

    // The scene blend in effect, null for none: memory only, not saved and not counted as dirty.
    // Kept so a player who joins while it is on is sent it too.
    private Blend blend;

    /**
     * A blend of two scenes as it was asked for: the scenes by id, their weights, and the per-light
     * weights every player was sent. The per-light weights are worked out once, when the blend is
     * set, so a later change to either scene's lights doesn't change them, for players already on
     * or for those who join later.
     */
    public record Blend(UUID sceneA, float weightA, UUID sceneB, float weightB, Map<UUID, Float> weights) {}

    private SceneManager() {}

    /** Creates an empty manager for a server that has just started, replacing any previous one. */
    public static void init() { instance = new SceneManager(); }
    /** Drops the manager on server stop, after {@code LuminaryMod} has saved it; does not save. */
    public static void clear() { instance = null; }
    /** The running server's manager, or null when no server is running in this process. */
    public static SceneManager get() { return instance; }


    /** Adds an empty, inactive scene with a fresh id. The name is used as given: callers check for
     *  clashes. Marks scenes dirty. */
    public LuminaryScene create(String name) {
        LuminaryScene scene = new LuminaryScene(UUID.randomUUID(), name);
        scenes.put(scene.getId(), scene);
        dirty = true;
        return scene;
    }

    /** Removes a scene and its place in the sequence; its lights stay as they are. Marks scenes dirty.
     *  The scene as it was goes into the trash {@link #restore} brings it back from. False, with
     *  nothing changed, when no scene has that id. */
    public boolean delete(UUID id) {
        LuminaryScene scene = scenes.get(id);
        if (scene == null) return false;
        keepSnapshot(scene);
        scenes.remove(id);
        removeFromSequence(id);   // the sequence must never point at a scene that is gone
        dirty = true;
        return true;
    }

    /**
     * A scene as it was just before it was deleted or captured, for {@code scene restore}: its members
     * and their looks, the default fade, the time trigger, whether it was on, and where it stood in the
     * sequence (-1 for not in it, and whether the sequence had last stepped to it).
     */
    public record Snapshot(UUID id, String name, boolean active, List<UUID> lightIds,
                           Map<UUID, LuminaryLight> looks, int fadeInTicks, int timeTriggerTick,
                           int sequencePosition, boolean sequenceCurrent) {}

    /** How many snapshots the trash keeps; past it the oldest goes. */
    public static final int TRASH_SIZE = 32;
    /** Snapshots taken since the server started, newest first. In memory only. */
    private final ArrayDeque<Snapshot> trash = new ArrayDeque<>();

    private void keepSnapshot(LuminaryScene scene) {
        Map<UUID, LuminaryLight> looks = new LinkedHashMap<>();
        scene.getLooksView().forEach((lightId, look) -> looks.put(lightId, LuminaryLight.sceneSnapshotOf(look)));
        int position = sceneSequence.indexOf(scene.getId());
        trash.addFirst(new Snapshot(scene.getId(), scene.getName(), scene.isActive(), List.copyOf(scene.getLightIds()),
                looks, scene.getFadeInTicks(), scene.getTimeTriggerTick(), position,
                position >= 0 && position == sequenceIndex));
        while (trash.size() > TRASH_SIZE) trash.removeLast();
    }

    /** The snapshots {@link #restore} can bring back, newest first. */
    public List<Snapshot> getSnapshots() {
        return List.copyOf(trash);
    }

    /** The newest snapshot whose scene id (as text) or name matches {@code key}, ignoring case. */
    public Optional<Snapshot> findSnapshot(String key) {
        for (Snapshot s : trash) {
            if (s.id().toString().equalsIgnoreCase(key) || s.name().equalsIgnoreCase(key)) return Optional.of(s);
        }
        return Optional.empty();
    }

    /**
     * Puts a scene back as {@code snapshot} holds it, and takes the snapshot out of the trash. A scene
     * that still exists gets the snapshot's members, looks, default fade and time trigger, and keeps
     * its name and on or off state. A deleted one comes back with the same id, its on flag (its lights
     * are not changed) and its place in the sequence when that place is still there; a name another
     * scene has now gives it name_copy, name_copy2 and so on. Each light that exists lists the scene
     * exactly when it is a member, through {@code lm}, which syncs the lights it changes. Marks scenes
     * dirty; the caller syncs the scenes. Returns the scene.
     */
    public LuminaryScene restore(Snapshot snapshot, LightManager lm) {
        trash.remove(snapshot);
        LuminaryScene scene = scenes.get(snapshot.id());
        if (scene == null) {
            String name = snapshot.name();
            if (findByName(name).isPresent()) {
                String base = name + "_copy";
                name = base;
                int i = 2;
                while (findByName(name).isPresent()) name = base + i++;
            }
            scene = new LuminaryScene(snapshot.id(), name);
            scene.setActive(snapshot.active());
            scenes.put(scene.getId(), scene);
            int position = snapshot.sequencePosition();
            if (position >= 0 && position <= sceneSequence.size() && !sceneSequence.contains(scene.getId())) {
                sceneSequence.add(position, scene.getId());
                if (snapshot.sequenceCurrent()) sequenceIndex = position;
                else if (position <= sequenceIndex) sequenceIndex++;   // the cursor stays on the same scene
            }
        }
        for (UUID lightId : new ArrayList<>(scene.getLooksView().keySet())) scene.setLook(lightId, null);
        scene.getLightIds().clear();
        scene.getLightIds().addAll(snapshot.lightIds());
        for (Map.Entry<UUID, LuminaryLight> e : snapshot.looks().entrySet()) {
            scene.setLook(e.getKey(), LuminaryLight.sceneSnapshotOf(e.getValue()));
        }
        scene.setFadeInTicks(snapshot.fadeInTicks());
        scene.setTimeTriggerTick(snapshot.timeTriggerTick());
        dirty = true;
        if (lm != null) {
            UUID sceneId = scene.getId();
            for (LuminaryLight light : new ArrayList<>(lm.getAllLights())) {   // a listener may add or remove one
                boolean member = scene.getLightIds().contains(light.getId());
                boolean lists = light.getSceneIds().contains(sceneId);
                if (member == lists) continue;
                if (member) light.getSceneIds().add(sceneId);
                else light.getSceneIds().remove(sceneId);
                lm.markUpdated(light);
            }
        }
        return scene;
    }

    /** Sets the scene's active flag without touching its lights (import uses it to restore saved
     *  state). Marks scenes dirty. */
    public void activate(LuminaryScene scene) {
        scene.setActive(true);
        dirty = true;
    }

    /** {@link #activateWithFade(LuminaryScene, LightManager, int)} over the scene's own fade-in. */
    public void activateWithFade(LuminaryScene scene, LightManager lightManager) {
        activateWithFade(scene, lightManager, -1);
    }

    /**
     * Activates the scene and brings its lights back: a light with a stored look gets that look, and
     * fades to its stored level and flicker or pulse; one without a look returns to the level a
     * deactivate remembered. Instantly when the fade is 0, else fading in over that many ticks. {@code overrideTicks} below 0 uses the scene's
     * fade-in. Locked lights are skipped; each other light goes through
     * {@link LightManager#markUpdated}. Marks scenes dirty. With a null light manager only the flag
     * changes.
     */
    public void activateWithFade(LuminaryScene scene, LightManager lightManager, int overrideTicks) {
        scene.setActive(true);
        dirty = true;
        int ticks = overrideTicks >= 0 ? overrideTicks : scene.getFadeInTicks();
        if (lightManager == null) return;
        // A copy: markUpdated runs API listeners, which may change this scene's lights.
        for (UUID lightId : new ArrayList<>(scene.getLightIds())) {
            lightManager.getLight(lightId).ifPresent(light -> {
                if (light.isLocked()) { lockedSkipped.add(light.getName()); return; }   // locked lights sit out of bulk changes
                LuminaryLight look = scene.getLook(lightId);
                if (look != null) {
                    // The stored look comes back: colour, shape and the rest at once, the level and
                    // its flicker or pulse over the fade.
                    light.applySceneLook(look);
                    light.restoreLook(look.getBrightness(), look.getFalloff(), ticks);
                } else {
                    light.restoreRemembering(ticks, light.fadeInFallback());
                }
                lightManager.markUpdated(light);
            });
        }
    }

    /** {@link #deactivateWithFade} with no fade: the lights go dark at once. */
    public void deactivate(LuminaryScene scene, LightManager lightManager) {
        deactivateWithFade(scene, lightManager, 0);
    }

    /**
     * Deactivates the scene and darkens its lights over {@code ticks} (instantly when 0 or below),
     * remembering their level for the next activate. A light another active scene still uses stays
     * as it is, and locked lights are skipped; each other light goes through
     * {@link LightManager#markUpdated}. Marks scenes dirty. With a null light manager only the flag
     * changes.
     */
    public void deactivateWithFade(LuminaryScene scene, LightManager lightManager, int ticks) {
        scene.setActive(false);   // first, so the other-scene check below never counts this one
        dirty = true;
        if (lightManager == null) return;
        // A copy: markUpdated runs API listeners, which may change this scene's lights.
        for (UUID lightId : new ArrayList<>(scene.getLightIds())) {
            lightManager.getLight(lightId).ifPresent(light -> {
                if (inOtherActiveScene(lightId, scene)) return;
                if (light.isLocked()) { lockedSkipped.add(light.getName()); return; }
                light.darkenRemembering(Math.max(0, ticks));
                lightManager.markUpdated(light);
            });
        }
    }

    /** Starts a new report of the locked lights scene changes leave alone (see {@link #takeLockedSkipped}). */
    public void clearLockedSkipped() { lockedSkipped.clear(); }

    /** The names of the locked lights the scene changes since {@link #clearLockedSkipped} left as they
     *  are, in order, each once; the report is cleared. */
    public List<String> takeLockedSkipped() {
        List<String> names = new ArrayList<>(lockedSkipped);
        lockedSkipped.clear();
        return names;
    }

    private boolean inOtherActiveScene(UUID lightId, LuminaryScene except) {
        for (LuminaryScene s : scenes.values()) {
            if (s != except && s.isActive() && s.getLightIds().contains(lightId)) return true;
        }
        return false;
    }

    /** Adds a light id to the scene without changing the light, and stores how the light looks now
     *  as its look in the scene when the light exists. True, and scenes marked dirty, when the list
     *  changed. Locked lights can be added like any other. */
    public boolean addLight(LuminaryScene scene, UUID lightId) {
        boolean added = scene.addLight(lightId);
        if (added) {
            dirty = true;
            LightManager lm = LightManager.get();
            if (lm != null) lm.getLight(lightId).ifPresent(light -> scene.setLook(lightId, LuminaryLight.sceneSnapshotOf(light)));
        }
        return added;
    }

    /** Stores how {@code light} looks now as its look in {@code scene}, adding it to the scene if it
     *  isn't a member. Marks scenes dirty. Capturing changes nothing about the light, so a locked
     *  light can be captured. The scene as it was goes into the trash {@link #restore} brings it
     *  back from. */
    public void captureLook(LuminaryScene scene, LuminaryLight light) {
        keepSnapshot(scene);
        scene.addLight(light.getId());
        scene.setLook(light.getId(), LuminaryLight.sceneSnapshotOf(light));
        dirty = true;
    }

    /** {@link #captureLook} for every member that still exists. Returns how many were captured. When
     *  there is one, the scene as it was goes into the trash first. */
    public int capture(LuminaryScene scene, LightManager lightManager) {
        int n = 0;
        if (lightManager == null) return 0;
        boolean anyMember = false;
        for (UUID lightId : scene.getLightIds()) anyMember |= lightManager.getLight(lightId).isPresent();
        if (anyMember) keepSnapshot(scene);
        for (UUID lightId : new ArrayList<>(scene.getLightIds())) {
            java.util.Optional<LuminaryLight> light = lightManager.getLight(lightId);
            if (light.isEmpty()) continue;
            scene.setLook(lightId, LuminaryLight.sceneSnapshotOf(light.get()));
            n++;
        }
        if (n > 0) dirty = true;
        return n;
    }

    /** Removes a light id from the scene without changing the light. True, and scenes marked dirty,
     *  when the list changed. */
    public boolean removeLight(LuminaryScene scene, UUID lightId) {
        boolean removed = scene.removeLight(lightId);
        if (removed) dirty = true;
        return removed;
    }

    /** A new inactive scene with the original's lights, their looks and fade-in time; the time trigger is not
     *  copied. The original is found by name ignoring case, and the new name is used as given. Null
     *  when no scene has that name. Marks scenes dirty. */
    public LuminaryScene copy(String originalName, String newName) {
        LuminaryScene original = findByName(originalName).orElse(null);
        if (original == null) return null;
        LuminaryScene copy = new LuminaryScene(UUID.randomUUID(), newName);
        copy.getLightIds().addAll(original.getLightIds());
        original.getLooksView().forEach((id, look) -> copy.setLook(id, LuminaryLight.sceneSnapshotOf(look)));
        copy.setFadeInTicks(original.getFadeInTicks());
        scenes.put(copy.getId(), copy);
        dirty = true;
        return copy;
    }

    /** Deactivates every other active scene and activates {@code target}, both over {@code ticks},
     *  with the same lock and shared-light rules as {@link #deactivateWithFade} and
     *  {@link #activateWithFade(LuminaryScene, LightManager, int)}. Marks scenes dirty. */
    public void crossfade(LuminaryScene target, LightManager lightManager, int ticks) {
        for (LuminaryScene scene : new ArrayList<>(scenes.values())) {   // listeners may add or delete scenes
            if (scene.isActive() && !scene.getId().equals(target.getId())) {
                deactivateWithFade(scene, lightManager, ticks);
            }
        }
        activateWithFade(target, lightManager, ticks);
    }

    /**
     * Gives {@code scene} a new name, as given. False, with nothing changed, when another scene has
     * that name ignoring case; the scene's own name never counts, so a rename that only changes the
     * case works. The sequence, the blend and each light's scene list hold the scene's id, so none of
     * them changes. Marks scenes dirty; the caller checks the name ({@code LightNames}) and syncs.
     */
    public boolean rename(LuminaryScene scene, String newName) {
        Optional<LuminaryScene> taken = findByName(newName);
        if (taken.isPresent() && !taken.get().getId().equals(scene.getId())) return false;
        scene.setName(newName);
        dirty = true;
        return true;
    }

    /** Where the scene is in the sequence, from 0, or -1 when it is not in it. */
    public int sequencePosition(UUID sceneId) {
        return sceneSequence.indexOf(sceneId);
    }

    /** Load path: replaces every scene with {@code loaded}. Does not mark dirty, change lights or
     *  sync. */
    public void setScenes(List<LuminaryScene> loaded) {
        scenes.clear();
        for (LuminaryScene s : loaded) scenes.put(s.getId(), s);
    }

    /** Load path, after {@link #setScenes}: replaces the sequence and its cursor with what
     *  {@code SceneSerializer} read. An id with no loaded scene, or one already in it, is left out,
     *  and the cursor stays on the same scene, or goes to -1 when that scene is not in it. Does not
     *  mark dirty, change lights or sync. */
    public void setSequence(List<UUID> ids, int index) {
        List<UUID> given = new ArrayList<>(ids);   // ids may be this manager's own list
        UUID current = index >= 0 && index < given.size() ? given.get(index) : null;
        sceneSequence.clear();
        for (UUID id : given) {
            if (scenes.containsKey(id) && !sceneSequence.contains(id)) sceneSequence.add(id);
        }
        sequenceIndex = current == null ? -1 : sceneSequence.indexOf(current);
    }


    /** The scene with this name, ignoring case; the first in list order if several share it. */
    public Optional<LuminaryScene> findByName(String name) {
        return scenes.values().stream()
                .filter(s -> s.getName().equalsIgnoreCase(name))
                .findFirst();
    }

    /** The scene with this id, if any. */
    public Optional<LuminaryScene> findById(UUID id) {
        return Optional.ofNullable(scenes.get(id));
    }

    /** Every scene in creation order, as a read-only copy: a caller can loop over it while a
     *  listener creates or deletes scenes. */
    public Collection<LuminaryScene> getAll() {
        return Collections.unmodifiableList(new ArrayList<>(scenes.values()));
    }


    /** Appends a scene id to the sequence (the id is not checked); false if it is already there.
     *  Marks scenes dirty when it is added. */
    public boolean addToSequence(UUID sceneId) {
        if (sceneSequence.contains(sceneId)) return false;
        sceneSequence.add(sceneId);
        dirty = true;
        return true;
    }

    /** Removes a scene from the sequence, keeping the cursor on the same neighbour so the next step
     *  goes where it would have. False when the scene is not in it; marks scenes dirty when it was. */
    public boolean removeFromSequence(UUID sceneId) {
        int idx = sceneSequence.indexOf(sceneId);
        if (idx < 0) return false;
        sceneSequence.remove(idx);
        // Keep "next" pointing at the same neighbour: an entry at or before the cursor shifts it back.
        if (idx <= sequenceIndex) sequenceIndex--;
        if (sceneSequence.isEmpty()) sequenceIndex = -1;
        else if (sequenceIndex >= sceneSequence.size()) sequenceIndex = sceneSequence.size() - 1;
        dirty = true;
        return true;
    }

    /** Empties the sequence and resets the cursor; scenes and lights are untouched. Marks scenes
     *  dirty when there was something to clear. */
    public void clearSequence() {
        if (!sceneSequence.isEmpty() || sequenceIndex != -1) dirty = true;
        sceneSequence.clear();
        sequenceIndex = -1;
    }

    /** The sequence in order, read-only. */
    public List<UUID> getSequence() { return Collections.unmodifiableList(sceneSequence); }

    /** Index in the sequence of the scene it last stepped to, or -1 before the first step. */
    public int getSequenceIndex() { return sequenceIndex; }

    /**
     * Steps the cursor forward, wrapping at the end, and plays that scene: other active scenes in the
     * sequence fade out over the incoming scene's fade-in while it fades in (scenes outside the
     * sequence are left alone). Lock and shared-light rules as in {@link #deactivateWithFade} and
     * {@link #activateWithFade}. Marks scenes dirty. Returns the scene, or null when the sequence is
     * empty or that scene no longer exists.
     */
    public LuminaryScene sequenceNext(LightManager lm) {
        if (sceneSequence.isEmpty()) return null;
        sequenceIndex = (sequenceIndex + 1) % sceneSequence.size();
        return activateSequenceAt(sequenceIndex, lm);
    }

    /** {@link #sequenceNext} backwards, wrapping at the start. */
    public LuminaryScene sequencePrev(LightManager lm) {
        if (sceneSequence.isEmpty()) return null;
        // Before the first step, back from the start wraps to the last scene.
        sequenceIndex = sequenceIndex < 0 ? sceneSequence.size() - 1
                : (sequenceIndex - 1 + sceneSequence.size()) % sceneSequence.size();
        return activateSequenceAt(sequenceIndex, lm);
    }

    private LuminaryScene activateSequenceAt(int idx, LightManager lm) {
        UUID targetId = sceneSequence.get(idx);
        LuminaryScene target = scenes.get(targetId);
        // The outgoing scenes go dark over the incoming scene's own fade, like a crossfade.
        int ticks = target != null ? target.getFadeInTicks() : 0;
        for (UUID id : new ArrayList<>(sceneSequence)) {   // listeners may change the sequence
            LuminaryScene s = scenes.get(id);
            if (s != null && s != target && s.isActive()) deactivateWithFade(s, lm, ticks);
        }
        if (target != null) activateWithFade(target, lm);
        dirty = true;
        return target;
    }


    /**
     * Makes a blend of these two scenes the blend in effect, replacing any earlier one, and returns
     * its per-light weights for the caller to send with {@code LuminaryPackets.sendBlendOverrides}:
     * each light in either scene gets its scene's weight (the command takes 0 to 1), the higher one
     * when it is in both. A player who joins later is sent the same weights.
     */
    public Map<UUID, Float> setBlend(LuminaryScene a, float weightA, LuminaryScene b, float weightB) {
        Map<UUID, Float> weights = new HashMap<>();
        a.getLightIds().forEach(id -> weights.merge(id, weightA, Math::max));
        b.getLightIds().forEach(id -> weights.merge(id, weightB, Math::max));
        blend = new Blend(a.getId(), weightA, b.getId(), weightB, Collections.unmodifiableMap(new HashMap<>(weights)));
        return weights;
    }

    /** Ends the blend in effect; the caller sends the empty map that ends it for players. */
    public void clearBlend() { blend = null; }

    /** The blend in effect, if any. */
    public Optional<Blend> getBlend() { return Optional.ofNullable(blend); }

    /** The per-light weights of the blend in effect, as players get them; empty for none. */
    public Map<UUID, Float> getBlendWeights() { return blend != null ? blend.weights() : Map.of(); }


    // scenes.json save flag: LuminaryMod's server tick saves and clears it. setDirty is for callers
    // that edit a LuminaryScene directly, such as its fade-in or time trigger.
    /** True when a scene changed since scenes.json was last saved. */
    public boolean isDirty() { return dirty; }
    /** Called once scenes.json has been written: nothing is waiting to be saved. */
    public void clearDirty() { dirty = false; }
    /** Marks scenes for saving after a change made on a {@link LuminaryScene} directly. Does not sync. */
    public void setDirty() { dirty = true; }
}
