package net.luminary.light;

import net.luminary.network.LuminaryPackets;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;
import java.util.*;

/**
 * The server's registry of every light, plus the world-wide settings that travel with the lights:
 * ambient, the global post-processing grade, per-player grade overrides, per-player light
 * overrides and the soloed light.
 *
 * <p>One instance per running server. {@link net.luminary.LuminaryMod#onServerStarted} creates it
 * with {@link #init}, loads {@code lights.json} and {@code config.json} into it and, once scenes
 * and groups have loaded, calls {@link #notifyLoaded};
 * {@link net.luminary.LuminaryMod#onServerStopping} saves it and calls {@link #clear}. In between,
 * {@link #get} returns it; otherwise (no server running here, or a client connected to a remote
 * server) {@link #get} returns null. The maps are not thread safe: call everything on the server
 * thread (C2S handlers and commands already run there), except {@link #addListener}.
 *
 * <p>Mutating methods send the change through {@link LuminaryPackets} to every player whose hello
 * matched and set a save flag; a light goes only to the players in its own dimension
 * ({@link LuminaryLight#getDimension}). The exceptions are noted on each: the "Quiet" load setters do
 * neither, the per-player light overrides go to that one player and are never saved, a flicker or
 * pulse tick ({@link #markAnimated}) is sent but sets no flag, and the solo id is only stored (the
 * caller sends it). While any flag is set, {@link net.luminary.LuminaryMod#onServerTick} writes the
 * changed files after 200 ticks (about ten seconds), and server stop always writes them. Only
 * lights marked persistent go into {@code lights.json}.
 *
 * <p>The public API's listeners live here too ({@link #addListener}): {@link #createLight} and
 * {@link #addLight} fire lightAdded, {@link #markUpdated} and {@link #markAnimated} fire
 * lightChanged, {@link #removeLight} fires lightRemoved and {@link #notifyLoaded} fires
 * lightsLoaded, all on the server thread. A listener that throws is logged and skipped.
 *
 * <p>Nothing here checks {@link LuminaryLight#isLocked}, so these methods change a locked light like
 * any other. The callers enforce the lock: commands, the editor's packets and the API refuse
 * single-light edits to a locked light, and group and scene bulk changes skip it.
 */
public class LightManager {

    private static LightManager instance;

    private final MinecraftServer server;
    private final Map<UUID, LuminaryLight> lights = new LinkedHashMap<>();
    private int nameCounter = 1;
    private boolean dirty = false;
    private float ambientOverride = 0f;
    private boolean ambientDirty = false;
    private float ppExposureBias = 0f;
    private float ppSaturation   = 1f;
    private float ppContrast     = 1f;
    private float ppBloom        = 1f;
    private boolean ppDirty = false;
    private UUID soloedLightId = null;

    private LightManager(MinecraftServer server) {
        this.server = server;
    }

    /** Creates an empty manager for a server that has just started, replacing any previous one.
     *  Called once from {@code LuminaryMod.onServerStarted}, before the saved lights are loaded. */
    public static void init(MinecraftServer server) {
        instance = new LightManager(server);
    }

    /** Drops the manager on server stop, after {@code LuminaryMod} has saved it; does not save. */
    public static void clear() {
        instance = null;
    }

    /** The running server's manager, or null when no server is running in this process. */
    public static LightManager get() {
        return instance;
    }

    // ---- API listeners (net.luminary.api.LuminaryLights.listen) ----

    private static final java.util.List<net.luminary.api.LuminaryLights.Listener> LISTENERS =
            new java.util.concurrent.CopyOnWriteArrayList<>();

    /**
     * Adds an API listener; closing the returned registration removes it. Safe from any thread, and
     * the callbacks run on the server thread. The list is static, so a listener outlives a server
     * stop and hears the next world too. A null listener is ignored.
     */
    public static net.luminary.api.LuminaryLights.Registration addListener(net.luminary.api.LuminaryLights.Listener l) {
        if (l != null) LISTENERS.add(l);
        return () -> LISTENERS.remove(l);
    }

