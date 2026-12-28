package net.luminary.api;

import net.luminary.group.LightGroupManager;
import net.luminary.io.ImportExportManager;
import net.luminary.light.LightFalloffHandler;
import net.luminary.light.LightManager;
import net.luminary.light.LightNames;
import net.luminary.light.LuminaryLight;
import net.luminary.network.LuminaryPackets;
import net.luminary.palette.ColourPalette;
import net.luminary.palette.PaletteManager;
import net.luminary.preset.LightPreset;
import net.luminary.preset.PresetManager;
import net.luminary.scene.LuminaryScene;
import net.luminary.scene.SceneManager;
import net.minecraft.world.entity.Entity;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/**
 * Luminary's public API, version {@link #API_VERSION}: server-side control of the lights the editor
 * and the {@code /luminary} commands make, and of scenes, groups, palettes, presets, per-player
 * overrides, the ambient light and the global grade. Anything the editor or a command can change on
 * the server can be changed here.
 *
 * <p><b>Threads.</b> Get the API with {@link #get(MinecraftServer)}, and use it and every handle it
 * returns on the server thread only. {@link #listen} is the exception and is safe from any thread;
 * listener callbacks arrive on the server thread.
 *
 * <p><b>Sync and save.</b> Unless a member says otherwise, a change is sent at once to every
 * connected player whose Luminary version matches the server's (a player who joins later gets the
 * current state on joining); a light goes only to the players in its own dimension
 * ({@link LightHandle#dimension()}), and a player who changes dimension is sent that dimension's
 * lights. A change is saved under {@code world/luminary/} about ten seconds later
 * and again when the server stops. A light is saved only while it is persistent, which a new light
 * is. Not saved: per-player light overrides, the solo, a scene blend, entity tracking,
 * whether a timeline is playing, and fades, moves and turns still in progress (a brightness fade
 * lands on its target when the world loads).
 *
 * <p><b>Units.</b> Positions and sizes are in blocks, angles in degrees and durations in server
 * ticks (20 a second). Colours are r, g, b from 0 to 1. Brightness has no upper limit: 0 is dark,
 * and below 0 a light takes light away (an absorber). Where a member says a value is clamped,
 * anything outside the range is stored at the nearer end. Where it gives a command's range instead,
 * the value is stored as given and that range is the one that makes sense.
 *
 * <p><b>Names.</b> Light, scene, group and palette names are matched ignoring case. Preset and
 * exclusive set names are matched exactly. A new light, scene or group name must be one a command
 * can take as a single word: 1 to 64 letters, digits and {@code _ - . +}, with no spaces
 * ({@link net.luminary.light.LightNames}). A group name also can't be {@code none} in any case, or
 * {@code -}: those words take a light out of its group in the commands and the editor. A call given a
 * name these rules refuse throws IllegalArgumentException before anything changes, unless the member
 * says it returns false or ignores it instead.
 *
 * <p><b>Locked lights.</b> The lock keeps a light as it is. The API follows the same rule as the
 * editor and the commands:
 * <ul>
 * <li>A locked light refuses every single-light edit: each {@link LightHandle} setter, animation
 *     and timeline call returns the handle and changes nothing ({@link LightHandle#rename} returns
 *     false), and so do {@link PaletteHandle#applyTo} and {@link PresetHandle#applyTo}. Linking and
 *     unlinking also leave the lights alone when either one, or a partner whose link would be
 *     cleared, is locked.</li>
 * <li>Exempt: {@link LightHandle#locked(boolean)} itself, notes and tags, which only label the
 *     light. {@link LightHandle#duplicate()} and {@link LightHandle#remove()} work on a locked
 *     light, as the editor's Copy and Delete do. {@link SceneHandle#add}, {@link SceneHandle#remove},
 *     {@link SceneHandle#capture} and {@link GroupHandle#rename} change the scene or the group, not
 *     the light, and the
 *     {@link PlayerHandle} overrides change what one player sees, so they work on locked lights
 *     too.</li>
 * <li>A call that changes many lights at once leaves locked lights as they are: every
 *     {@link GroupHandle} change (toggle, brightness, colour, fades, flicker, pulse, stop), every
 *     scene change (activate, deactivate, crossfade and sequence steps), and {@link #importFrom} and
 *     {@link #importFromString} for a locked light whose id is in the file. Locked lights also
 *     don't count when {@link GroupHandle#toggle()} and {@link GroupHandle#isOn()} decide between
 *     on and off.</li>
 * </ul>
 *
 * <pre>
 * LuminaryLights api = LuminaryLights.get(server);
 * if (api != null) {
 *     LuminaryLights.LightHandle key = api.spot().name("key1").at(0, 80, 0)
 *             .color(1f, 0.8f, 0.6f).brightness(4f).radius(32f)
 *             .aim(0, -1, 0).cone(35f, 10f)
 *             .group("stage").persistent(true).tag("show", "act2")
 *             .create();
 *     key.pulse(1f, 0.3f, 40);
 *     key.sequence(true).key(0, 4f, 1f, 0f, 0f).key(100, 4f, 0f, 0f, 1f).apply().playSequence();
 *     api.scene("act2").ifPresent(s -> s.activate(20));
 * }
 *
 * // at mod init, before any server exists:
 * LuminaryLights.listen(new LuminaryLights.Listener() {
 *     public void lightChanged(LuminaryLights api, LuminaryLights.LightHandle l) { ... }
 * });
 * </pre>
 */
public interface LuminaryLights {

    /**
     * The API's version. It goes up when calls are added or change what they do. Nothing has been
     * renamed or removed, so code built against version 1 runs unchanged.
     *
     * <p>Luminary 0.18.5 and 0.18.6 report version 1. Luminary 0.19.0 reports version 3 and has the
     * changes of versions 2 and 3 below; no release reports version 2. Luminary 0.19.1 reports version 4.
     *
     * <p>Version 4 compared with version 3:
     * <ul>
     * <li>Changed: {@link LightHandle#headlamp()} also makes the offset turn with the entity. An offset
     *     fixed in the world is turned into the entity's own axes first, so the light doesn't move.
     *     {@link LightHandle#attachOffset(Vec3, boolean)} with false afterwards fixes it in the world
     *     again.</li>
     * </ul>
     *
     * <p>Version 3 compared with version 2:
     * <ul>
     * <li>Changed: a light belongs to the dimension it was made in. It is sent only to the players in
     *     that dimension, so it shows, casts shadows and draws its flare and dust there alone; before,
     *     every light showed at its coordinates in every dimension. Lights saved before this, and
     *     imports and scene templates that name no dimension, are in the overworld.</li>
     * <li>Added: {@link LightHandle#dimension()} and {@link LightHandle#dimension(ResourceKey)},
     *     {@link LightBuilder#dimension(ResourceKey)}, and {@link #lightsIn(ResourceKey)}.</li>
     * <li>Changed: {@link #create(Vec3)} and {@link #create(String, Vec3)} make the light in the
     *     overworld. {@link LightHandle#duplicate()} makes the copy in the source's dimension.</li>
     * <li>Changed: an attached light goes into the dimension its entity goes to, and a tracking light
     *     only aims at its entity while both are in the same dimension.</li>
     * <li>Unchanged: groups, scenes and links work by name and id across every dimension, so a group
     *     toggle reaches the group's lights in every dimension, and a scene's stored look leaves a
     *     light's dimension as it is.</li>
     * </ul>
     *
     * <p>Version 2 compared with version 1:
     * <ul>
     * <li>Added: per-light FX. {@link LightHandle#lensFlare(boolean)},
     *     {@link LightHandle#lensFlare(float, float, float, int)}, {@link LightHandle#dust(boolean)},
     *     {@link LightHandle#dust(float, float)}, {@link LightHandle#subsurface(boolean)} and
     *     {@link LightHandle#subsurface(float)}, and the same six on {@link LightBuilder}.
     *     {@link LightHandle#fx()} returns the light's settings as a {@link net.luminary.light.LightFx},
     *     which is now part of the API.</li>
     * <li>Added: {@link PresetHandle#rename(String)}, which renames a preset as
     *     {@code /luminary preset rename} does and keeps every value it holds.</li>
     * <li>Added: scene looks. A scene stores how each light looks when it is added, and
     *     {@link SceneHandle#capture()} and {@link SceneHandle#capture(LightHandle)} update that
     *     stored look.</li>
     * <li>Changed: {@link SceneHandle#deactivate()} turns the scene's lights off (version 1 only
     *     marked the scene inactive), and both deactivates remember each light's level and pause its
     *     flicker, pulse or timeline. {@link SceneHandle#activate()} brings each light back to the
     *     look the scene stores for it, with that look's level and flicker or pulse; a light with no
     *     stored look goes back to the level a deactivate remembered and resumes what was paused
     *     (version 1 faded each light up from 0 to its current level, and changed nothing with no
     *     fade). Locked lights are left alone, and so, on
     *     deactivate, are lights another active scene uses. {@link SceneHandle#crossfadeTo},
     *     {@link #nextCue()} and {@link #previousCue()} follow the same rules, and a sequence step now
     *     fades the other active scenes in the sequence out over the incoming scene's fade.</li>
     * <li>Changed: {@link GroupHandle#fadeOut(int)} remembers each light's level and pauses its
     *     animation, and {@link GroupHandle#fadeIn(int)} returns to that level (version 1 faded from
     *     0 to the light's current level).</li>
     * <li>Changed: {@link GroupHandle#isOn()} uses the same test as {@link GroupHandle#toggle()}:
     *     child groups count and locked lights don't. {@code toggle()} on a parent group with no
     *     lights of its own switches its child groups. {@link GroupHandle#flicker(float)} and
     *     {@link GroupHandle#pulse(float, int)} with amplitude 0 or less stop the animation instead of
     *     starting one, and {@link GroupHandle#brightness(float)} below 0 makes absorbers instead of
     *     turning the lights off.</li>
     * <li>Changed: {@link LightHandle#stopEffect()} also forgets a flicker or pulse that a group
     *     toggle or fade out paused, so it stays stopped.</li>
     * <li>Changed: {@link LightHandle#stopEffect()}, {@link GroupHandle#flicker(float)},
     *     {@link GroupHandle#pulse(float, int)} and {@link GroupHandle#stopEffect()} keep each
     *     light's waveform, phase and ease; version 1 put them back to sine, 0 and linear. A group
     *     toggle or a {@link GroupHandle#brightness(float)} of 0 keeps them too while the light is
     *     dark.</li>
     * <li>Changed: {@link LightHandle#waveform}, {@link LightHandle#phaseOffset(float)} and
     *     {@link LightHandle#ease} also reach a flicker or pulse that a group toggle, a fade out or a
     *     scene deactivate paused, so the value is still there when it resumes; version 1 changed only
     *     the idle light, and the paused effect brought its old values back. A NaN phase changes
     *     nothing.</li>
     * <li>Changed: {@link #importFrom} and {@link #importFromString} replace a light whose id is
     *     already in the world in place, keeping its name, instead of adding a renamed copy.</li>
     * <li>Changed: {@link #ambient(float)} is clamped to 0..4. Presets save and apply glass tint.</li>
     * <li>Changed: {@link #savePreset} and {@link PresetHandle#applyTo} also save and apply the gobo,
     *     and a preset takes the light's base colour and brightness, never a frame of a flicker,
     *     pulse or timeline. {@link LightHandle#color}, {@link GroupHandle#color} and
     *     {@link PaletteHandle#applyTo} while a timeline plays set the light's own colour, which shows
     *     when the timeline is stopped; version 1 set a colour the timeline's next frame replaced. {@link LightHandle#playSequence()} keeps the light's own brightness and
     *     colour and {@link LightHandle#stopSequence()} puts them back; version 1 left the light on
     *     the frame it stopped at.</li>
     * <li>Added: {@link LightHandle#moveTo(Vec3, int, Ease)}, an eased move, and
     *     {@link #blendWeights()}, the blend in effect.</li>
     * <li>Changed: a locked light refuses every {@link LightHandle} change, timeline, link and
     *     unlink, and {@link PaletteHandle#applyTo}; version 1 changed it. {@link #importFrom} and
     *     {@link #importFromString} leave a locked light as it is. See Locked lights above.</li>
     * <li>Changed: {@link LightHandle#fadeTo(float, int)} and
     *     {@link LightHandle#fadeTo(float, int, Ease)} to any level but 0 keep a running flicker or
     *     pulse, which carries on around the new level once the fade lands; version 1 ended it. A
     *     fade to 0 still ends it. Below 0 the flicker or pulse swings around the absorber's level,
     *     never above 0, where version 1 played it around 1.</li>
     * <li>Changed: a {@link #blend} is also sent to players who join while it is on.</li>
     * <li>Changed: {@link LightHandle#group(String)}, {@link LightBuilder#group(String)},
     *     {@link GroupHandle#rename(String)}, {@link GroupHandle#parent(String)},
     *     {@link GroupHandle#tint(float, float, float)} and {@link #addToExclusiveSet}
     *     throw IllegalArgumentException for a group named {@code none} (any case) or {@code -}, which
     *     version 1 made into a group. A light saved in such a group loads with no group.</li>
     * <li>Changed: new light, scene and group names must be ones a command can type (see Names
     *     above). A null position or scene name throws IllegalArgumentException instead of being
     *     stored. {@link LightHandle#cameraRelative(boolean)} true leaves a light attached to an
     *     entity as it is. {@link LightHandle#spot} and {@link LightBuilder#cone} keep the inner cone
     *     within the clamped outer one. {@link SceneHandle#delete()} also takes the scene off its
     *     lights' scene lists.</li>
     * <li>Changed: {@link SequenceBuilder#key} ignores a key whose brightness or colour is NaN or
     *     infinite, and {@link SequenceBuilder#pos} and {@link SequenceBuilder#dir} given such a part
     *     leave the key as it was, as the server refuses those values from the editor's timeline.</li>
     * <li>Changed: the sequence ({@link #cues()}) and the scene it last stepped to
     *     ({@link #cueIndex()}) are saved with the scenes and come back when the world loads; version 1
     *     lost them on a restart.</li>
     * </ul>
     */
    int API_VERSION = 4;

    /**
     * The API for a running server, or null before the world has loaded, after the server has
     * stopped, or for a null server. Server thread only. The object is cheap: get it when needed
     * rather than keeping it past a server stop.
     */
    static LuminaryLights get(MinecraftServer server) {
        LightManager m = LightManager.get();
        return m == null || server == null ? null : new Impl(server, m);
    }

    // ---- events ----

    /**
     * Light lifecycle callbacks, registered with {@link #listen}. Every method has an empty default;
     * override what you need. Calls arrive on the server thread, for changes from any source: the
     * API, commands, the editor and animation. A listener that throws is logged and skipped.
     */
    interface Listener {
        /** A light was added: created, duplicated, imported (once per light) or made from a scene
         *  template. */
        default void lightAdded(LuminaryLights api, LightHandle light) {}

        /** Any server-side change to the light, animation ticks included (a flickering light fires
         *  this twenty times a second). Changing the same light from inside this callback is synced
         *  and saved but does not fire it again. */
        default void lightChanged(LuminaryLights api, LightHandle light) {}

        /** The light with this id was removed and can no longer be looked up. */
        default void lightRemoved(LuminaryLights api, UUID id) {}

        /** The whole list was loaded from disk at world start, after scenes, groups and config.
         *  Re-scan here. An import does not fire this: it adds lights one at a time and each
         *  one fires {@link #lightAdded}. */
        default void lightsLoaded(LuminaryLights api) {}
    }

    /** Returned by {@link #listen}. A listener stays registered across server stops, and hears
     *  the next world too, until it is unregistered. */
    interface Registration extends AutoCloseable {
        /** Stops the calls. Calling it again does nothing. Safe from any thread. */
        void unregister();

        /** Same as {@link #unregister()}, for try-with-resources. */
        @Override
        default void close() {
            unregister();
        }
    }

    /** Registers a listener for every server this game process runs, now and later; call once at
     *  mod init. Safe from any thread. A null listener is ignored. */
    static Registration listen(Listener listener) {
        return LightManager.addListener(listener);
    }

    // ---- lights ----
    /** Creates a default point light at {@code position} (world coordinates) in the overworld, named
     *  with the next free {@code lightN}: white, brightness 1, radius 16, persistent. Fires
     *  {@link Listener#lightAdded}. Throws IllegalArgumentException for a null position. For another
     *  dimension, use a builder with {@link LightBuilder#dimension(ResourceKey)}. */
    LightHandle create(Vec3 position);
    /** As {@link #create(Vec3)} with a name, in the overworld. Throws IllegalArgumentException if
     *  another light has the name (ignoring case) or it is not a valid name (see Names above); null or
     *  empty takes the next {@code lightN}. */
    LightHandle create(String name, Vec3 position);

    /** Starts a point light; nothing exists until {@link LightBuilder#create()}. */
    LightBuilder point();
    /** Starts a spotlight aimed straight down, with a 45 degree cone and no inner cone. */
    LightBuilder spot();
    /** Starts a rectangular area light, 2 by 2 blocks. */
    LightBuilder area();

    /** The light with this name, ignoring case. */
    Optional<LightHandle> light(String name);
    /** The light with this id. */
    Optional<LightHandle> light(UUID id);
    /** Handles to every light, in creation order; a new list each call. */
    List<LightHandle> lights();
    /** Handles to the lights in {@code dimension} ({@code Level.OVERWORLD}, {@code Level.NETHER} and
     *  so on), in creation order; a new list each call, empty for null. Added in version 3. */
    List<LightHandle> lightsIn(ResourceKey<Level> dimension);
    /** Every light carrying the tag {@code key} (any value). */
    List<LightHandle> lightsTagged(String key);

    // ---- scenes ----
    /** Creates an empty, inactive scene. Throws IllegalArgumentException if the name is null or not
     *  a valid name (see Names above), or a scene of that name exists (ignoring case). */
    SceneHandle createScene(String name);
    /** The scene with this name, ignoring case. */
    Optional<SceneHandle> scene(String name);
    /** Every scene. */
    List<SceneHandle> scenes();

    // ---- groups ----
    /** A handle for a group name, which lights match ignoring case (see {@link GroupHandle}); valid
     *  whether or not any light currently uses it. The name must not be null. */
    GroupHandle group(String name);
    /** Every group name at least one light uses, spelt as the lights spell it. A parent group with
     *  no lights of its own is not listed. */
    List<String> groups();

    // ---- players ----
    /** Per-player overrides for one player, online or not. The id is not checked, so it can be a
     *  player who has never joined, but it must not be null. */
    PlayerHandle player(UUID playerId);

    // ---- globals ----
    /** The ambient light a patched pack puts on surfaces, 0 (off) to 4. It needs no light in
     *  the world, and absorbers take it away inside their radius. */
    float ambient();
    /** Sets the ambient light, clamped to 0..4; NaN or infinity turns it off. Saved in
     *  {@code world/luminary/config.json}. */
    LuminaryLights ambient(float value);
    /** The global grade everyone without a per-player override sees. */
    PostProcess postProcess();
    /** Sets the global grade, which a patched Photon, Complementary, BSL, Super Duper Vanilla, Solas,
     *  Bliss, MakeUp or Mellow applies: exposure bias in stops (0 is neutral), saturation, contrast and bloom as
     *  multipliers (1 is neutral). Not clamped; the commands take exposure -10 to 10 and the others
     *  0 to 10. A value that is NaN or infinite makes the call change nothing. Saved in
     *  {@code world/luminary/config.json}. */
    LuminaryLights postProcess(float exposure, float saturation, float contrast, float bloom);

    // ---- files ----
    /** Writes every light, persistent or not (with its group name, animation and tags), and every
     *  scene to {@code world/luminary/exports/<filename>.json}, replacing a file of that name.
     *  Group tints, parents and exclusive sets, palettes and presets are not part of the file. A
     *  trailing {@code .json} is optional, and any character other than letters, digits, {@code _}
     *  and {@code -} becomes {@code _}. False if the file could not be written. */
    boolean exportTo(String filename);
    /** Merges {@code world/luminary/exports/<filename>.json} (named as for {@link #exportTo}) into
     *  the current setup: a light whose id is already in the world replaces that light in place and
     *  keeps its name, unless that light is locked, which is kept as it is; any other light is added, renamed {@code name_imported_N} only if a different
     *  light already has its name. Each fires {@link Listener#lightAdded}. A scene is added unless a
     *  scene of that name exists, which is kept as it is; each of its lights gets the look the file
     *  stores for it, or where the file has none, the look the light has once imported. False if the
     *  file is missing or unreadable. A light or scene in the file that can't be read makes the import
     *  return false with nothing changed.
     *  A handle to a replaced light goes stale: get a new one with {@link #light(UUID)}. */
    boolean importFrom(String filename);

    // ---- solo ----
    /** Only this light renders, for every player, until {@link #clearSolo()}; late joiners get it on
     *  join. Same as {@code /luminary light solo}. Not saved. A null or removed light is ignored.
     *  (The editor's Solo checkbox is a different thing: it is per-viewer and sends nothing to the
     *  server.) */
    LuminaryLights solo(LightHandle light);
    /** Ends the solo for every player. Same as {@code /luminary light unsolo}. */
    LuminaryLights clearSolo();
    /** The soloed light's id, if any. Removing that light ends the solo for every player. */
    Optional<UUID> soloed();

    // ---- strings ----
    /** The whole setup (lights and scenes) as one Base64 string, the same form as
     *  {@code /luminary export clipboard}. */
    String exportToString();
    /** Merges a string from {@link #exportToString()} or the clipboard export by the same rules as
     *  {@link #importFrom}. False if the string is null, blank or not an export. */
    boolean importFromString(String data);

    // ---- scene templates ----
    /** Imports {@code world/luminary/exports/<filename>.lscene.json} (a trailing {@code .json} or
     *  {@code .lscene.json} is optional) as a new scene with fresh copies of its lights: new ids,
     *  persistent, renamed {@code name_imported_2}, {@code _3} and so on where the name is taken.
     *  The scene keeps the file's name, with {@code _2}, {@code _3} and so on if that is taken, the
     *  file's fade and time trigger, and the looks the file stores for its lights. Each light fires
     *  {@link Listener#lightAdded}. Empty if the file is missing or unreadable. */
    Optional<SceneHandle> importSceneTemplate(String filename);
    /** As {@link #importSceneTemplate(String)}, naming the scene {@code asName} (trimmed) instead;
     *  null or blank uses the file's name. Empty, with nothing made, for a name that is not valid
     *  (see Names on {@link LuminaryLights}). */
    Optional<SceneHandle> importSceneTemplate(String filename, String asName);

    // ---- scene blend and sequence ----
    /** Mixes two scenes for every player, as {@code /luminary scene blend} does: each light in
     *  either scene is drawn at its brightness times its scene's weight (the higher weight for a
     *  light in both); other lights are untouched, and the lights themselves don't change. Weights
     *  are clamped to 0..1 and NaN counts as 0. Replaces any earlier blend. A player who joins
     *  while it is on is sent it too. Not saved. A null or deleted scene makes the call do nothing. */
    LuminaryLights blend(SceneHandle a, float weightA, SceneHandle b, float weightB);
    /** Ends the blend for every player. */
    LuminaryLights clearBlend();
    /** The per-light weights of the blend in effect, as every player has them and a player joining
     *  now is sent them, as {@code /luminary scene blend} on its own shows; empty with no blend. */
    Map<UUID, Float> blendWeights();
    /** The sequence ({@code /luminary scene sequence}): scenes stepped through one at a time, in
     *  order. Each scene in it is a cue, which these methods are named for. Saved with the scenes;
     *  not sent to clients. */
    List<SceneHandle> cues();
    /** Index in {@link #cues()} of the scene the sequence last stepped to, or -1 before the first
     *  step. Saved with the sequence. */
    int cueIndex();
    /** Adds a scene to the end of the sequence. A null or deleted scene, or one already in it, is
     *  ignored. */
    LuminaryLights addCue(SceneHandle scene);
    /** Takes a scene out of the sequence; the next step still goes to the same neighbour. */
    LuminaryLights removeCue(SceneHandle scene);
    /** Steps to the next scene in the sequence, back to the first after the last: the other active
     *  scenes in the sequence are deactivated over the incoming scene's own fade and it is activated
     *  with it. Empty if the sequence is empty. */
    Optional<SceneHandle> nextCue();
    /** As {@link #nextCue()}, stepping back. */
    Optional<SceneHandle> previousCue();
    /** Empties the sequence; the scenes stay as they are. */
    LuminaryLights clearCues();

    // ---- exclusive sets ----
    /** Set name to member groups, as a copy. Turning one member on with {@link GroupHandle#toggle()}
     *  turns the others off. */
    Map<String, List<String>> exclusiveSets();
    /** Creates an empty set; false if a set of that exact name exists. Throws
     *  IllegalArgumentException if the name is null or blank. */
    boolean createExclusiveSet(String setName);
    /** Deletes a set; false if there is no such set. */
    boolean deleteExclusiveSet(String setName);
    /** Adds a group to a set, creating the set if needed. Throws IllegalArgumentException if either
     *  name is null or blank. The group name is stored as given; one that differs only in case from
     *  a member is added again. */
    LuminaryLights addToExclusiveSet(String setName, String group);
    /** Takes a group (matched ignoring case) out of a set. Null names are ignored. */
    LuminaryLights removeFromExclusiveSet(String setName, String group);

    // ---- palettes ----
    /** Creates an empty palette, kept on the server in {@code world/luminary/palettes.json} and not
     *  sent to clients. Throws IllegalArgumentException if the name is null or blank, or a palette of
     *  that name (ignoring case) exists. */
    PaletteHandle createPalette(String name);
    /** The palette with this name, ignoring case. */
    Optional<PaletteHandle> palette(String name);
    /** Every palette, the built-in Cinematic and Neon ones included. */
    List<PaletteHandle> palettes();

    // ---- presets ----
    /** Saves the light's look under a name (trimmed, case sensitive), replacing a preset of that
     *  name, and syncs the list to every editor: type, colour, brightness, radius, aim, cone,
     *  falloff, Bright R/G/B, surface, fog and absolute multipliers, area size, roll, glass tint and
     *  gobo. The colour and brightness are the light's base settings, the level and colour it is
     *  set to, never a frame of a flicker, pulse or timeline. Saved in {@code world/luminary/presets.json}. Throws IllegalArgumentException if the name is
     *  blank or the light no longer exists. */
    PresetHandle savePreset(String name, LightHandle from);
    /** The preset with exactly this name. */
    Optional<PresetHandle> preset(String name);
    /** Every preset. */
    List<PresetHandle> presets();

    // ---- who has overrides ----
    /** Players with their own grade. */
    List<UUID> playersWithPostProcess();
    /** Players with at least one per-light override. */
    List<UUID> playersWithLightOverrides();

    /** Light kinds. */
    enum Type {
        /** Shines every way from one point. */
        POINT,
        /** A cone along the light's aim; the editor and commands call it directional. */
        SPOT,
        /** A rectangle with a parallel beam. */
        AREA
    }

    /** Which shadows one light casts. A new light casts none. */
    enum Shadows {
        /** No shadows. */
        NONE,
        /** Shadows of players, mobs and other entities. */
        ENTITIES,
        /** Shadows of blocks. */
        BLOCKS,
        /** Entity and block shadows. */
        BOTH
    }

    /** Interpolation curves for fades, timed turns and keyframes. */
    enum Ease {
        /** Steady from start to end. */
        LINEAR,
        /** Starts slow. */
        EASE_IN,
        /** Ends slow. */
        EASE_OUT,
        /** Slow at both ends. */
        EASE_IN_OUT
    }

    /** What a light's brightness is doing right now. A playing timeline shows in
     *  {@link LightHandle#sequencePlaying()} instead. */
    enum Effect {
        /** Steady. */
        NONE,
        /** A flicker is running. */
        FLICKER,
        /** A pulse is running. */
        PULSE,
        /** A brightness fade is running. */
        FADING
    }

    /**
     * The four values of a grade, global or per player.
     *
     * @param exposure   exposure bias in stops, 0 is neutral
     * @param saturation saturation multiplier, 1 is neutral
     * @param contrast   contrast multiplier, 1 is neutral
     * @param bloom      bloom multiplier, 1 is neutral
     */
    record PostProcess(float exposure, float saturation, float contrast, float bloom) {}

    /** Pulse waveforms. */
    enum Waveform {
        /** A smooth wave. */
        SINE,
        /** High for half the period, low for the other half. */
        SQUARE,
        /** Rises steadily, then drops. */
        SAWTOOTH,
        /** Rises steadily, then falls steadily. */
        TRIANGLE,
        /** A new random level every tick. */
        RANDOM_STEP
    }

    /** How an attached light aims. */
    enum AttachMode {
        /** Keeps its own aim. */
        FIXED,
        /** Keeps its bearing relative to the entity's facing, turning with it. */
        RELATIVE,
        /** Follows where the entity looks. */
        HEADLAMP
    }

    /**
     * One player's override of one light. A null field follows the light.
     *
     * @param r          red the player sees, 0..1, or null; r, g and b are set together
     * @param g          green, or null
     * @param b          blue, or null
     * @param brightness brightness the player sees, or null
     * @param hidden     true when the light is gone for this player
     */
    record LightOverride(Float r, Float g, Float b, Float brightness, boolean hidden) {}

    /**
     * A live handle to one light. Setters apply at once, sync to clients, save with the light and
     * return this for chaining. On a locked light every setter, animation and timeline call returns
     * this and changes nothing, except {@link #locked(boolean)}, notes and tags (see Locked lights on
     * {@link LuminaryLights}). Server thread only. The handle holds the light it was made from:
     * if an import replaces the light (same id), get a fresh handle with
     * {@link LuminaryLights#light(UUID)}.
     */
    interface LightHandle {
        /** The light's id, fixed for its life and the key in every save file. */
        UUID id();
        /** The light's name, unique ignoring case. */
        String name();
        /** False once the light has been removed. Setters then change nothing anyone sees, and
         *  getters return the light's last values. */
        boolean exists();
        /** World position in blocks. For a camera-relative light it is an offset from each
         *  player's camera; for an attached light the rig moves it every tick. */
        Vec3 position();
        /** The dimension the light belongs to; only players there see it. Never null. Added in
         *  version 3. */
        ResourceKey<Level> dimension();
        /** The light's kind. */
        Type type();
        /** Colour as {r, g, b}, normally 0..1, as it is this tick: a playing timeline's colour while
         *  one plays. A copy. */
        float[] color();
        /** Brightness now, including where a flicker, pulse, fade or timeline has it this tick. */
        float brightness();
        /** Reach in blocks. */
        float radius();
        /** Falloff hardness, 0..1. */
        float hardness();
        /** Group name, or null for none. */
        String group();
        /** True when the light is saved with the world. */
        boolean persistent();
        /** Aim as a unit vector, used by spotlights and area lights. */
        Vec3 direction();
        /** Outer cone angle in degrees, 1 to 179. */
        float coneAngle();
        /** Inner cone angle in degrees, 0 up to the outer angle. */
        float innerAngle();
        /** True when locked; see the locked-light rule on {@link LuminaryLights}. */
        boolean locked();
        /** Production notes, never null. */
        String notes();
        /** Which shadows the light casts. */
        Shadows shadows();
        /** Block-shadow scan radius in blocks, 0 to 64. */
        float shadowRange();
        /** Stained-glass filter strength, 0.01 to 3. */
        float glassTint();
        /** Built-in projector pattern, 0 to 3, or -1 for none. A custom gobo shows instead when
         *  {@link #goboName()} is set. */
        int goboIndex();
        /** Custom projector image file name, or empty for none. */
        String goboName();
        /** What the brightness is doing right now. */
        Effect effect();
        /** True while a timeline is playing. */
        boolean sequencePlaying();
        /** The entity the light rides, if attached. */
        Optional<UUID> attachedEntity();
        /** The entity the light aims at, if tracking. */
        Optional<UUID> trackedEntity();
        /** The light this one is linked with, if any. */
        Optional<UUID> linkedLight();
        /** Read-only live view of this light's addon tags. */
        Map<String, String> tags();
        /** One tag's value, or null if it is not set. */
        String tag(String key);