    /** Runs one callback on every listener; a listener that throws is logged and skipped so an
     *  addon bug cannot take the server tick down with it. */
    private void fire(java.util.function.BiConsumer<net.luminary.api.LuminaryLights.Listener,
            net.luminary.api.LuminaryLights> call) {
        if (LISTENERS.isEmpty()) return;
        net.luminary.api.LuminaryLights api = net.luminary.api.LuminaryLights.get(server);
        if (api == null) return;
        for (net.luminary.api.LuminaryLights.Listener l : LISTENERS) {
            try {
                call.accept(l, api);
            } catch (Throwable t) {
                net.luminary.LuminaryMod.LOGGER.error("Luminary API listener threw", t);
            }
        }
    }

    private interface LightCall {
        void run(net.luminary.api.LuminaryLights.Listener l, net.luminary.api.LuminaryLights api,
                 net.luminary.api.LuminaryLights.LightHandle h);
    }

    private void fireLight(LuminaryLight light, LightCall call) {
        if (LISTENERS.isEmpty()) return;
        fire((l, api) -> api.light(light.getId()).ifPresent(h -> call.run(l, api, h)));
    }

    /** Display name for a player id: online name, else the name already on file, else the id. */
    public String playerNameFor(UUID playerId) {
        ServerPlayer p = server.getPlayerList().getPlayer(playerId);
        if (p != null) return p.getName().getString();
        PlayerPp pp = playerPp.get(playerId);
        return pp != null ? pp.name() : playerId.toString();
    }


    /** {@link #createLight(String, Vec3)} with the next free "lightN" name, in the overworld. */
    public LuminaryLight createLight(Vec3 position) {
        return createLight(nextName(), position, Level.OVERWORLD);
    }

    /** {@link #createLight(String, Vec3, ResourceKey)} with the next free "lightN" name. */
    public LuminaryLight createLight(Vec3 position, ResourceKey<Level> dimension) {
        return createLight(nextName(), position, dimension);
    }

    /** {@link #createLight(String, Vec3, ResourceKey)} in the overworld. */
    public LuminaryLight createLight(String name, Vec3 position) {
        return createLight(name, position, Level.OVERWORLD);
    }

    /**
     * Creates a light with default properties and a fresh id at {@code position} (world
     * coordinates) in {@code dimension}, the overworld when null. The name is used as given: callers
     * check for clashes. Marks lights dirty, sends the new light to the players in that dimension and
     * fires {@code lightAdded}. The dimension is set before the light is sent, so a caller that edits
     * the light afterwards still has it reach the right players. Server thread only.
     */
    public LuminaryLight createLight(String name, Vec3 position, ResourceKey<Level> dimension) {
        LuminaryLight light = new LuminaryLight(UUID.randomUUID(), name, position);
        light.setDimension(dimension);
        lights.put(light.getId(), light);
        dirty = true;
        LuminaryPackets.sendAddLight(server, light);
        fireLight(light, (l, api, h) -> l.lightAdded(api, h));
        return light;
    }

    /**
     * Adds a light built elsewhere (import, template, preset, API), replacing any light that has the
     * same id. The name is not checked for clashes. Marks lights dirty, sends it as an add to the
     * players in its dimension and fires {@code lightAdded}. A light that replaces one in another
     * dimension is dropped by the players of the old one. Server thread only.
     */
    public void addLight(LuminaryLight light) {
        LuminaryLight prev = lights.put(light.getId(), light);
        // The clients hold the old object's copy, in the level it was last sent in.
        if (prev != null && prev != light) light.setAnnouncedDimension(prev.getAnnouncedDimension());
        dirty = true;
        LuminaryPackets.sendAddLight(server, light);
        fireLight(light, (l, api, h) -> l.lightAdded(api, h));
    }