        /** Moves the light (world blocks, or the camera offset for a camera-relative light). A
         *  running {@link #moveTo}, a timeline position track or an attachment sets the position
         *  again on the next tick. Throws IllegalArgumentException for null. */
        LightHandle position(Vec3 pos);
        /** Moves the light to another dimension at the same position, as
         *  {@code /luminary light setdimension} does: the players there get it and the players in the
         *  old one drop it. The dimension need not exist on this server, but the light reaches no one
         *  until it does. A light attached to an entity goes wherever the entity goes, so this leaves
         *  it as it is, as it does a locked light. Fires {@link Listener#lightChanged}. Throws
         *  IllegalArgumentException for null. Added in version 3. */
        LightHandle dimension(ResourceKey<Level> dimension);
        /** Renames the light. False, with nothing changed, if the light is locked or the name is null,
         *  not a valid name (see Names on {@link LuminaryLights}) or used by another light (ignoring
         *  case). A new name that only changes the case is fine. */
        boolean rename(String newName);
        /** Sets the light's own colour, normally 0..1 per channel (not clamped). While a timeline
         *  plays it keeps showing the timeline's colours, and this one shows when the timeline is
         *  stopped. */
        LightHandle color(float r, float g, float b);
        /** Sets the brightness: any value, below 0 an absorber. This is a raw set: it sets the level
         *  and nothing else, so 0 does not park a running flicker or pulse here.
         *  {@code /luminary light setbrightness} is different: it moves a running flicker or pulse to
         *  the new level (around the absorber's level below 0), parks a flicker, pulse or timeline at
         *  exactly 0 and brings it back at any other level; this call does none of that. A running flicker, pulse or fade, or a playing timeline, sets the
         *  brightness again on the next tick: start the flicker or pulse with the new base, or call
         *  {@link #stopEffect()} first. */
        LightHandle brightness(float value);
        /** Gain on each colour channel (the editor's Bright R, G and B), 1 is neutral. Each is at
         *  least 0; the command takes 0 to 10. */
        LightHandle colorBrightness(float r, float g, float b);
        /** Reach in blocks, at least 0; the command takes 0 to 256. */
        LightHandle radius(float blocks);
        /** How quickly the light falls off toward its edge, clamped to 0..1. It shapes the
         *  recommended falloff (curve and spread together); the custom falloff ignores it. */
        LightHandle hardness(float value);
        /** Switches to the custom falloff with this curve exponent, at least 0.1; the command takes
         *  0.1 to 10. */
        LightHandle falloffExponent(float exponent);
        /** Back to the recommended falloff, which {@link #hardness(float)} shapes. */
        LightHandle falloffRecommended();
        /** How far the light's seed points spread inside the light volume, in blocks (0 is a single
         *  point). At least 0; the command takes 0 to 32. Only the custom falloff uses it. */
        LightHandle seedSpread(float value);
        /** Multiplier on the light that reaches surfaces (the editor's Surface Mul); 0 leaves only
         *  the light in fog. At least 0; the command takes 0 to 10. */
        LightHandle surfaceMul(float value);
        /** Multiplier on the light in volumetric fog. At least 0; the command takes 0 to 10. */
        LightHandle fogMul(float value);
        /** The editor's Absolute, clamped to 0..1: 0 is the normal fade with distance, 1 keeps the
         *  same brightness out to the radius. */
        LightHandle absoluteMul(float value);
        /** Turns the light's lens flare on or off; off by default. Shows with or without shaders. */
        LightHandle lensFlare(boolean on);
        /** Flare size, sideways stretch and up-and-down stretch (each clamped to 0.1..64) and number
         *  of rays (clamped to 0..128). NaN or infinity keeps the current value. The editor's sliders
         *  stop at 4, 8, 8 and 16. Does not turn the flare on. */
        LightHandle lensFlare(float scale, float length, float width, int rays);
        /** Turns dust motes in the air the light reaches on or off; off by default. Shows with or
         *  without shaders and follows each player's Particles setting. */
        LightHandle dust(boolean on);
        /** Mote density (clamped to 0.1..64) and size (clamped to 0.25..16). NaN or infinity keeps
         *  the current value. The editor's sliders stop at 4. Does not turn dust on. */
        LightHandle dust(float density, float size);
        /** Turns light through thin surfaces such as leaves on or off; off by default. Shows only
         *  with a patched Photon that has its Hardcoded SSS option on, or a patched Complementary, BSL,
         *  Super Duper Vanilla, Solas, Bliss, MakeUp or Mellow. */
        LightHandle subsurface(boolean on);
        /** Subsurface strength, clamped to 0..64. NaN or infinity keeps the current value. The
         *  editor's slider stops at 4. Does not turn subsurface on. */
        LightHandle subsurface(float amount);

        /** Makes it a point light. Aim, cone and area size are kept. */
        LightHandle pointLight();
        /** Makes it a rectangular area light (parallel beam) of width by height blocks, each at
         *  least 0, rolled {@code rollDeg} degrees. */
        LightHandle areaLight(float width, float height, float rollDeg);
        /** Makes it a spotlight aimed along {@code direction}, with the outer cone clamped to 1..179
         *  degrees and the inner cone 0 up to the clamped outer one. A null or zero direction (shorter
         *  than 0.0001) keeps the current aim. */
        LightHandle spot(Vec3 direction, float coneAngleDeg, float innerAngleDeg);
        /** Aims the light (normalised). Null or zero (shorter than 0.0001) is ignored. On a light
         *  attached in relative or headlamp mode the rig sets the aim again every tick: call
         *  {@link #attachRelative()} after this to keep the new aim relative to the entity. */
        LightHandle direction(Vec3 direction);
        /** Outer cone, clamped to 1..179. The inner cone is not changed. */
        LightHandle coneAngle(float degrees);
        /** Inner cone, 0 up to the outer cone. */
        LightHandle innerAngle(float degrees);
        /** The light follows each player's camera, its position read as an offset from the camera
         *  (for first-person rigs). Unlike the editor's box this does not convert the stored
         *  position, so set the position after it. True is ignored on a light attached to an entity,
         *  which sets a world position every tick: detach it first. */
        LightHandle cameraRelative(boolean value);

        /** Puts the light in a group, or in none with null or empty. A light has one group. Throws
         *  IllegalArgumentException for a name that is not valid (see Names on
         *  {@link LuminaryLights}). */
        LightHandle group(String groupOrNull);
        /** False: the light is not saved and is gone after a restart. */
        LightHandle persistent(boolean persistent);
        /** Locks or unlocks the light; see the locked-light rule on {@link LuminaryLights}. */
        LightHandle locked(boolean locked);
        /** Production notes; null clears them. */
        LightHandle notes(String notes);
        /** Links two lights, first unlinking each from any other. The editor mirrors property edits
         *  between linked lights; API calls and commands change only the light they name. Ignored for
         *  null, a removed light or this light itself, and when either light, or a partner whose link
         *  would be cleared, is locked. */
        LightHandle linkTo(LightHandle other);
        /** Unlinks this light and its partner. Ignored when either of them is locked. */
        LightHandle unlink();

        /** Projects a built-in pattern: 0 blinds, 1 window, 2 leaves, 3 dots, or -1 for none.
         *  Clears any custom gobo. */
        LightHandle gobo(int builtinIndex);
        /** Projects a custom image by file name, as the editor shows it; null or empty clears it.
         *  The image is a {@code .png} or {@code .gif} in {@code config/luminary/projectors/}: an
         *  operator whose game has the file shares it with the server when the change reaches them,
         *  and until someone does, other players see plain white. */
        LightHandle gobo(String customName);

        /** Which shadows the light casts; null means {@link Shadows#NONE}, the default. */
        LightHandle shadows(Shadows mode);
        /** Block-shadow scan radius in blocks, clamped to 0..64 and capped by each player's shadow
         *  quality. */
        LightHandle shadowRange(float blocks);
        /** How strongly the light takes the colour of stained glass it shines through, clamped to
         *  0.01..3; 1 is the glass's own colour. */
        LightHandle glassTint(float value);

        // -- addon data --
        /** Sets one tag; a null or empty value removes it and a null or empty key is ignored. Keys
         *  and values are clipped to 1024 characters. Saved with the light and sent to clients. */
        LightHandle tag(String key, String value);
        /** Removes one tag. */
        LightHandle removeTag(String key);

        // -- animation --
        /** Fades the brightness to {@code targetBrightness} over {@code ticks} (at least 1) with the
         *  light's stored ease, as {@code /luminary light fadeto} does. A fade to any level but 0
         *  keeps a running flicker or pulse: it waits while the brightness fades, then carries on
         *  around the new level; below 0 the light is an absorber and the flicker or pulse swings
         *  around that level, never above 0. A fade to 0 ends it, and also ends one an earlier fade
         *  in flight was carrying. A flicker or pulse started before the fade lands replaces the
         *  fade and the waiting one. */
        LightHandle fadeTo(float targetBrightness, int ticks);
        /** Random, fire-like brightness around {@code base} (1 if base is 0), up to
         *  {@code amplitude} either way, never crossing 0: around a base below 0 (an absorber) it
         *  never goes above 0. Keeps the light's waveform, phase and ease. Replaces a pulse or
         *  fade. */
        LightHandle flicker(float base, float amplitude);
        /** Wave brightness around {@code base} (1 if base is 0), up to {@code amplitude} either
         *  way and never crossing 0 (around an absorber, below 0, never above 0), one cycle every {@code periodTicks} (at least 1), with the
         *  light's stored waveform and phase. Keeps the stored ease. Replaces a flicker or fade. */
        LightHandle pulse(float base, float amplitude, int periodTicks);
        /** Stops a flicker or pulse and sets the brightness back to the base it swings around; one
         *  started with a base of 0 (which swings around 1) stays at the level its last tick
         *  set. A fade stops where it has got to. Also forgets a flicker or pulse that a group toggle
         *  or fade out paused, so a later fade in does not bring it back. The light keeps its
         *  waveform, phase and ease. A playing timeline is left alone: see {@link #stopSequence()}. */
        LightHandle stopEffect();

        /** Starts a keyframe timeline; {@link SequenceBuilder#apply()} replaces any timeline the
         *  light has. With {@code loop} it starts again after the last key. */
        SequenceBuilder sequence(boolean loop);
        /** Plays the timeline from the start; needs at least one key. While it plays it drives the
         *  brightness and colour, and the position and aim where keys set them, ahead of a flicker
         *  or pulse. The light's own brightness and colour are kept, and it goes back to them when
         *  the timeline is stopped; one that plays once and reaches its end keeps its last frame. A
         *  timeline is stopped after a restart, and the light comes back at its own brightness and
         *  colour. */
        LightHandle playSequence();
        /** Stops the timeline and puts the light back to its own brightness and colour (a light a
         *  group toggle has parked stays dark). */
        LightHandle stopSequence();

        // -- entity rigging --
        /** Aims at an entity every tick until {@link #stopTracking()}. Not saved. */
        LightHandle trackEntity(UUID entityUuid);
        /** Stops aiming at the tracked entity. */
        LightHandle stopTracking();
        /** The light rides an entity: each tick its position becomes the entity's plus
         *  {@link #attachOffset(Vec3, boolean)} (zero unless set, which puts the light at the entity's
         *  feet). Turns camera-relative off. Saved. While the entity is unloaded the light stays
         *  where it was. */
        LightHandle attachTo(UUID entityUuid);
        /** Offset in blocks from the attached entity. {@code local} turns it with the entity's
         *  facing (+Z forward); otherwise it stays in world axes. Null is zero. */
        LightHandle attachOffset(Vec3 offset, boolean local);
        /** Aim follows where the attached entity looks, and the offset turns with its facing. An offset
         *  fixed in world axes becomes the same place in the entity's own axes, so the light doesn't
         *  jump; while the entity is unloaded it is left as it was. For an offset that stays in world
         *  axes, call {@link #attachOffset(Vec3, boolean)} after this. */
        LightHandle headlamp();
        /** Aim keeps its current bearing relative to the attached entity's facing, captured now. */
        LightHandle attachRelative();
        /** Extra aim in degrees on top of the relative or headlamp aim; the pitch is held short of
         *  straight up and down. The command takes yaw -180 to 180 and pitch -90 to 90. */
        LightHandle attachAngles(float yawOff, float pitchOff);
        /** Stops riding the entity; the light stays where it is. */
        LightHandle detach();

        // -- the rest of the property set --
        /** Bright R, G and B gains as {r, g, b}, 1 is neutral. A copy. */
        float[] colorBrightness();
        /** Surface multiplier, see {@link #surfaceMul(float)}. */
        float surfaceMul();
        /** Fog multiplier, see {@link #fogMul(float)}. */
        float fogMul();
        /** Absolute, 0..1, see {@link #absoluteMul(float)}. */
        float absoluteMul();
        /** Lens flare, dust and subsurface settings, as an immutable {@link net.luminary.light.LightFx};
         *  change them with the setters above. */
        net.luminary.light.LightFx fx();
        /** Seed spread in blocks, used by the custom falloff. */
        float seedSpread();
        /** Custom falloff exponent, used by the custom falloff. */
        float falloffExponent();
        /** True when the custom falloff curve is in use rather than the recommended one. */
        boolean falloffCustom();
        /** True when the light follows each player's camera. */
        boolean cameraRelative();
        /** Area light width in blocks (0 until set). */
        float width();
        /** Area light height in blocks (0 until set). */
        float height();
        /** Area light roll in degrees. */
        float roll();
        /** Blocks in the beam dim the light softly instead of cutting it. */
        boolean softBlockDimming();
        /** The stored pulse waveform. */
        Waveform waveform();
        /** The stored pulse phase, 0..1 of a period. */
        float phaseOffset();
        /** The stored ease for fades. */
        Ease ease();
        /** How an attached light aims. */
        AttachMode attachMode();
        /** Offset from the attached entity in blocks. */
        Vec3 attachOffset();
        /** True when the attach offset turns with the entity's facing. */
        boolean attachLocal();
        /** Yaw and pitch offsets in degrees, as {yaw, pitch}. */
        float[] attachAngles();