    /**
     * Deletes a light: marks lights dirty, tells every client to drop it, removes every player's
     * override of it (re-syncing those players) and fires {@code lightRemoved}. When it was the
     * soloed light the solo ends and every client is told, as a solo of a light that is gone would
     * show no light at all. The level a group saved for it to come back at is dropped. A light linked
     * to it, locked or not, loses the link and is synced, as a link to a light that is gone can only
     * mislead. Scenes that list the id are left as they are. The light goes into the trash
     * {@link #restoreLight} brings it back from. False, with nothing changed, when no light has that
     * id. Server thread only.
     */
    public boolean removeLight(UUID id) {
        LuminaryLight removed = lights.remove(id);
        if (removed == null) return false;
        keepDeleted(removed);
        dirty = true;
        LuminaryPackets.sendRemoveLight(server, id);
        if (id.equals(soloedLightId)) {
            soloedLightId = null;
            LuminaryPackets.sendSoloLight(server, null);
        }
        // Left behind, it would stay in groups.json for good and come back with an import of the same id.
        net.luminary.group.LightGroupManager groups = net.luminary.group.LightGroupManager.get();
        if (groups != null) groups.forgetSavedLevel(id);
        purgePlayerLightOverrides(java.util.Set.of(id));
        // Every light linked to it, not only its partner: a file from an older build can hold a link
        // that only goes one way. Collected first, as a listener may add or remove lights.
        List<LuminaryLight> unlinked = new ArrayList<>();
        for (LuminaryLight l : lights.values()) {
            if (id.equals(l.getLinkedLightId())) unlinked.add(l);
        }
        for (LuminaryLight l : unlinked) {
            l.setLinkedLightId(null);
            markUpdated(l);
        }
        fire((l, api) -> l.lightRemoved(api, id));
        return true;
    }

    /**
     * A deleted light {@link #restoreLight} can bring back: the light as {@code lights.json} keeps it
     * (timeline, scenes, link, rig, tags and the persistent flag included), and what that file leaves
     * out: whether its timeline was playing and the entity it tracked.
     */
    public record Deleted(UUID id, String name, com.google.gson.JsonObject saved, boolean timelinePlaying,
                          UUID tracked) {}

    /** How many deleted lights the trash keeps; past it the oldest goes. */
    public static final int TRASH_SIZE = 64;
    /** Lights deleted since the server started, newest first. In memory only. */
    private final ArrayDeque<Deleted> trash = new ArrayDeque<>();

    private void keepDeleted(LuminaryLight light) {
        com.google.gson.JsonObject saved;
        try {
            saved = LightSerializer.serialize(light);
        } catch (RuntimeException e) {
            net.luminary.LuminaryMod.LOGGER.warn("Luminary: light '{}' could not be kept for restore", light.getName(), e);
            return;
        }
        trash.removeIf(d -> d.id().equals(light.getId()));
        trash.addFirst(new Deleted(light.getId(), light.getName(), saved, light.isAnimSeqPlaying(),
                light.getTrackedEntityId()));
        while (trash.size() > TRASH_SIZE) trash.removeLast();
    }

    /** The lights deleted since the server started that can still be restored, newest first. */
    public List<Deleted> getDeleted() {
        return List.copyOf(trash);
    }

    /** The newest deleted light whose id (as text) or name matches {@code key}, ignoring case. */
    public Optional<Deleted> findDeleted(String key) {
        for (Deleted d : trash) {
            if (d.id().toString().equalsIgnoreCase(key) || d.name().equalsIgnoreCase(key)) return Optional.of(d);
        }
        return Optional.empty();
    }

    /**
     * Brings a deleted light back with the same id and everything it had, timeline included. A name
     * another light has now gives it a copy name ({@link #generateCopyName}). It rejoins the scenes that
     * still exist (one that dropped it in the meantime takes how it looks now as its look); the link
     * comes back only when the partner exists, has no other link and is not locked. A timeline that was
     * playing plays again, and a tracked entity is tracked again. The caller syncs the scenes when
     * {@link Restored#scenesChanged}. Null, with nothing changed, when a light with that id exists or
     * the saved copy can't be read. Server thread only.
     */
    public Restored restoreLight(Deleted d) {
        if (lights.containsKey(d.id())) return null;
        LuminaryLight light;
        try {
            light = LightSerializer.deserialize(d.saved().deepCopy());
        } catch (RuntimeException e) {
            net.luminary.LuminaryMod.LOGGER.warn("Luminary: deleted light '{}' could not be restored", d.name(), e);
            return null;
        }
        if (nameTaken(light.getName())) {
            String copy = generateCopyName(light.getName());
            light.setName(LightNames.isValid(copy) && !nameTaken(copy) ? copy : nextName());
        }
        LuminaryLight partner = light.getLinkedLightId() == null ? null : lights.get(light.getLinkedLightId());
        if (partner != null && (partner.getLinkedLightId() != null || partner.isLocked())) partner = null;
        if (partner == null) light.setLinkedLightId(null);
        if (d.timelinePlaying() && light.getAnimSequence() != null) light.startAnimSeq();
        if (d.tracked() != null) light.startTracking(d.tracked());
        trash.remove(d);
        lights.put(light.getId(), light);
        // Scenes: those still there keep it, or take it back; the ids of scenes that are gone go.
        boolean scenesChanged = false;
        net.luminary.scene.SceneManager sm = net.luminary.scene.SceneManager.get();
        for (UUID sceneId : new ArrayList<>(light.getSceneIds())) {
            net.luminary.scene.LuminaryScene scene = sm == null ? null : sm.findById(sceneId).orElse(null);
            if (scene == null) light.getSceneIds().remove(sceneId);
            else if (sm.addLight(scene, light.getId())) scenesChanged = true;
        }
        lights.remove(light.getId());
        addLight(light);
        if (partner != null) {
            partner.setLinkedLightId(light.getId());
            markUpdated(partner);
        }
        return new Restored(light, scenesChanged);
    }