        /** Area size in blocks, each at least 0, without touching type or roll. */
        LightHandle size(float width, float height);
        /** Area roll in degrees, not clamped; the command takes -180 to 180. */
        LightHandle roll(float degrees);
        /** Blocks in the beam dim the light softly instead of cutting it (the editor's Soft Block
         *  Dimming). */
        LightHandle softBlockDimming(boolean on);
        /** A copy at the same spot, in the same dimension, with a Blender-style name (beam, beam.1,
         *  beam.2; the next {@code lightN} when that name would not be valid, see Names on
         *  {@link LuminaryLights}) and every property except scenes, lock, link, tracking and
         *  attachment. A fade in progress
         *  is copied as stopped and the timeline as not playing. Fires {@link Listener#lightAdded}
         *  while the copy still has a new light's defaults, then {@link Listener#lightChanged} once
         *  the properties are copied. On a removed light it returns this handle and makes nothing. */
        LightHandle duplicate();
        /** Glides to {@code target} at a steady speed over {@code ticks} (at least 1). Null is
         *  ignored. After a restart the light is where the last save found it. */
        LightHandle moveTo(Vec3 target, int ticks);
        /** As {@link #moveTo(Vec3, int)} with this ease, as {@code /luminary light animate position}
         *  takes one; null is linear. */
        LightHandle moveTo(Vec3 target, int ticks, Ease ease);
        /** Turns the aim to {@code direction} over {@code ticks} (at least 1), linear. Null or zero
         *  (shorter than 0.0001) is ignored. */
        LightHandle aimTo(Vec3 direction, int ticks);
        /** As {@link #aimTo(Vec3, int)} with this ease; null is linear. */
        LightHandle aimTo(Vec3 direction, int ticks, Ease ease);
        /** Opens or closes the outer cone to {@code degrees} (clamped to 1..179) over {@code ticks}
         *  (at least 1). */
        LightHandle coneAngleTo(float degrees, int ticks);
        /** As {@link #fadeTo(float, int)} with this ease (null is linear), which also becomes the
         *  light's stored ease, as {@code /luminary light animate brightness} does. A running flicker
         *  or pulse is kept or ended by the same rule. */
        LightHandle fadeTo(float targetBrightness, int ticks, Ease ease);
        /** As {@link #pulse(float, float, int)} with this waveform (null is sine) and phase (0..1 of
         *  a period, clamped; NaN keeps the stored phase); both become the light's stored values,
         *  and a paused flicker or pulse takes them too, as with {@link #waveform}. */
        LightHandle pulse(float base, float amplitude, int periodTicks, Waveform waveform, float phaseOffset);
        /** Sets the stored pulse waveform; null is sine. Waveform, phase and ease belong to the light
         *  and stay with it through flickers, pulses, fades and {@link #stopEffect()}, the
         *  {@link GroupHandle} calls and group toggles included: a running pulse changes shape at
         *  once, {@code pulse(base, amplitude, period)} starts with them, and
         *  {@code fadeTo(target, ticks)} uses the stored ease. A flicker or pulse that a group
         *  toggle, fade out or scene deactivate has paused takes the new value too, so it comes
         *  back with it. */
        LightHandle waveform(Waveform waveform);
        /** Stored pulse phase, 0..1 of a period, clamped; NaN changes nothing. Sets lights pulsing
         *  out of step. A paused flicker or pulse takes it too, as with {@link #waveform}. */
        LightHandle phaseOffset(float value);
        /** Stored ease for fades; null is linear. A paused flicker or pulse takes it too, as with
         *  {@link #waveform}. */
        LightHandle ease(Ease ease);
        /** Attached light keeps its own aim (the rig's default). */
        LightHandle attachFixed();
        /** Just this light, to {@code world/luminary/exports/<filename>.json} (named as for
         *  {@link LuminaryLights#exportTo}); {@link LuminaryLights#importFrom} reads it back. False
         *  for a removed light or a failed write. */
        boolean exportTo(String filename);
        /** Just this light as a string, in the clipboard-export form; empty once the light is gone. */
        Optional<String> exportToString();

        /** Removes the light for everyone, drops every player's override of it and, if it was the
         *  soloed light, ends the solo. A light linked to it, locked or not, loses the link. Scenes
         *  keep its id and stored look (see {@link SceneHandle#lightIds()}). Fires
         *  {@link Listener#lightRemoved}. The handle is dead afterwards. */
        void remove();
    }

    /**
     * Describes a light before it exists; {@link #create()} registers it with one sync. Each setter
     * takes the same values, units and clamps as the {@link LightHandle} setter of the same name and
     * returns this. Anything not set keeps the default of {@link LuminaryLights#create(Vec3)}.
     * Server thread only.
     */
    interface LightBuilder {
        /** The light's name. {@link #create()} throws if another light has it (ignoring case) or it
         *  is not a valid name (see Names on {@link LuminaryLights}); leaving it out, or null or
         *  empty, gives the next {@code lightN}. */
        LightBuilder name(String name);
        /** World position in blocks; (0, 64, 0) if never set. */
        LightBuilder at(double x, double y, double z);
        /** World position in blocks; (0, 64, 0) if never set. Throws IllegalArgumentException for
         *  null. */
        LightBuilder at(Vec3 position);
        /** The dimension the light belongs to; the overworld if never set. Set before
         *  {@link #create()} sends the light, so it only ever reaches the players there. Throws
         *  IllegalArgumentException for null. Added in version 3. */
        LightBuilder dimension(ResourceKey<Level> dimension);
        /** Colour, 0..1 per channel; white if never set. */
        LightBuilder color(float r, float g, float b);
        /** Colour as {@code 0xRRGGBB}. */
        LightBuilder color(int rgb);
        /** Brightness, 1 if never set; see {@link LightHandle#brightness(float)}. */
        LightBuilder brightness(float value);
        /** See {@link LightHandle#colorBrightness(float, float, float)}. */
        LightBuilder colorBrightness(float r, float g, float b);
        /** Reach in blocks, 16 if never set. */
        LightBuilder radius(float blocks);
        /** Hardness 0..1, 0.5 if never set; see {@link LightHandle#hardness(float)}. */
        LightBuilder hardness(float value);
        /** Switches to the custom falloff; see {@link LightHandle#falloffExponent(float)}. */
        LightBuilder falloffExponent(float exponent);
        /** See {@link LightHandle#seedSpread(float)}. */
        LightBuilder seedSpread(float value);
        /** See {@link LightHandle#surfaceMul(float)}. */
        LightBuilder surfaceMul(float value);
        /** See {@link LightHandle#fogMul(float)}. */
        LightBuilder fogMul(float value);
        /** See {@link LightHandle#absoluteMul(float)}; 0 if never set. */
        LightBuilder absoluteMul(float value);
        /** See {@link LightHandle#lensFlare(boolean)}. */
        LightBuilder lensFlare(boolean on);
        /** See {@link LightHandle#lensFlare(float, float, float, int)}. */
        LightBuilder lensFlare(float scale, float length, float width, int rays);
        /** See {@link LightHandle#dust(boolean)}. */
        LightBuilder dust(boolean on);
        /** See {@link LightHandle#dust(float, float)}. */
        LightBuilder dust(float density, float size);
        /** See {@link LightHandle#subsurface(boolean)}. */
        LightBuilder subsurface(boolean on);
        /** See {@link LightHandle#subsurface(float)}. */
        LightBuilder subsurface(float amount);
        /** Spot aim, normalised (also sets the type to SPOT). Zero (shorter than 0.0001) is
         *  ignored. */
        LightBuilder aim(double x, double y, double z);
        /** Spot aim, normalised (also sets the type to SPOT). Null or zero (shorter than 0.0001) is
         *  ignored. */
        LightBuilder aim(Vec3 direction);
        /** Spot cone angles in degrees, outer clamped to 1..179 and inner 0 up to the clamped outer
         *  (also sets the type to SPOT). */
        LightBuilder cone(float outerDeg, float innerDeg);
        /** Area size in blocks (each at least 0) and roll in degrees (also sets the type to AREA). */
        LightBuilder size(float width, float height, float rollDeg);
        /** See {@link LightHandle#cameraRelative(boolean)}. */
        LightBuilder cameraRelative(boolean value);
        /** Group name, or null or empty for none. Throws IllegalArgumentException for a name that is
         *  not valid (see Names on {@link LuminaryLights}). */
        LightBuilder group(String group);
        /** True if never set; false means the light is not saved. */
        LightBuilder persistent(boolean persistent);
        /** True creates the light locked. */
        LightBuilder locked(boolean locked);
        /** Production notes; null is none. */
        LightBuilder notes(String notes);
        /** See {@link LightHandle#gobo(int)}. */
        LightBuilder gobo(int builtinIndex);
        /** See {@link LightHandle#gobo(String)}. */
        LightBuilder gobo(String customName);
        /** Which shadows the light casts, NONE if never set; null means NONE as well. */
        LightBuilder shadows(Shadows mode);
        /** Block-shadow scan radius, clamped to 0..64; 20 if never set. */
        LightBuilder shadowRange(float blocks);
        /** See {@link LightHandle#softBlockDimming(boolean)}; off if never set. */
        LightBuilder softBlockDimming(boolean on);
        /** Glass tint, clamped to 0.01..3; 1 if never set. */
        LightBuilder glassTint(float value);
        /** See {@link LightHandle#tag(String, String)}. */
        LightBuilder tag(String key, String value);
        /** Registers the light, sends it to every client and fires {@link Listener#lightAdded}.
         *  Throws IllegalArgumentException if the name is taken or not valid. Call it once. */
        LightHandle create();
    }

    /** Builds a keyframe timeline; {@link #apply()} installs it on the light. Server thread only. */
    interface SequenceBuilder {
        /** Adds a key at {@code tick} (ticks from the start, at least 0) with brightness and colour.
         *  Keys can come in any order. Clients refuse a light with more than 16384 keys. A key whose
         *  brightness or colour is NaN or infinite is ignored, and so are the {@link #pos},
         *  {@link #dir} and {@link #ease} calls after it until the next key. */
        SequenceBuilder key(int tick, float brightness, float r, float g, float b);
        /** World position for the most recent key; ignored before the first key. Position moves
         *  once two or more keys have one. A part that is NaN or infinite, or too large for a float,
         *  leaves the key as it was. */
        SequenceBuilder pos(double x, double y, double z);
        /** Aim for the most recent key; ignored before the first key. Aim turns once two or more
         *  keys have one. A part that is NaN or infinite, or too large for a float, leaves the key as
         *  it was. */
        SequenceBuilder dir(double x, double y, double z);
        /** Curve from the most recent key to the next one, LINEAR unless set; null means LINEAR.
         *  Ignored before the first key. */
        SequenceBuilder ease(Ease ease);
        /** Replaces the light's timeline with this one, stopped, its length set by the last key, and
         *  syncs it. Call {@link LightHandle#playSequence()} to run it. A locked light keeps the
         *  timeline it has. Returns the light's handle. */
        LightHandle apply();
    }

    /**
     * A named set of lights switched on and off together. Activating a scene leaves other scenes as
     * they are. Each member has a stored look: how the light looked when it was added, updated by
     * {@link #capture()}, which {@link #activate()} brings back. Changes sync to clients and are
     * saved in {@code world/luminary/scenes.json}. Server thread only.
     */
    interface SceneHandle {
        /** The scene's id. */
        UUID id();
        /** The scene's name, unique ignoring case. */
        String name();
        /** True from an activate until a deactivate, or a crossfade or sequence step away. */
        boolean isActive();
        /** Default fade-in length in ticks, used by {@link #activate()}, the time trigger and sequence
         *  steps; 0 = instant. */
        int fadeTicks();
        /** Sets the default fade-in length in ticks, at least 0. */
        SceneHandle fadeTicks(int ticks);
        /** Renames the scene. Null, a name that is not valid (see Names on {@link LuminaryLights}), or
         *  a name another scene has (ignoring case) is ignored. */
        SceneHandle rename(String newName);
        /** Marks the scene active and brings each of its lights back over {@link #fadeTicks()}
         *  (instantly at 0), as {@code /luminary scene activate} does. A light with a stored look
         *  (taken when it was added, updated by {@link #capture()}) gets that look, its level and its
         *  flicker or pulse back; one without (a scene saved before looks existed) returns to the
         *  level a deactivate or fade out took it from, resuming a flicker,
         *  pulse or timeline that was paused (left alone when instant with nothing remembered, rising
         *  from dark to its own level when fading). Locked lights are left as they are. */
        SceneHandle activate();
        /** As {@link #activate()} over {@code fadeTicks} (at least 0) instead of the default. */
        SceneHandle activate(int fadeTicks);
        /** Marks the scene inactive and turns its lights off at once, remembering each light's level
         *  and pausing any flicker, pulse or timeline. The next {@link #activate()} brings back each
         *  light's stored look, or for a light without one, the remembered level and what was paused.
         *  Locked lights, and lights another active scene still uses, are left as they are. The stored
         *  looks are not changed. */
        SceneHandle deactivate();
        /** As {@link #deactivate()}, fading out over {@code fadeTicks} (at least 1). */
        SceneHandle deactivate(int fadeTicks);
        /** Deactivates every other active scene and activates this one, both over {@code fadeTicks}
         *  (at least 1), by the same rules. */
        SceneHandle crossfadeTo(int fadeTicks);
        /** Day tick (0..23999) at which the scene switches itself on, or -1 for none. */
        int timeTrigger();
        /** Activates the scene with its default fade whenever the world's time of day passes
         *  {@code dayTick} (0 is 06:00), unless it is already active. Clamped to 23999; below 0
         *  clears it. */
        SceneHandle timeTrigger(int dayTick);
        /** Removes the time trigger. */
        SceneHandle clearTimeTrigger();
        /** Writes the scene, its fade, its time trigger, full copies of its lights and their stored
         *  looks to
         *  {@code world/luminary/exports/<filename>.lscene.json} (a trailing {@code .json} or
         *  {@code .lscene.json} is optional); {@link LuminaryLights#importSceneTemplate} reads it.
         *  False for a deleted scene or a failed write. */
        boolean exportTemplate(String filename);
        /** Adds a light to the scene (not null), records the scene on the light and stores how the
         *  light looks now as its look in the scene. A light already in the scene keeps the look it
         *  has: use {@link #capture(LightHandle)} to update it. */
        SceneHandle add(LightHandle light);
        /** Stores how every member looks now, as {@code /luminary scene capture} does, replacing the
         *  look stored when each was added or last captured, so {@link #activate()} brings that look
         *  back. Members whose light has been removed are skipped. Returns how many lights were
         *  captured. */
        int capture();
        /** Stores how one light looks now, adding it to the scene first if needed, as
         *  {@code /luminary scene capture <scene> <light>} does. Null is ignored. */
        SceneHandle capture(LightHandle light);
        /** Takes a light out of the scene (not null) and drops the look the scene stored for it. The
         *  light itself is not changed. */
        SceneHandle remove(LightHandle light);
        /** Read-only live view of the member light ids, which can include lights since removed. */
        List<UUID> lightIds();
        /** Deletes the scene and takes it out of the sequence and off its lights' scene lists; its
         *  lights otherwise stay as they are. Don't use the handle afterwards. */
        void delete();
    }