    /** What {@link #restoreLight} brought back, and whether a scene took the light back into its list. */
    public record Restored(LuminaryLight light, boolean scenesChanged) {}

    /** Light ids whose lightChanged is on the stack right now. A listener that writes back to the
     *  light it was told about still gets that change synced and saved, but does not re-fire;
     *  otherwise a mirroring listener recurses until the stack runs out. */
    private final java.util.Set<UUID> firingChanged = new java.util.HashSet<>();

    /**
     * Call after changing a light in place: marks lights dirty, sends the light to every client and
     * fires {@code lightChanged}. Works the same for a locked light. {@link LightFalloffHandler}
     * calls it for each light its animations moved that tick, except a light only a flicker or pulse
     * moved, see {@link #markAnimated}. Server thread only.
     */
    public void markUpdated(LuminaryLight light) {
        dirty = true;
        sendAndFire(light);
    }

    /**
     * As {@link #markUpdated} without marking lights dirty, for a flicker or pulse tick: what
     * {@code lights.json} keeps of such a light (the effect and the base it swings around) does not
     * change from tick to tick, so a light that only flickers does not have the file rewritten every
     * ten seconds. A listener that changes the light from {@code lightChanged} still goes through
     * {@link #markUpdated}, so its change is saved. Server thread only.
     */
    void markAnimated(LuminaryLight light) {
        sendAndFire(light);
    }

    private void sendAndFire(LuminaryLight light) {
        LuminaryPackets.sendUpdateLight(server, light);
        if (LISTENERS.isEmpty() || !firingChanged.add(light.getId())) return;
        try {
            fireLight(light, (l, api, h) -> l.lightChanged(api, h));
        } finally {
            firingChanged.remove(light.getId());
        }
    }


    /** The light with this id, if any. */
    public Optional<LuminaryLight> getLight(UUID id) {
        return Optional.ofNullable(lights.get(id));
    }

    /** The light with this name, ignoring case; the first in list order if several share it. */
    public Optional<LuminaryLight> getLightByName(String name) {
        return lights.values().stream()
                .filter(l -> l.getName().equalsIgnoreCase(name))
                .findFirst();
    }

    /** Read-only live view of every light in creation order. Copy it before adding or removing
     *  lights while walking it. */
    public Collection<LuminaryLight> getAllLights() {
        return Collections.unmodifiableCollection(lights.values());
    }

    /** The lights in {@code dimension}, in creation order; a new list each call. */
    public List<LuminaryLight> lightsIn(ResourceKey<Level> dimension) {
        List<LuminaryLight> out = new ArrayList<>();
        for (LuminaryLight l : lights.values()) {
            if (l.getDimension().equals(dimension)) out.add(l);
        }
        return out;
    }

    /** How many lights each dimension holds, the overworld, the Nether and the End first, then the
     *  rest by id; a dimension with no lights is left out. A new map each call. */
    public Map<ResourceKey<Level>, Integer> countByDimension(Collection<LuminaryLight> of) {
        Map<ResourceKey<Level>, Integer> counts = new TreeMap<>(net.luminary.util.Dimensions.ORDER);
        for (LuminaryLight l : of) counts.merge(l.getDimension(), 1, Integer::sum);
        return counts;
    }


    /** Sends the light list of the level the player is in to that player, if their hello matched. */
    public void sendAllLightsTo(ServerPlayer player) {
        LuminaryPackets.sendSyncLights(player, lightsIn(player.level().dimension()));
    }


    /** The world's ambient light, 0 (off) to {@link #AMBIENT_MAX}. */
    public float getAmbientOverride() { return ambientOverride; }

    /** Highest ambient the world keeps, the command's limit. The patched Photon adds ambient straight
     *  to surfaces, where 1 lights the night about as brightly as a plain noon. A saved value also
     *  stays in the range an older Luminary can show: that one put ambient in the light volume, which
     *  overflowed not far above this. */
    public static final float AMBIENT_MAX = 4f;

    /**
     * Clamps an ambient value to 0 to {@link #AMBIENT_MAX}; not a number or infinity counts as off
     * (0). Ambient can only add light: the patched Photon ignores anything not above 0. A negative
     * value is not kept either, because an older Luminary opening the world would put it in the light
     * volume, where it turns the whole frame black. Safe from any thread.
     */
    public static float clampAmbient(float value) {
        if (!Float.isFinite(value) || value <= 0f) return 0f;
        return Math.min(value, AMBIENT_MAX);
    }

    /** Sets the world's ambient, clamped by {@link #clampAmbient}. Marks {@code config.json} dirty
     *  and broadcasts the clamped value. Server thread only. */
    public void setAmbientOverride(float value) {
        this.ambientOverride = clampAmbient(value);
        this.ambientDirty = true;
        LuminaryPackets.sendSyncAmbient(server, this.ambientOverride);
    }


    // Save flags, read and cleared by LuminaryMod's server tick: dirty covers lights.json, the
    // ambient flag (with the post-processing flag below) covers config.json.
    /** True while a light change waits to be written to {@code lights.json}. Server thread only. */
    public boolean isDirty() { return dirty; }
    /** For the server tick once it has written {@code lights.json}; writes nothing itself. */
    public void clearDirty() { dirty = false; }
    /** True while an ambient change waits to be written to {@code config.json}. Server thread only. */
    public boolean isAmbientDirty() { return ambientDirty; }
    /** For the server tick once it has written {@code config.json}; writes nothing itself. */
    public void clearAmbientDirty() { ambientDirty = false; }
    /** Load path: sets the clamped ambient without marking it dirty or syncing. */
    public void setAmbientOverrideQuiet(float value) { this.ambientOverride = clampAmbient(value); }


    // The global grade: exposure bias in stops (0 is neutral), saturation, contrast and bloom as
    // multipliers (1 is neutral). The soloed light id is null when nothing is soloed; it lives in
    // memory only, and setting it neither saves nor syncs (callers send LuminaryPackets.sendSoloLight).
    /** The global grade's exposure bias in stops; 0 is neutral. */
    public float getPpExposureBias() { return ppExposureBias; }
    /** The global grade's saturation multiplier; 1 is neutral. */
    public float getPpSaturation()   { return ppSaturation; }
    /** The global grade's contrast multiplier; 1 is neutral. */
    public float getPpContrast()     { return ppContrast; }
    /** The global grade's bloom multiplier; 1 is neutral. */
    public float getPpBloom()        { return ppBloom; }
    /** The id of the light shown alone, or null when nothing is soloed. Held in memory only. */
    public UUID getSoloedLightId()   { return soloedLightId; }
    /** Sets the soloed light, or clears it with null. Not saved, not marked dirty and not synced. */
    public void setSoloedLightId(UUID id) { this.soloedLightId = id; }

    /**
     * Sets the global grade everyone sees unless they have their own override. Values are stored as
     * given; the commands keep exposure bias within -10 to 10 and the rest within 0 to 10. Marks
     * {@code config.json} dirty and broadcasts the globals. Server thread only.
     */
    public void setPostProcess(float exposureBias, float saturation, float contrast, float bloom) {
        // A value that is not a number would be saved and sent to every player; nothing changes.
        if (!finite(exposureBias, saturation, contrast, bloom)) return;
        this.ppExposureBias = exposureBias;
        this.ppSaturation   = saturation;
        this.ppContrast     = contrast;
        this.ppBloom        = bloom;
        this.ppDirty = true;
        LuminaryPackets.sendSyncPostProcess(server, exposureBias, saturation, contrast, bloom);
    }

    /** True when every value is a real number (not NaN or infinite). */
    private static boolean finite(float... values) {
        for (float v : values) if (!Float.isFinite(v)) return false;
        return true;
    }