    /**
     * The lights that share a group name, matched ignoring case. For {@link #toggle()} and
     * {@link #isOn()} a group also stands for its child groups; every other bulk call changes only
     * the group's own lights. Bulk calls leave locked lights as they are. Light changes sync and save
     * with the lights; tint, parent and exclusive set changes sync to clients and are saved in
     * {@code world/luminary/groups.json}. Server thread only.
     */
    interface GroupHandle {
        /** The name this handle was made with. */
        String name();
        /** Handles to the lights in this group, not its child groups. */
        List<LightHandle> lights();
        /** True while any unlocked light in the group or its child groups is lit: emitting or
         *  absorbing, animated, or fading up. The same test {@link #toggle()} goes by. */
        boolean isOn();
        /** Sets every unlocked light's brightness, as {@code /luminary group setbrightness} does. 0
         *  turns them off and parks a running flicker, pulse or timeline, so a toggle or a brightness
         *  above 0 can bring it back. Any other value resumes a paused animation or moves a running
         *  flicker or pulse to the new base. Below 0 makes absorbers, and a flicker or pulse swings
         *  around the absorber's level, never above 0. */
        GroupHandle brightness(float value);
        /** Recolours every unlocked light, 0..1 per channel, as {@code /luminary group setcolor} does:
         *  it sets each light's own colour, so where a timeline plays its colours keep showing and
         *  this one shows when the timeline is stopped, as for {@link LightHandle#color}. */
        GroupHandle color(float r, float g, float b);
        /** Lit lights go dark (their animation pauses with them); dark lights restore and resume.
         *  {@link #isOn()} decides which, child groups switch with the group, and turning a group on
         *  turns off the other groups in its exclusive sets. */
        GroupHandle toggle();
        /** Fades back to the level {@link #fadeOut} took each light from, over {@code ticks} (at
         *  least 1); a paused flicker or pulse resumes. A light with nothing remembered rises from
         *  dark to its own level. */
        GroupHandle fadeIn(int ticks);
        /** Fades every unlocked light to 0 over {@code ticks} (at least 1), remembering its level
         *  and pausing its animation for {@link #fadeIn}. */
        GroupHandle fadeOut(int ticks);
        /** Starts a flicker on every unlocked light around its current base, up to
         *  {@code amplitude} either way; each light keeps its waveform, phase and ease. Amplitude 0
         *  or less stops a running flicker or pulse instead, forgets one a toggle or fade out
         *  paused, and never lights a dark light. The command takes 0 to 1. */
        GroupHandle flicker(float amplitude);
        /** As {@link #flicker(float)} with a pulse in each light's own waveform and phase, one cycle
         *  every {@code periodTicks} (at least 1). Set a different phase on each light to pulse them
         *  out of step. */
        GroupHandle pulse(float amplitude, int periodTicks);
        /** Stops flickers, pulses and fades on every unlocked light, as
         *  {@link LightHandle#stopEffect()} does. */
        GroupHandle stopEffect();
        /** Colour multiplier applied on top of every member light, or null for none. A copy. */
        float[] tint();
        /** Sets a colour multiplier applied on top of every member light when drawn, locked ones
         *  included; the lights' own colours stay as they are. Lights pick it up only when their group
         *  name matches this handle's exactly, case included. */
        GroupHandle tint(float r, float g, float b);
        /** Removes the tint. */
        GroupHandle clearTint();
        /** Parent group name, or null if top-level. Toggling a parent cascades to its children. */
        String parent();
        /** Makes this group a child of {@code parentGroup}; null or empty unparents it. Throws
         *  IllegalArgumentException for a parent name that is not valid (see Names on
         *  {@link LuminaryLights}), for this group's own name when it is not valid and no light or
         *  parent link uses it yet, or if the link would make the group its own ancestor. */
        GroupHandle parent(String parentGroup);
        /** Makes this group top-level. */
        GroupHandle unparent();
        /** Renames the group everywhere it appears (every member light, locked or not, its tint,
         *  parent links and exclusive sets) and returns the handle for the new name. Throws
         *  IllegalArgumentException if the new name is null, not a valid name (see Names on
         *  {@link LuminaryLights}) or the same ignoring case. */
        GroupHandle rename(String newName);
        /** Names of the exclusive sets this group is in. */
        List<String> exclusiveSets();
    }

    /**
     * One player's private view: their own grade and their own per-light overrides. Works whether
     * or not the player is online. Light overrides live in memory only: a player gets theirs on
     * joining, and they end when the server stops. A null or removed light is ignored. Server thread
     * only.
     */
    interface PlayerHandle {
        /** The player's id. */
        UUID id();
        /** Null when the player follows the global grade. */
        PostProcess postProcess();
        /** Gives the player their own grade in place of the global one, in the units of
         *  {@link LuminaryLights#postProcess(float, float, float, float)} and not clamped. A value
         *  that is NaN or infinite makes the call change nothing. Saved in
         *  {@code world/luminary/config.json} and sent to every client; each applies only its
         *  own. */
        PlayerHandle postProcess(float exposure, float saturation, float contrast, float bloom);
        /** Puts the player back on the global grade. */
        PlayerHandle resetPostProcess();
        /** Colour this player sees the light as, 0..1 per channel, everyone else unchanged. The
         *  light's Bright R/G/B, group tint and any blend still apply on top. */
        PlayerHandle lightColor(LightHandle light, float r, float g, float b);
        /** Brightness this player sees the light at, in place of the light's own, so the player sees
         *  no flicker, pulse or fade on it. */
        PlayerHandle lightBrightness(LightHandle light, float value);
        /** A hidden light is gone for this player: no light, no shadows, no fog shafts. */
        PlayerHandle hideLight(LightHandle light, boolean hidden);
        /** Drops this player's override of one light. */
        PlayerHandle clearLight(LightHandle light);
        /** Drops all of this player's light overrides. */
        PlayerHandle clearLights();
        /** Light id to this player's override of it, as a copy. */
        Map<UUID, LightOverride> lightOverrides();
    }

    /**
     * A named list of colours shared by everyone on the server, kept in
     * {@code world/luminary/palettes.json} and not sent to clients. Server thread only.
     */
    interface PaletteHandle {
        /** The palette's name as this handle was made with. */
        String name();
        /** Entry name to r, g, b, as a copy; empty once the palette is deleted. */
        Map<String, float[]> entries();
        /** The entry's r, g, b, or empty if there is no such entry. Entry names match ignoring case. */
        Optional<float[]> entry(String entryName);
        /** Adds a colour, 0..1 per channel. False if the name is null or blank, the palette has been
         *  deleted, or an entry of that name (ignoring case) already exists; entries are never
         *  overwritten, remove first. */
        boolean addColor(String entryName, float r, float g, float b);
        /** False if the palette has been deleted or there is no such entry. A colour of a built-in
         *  palette comes back at the next world load. */
        boolean removeColor(String entryName);
        /** Sets the light's colour to the entry; false, with nothing changed, if there is no such
         *  entry or the light is locked or has been removed. */
        boolean applyTo(String entryName, LightHandle light);
        /** Deletes the palette. The built-in Cinematic and Neon palettes and their colours come back
         *  at the next world load. */
        void delete();
    }

    /**
     * A saved light look (the editor's Light Presets), shared by everyone on the server and kept in
     * {@code world/luminary/presets.json}. See {@link LuminaryLights#savePreset} for what it holds.
     * Server thread only.
     */
    interface PresetHandle {
        /** The preset's name, case sensitive. */
        String name();
        /** Puts the preset's look on the light, its gobo included when the preset saved one, and
         *  syncs it. Does nothing for a locked light, a removed light or a deleted preset. */
        PresetHandle applyTo(LightHandle light);
        /** Deletes the preset and syncs the list to every editor. */
        void delete();
        /**
         * Gives the preset a new name, as {@code /luminary preset rename} does, and returns a handle
         * for it. Every value the preset holds is kept as it is, glass tint included, even a value
         * {@link #applyTo} would replace, such as an out-of-range type in a hand-edited presets.json.
         *
         * <p>The new name is trimmed and, like every preset name, case sensitive, so {@code "Warm"}
         * can become {@code "warm"}. The renamed preset moves to the end of
         * {@link LuminaryLights#presets()}. The list is synced to every editor, and the change is
         * saved in {@code world/luminary/presets.json}. This handle still holds the old name, so use
         * the one returned from here on. Server thread only.
         *
         * @param newName the preset's new name, trimmed before use
         * @return a handle for the renamed preset
         * @throws IllegalArgumentException with nothing changed, if {@code newName} is null or
         *         blank, this preset no longer exists, or a preset already has the new name (this one
         *         included)
         */
        PresetHandle rename(String newName);
    }

    // ------------------------------------------------------------------------------------------

    // The classes below implement the interfaces above. They are public only because members of an
    // interface always are: use them through the interfaces, whose documentation their methods
    // inherit. They may change without notice between API versions.

    /** Internal: what {@link LuminaryLights#get} returns. Use it as a {@link LuminaryLights}. */
    final class Impl implements LuminaryLights {
        private final MinecraftServer server;
        private final LightManager manager;

        Impl(MinecraftServer server, LightManager manager) {
            this.server = server;
            this.manager = manager;
        }

        @Override public LightHandle create(Vec3 position) {
            requirePosition(position);
            return new Handle(this, manager.createLight(position));
        }

        @Override public LightHandle create(String name, Vec3 position) {
            return point().name(name).at(position).create();   // same uniqueness rule as the builder
        }

        @Override public LightBuilder point() { return new Builder(this, Type.POINT); }
        @Override public LightBuilder spot()  { return new Builder(this, Type.SPOT); }
        @Override public LightBuilder area()  { return new Builder(this, Type.AREA); }

        @Override public Optional<LightHandle> light(String name) {
            return manager.getLightByName(name).map(l -> new Handle(this, l));
        }

        @Override public Optional<LightHandle> light(UUID id) {
            return manager.getLight(id).map(l -> new Handle(this, l));
        }

        @Override public List<LightHandle> lights() {
            List<LightHandle> out = new ArrayList<>();
            for (LuminaryLight l : manager.getAllLights()) out.add(new Handle(this, l));
            return out;
        }

        @Override public List<LightHandle> lightsIn(ResourceKey<Level> dimension) {
            List<LightHandle> out = new ArrayList<>();
            if (dimension == null) return out;
            for (LuminaryLight l : manager.lightsIn(dimension)) out.add(new Handle(this, l));
            return out;
        }

        @Override public List<LightHandle> lightsTagged(String key) {
            List<LightHandle> out = new ArrayList<>();
            for (LuminaryLight l : manager.getAllLights()) {
                if (l.getTag(key) != null) out.add(new Handle(this, l));
            }
            return out;
        }

        @Override public SceneHandle createScene(String name) {
            requireValidName(name, "scene name");
            SceneManager sm = SceneManager.get();
            if (sm.findByName(name).isPresent()) {
                throw new IllegalArgumentException("A scene named '" + name + "' already exists");
            }
            LuminaryScene scene = sm.create(name);
            LuminaryPackets.sendSyncScenes(server);
            return new Scene(this, scene);
        }

        @Override public Optional<SceneHandle> scene(String name) {
            return SceneManager.get().findByName(name).map(s -> new Scene(this, s));
        }

        @Override public List<SceneHandle> scenes() {
            List<SceneHandle> out = new ArrayList<>();
            for (LuminaryScene s : SceneManager.get().getAll()) out.add(new Scene(this, s));
            return out;
        }

        @Override public GroupHandle group(String name) {
            return new Group(this, name);
        }

        @Override public List<String> groups() {
            Set<String> names = new LinkedHashSet<>();
            for (LuminaryLight l : manager.getAllLights()) {
                if (l.getGroup() != null && !l.getGroup().isEmpty()) names.add(l.getGroup());
            }
            return new ArrayList<>(names);
        }

        @Override public PlayerHandle player(UUID playerId) {
            return new Player(this, playerId);
        }

        @Override public float ambient() { return manager.getAmbientOverride(); }

        @Override public LuminaryLights ambient(float value) {
            manager.setAmbientOverride(value);
            return this;
        }

        @Override public PostProcess postProcess() {
            return new PostProcess(manager.getPpExposureBias(), manager.getPpSaturation(),
                    manager.getPpContrast(), manager.getPpBloom());
        }

        @Override public LuminaryLights postProcess(float exposure, float saturation, float contrast, float bloom) {
            manager.setPostProcess(exposure, saturation, contrast, bloom);
            return this;
        }

        @Override public boolean exportTo(String filename) {
            return ImportExportManager.export(server, filename);
        }

        @Override public boolean importFrom(String filename) {
            boolean ok = ImportExportManager.importFile(server, filename).success();
            if (ok) LuminaryPackets.sendSyncScenes(server);
            return ok;
        }

        @Override public LuminaryLights solo(LightHandle light) {
            if (light == null || !light.exists()) return this;
            manager.setSoloedLightId(light.id());
            LuminaryPackets.sendSoloLight(server, light.id());
            return this;
        }

        @Override public LuminaryLights clearSolo() {
            manager.setSoloedLightId(null);
            LuminaryPackets.sendSoloLight(server, null);
            return this;
        }

        @Override public Optional<UUID> soloed() { return Optional.ofNullable(manager.getSoloedLightId()); }

        @Override public String exportToString() { return ImportExportManager.exportToClipboardString(server); }

        @Override public boolean importFromString(String data) {
            if (data == null || data.isBlank()) return false;
            boolean ok = ImportExportManager.importFromString(server, data).success();
            if (ok) LuminaryPackets.sendSyncScenes(server);
            return ok;
        }

        @Override public Optional<SceneHandle> importSceneTemplate(String filename) {
            return importSceneTemplate(filename, null);
        }

        @Override public Optional<SceneHandle> importSceneTemplate(String filename, String asName) {
            ImportExportManager.TemplateImportResult r = ImportExportManager.importSceneTemplate(server, filename, asName);
            if (r.error() != null || r.sceneName() == null) return Optional.empty();
            LuminaryPackets.sendSyncScenes(server);
            return scene(r.sceneName());
        }

        @Override public LuminaryLights blend(SceneHandle a, float weightA, SceneHandle b, float weightB) {
            if (a == null || b == null) return this;
            SceneManager sm = SceneManager.get();
            Optional<LuminaryScene> sa = sm.findById(a.id()), sb = sm.findById(b.id());
            if (sa.isEmpty() || sb.isEmpty()) return this;
            LuminaryPackets.sendBlendOverrides(server, sm.setBlend(
                    sa.get(), clampWeight(weightA), sb.get(), clampWeight(weightB)));
            return this;
        }

        /** Same 0..1 rule the blend command and the editor sliders enforce; NaN would poison the upload. */
        private static float clampWeight(float w) {
            if (Float.isNaN(w)) return 0f;
            return Math.max(0f, Math.min(1f, w));
        }

        private static String requireName(String value, String what) {
            if (value == null || value.isBlank()) throw new IllegalArgumentException(what + " must not be null or blank");
            return value;
        }

        /** A group name the rules allow: {@link #requireValidName}, and not none (any case) or -, which
         *  mean no group. */
        static String requireValidGroupName(String value) {
            requireValidName(value, "group name");
            String problem = LightNames.groupProblem(value);
            if (problem != null) throw new IllegalArgumentException("Bad group name '" + value + "': " + problem);
            return value;
        }

        /** A light, scene or group name a command can type, as {@link LightNames} sets out. */
        static String requireValidName(String value, String what) {
            if (value == null) throw new IllegalArgumentException(what + " must not be null");
            String problem = LightNames.problem(value);
            if (problem != null) throw new IllegalArgumentException("Bad " + what + " '" + value + "': " + problem);
            return value;
        }

        /** True for an aim that normalises to a real direction. Vec3.normalize gives zero below a
         *  length of 0.0001, and a zero aim is stored, synced and saved as no direction at all. */
        static boolean usableAim(Vec3 direction) {
            return direction != null && direction.lengthSqr() >= 1e-8;
        }

        /** A position to store: null would break the light's sync and its save. */
        static Vec3 requirePosition(Vec3 position) {
            if (position == null) throw new IllegalArgumentException("position must not be null");
            return position;
        }

        @Override public LuminaryLights clearBlend() {
            SceneManager sm = SceneManager.get();
            if (sm != null) sm.clearBlend();
            LuminaryPackets.sendBlendOverrides(server, new java.util.HashMap<>());
            return this;
        }

        @Override public Map<UUID, Float> blendWeights() {
            SceneManager sm = SceneManager.get();
            return sm != null ? sm.getBlendWeights() : Map.of();
        }

        @Override public List<SceneHandle> cues() {
            SceneManager sm = SceneManager.get();
            List<SceneHandle> out = new ArrayList<>();
            for (UUID id : sm.getSequence()) sm.findById(id).ifPresent(s -> out.add(new Scene(this, s)));
            return out;
        }

        @Override public int cueIndex() { return SceneManager.get().getSequenceIndex(); }

        @Override public LuminaryLights addCue(SceneHandle scene) {
            if (scene == null) return this;
            SceneManager sm = SceneManager.get();
            sm.findById(scene.id()).ifPresent(s -> sm.addToSequence(s.getId()));
            return this;
        }

        @Override public LuminaryLights removeCue(SceneHandle scene) {
            if (scene != null) SceneManager.get().removeFromSequence(scene.id());
            return this;
        }

        @Override public Optional<SceneHandle> nextCue() {
            LuminaryScene s = SceneManager.get().sequenceNext(manager);
            LuminaryPackets.sendSyncScenes(server);
            return Optional.ofNullable(s).map(x -> new Scene(this, x));
        }

        @Override public Optional<SceneHandle> previousCue() {
            LuminaryScene s = SceneManager.get().sequencePrev(manager);
            LuminaryPackets.sendSyncScenes(server);
            return Optional.ofNullable(s).map(x -> new Scene(this, x));
        }

        @Override public LuminaryLights clearCues() {
            SceneManager.get().clearSequence();
            return this;
        }

        @Override public Map<String, List<String>> exclusiveSets() {
            Map<String, List<String>> out = new LinkedHashMap<>();
            for (Map.Entry<String, Set<String>> e : LightGroupManager.get().getAllExclusiveSets().entrySet()) {
                out.put(e.getKey(), new ArrayList<>(e.getValue()));
            }
            return out;
        }

        @Override public boolean createExclusiveSet(String setName) {
            requireName(setName, "exclusive set name");
            boolean ok = LightGroupManager.get().createExclusiveSet(setName);
            if (ok) LuminaryPackets.sendSyncGroupData(server);
            return ok;
        }

        @Override public boolean deleteExclusiveSet(String setName) {
            if (setName == null) return false;
            boolean ok = LightGroupManager.get().deleteExclusiveSet(setName);
            if (ok) LuminaryPackets.sendSyncGroupData(server);
            return ok;
        }

        @Override public LuminaryLights addToExclusiveSet(String setName, String group) {
            requireName(setName, "exclusive set name");
            requireName(group, "group name");
            if (LightNames.meansNoGroup(group)) Impl.requireValidGroupName(group);
            LightGroupManager.get().addToExclusiveSet(setName, group);
            LuminaryPackets.sendSyncGroupData(server);
            return this;
        }

        @Override public LuminaryLights removeFromExclusiveSet(String setName, String group) {
            if (setName == null || group == null) return this;
            LightGroupManager.get().removeFromExclusiveSet(setName, group);
            LuminaryPackets.sendSyncGroupData(server);
            return this;
        }

        @Override public PaletteHandle createPalette(String name) {
            requireName(name, "palette name");
            if (!PaletteManager.get().create(name)) {
                throw new IllegalArgumentException("A palette named '" + name + "' already exists");
            }
            return new Palette(this, name);
        }

        @Override public Optional<PaletteHandle> palette(String name) {
            if (name == null) return Optional.empty();
            return PaletteManager.get().find(name).map(p -> new Palette(this, p.getName()));
        }

        @Override public List<PaletteHandle> palettes() {
            List<PaletteHandle> out = new ArrayList<>();
            for (ColourPalette p : PaletteManager.get().getAll()) out.add(new Palette(this, p.getName()));
            return out;
        }

        @Override public PresetHandle savePreset(String name, LightHandle from) {
            String trimmed = name == null ? "" : name.trim();
            if (trimmed.isEmpty() || from == null) throw new IllegalArgumentException("preset needs a name and a light");
            LuminaryLight l = manager.getLight(from.id()).orElseThrow(() -> new IllegalArgumentException("light no longer exists"));
            PresetManager.get().savePreset(trimmed, l);
            LuminaryPackets.sendSyncPresets(server);
            return new Preset(this, trimmed);
        }

        @Override public Optional<PresetHandle> preset(String name) {
            if (name == null) return Optional.empty();
            return PresetManager.get().find(name).map(p -> new Preset(this, p.name));
        }

        @Override public List<PresetHandle> presets() {
            List<PresetHandle> out = new ArrayList<>();
            for (LightPreset p : PresetManager.get().getAll()) out.add(new Preset(this, p.name));
            return out;
        }

        @Override public List<UUID> playersWithPostProcess() { return new ArrayList<>(manager.getAllPlayerPp().keySet()); }
        @Override public List<UUID> playersWithLightOverrides() { return new ArrayList<>(manager.getAllPlayerLights().keySet()); }
    }

    /** Internal: the {@link LightHandle} the API hands out, holding the light object it was made
     *  from. Use it as a {@link LightHandle}. */
    final class Handle implements LightHandle {
        private final Impl api;
        private final LuminaryLight light;

        Handle(Impl api, LuminaryLight light) {
            this.api = api;
            this.light = light;
        }

        private LightHandle sync() {
            if (exists()) api.manager.markUpdated(light);
            return this;
        }

        /** Makes a change and syncs it, unless the light is locked: a locked light refuses every
         *  change but its lock, notes and tags, as the editor and commands refuse them, and the call
         *  leaves it as it is. */
        private LightHandle edit(Runnable change) {
            if (light.isLocked()) return this;
            change.run();
            return sync();
        }

        @Override public UUID id() { return light.getId(); }
        @Override public String name() { return light.getName(); }
        @Override public boolean exists() { return api.manager.getLight(light.getId()).isPresent(); }
        @Override public Vec3 position() { return light.getPosition(); }
        @Override public ResourceKey<Level> dimension() { return light.getDimension(); }

        @Override public Type type() {
            return switch (light.getType()) {
                case AREA -> Type.AREA;
                case DIRECTIONAL -> Type.SPOT;
                default -> Type.POINT;
            };
        }

        @Override public float[] color() { return new float[] { light.getR(), light.getG(), light.getB() }; }
        @Override public float brightness() { return light.getBrightness(); }
        @Override public float radius() { return light.getRadius(); }
        @Override public float hardness() { return light.getHardness(); }
        @Override public String group() { return light.getGroup(); }
        @Override public boolean persistent() { return light.isPersistent(); }
        @Override public Vec3 direction() { return light.getDirection(); }
        @Override public float coneAngle() { return light.getAngle(); }
        @Override public float innerAngle() { return light.getInnerAngle(); }
        @Override public boolean locked() { return light.isLocked(); }
        @Override public String notes() { return light.getNotes(); }
        @Override public Shadows shadows() { return Shadows.values()[light.getShadowMode().ordinal()]; }
        @Override public float shadowRange() { return light.getShadowBlockRange(); }
        @Override public float glassTint() { return light.getGlassTint(); }
        @Override public int goboIndex() { return light.getGoboIndex(); }
        @Override public String goboName() { return light.getGoboName(); }

        @Override public Effect effect() {
            return switch (light.getFalloff().getMode()) {
                case FLICKER -> Effect.FLICKER;
                case PULSE -> Effect.PULSE;
                case TRIGGERED -> Effect.FADING;
                default -> Effect.NONE;
            };
        }

        @Override public boolean sequencePlaying() { return light.getAnimSequence() != null && light.isAnimSeqPlaying(); }
        @Override public Optional<UUID> attachedEntity() { return Optional.ofNullable(light.getAttachedEntityId()); }
        @Override public Optional<UUID> trackedEntity() { return Optional.ofNullable(light.getTrackedEntityId()); }
        @Override public Optional<UUID> linkedLight() { return Optional.ofNullable(light.getLinkedLightId()); }
        @Override public Map<String, String> tags() { return light.getTags(); }
        @Override public String tag(String key) { return light.getTag(key); }

        @Override public LightHandle position(Vec3 pos) {
            Impl.requirePosition(pos);
            return edit(() -> light.setPosition(pos));
        }

        @Override public LightHandle dimension(ResourceKey<Level> dimension) {
            if (dimension == null) throw new IllegalArgumentException("The dimension must not be null");
            // An attached light takes its entity's dimension every tick, as the command refuses it.
            if (light.getAttachedEntityId() != null || light.getDimension().equals(dimension)) return this;
            return edit(() -> light.setDimension(dimension));
        }

        @Override public boolean rename(String newName) {
            if (light.isLocked() || newName == null || !LightNames.isValid(newName)) return false;
            Optional<LuminaryLight> taken = api.manager.getLightByName(newName);
            if (taken.isPresent() && !taken.get().getId().equals(light.getId())) return false;
            light.setName(newName);
            sync();
            return true;
        }

        @Override public LightHandle color(float r, float g, float b) { return edit(() -> light.setBaseColor(r, g, b)); }
        @Override public LightHandle brightness(float v) { return edit(() -> light.setBrightness(v)); }

        @Override public LightHandle colorBrightness(float r, float g, float b) {
            if (light.isLocked()) return this;
            light.setBrightR(r);
            light.setBrightG(g);
            light.setBrightB(b);
            return sync();
        }

        @Override public LightHandle radius(float blocks) { return edit(() -> light.setRadius(blocks)); }
        @Override public LightHandle hardness(float v) { return edit(() -> light.setHardness(v)); }

        @Override public LightHandle falloffExponent(float exponent) {
            if (light.isLocked()) return this;
            light.setFalloffMethod(LuminaryLight.FalloffMethod.CUSTOM);
            light.setFalloffExponent(exponent);
            return sync();
        }

        @Override public LightHandle falloffRecommended() {
            if (light.isLocked()) return this;
            light.setFalloffMethod(LuminaryLight.FalloffMethod.RECOMMENDED);
            return sync();
        }

        @Override public LightHandle seedSpread(float v) { return edit(() -> light.setSeedSpread(v)); }
        @Override public LightHandle surfaceMul(float v) { return edit(() -> light.setSurfaceMul(v)); }
        @Override public LightHandle fogMul(float v) { return edit(() -> light.setFogMul(v)); }
        @Override public LightHandle absoluteMul(float v) { return edit(() -> light.setAbsoluteMul(v)); }
        @Override public LightHandle lensFlare(boolean on) { return edit(() -> light.setFx(light.getFx().withFlare(on))); }
        @Override public LightHandle lensFlare(float scale, float length, float width, int rays) {
            if (light.isLocked()) return this;
            light.setFx(light.getFx().withFlareScale(scale).withFlareLength(length).withFlareWidth(width).withFlareRays(rays));
            return sync();
        }
        @Override public LightHandle dust(boolean on) { return edit(() -> light.setFx(light.getFx().withDust(on))); }
        @Override public LightHandle dust(float density, float size) {
            if (light.isLocked()) return this;
            light.setFx(light.getFx().withDustDensity(density).withDustSize(size));
            return sync();
        }
        @Override public LightHandle subsurface(boolean on) { return edit(() -> light.setFx(light.getFx().withSss(on))); }
        @Override public LightHandle subsurface(float amount) { return edit(() -> light.setFx(light.getFx().withSssAmount(amount))); }

        @Override public LightHandle pointLight() {
            if (light.isLocked()) return this;
            light.setType(LuminaryLight.Type.POINT);
            return sync();
        }

        @Override public LightHandle areaLight(float width, float height, float rollDeg) {
            if (light.isLocked()) return this;
            light.setType(LuminaryLight.Type.AREA);
            light.setWidth(width);
            light.setHeight(height);
            light.setRoll(rollDeg);
            return sync();
        }

        @Override public LightHandle spot(Vec3 direction, float coneAngleDeg, float innerAngleDeg) {
            if (light.isLocked()) return this;
            light.setType(LuminaryLight.Type.DIRECTIONAL);
            if (Impl.usableAim(direction)) light.setDirection(direction);
            light.setAngle(coneAngleDeg);
            light.setInnerAngle(Math.min(innerAngleDeg, light.getAngle()));   // against the clamped outer cone
            return sync();
        }

        @Override public LightHandle direction(Vec3 direction) {
            if (!Impl.usableAim(direction)) return this;
            return edit(() -> light.setDirection(direction));
        }
        @Override public LightHandle coneAngle(float degrees) { return edit(() -> light.setAngle(degrees)); }

        @Override public LightHandle innerAngle(float degrees) {
            if (light.isLocked()) return this;
            light.setInnerAngle(Math.min(degrees, light.getAngle()));
            return sync();
        }

        @Override public LightHandle cameraRelative(boolean v) {
            // An attached light gets a world position every tick, which camera-relative would read as
            // an offset from the camera.
            if (v && light.getAttachedEntityId() != null) return this;
            return edit(() -> light.setCameraRelative(v));
        }

        @Override public LightHandle group(String g) {
            String group = g == null || g.isEmpty() ? null : Impl.requireValidGroupName(g);
            return edit(() -> light.setGroup(group));
        }
        @Override public LightHandle persistent(boolean p) { return edit(() -> light.setPersistent(p)); }
        @Override public LightHandle locked(boolean locked) { light.setLocked(locked); return sync(); }
        @Override public LightHandle notes(String notes) { light.setNotes(notes); return sync(); }

        @Override public LightHandle linkTo(LightHandle other) {
            if (!exists() || other == null || other.id().equals(light.getId())) return this;
            Optional<LuminaryLight> target = api.manager.getLight(other.id());
            if (target.isEmpty()) return this;
            // Either light, or a partner whose link this clears, being locked leaves all of them.
            if (LuminaryPackets.lockedInLinkChange(light, target.get(), api.manager) != null) return this;
            LuminaryPackets.clearLinkPublic(light, api.manager);
            LuminaryPackets.clearLinkPublic(target.get(), api.manager);
            light.setLinkedLightId(target.get().getId());
            target.get().setLinkedLightId(light.getId());
            api.manager.markUpdated(target.get());
            return sync();
        }

        @Override public LightHandle unlink() {
            if (!exists() || LuminaryPackets.lockedInLinkChange(light, null, api.manager) != null) return this;
            LuminaryPackets.clearLinkPublic(light, api.manager);
            return sync();
        }

        @Override public LightHandle gobo(int builtinIndex) {
            if (light.isLocked()) return this;
            light.setGoboIndex(builtinIndex);
            light.setGoboName("");
            return sync();
        }

        @Override public LightHandle gobo(String customName) {
            if (light.isLocked()) return this;
            light.setGoboName(customName == null ? "" : customName);
            return sync();
        }

        @Override public LightHandle shadows(Shadows mode) {
            if (light.isLocked()) return this;
            light.setShadowMode(LuminaryLight.ShadowMode.values()[(mode == null ? Shadows.NONE : mode).ordinal()]);
            return sync();
        }

        @Override public LightHandle shadowRange(float blocks) { return edit(() -> light.setShadowBlockRange(blocks)); }
        @Override public LightHandle glassTint(float v) { return edit(() -> light.setGlassTint(v)); }

        @Override public LightHandle tag(String key, String value) { light.setTag(key, value); return sync(); }
        @Override public LightHandle removeTag(String key) { light.setTag(key, null); return sync(); }

        @Override public LightHandle fadeTo(float target, int ticks) {
            if (light.isLocked()) return this;
            light.startFade(target, Math.max(1, ticks));   // uses the stored ease
            return sync();
        }

        @Override public LightHandle flicker(float base, float amplitude) {
            if (light.isLocked()) return this;
            light.startFlicker(base, amplitude);   // keeps the light's waveform, phase and ease
            return sync();
        }

        @Override public LightHandle pulse(float base, float amplitude, int periodTicks) {
            if (light.isLocked()) return this;
            return pulse(base, amplitude, periodTicks, waveform(), phaseOffset());
        }

        @Override public LightHandle stopEffect() {
            if (light.isLocked()) return this;
            light.stopFalloffAnim();
            return sync();
        }

        @Override public SequenceBuilder sequence(boolean loop) {
            return new SeqBuilder(this, loop);
        }

        @Override public LightHandle playSequence() { return edit(() -> light.startAnimSeq()); }
        @Override public LightHandle stopSequence() { return edit(() -> light.stopAnimSeq()); }

        @Override public LightHandle trackEntity(UUID entityUuid) { return edit(() -> light.startTracking(entityUuid)); }
        @Override public LightHandle stopTracking() { return edit(() -> light.stopTracking()); }