    /** Load path: sets the global grade without marking it dirty or syncing. */
    public void setPostProcessQuiet(float exposureBias, float saturation, float contrast, float bloom) {
        this.ppExposureBias = exposureBias;
        this.ppSaturation   = saturation;
        this.ppContrast     = contrast;
        this.ppBloom        = bloom;
    }

    // config.json save flag for the global grade and the per-player grade overrides, read and
    // cleared by LuminaryMod's server tick together with the ambient flag.
    /** True while a grade change waits to be written to {@code config.json}. Server thread only. */
    public boolean isPpDirty() { return ppDirty; }
    /** For the server tick once it has written {@code config.json}; writes nothing itself. */
    public void clearPpDirty() { ppDirty = false; }

    /** One player's post-processing override: that player gets these four values (same units as
     *  the global grade) instead of the globals; everyone else follows the globals. The name is
     *  captured when it is set so the editor and {@code /luminary pp list} can label offline
     *  entries. Saved in {@code config.json}. */
    public record PlayerPp(String name, float exposureBias, float saturation, float contrast, float bloom) {}

    private final java.util.Map<UUID, PlayerPp> playerPp = new java.util.LinkedHashMap<>();

    // One player's grade override (null when they follow the globals), and the whole table read-only.
    /** The player's own grade, or null when they follow the global one. */
    public PlayerPp getPlayerPp(UUID playerId) { return playerPp.get(playerId); }
    /** Read-only live view of every player's own grade, keyed by player id, offline players included. */
    public java.util.Map<UUID, PlayerPp> getAllPlayerPp() { return java.util.Collections.unmodifiableMap(playerPp); }

    /**
     * Gives one player, online or not, their own grade in place of the globals. Values are stored as
     * given (the commands use the same limits as the global grade). Marks {@code config.json} dirty
     * and sends the whole override table to every client; each client applies only its own entry.
     * Server thread only.
     */
    public void setPlayerPp(UUID playerId, String name, float exposureBias, float saturation, float contrast, float bloom) {
        if (!finite(exposureBias, saturation, contrast, bloom)) return;
        playerPp.put(playerId, new PlayerPp(name, exposureBias, saturation, contrast, bloom));
        this.ppDirty = true;   // rides the shared config file with the global pp values
        LuminaryPackets.sendSyncPlayerPostProcess(server);   // clients apply their own entry locally
    }

    /** Puts one player back on the global grade: marks {@code config.json} dirty and re-sends the
     *  override table. Does nothing if the player had no override. Server thread only. */
    public void clearPlayerPp(UUID playerId) {
        if (playerPp.remove(playerId) == null) return;
        this.ppDirty = true;
        LuminaryPackets.sendSyncPlayerPostProcess(server);   // that client falls back to the globals
    }

    /** Load path: stores one player's override without marking it dirty or syncing. */
    public void setPlayerPpQuiet(UUID playerId, PlayerPp pp) { playerPp.put(playerId, pp); }

    /** One player's view of one light: non-null colour (RGB, set together) and brightness fields
     *  replace the light's own for that player, null fields follow the light, and hidden hides it.
     *  Held in memory only, never saved: cutscene and command block setups re-apply their own
     *  state, and a stale per-player recolour surviving a restart surprises more than it helps. */
    public record PlayerLight(Float r, Float g, Float b, Float brightness, boolean hidden) {
        boolean isEmpty() { return r == null && brightness == null && !hidden; }
    }

    private final java.util.Map<UUID, java.util.Map<UUID, PlayerLight>> playerLights = new java.util.LinkedHashMap<>();

    /** The given player's per-light overrides keyed by light id, read-only (empty map if none). */
    public java.util.Map<UUID, PlayerLight> getPlayerLights(UUID playerId) {
        java.util.Map<UUID, PlayerLight> map = playerLights.get(playerId);
        return map != null ? java.util.Collections.unmodifiableMap(map) : java.util.Map.of();
    }

    /** Every player's per-light overrides, keyed by player id then light id. The outer map is
     *  read-only. */
    public java.util.Map<UUID, java.util.Map<UUID, PlayerLight>> getAllPlayerLights() {
        return java.util.Collections.unmodifiableMap(playerLights);
    }