        @Override public LightHandle attachTo(UUID entityUuid) {
            if (light.isLocked()) return this;
            light.startAttach(entityUuid);
            light.setCameraRelative(false);
            return sync();
        }

        @Override public LightHandle attachOffset(Vec3 offset, boolean local) {
            if (light.isLocked()) return this;
            light.setAttachOffset(offset);
            light.setAttachLocalOffset(local);
            return sync();
        }

        @Override public LightHandle headlamp() {
            if (light.isLocked()) return this;
            LightFalloffHandler.setHeadlamp(light, api.server);
            return sync();
        }

        @Override public LightHandle attachRelative() {
            if (light.isLocked()) return this;
            light.setAttachRot(LuminaryLight.AttachRot.RELATIVE);
            // Capture the current aim relative to the entity's facing right now.
            if (light.getAttachedEntityId() != null) {
                Entity e = LightFalloffHandler.findEntity(api.server, light.getAttachedEntityId());
                if (e != null) {
                    light.setAttachRelDir(
                            LightFalloffHandler.worldToYawLocal(light.getDirection(), e.getYRot()));
                }
            }
            return sync();
        }

        @Override public LightHandle attachAngles(float yawOff, float pitchOff) {
            if (light.isLocked()) return this;
            light.setAttachAngleOffsets(yawOff, pitchOff);
            return sync();
        }

        @Override public LightHandle detach() { return edit(() -> light.stopAttach()); }

        @Override public float[] colorBrightness() { return new float[] { light.getBrightR(), light.getBrightG(), light.getBrightB() }; }
        @Override public float surfaceMul() { return light.getSurfaceMul(); }
        @Override public float fogMul() { return light.getFogMul(); }
        @Override public float absoluteMul() { return light.getAbsoluteMul(); }
        @Override public net.luminary.light.LightFx fx() { return light.getFx(); }
        @Override public float seedSpread() { return light.getSeedSpread(); }
        @Override public float falloffExponent() { return light.getFalloffExponent(); }
        @Override public boolean falloffCustom() { return light.getFalloffMethod() == LuminaryLight.FalloffMethod.CUSTOM; }
        @Override public boolean cameraRelative() { return light.isCameraRelative(); }
        @Override public float width() { return light.getWidth(); }
        @Override public float height() { return light.getHeight(); }
        @Override public float roll() { return light.getRoll(); }
        @Override public boolean softBlockDimming() { return light.isBlockShadows(); }
        @Override public Waveform waveform() { return Waveform.values()[light.getFalloff().getWaveformType().ordinal()]; }
        @Override public float phaseOffset() { return light.getFalloff().getPhaseOffset(); }
        @Override public Ease ease() { return Ease.values()[light.getFalloff().getEaseCurve().ordinal()]; }
        @Override public AttachMode attachMode() { return AttachMode.values()[light.getAttachRot().ordinal()]; }
        @Override public Vec3 attachOffset() { return light.getAttachOffset(); }
        @Override public boolean attachLocal() { return light.isAttachLocalOffset(); }
        @Override public float[] attachAngles() { return new float[] { light.getAttachYawOff(), light.getAttachPitchOff() }; }

        @Override public LightHandle size(float width, float height) {
            if (light.isLocked()) return this;
            light.setWidth(width);
            light.setHeight(height);
            return sync();
        }

        @Override public LightHandle roll(float degrees) { return edit(() -> light.setRoll(degrees)); }
        @Override public LightHandle softBlockDimming(boolean on) { return edit(() -> light.setBlockShadows(on)); }

        @Override public LightHandle duplicate() {
            if (!exists()) return this;
            // As light copy names it: a copy name that would not be valid takes the next lightN.
            String copyName = api.manager.generateCopyName(light.getName());
            if (!LightNames.isValid(copyName)) copyName = api.manager.nextName();
            LuminaryLight copy = api.manager.createLight(copyName, light.getPosition(), light.getDimension());
            copy.copyPropertiesFrom(light);
            api.manager.markUpdated(copy);
            return new Handle(api, copy);
        }

        @Override public LightHandle moveTo(Vec3 target, int ticks) { return moveTo(target, ticks, Ease.LINEAR); }

        @Override public LightHandle moveTo(Vec3 target, int ticks, Ease ease) {
            if (light.isLocked() || target == null) return this;
            light.startPositionFade(target, Math.max(1, ticks),
                    LuminaryLight.FalloffProfile.EaseCurve.values()[(ease == null ? Ease.LINEAR : ease).ordinal()]);
            return sync();
        }

        @Override public LightHandle aimTo(Vec3 direction, int ticks) { return aimTo(direction, ticks, Ease.LINEAR); }

        @Override public LightHandle aimTo(Vec3 direction, int ticks, Ease ease) {
            if (light.isLocked() || !Impl.usableAim(direction)) return this;
            light.startDirectionAnim(direction, Math.max(1, ticks),
                    LuminaryLight.FalloffProfile.EaseCurve.values()[(ease == null ? Ease.LINEAR : ease).ordinal()]);
            return sync();
        }

        @Override public LightHandle coneAngleTo(float degrees, int ticks) {
            if (light.isLocked()) return this;
            light.startConeAnim(degrees, Math.max(1, ticks));
            return sync();
        }

        @Override public LightHandle fadeTo(float target, int ticks, Ease ease) {
            if (light.isLocked()) return this;
            light.startFade(target, Math.max(1, ticks),
                    LuminaryLight.FalloffProfile.EaseCurve.values()[(ease == null ? Ease.LINEAR : ease).ordinal()]);
            return sync();
        }

        @Override public LightHandle pulse(float base, float amplitude, int periodTicks, Waveform waveform, float phaseOffset) {
            if (light.isLocked()) return this;
            light.startPulse(base, amplitude, Math.max(1, periodTicks));   // keeps the light's ease
            // On the new pulse and on a paused flicker or pulse, as waveform() and phaseOffset() set them.
            light.setStyle(LuminaryLight.FalloffProfile.WaveformType.values()[(waveform == null ? Waveform.SINE : waveform).ordinal()],
                    phaseOffset, null);
            return sync();
        }

        // The style setters go through setStyle, so a paused flicker or pulse takes the value too.
        @Override public LightHandle waveform(Waveform waveform) {
            if (light.isLocked()) return this;
            light.setStyle(LuminaryLight.FalloffProfile.WaveformType.values()[(waveform == null ? Waveform.SINE : waveform).ordinal()],
                    Float.NaN, null);
            return sync();
        }

        @Override public LightHandle phaseOffset(float value) { return edit(() -> light.setStyle(null, value, null)); }

        @Override public LightHandle ease(Ease ease) {
            if (light.isLocked()) return this;
            light.setStyle(null, Float.NaN,
                    LuminaryLight.FalloffProfile.EaseCurve.values()[(ease == null ? Ease.LINEAR : ease).ordinal()]);
            return sync();
        }

        @Override public LightHandle attachFixed() {
            if (light.isLocked()) return this;
            light.setAttachRot(LuminaryLight.AttachRot.FIXED);
            return sync();
        }

        @Override public boolean exportTo(String filename) {
            return exists() && ImportExportManager.exportLight(api.server, light.getName(), filename);
        }

        @Override public Optional<String> exportToString() {
            if (!exists()) return Optional.empty();
            return Optional.ofNullable(ImportExportManager.exportLightToClipboardString(api.server, light.getName()));
        }

        @Override public void remove() { api.manager.removeLight(light.getId()); }
    }

    /** Internal: collects properties on an unregistered light; {@link #create()} hands it to the
     *  manager once. Use it as a {@link LightBuilder}. */
    final class Builder implements LightBuilder {
        private final Impl api;
        private final LuminaryLight light;
        private String name;

        Builder(Impl api, Type type) {
            this.api = api;
            this.light = new LuminaryLight(UUID.randomUUID(), "", new Vec3(0, 64, 0));
            switch (type) {
                case SPOT -> {
                    light.setType(LuminaryLight.Type.DIRECTIONAL);
                    light.setDirection(new Vec3(0, -1, 0));
                }
                case AREA -> {
                    light.setType(LuminaryLight.Type.AREA);
                    light.setWidth(2f);
                    light.setHeight(2f);
                }
                default -> light.setType(LuminaryLight.Type.POINT);
            }
        }

        @Override public LightBuilder name(String name) { this.name = name; return this; }
        @Override public LightBuilder at(double x, double y, double z) { light.setPosition(new Vec3(x, y, z)); return this; }
        @Override public LightBuilder at(Vec3 position) { light.setPosition(Impl.requirePosition(position)); return this; }

        @Override public LightBuilder dimension(ResourceKey<Level> dimension) {
            if (dimension == null) throw new IllegalArgumentException("The dimension must not be null");
            light.setDimension(dimension);   // before create() sends the light
            return this;
        }

        @Override public LightBuilder color(float r, float g, float b) { light.setColor(r, g, b); return this; }

        @Override public LightBuilder color(int rgb) {
            light.setColor(((rgb >> 16) & 0xFF) / 255f, ((rgb >> 8) & 0xFF) / 255f, (rgb & 0xFF) / 255f);
            return this;
        }

        @Override public LightBuilder brightness(float v) { light.setBrightness(v); return this; }

        @Override public LightBuilder colorBrightness(float r, float g, float b) {
            light.setBrightR(r);
            light.setBrightG(g);
            light.setBrightB(b);
            return this;
        }

        @Override public LightBuilder radius(float blocks) { light.setRadius(blocks); return this; }
        @Override public LightBuilder hardness(float v) { light.setHardness(v); return this; }

        @Override public LightBuilder falloffExponent(float exponent) {
            light.setFalloffMethod(LuminaryLight.FalloffMethod.CUSTOM);
            light.setFalloffExponent(exponent);
            return this;
        }

        @Override public LightBuilder seedSpread(float v) { light.setSeedSpread(v); return this; }
        @Override public LightBuilder surfaceMul(float v) { light.setSurfaceMul(v); return this; }
        @Override public LightBuilder fogMul(float v) { light.setFogMul(v); return this; }
        @Override public LightBuilder absoluteMul(float v) { light.setAbsoluteMul(v); return this; }
        @Override public LightBuilder lensFlare(boolean on) { light.setFx(light.getFx().withFlare(on)); return this; }
        @Override public LightBuilder lensFlare(float scale, float length, float width, int rays) {
            light.setFx(light.getFx().withFlareScale(scale).withFlareLength(length).withFlareWidth(width).withFlareRays(rays));
            return this;
        }
        @Override public LightBuilder dust(boolean on) { light.setFx(light.getFx().withDust(on)); return this; }
        @Override public LightBuilder dust(float density, float size) {
            light.setFx(light.getFx().withDustDensity(density).withDustSize(size));
            return this;
        }
        @Override public LightBuilder subsurface(boolean on) { light.setFx(light.getFx().withSss(on)); return this; }
        @Override public LightBuilder subsurface(float amount) { light.setFx(light.getFx().withSssAmount(amount)); return this; }

        @Override public LightBuilder aim(double x, double y, double z) { return aim(new Vec3(x, y, z)); }

        @Override public LightBuilder aim(Vec3 direction) {
            if (!Impl.usableAim(direction)) return this;
            light.setType(LuminaryLight.Type.DIRECTIONAL);
            light.setDirection(direction);
            return this;
        }

        @Override public LightBuilder cone(float outerDeg, float innerDeg) {
            light.setType(LuminaryLight.Type.DIRECTIONAL);
            light.setAngle(outerDeg);
            light.setInnerAngle(Math.min(innerDeg, light.getAngle()));   // against the clamped outer cone
            return this;
        }

        @Override public LightBuilder size(float width, float height, float rollDeg) {
            light.setType(LuminaryLight.Type.AREA);
            light.setWidth(width);
            light.setHeight(height);
            light.setRoll(rollDeg);
            return this;
        }

        @Override public LightBuilder cameraRelative(boolean v) { light.setCameraRelative(v); return this; }
        @Override public LightBuilder group(String group) {
            light.setGroup(group == null || group.isEmpty() ? null : Impl.requireValidGroupName(group));
            return this;
        }
        @Override public LightBuilder persistent(boolean p) { light.setPersistent(p); return this; }
        @Override public LightBuilder locked(boolean locked) { light.setLocked(locked); return this; }
        @Override public LightBuilder notes(String notes) { light.setNotes(notes); return this; }

        @Override public LightBuilder gobo(int builtinIndex) {
            light.setGoboIndex(builtinIndex);
            light.setGoboName("");
            return this;
        }

        @Override public LightBuilder gobo(String customName) {
            light.setGoboName(customName == null ? "" : customName);
            return this;
        }

        @Override public LightBuilder shadows(Shadows mode) {
            light.setShadowMode(LuminaryLight.ShadowMode.values()[(mode == null ? Shadows.NONE : mode).ordinal()]);
            return this;
        }

        @Override public LightBuilder shadowRange(float blocks) { light.setShadowBlockRange(blocks); return this; }
        @Override public LightBuilder glassTint(float v) { light.setGlassTint(v); return this; }
        @Override public LightBuilder softBlockDimming(boolean on) { light.setBlockShadows(on); return this; }
        @Override public LightBuilder tag(String key, String value) { light.setTag(key, value); return this; }

        @Override public LightHandle create() {
            if (name != null && !name.isEmpty()) {
                Impl.requireValidName(name, "light name");
                if (api.manager.getLightByName(name).isPresent()) {
                    throw new IllegalArgumentException("A light named '" + name + "' already exists");
                }
                light.setName(name);
            } else {
                light.setName(api.manager.nextName());
            }
            api.manager.addLight(light);
            return new Handle(api, light);
        }
    }

    /** Internal: the {@link SequenceBuilder} {@link LightHandle#sequence(boolean)} returns. Use it as
     *  a {@link SequenceBuilder}. */
    final class SeqBuilder implements SequenceBuilder {
        private final Handle handle;
        private final LuminaryLight.AnimSequence seq;
        private LuminaryLight.AnimKeyframe last;

        SeqBuilder(Handle handle, boolean loop) {
            this.handle = handle;
            this.seq = new LuminaryLight.AnimSequence(loop);
        }

        @Override public SequenceBuilder key(int tick, float brightness, float r, float g, float b) {
            // The server refuses a timeline from the editor that holds such a value, so one kept here
            // would have every Timeline window edit of the light refused.
            if (!allFinite(brightness, r, g, b)) {
                last = null;   // its pos, dir and ease are ignored too, not put on the key before it
                return this;
            }
            last = new LuminaryLight.AnimKeyframe(Math.max(0, tick), brightness, r, g, b,
                    LuminaryLight.FalloffProfile.EaseCurve.LINEAR);
            seq.keyframes.add(last);
            return this;
        }

        @Override public SequenceBuilder pos(double x, double y, double z) {
            if (last != null && allFinite((float) x, (float) y, (float) z)) {
                last.posX = (float) x;
                last.posY = (float) y;
                last.posZ = (float) z;
            }
            return this;
        }

        @Override public SequenceBuilder dir(double x, double y, double z) {
            if (last != null && allFinite((float) x, (float) y, (float) z)) {
                last.dirX = (float) x;
                last.dirY = (float) y;
                last.dirZ = (float) z;
            }
            return this;
        }

        /** True when every value is a number and not infinite. A double too large for a float counts
         *  as infinite, as it is stored as one. */
        private static boolean allFinite(float... values) {
            for (float v : values) if (!Float.isFinite(v)) return false;
            return true;
        }

        @Override public SequenceBuilder ease(Ease ease) {
            if (last != null) {
                last.ease = LuminaryLight.FalloffProfile.EaseCurve.values()[(ease == null ? Ease.LINEAR : ease).ordinal()];
            }
            return this;
        }