    private void mutatePlayerLight(UUID playerId, UUID lightId,
                                   java.util.function.UnaryOperator<PlayerLight> change) {
        java.util.Map<UUID, PlayerLight> map =
                playerLights.computeIfAbsent(playerId, k -> new java.util.LinkedHashMap<>());
        PlayerLight cur = map.get(lightId);
        if (cur == null) cur = new PlayerLight(null, null, null, null, false);
        PlayerLight next = change.apply(cur);
        if (next.isEmpty()) map.remove(lightId); else map.put(lightId, next);
        if (map.isEmpty()) playerLights.remove(playerId);
        LuminaryPackets.sendPlayerLightsTo(server, playerId);
    }

    /**
     * Shows one light in this colour (RGB, stored as given) to one player only; the light itself is
     * untouched. Like the other per-player light calls: held in memory only, not saved, not marked
     * dirty, works on locked lights, and sends that player's override table to them now if they are
     * online (else when their hello next matches). The light id is not checked. Server thread only.
     */
    public void setPlayerLightColor(UUID playerId, UUID lightId, float r, float g, float b) {
        mutatePlayerLight(playerId, lightId, cur -> new PlayerLight(r, g, b, cur.brightness(), cur.hidden()));
    }

    /** Shows one light at this brightness to one player only; see {@link #setPlayerLightColor}. */
    public void setPlayerLightBrightness(UUID playerId, UUID lightId, float value) {
        mutatePlayerLight(playerId, lightId, cur -> new PlayerLight(cur.r(), cur.g(), cur.b(), value, cur.hidden()));
    }

    /** Hides or shows one light for one player only; see {@link #setPlayerLightColor}. An entry left
     *  with no colour, no brightness and not hidden is removed. */
    public void setPlayerLightHidden(UUID playerId, UUID lightId, boolean hidden) {
        mutatePlayerLight(playerId, lightId, cur -> new PlayerLight(cur.r(), cur.g(), cur.b(), cur.brightness(), hidden));
    }

    /** Removes one light's override for one player; true if something was removed. Re-syncs that
     *  player if online; nothing is saved. */
    public boolean clearPlayerLight(UUID playerId, UUID lightId) {
        java.util.Map<UUID, PlayerLight> map = playerLights.get(playerId);
        if (map == null || map.remove(lightId) == null) return false;
        if (map.isEmpty()) playerLights.remove(playerId);
        LuminaryPackets.sendPlayerLightsTo(server, playerId);
        return true;
    }

    /** Removes every light override for one player; true if the player had any. Re-syncs that
     *  player if online; nothing is saved. */
    public boolean clearPlayerLights(UUID playerId) {
        if (playerLights.remove(playerId) == null) return false;
        LuminaryPackets.sendPlayerLightsTo(server, playerId);
        return true;
    }

    /** Drops per-player overrides for lights that no longer exist and re-syncs the affected
     *  online players; otherwise a deleted light's overrides haunt the table all session
     *  (unlistable by name, re-sent on every rejoin, resurrected by a same-UUID re-import). */
    private void purgePlayerLightOverrides(java.util.Set<UUID> removedLightIds) {
        java.util.List<UUID> affected = new java.util.ArrayList<>();
        java.util.Iterator<java.util.Map.Entry<UUID, java.util.Map<UUID, PlayerLight>>> it =
                playerLights.entrySet().iterator();
        while (it.hasNext()) {
            java.util.Map.Entry<UUID, java.util.Map<UUID, PlayerLight>> e = it.next();
            if (e.getValue().keySet().removeAll(removedLightIds)) {
                affected.add(e.getKey());
                if (e.getValue().isEmpty()) it.remove();
            }
        }
        for (UUID playerId : affected) LuminaryPackets.sendPlayerLightsTo(server, playerId);
    }