        @Override public LightHandle apply() {
            if (handle.light.isLocked()) return handle;   // a locked light keeps its timeline
            int total = 0;
            for (LuminaryLight.AnimKeyframe k : seq.keyframes) total = Math.max(total, k.tickOffset);
            seq.durationTicks = total;
            handle.light.setAnimSequence(seq);
            handle.light.stopAnimSeq();
            handle.sync();
            return handle;
        }
    }

    /** Internal: the {@link SceneHandle} the API hands out, holding the scene object it was made
     *  from. Use it as a {@link SceneHandle}. */
    final class Scene implements SceneHandle {
        private final Impl api;
        private final LuminaryScene scene;

        Scene(Impl api, LuminaryScene scene) {
            this.api = api;
            this.scene = scene;
        }

        private SceneHandle sync() {
            SceneManager.get().setDirty();
            LuminaryPackets.sendSyncScenes(api.server);
            return this;
        }

        @Override public UUID id() { return scene.getId(); }
        @Override public String name() { return scene.getName(); }
        @Override public boolean isActive() { return scene.isActive(); }
        @Override public int fadeTicks() { return scene.getFadeInTicks(); }
        @Override public List<UUID> lightIds() { return scene.getLightIdsView(); }

        @Override public SceneHandle fadeTicks(int ticks) {
            scene.setFadeInTicks(ticks);
            return sync();
        }

        @Override public SceneHandle rename(String newName) {
            if (newName == null || !LightNames.isValid(newName)) return this;
            if (SceneManager.get().findByName(newName).map(s -> !s.getId().equals(scene.getId())).orElse(false)) return this;
            scene.setName(newName);
            return sync();
        }

        @Override public SceneHandle activate() {
            SceneManager.get().activateWithFade(scene, api.manager);
            return sync();
        }

        @Override public SceneHandle activate(int fadeTicks) {
            SceneManager.get().activateWithFade(scene, api.manager, Math.max(0, fadeTicks));
            return sync();
        }

        @Override public SceneHandle deactivate() {
            SceneManager.get().deactivate(scene, api.manager);
            return sync();
        }

        @Override public SceneHandle deactivate(int fadeTicks) {
            SceneManager.get().deactivateWithFade(scene, api.manager, Math.max(1, fadeTicks));
            return sync();
        }

        @Override public SceneHandle crossfadeTo(int fadeTicks) {
            SceneManager.get().crossfade(scene, api.manager, Math.max(1, fadeTicks));
            return sync();
        }

        @Override public int timeTrigger() { return scene.getTimeTriggerTick(); }

        @Override public SceneHandle timeTrigger(int dayTick) {
            scene.setTimeTriggerTick(dayTick);
            return sync();
        }

        @Override public SceneHandle clearTimeTrigger() {
            scene.setTimeTriggerTick(-1);
            return sync();
        }

        @Override public boolean exportTemplate(String filename) {
            if (SceneManager.get().findById(scene.getId()).isEmpty()) return false;   // dead handle
            return ImportExportManager.exportSceneTemplate(api.server, scene.getName(), filename);
        }

        @Override public SceneHandle add(LightHandle light) {
            SceneManager.get().addLight(scene, light.id());
            // The light keeps its own scene list too (HUD label, light info, lights.json).
            api.manager.getLight(light.id()).ifPresent(l -> {
                if (!l.getSceneIds().contains(scene.getId())) {
                    l.getSceneIds().add(scene.getId());
                    api.manager.markUpdated(l);
                }
            });
            return sync();
        }

        @Override public int capture() {
            int n = SceneManager.get().capture(scene, api.manager);
            return n;
        }

        @Override public SceneHandle capture(LightHandle light) {
            if (light == null) return this;
            api.manager.getLight(light.id()).ifPresent(l -> {
                SceneManager.get().captureLook(scene, l);
                if (!l.getSceneIds().contains(scene.getId())) {
                    l.getSceneIds().add(scene.getId());
                    api.manager.markUpdated(l);
                }
            });
            return sync();
        }

        @Override public SceneHandle remove(LightHandle light) {
            SceneManager.get().removeLight(scene, light.id());
            api.manager.getLight(light.id()).ifPresent(l -> {
                if (l.getSceneIds().remove(scene.getId())) api.manager.markUpdated(l);
            });
            return sync();
        }

        @Override public void delete() {
            // The lights keep their own scene lists too, as scene delete clears them. A copy of the
            // list, as a listener may add or remove a light.
            for (LuminaryLight l : new ArrayList<>(api.manager.getAllLights())) {
                if (l.getSceneIds().remove(scene.getId())) api.manager.markUpdated(l);
            }
            SceneManager.get().delete(scene.getId());
            LuminaryPackets.sendSyncScenes(api.server);
        }
    }

    /** Internal: the {@link GroupHandle} the API hands out, holding only the group name. Use it as a
     *  {@link GroupHandle}. */
    final class Group implements GroupHandle {
        private final Impl api;
        private final String name;

        Group(Impl api, String name) {
            this.api = api;
            this.name = name;
        }

        private List<LuminaryLight> members() {
            List<LuminaryLight> out = new ArrayList<>();
            for (LuminaryLight l : api.manager.getAllLights()) {
                if (name.equalsIgnoreCase(l.getGroup())) out.add(l);
            }
            return out;
        }

        private GroupHandle groupsChanged() {
            LightGroupManager.get().setDirty();
            LuminaryPackets.sendSyncGroupData(api.server);
            return this;
        }

        @Override public String name() { return name; }

        @Override public List<LightHandle> lights() {
            List<LightHandle> out = new ArrayList<>();
            for (LuminaryLight l : members()) out.add(new Handle(api, l));
            return out;
        }

        @Override public boolean isOn() {
            return LightGroupManager.get().isOn(name);   // the same test toggle() goes by
        }

        @Override public GroupHandle brightness(float v) {
            LightGroupManager.get().setGroupBrightness(name, v, api.server);
            return this;
        }

        @Override public GroupHandle color(float r, float g, float b) {
            LightGroupManager.get().setGroupColor(name, r, g, b, api.server);
            return this;
        }

        @Override public GroupHandle toggle() {
            LightGroupManager.get().toggle(name, api.server);
            return this;
        }

        @Override public GroupHandle fadeIn(int ticks) {
            for (LuminaryLight l : members()) {
                if (l.isLocked()) continue;
                l.restoreRemembering(Math.max(1, ticks), l.fadeInFallback());   // back to the level fadeOut remembered
                api.manager.markUpdated(l);
            }
            return this;
        }

        @Override public GroupHandle fadeOut(int ticks) {
            for (LuminaryLight l : members()) {
                if (l.isLocked()) continue;
                l.darkenRemembering(Math.max(1, ticks));
                api.manager.markUpdated(l);
            }
            return this;
        }

        @Override public GroupHandle flicker(float amplitude) {
            for (LuminaryLight l : members()) {
                if (l.isLocked()) continue;
                // Amplitude 0 is no flicker: stop one that runs, never light a dark light.
                if (amplitude <= 0f) { l.stopLoopingAnim(); api.manager.markUpdated(l); continue; }
                l.startFlicker(l.getStableAnimBase(), amplitude);   // each light keeps its waveform, phase and ease
                api.manager.markUpdated(l);
            }
            return this;
        }

        @Override public GroupHandle pulse(float amplitude, int periodTicks) {
            for (LuminaryLight l : members()) {
                if (l.isLocked()) continue;
                if (amplitude <= 0f) { l.stopLoopingAnim(); api.manager.markUpdated(l); continue; }
                l.startPulse(l.getStableAnimBase(), amplitude, Math.max(1, periodTicks));   // each light keeps its waveform, phase and ease
                api.manager.markUpdated(l);
            }
            return this;
        }

        @Override public GroupHandle stopEffect() {
            for (LuminaryLight l : members()) {
                if (l.isLocked()) continue;
                l.stopFalloffAnim();
                api.manager.markUpdated(l);
            }
            return this;
        }

        @Override public float[] tint() {
            float[] t = LightGroupManager.get().getTint(name);
            return t == null ? null : t.clone();
        }

        @Override public GroupHandle tint(float r, float g, float b) {
            // A tint makes the name a group, so none and - never take one.
            if (LightNames.meansNoGroup(name)) Impl.requireValidGroupName(name);
            LightGroupManager.get().setTint(name, r, g, b);
            return groupsChanged();
        }

        @Override public GroupHandle clearTint() {
            LightGroupManager.get().clearTint(name);
            return groupsChanged();
        }

        @Override public String parent() { return LightGroupManager.get().getParent(name); }

        @Override public GroupHandle parent(String parentGroup) {
            if (parentGroup == null || parentGroup.isEmpty()) return unparent();
            // The link makes both names groups. The parent must be a valid name, as for a light's group;
            // this group's own name only when the link is what would make it a group.
            Impl.requireValidGroupName(parentGroup);
            if (!LightGroupManager.get().groupExists(name)) Impl.requireValidGroupName(name);
            if (!LightGroupManager.get().setParent(name, parentGroup)) {
                throw new IllegalArgumentException("Parenting '" + name + "' under '" + parentGroup + "' would make a loop");
            }
            return groupsChanged();
        }

        @Override public GroupHandle unparent() {
            LightGroupManager.get().unparent(name);
            return groupsChanged();
        }

        @Override public GroupHandle rename(String newName) {
            Impl.requireValidGroupName(newName);
            if (!LightGroupManager.get().renameGroup(name, newName, api.manager)) {
                throw new IllegalArgumentException("Cannot rename group '" + name + "' to '" + newName + "'");
            }
            LuminaryPackets.sendSyncGroupData(api.server);
            return new Group(api, newName);
        }

        @Override public List<String> exclusiveSets() {
            List<String> out = new ArrayList<>();
            for (Map.Entry<String, Set<String>> e : LightGroupManager.get().getAllExclusiveSets().entrySet()) {
                for (String g : e.getValue()) if (g.equalsIgnoreCase(name)) { out.add(e.getKey()); break; }
            }
            return out;
        }
    }

    /** Internal: the {@link PlayerHandle} the API hands out, holding only the player id. Use it as a
     *  {@link PlayerHandle}. */
    final class Player implements PlayerHandle {
        private final Impl api;
        private final UUID playerId;

        Player(Impl api, UUID playerId) {
            this.api = api;
            this.playerId = playerId;
        }

        @Override public UUID id() { return playerId; }

        @Override public PostProcess postProcess() {
            LightManager.PlayerPp pp = api.manager.getPlayerPp(playerId);
            return pp == null ? null : new PostProcess(pp.exposureBias(), pp.saturation(), pp.contrast(), pp.bloom());
        }

        @Override public PlayerHandle postProcess(float exposure, float saturation, float contrast, float bloom) {
            api.manager.setPlayerPp(playerId, api.manager.playerNameFor(playerId), exposure, saturation, contrast, bloom);
            return this;
        }

        @Override public PlayerHandle resetPostProcess() {
            api.manager.clearPlayerPp(playerId);
            return this;
        }

        /** Overrides only ever target a live light; a dead or null handle is a no-op. */
        private static boolean live(LightHandle light) {
            return light != null && light.exists();
        }

        @Override public PlayerHandle lightColor(LightHandle light, float r, float g, float b) {
            if (live(light)) api.manager.setPlayerLightColor(playerId, light.id(), r, g, b);
            return this;
        }

        @Override public PlayerHandle lightBrightness(LightHandle light, float value) {
            if (live(light)) api.manager.setPlayerLightBrightness(playerId, light.id(), value);
            return this;
        }

        @Override public PlayerHandle hideLight(LightHandle light, boolean hidden) {
            if (live(light)) api.manager.setPlayerLightHidden(playerId, light.id(), hidden);
            return this;
        }

        @Override public PlayerHandle clearLight(LightHandle light) {
            if (light != null) api.manager.clearPlayerLight(playerId, light.id());
            return this;
        }

        @Override public PlayerHandle clearLights() {
            api.manager.clearPlayerLights(playerId);
            return this;
        }

        @Override public Map<UUID, LightOverride> lightOverrides() {
            Map<UUID, LightOverride> out = new LinkedHashMap<>();
            for (Map.Entry<UUID, LightManager.PlayerLight> e : api.manager.getPlayerLights(playerId).entrySet()) {
                LightManager.PlayerLight p = e.getValue();
                out.put(e.getKey(), new LightOverride(p.r(), p.g(), p.b(), p.brightness(), p.hidden()));
            }
            return out;
        }
    }

    /** Internal: the {@link PaletteHandle} the API hands out, holding only the palette name. Use it
     *  as a {@link PaletteHandle}. */
    final class Palette implements PaletteHandle {
        private final Impl api;
        private final String name;

        Palette(Impl api, String name) {
            this.api = api;
            this.name = name;
        }

        private Optional<ColourPalette> backing() { return PaletteManager.get().find(name); }

        @Override public String name() { return name; }

        @Override public Map<String, float[]> entries() {
            Map<String, float[]> out = new LinkedHashMap<>();
            backing().ifPresent(p -> {
                for (ColourPalette.Entry e : p.getEntries()) out.put(e.getName(), new float[] { e.getR(), e.getG(), e.getB() });
            });
            return out;
        }

        @Override public Optional<float[]> entry(String entryName) {
            if (entryName == null) return Optional.empty();
            return backing().flatMap(p -> p.getEntry(entryName))
                    .map(e -> new float[] { e.getR(), e.getG(), e.getB() });
        }

        @Override public boolean addColor(String entryName, float r, float g, float b) {
            if (entryName == null || entryName.isBlank()) return false;
            return PaletteManager.get().addColor(name, entryName, r, g, b);
        }

        @Override public boolean removeColor(String entryName) {
            if (entryName == null) return false;
            return PaletteManager.get().removeColor(name, entryName);
        }

        @Override public boolean applyTo(String entryName, LightHandle light) {
            Optional<float[]> c = entry(entryName);
            if (c.isEmpty() || light == null || !light.exists() || light.locked()) return false;
            float[] v = c.get();
            light.color(v[0], v[1], v[2]);
            return true;
        }

        @Override public void delete() { PaletteManager.get().delete(name); }
    }

    /** Internal: the {@link PresetHandle} the API hands out, holding only the preset name. Use it as
     *  a {@link PresetHandle}. */
    final class Preset implements PresetHandle {
        private final Impl api;
        private final String name;

        Preset(Impl api, String name) {
            this.api = api;
            this.name = name;
        }

        @Override public String name() { return name; }

        @Override public PresetHandle applyTo(LightHandle light) {
            if (light == null) return this;
            Optional<LightPreset> p = PresetManager.get().find(name);
            Optional<LuminaryLight> l = api.manager.getLight(light.id());
            if (p.isPresent() && l.isPresent() && !l.get().isLocked()) {
                // A gobo image in this machine's own projectors folder is stored first, as the
                // command and the editor do.
                if (!p.get().goboFile().isEmpty()) {
                    net.luminary.projector.ProjectorAssets.importFromConfig(api.server, p.get().goboFile());
                }
                p.get().applyTo(l.get());
                api.manager.markUpdated(l.get());
            }
            return this;
        }

        @Override public void delete() {
            if (PresetManager.get().delete(name)) LuminaryPackets.sendSyncPresets(api.server);
        }

        @Override public PresetHandle rename(String newName) {
            PresetManager.RenameResult r = PresetManager.get().rename(name, newName);
            String reason = switch (r.outcome()) {
                case RENAMED -> null;
                case BLANK_NAME -> "the new name is blank";
                case UNKNOWN_PRESET -> "the preset no longer exists";
                case SAME_NAME -> "it already has that name";
                case NAME_TAKEN -> "a preset named '" + r.newName() + "' already exists";
            };
            if (reason != null) throw new IllegalArgumentException("Cannot rename preset '" + name + "': " + reason);
            LuminaryPackets.sendSyncPresets(api.server);
            return new Preset(api, r.newName());
        }
    }
}