    /**
     * Load path: replaces every light with {@code loaded} and moves the "lightN" counter past any
     * loaded "lightN" name. Does not mark dirty, broadcast or fire
     * listeners ({@link #notifyLoaded} follows once everything is loaded). Per-player overrides for
     * lights not in the list are dropped, and so is a link to a light not in the list, one the
     * partner doesn't return, or one from a light to itself. Called from
     * {@code LuminaryMod.onServerStarted}, server thread only.
     */
    public void setLights(List<LuminaryLight> loaded) {
        lights.clear();
        // A wholesale replacement invalidates overrides for any light id that did not survive it.
        java.util.Set<UUID> keep = new java.util.HashSet<>();
        for (LuminaryLight l : loaded) keep.add(l.getId());
        java.util.Set<UUID> gone = new java.util.HashSet<>();
        for (java.util.Map<UUID, PlayerLight> map : playerLights.values()) {
            for (UUID lightId : map.keySet()) if (!keep.contains(lightId)) gone.add(lightId);
        }
        if (!gone.isEmpty()) purgePlayerLightOverrides(gone);
        for (LuminaryLight l : loaded) {
            lights.put(l.getId(), l);
            // Players get a loaded light in its own level when they join, so that is where a later
            // move to another dimension has to take it away from.
            l.setAnnouncedDimension(l.getDimension());
            if (l.getName().startsWith("light")) {
                try {
                    int n = Integer.parseInt(l.getName().substring(5));
                    if (n >= nameCounter) nameCounter = n + 1;
                } catch (NumberFormatException ignored) {}
            }
        }
        // A file from an older build can hold a link to a deleted light, one that goes only one way, or
        // a light linked to itself. Each is cleared here; the next save writes the repaired links.
        for (LuminaryLight l : lights.values()) {
            UUID partnerId = l.getLinkedLightId();
            if (partnerId == null) continue;
            LuminaryLight partner = lights.get(partnerId);
            if (partnerId.equals(l.getId()) || partner == null || !l.getId().equals(partner.getLinkedLightId())) {
                l.setLinkedLightId(null);
            }
        }
    }

    /** Fires lightsLoaded. The server start sequence calls this after scenes, groups and config
     *  are in place, so a listener can read all of them. */
    public void notifyLoaded() {
        fire((l, api) -> l.lightsLoaded(api));
    }


    /** The next free "lightN" name (checked ignoring case), advancing the counter; the plain create
     *  path and the API builder both use it. */
    public String nextName() {
        String candidate;
        do {
            candidate = "light" + nameCounter++;
            final String check = candidate;
            if (lights.values().stream().noneMatch(l -> l.getName().equalsIgnoreCase(check))) {
                return candidate;
            }
        } while (true);
    }

    /** First unused "prefixN" name counting from 1 (proj1, proj2 and so on), checked ignoring case;
     *  used for projectors and other typed creates. */
    public String generateName(String prefix) {
        int n = 1;
        while (true) {
            String candidate = prefix + n++;
            final String check = candidate;
            if (lights.values().stream().noneMatch(l -> l.getName().equalsIgnoreCase(check))) {
                return candidate;
            }
        }
    }

    /** Copy name in the Blender style: a bare "beam" gives "beam.1" and "beam.1" gives "beam.2",
     *  one above the highest ".N" already used for that base (ignoring case). Counted in a long, and
     *  a name another light already has is skipped, so it never clashes, even when the highest
     *  number is as big as a long goes. Changes nothing. */
    public String generateCopyName(String source) {
        String base = source;
        int dot = source.lastIndexOf('.');
        if (dot > 0 && dot < source.length() - 1 && isDigits(source.substring(dot + 1))) {
            base = source.substring(0, dot);
        }
        long highest = 0;
        for (LuminaryLight l : lights.values()) {
            String n = l.getName();
            if (n.length() <= base.length() + 1
                    || !n.regionMatches(true, 0, base, 0, base.length())
                    || n.charAt(base.length()) != '.') continue;
            String suffix = n.substring(base.length() + 1);
            if (isDigits(suffix)) {
                try {
                    highest = Math.max(highest, Long.parseLong(suffix));
                } catch (NumberFormatException ignored) {   // a digit run too long for a long
                }
            }
        }
        // Past the largest long, start again from 1 and take the first free number.
        long n = highest < Long.MAX_VALUE ? highest + 1 : 1;
        while (nameTaken(base + "." + n)) n++;
        return base + "." + n;
    }

    /** True when a light has this name, ignoring case. */
    private boolean nameTaken(String name) {
        for (LuminaryLight l : lights.values()) {
            if (l.getName().equalsIgnoreCase(name)) return true;
        }
        return false;
    }

    private static boolean isDigits(String s) {
        return !s.isEmpty() && s.chars().allMatch(Character::isDigit);
    }
}
