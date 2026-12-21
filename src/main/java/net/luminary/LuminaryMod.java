package net.luminary;

//? if fabric {
import net.fabricmc.api.ModInitializer;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
//?}
import net.minecraft.server.MinecraftServer;
import net.luminary.command.LuminaryCommand;
import net.luminary.group.GroupSerializer;
import net.luminary.group.LightGroupManager;
import net.luminary.light.LightFalloffHandler;
import net.luminary.light.LightManager;
import net.luminary.light.LightSerializer;
import net.luminary.network.LuminaryPackets;
import net.luminary.palette.PaletteManager;
import net.luminary.preset.PresetManager;
import net.luminary.scene.SceneManager;
import net.luminary.scene.SceneSerializer;
import net.luminary.util.Plural;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Luminary's common entry point, for dedicated servers and the integrated server alike. On Fabric
 * it is the mod initialiser; on NeoForge {@code LuminaryNeoForge} calls the same static methods. It
 * registers the packets and commands, loads each world's lights, scenes, groups, palettes and
 * presets when a server starts, runs the animations and the save timer every server tick, and saves
 * everything when the server stops.
 */
public class LuminaryMod
//? if fabric {
        implements ModInitializer
//?}
{

    /** The mod id, also the namespace of Luminary's packets and resources. */
    public static final String MOD_ID = "luminary";
    /** Luminary's shared log. */
    public static final Logger LOGGER = LoggerFactory.getLogger(MOD_ID);

    private static final int SAVE_INTERVAL_TICKS      = 200;
    private static final int FLASHBACK_HEARTBEAT_TICKS = 20;
    private static int  saveThrottle     = 0;
    private static int  flashbackCounter = 0;
    private static long prevTimeOfDay    = -1;

//? if fabric {
    /** Fabric's entry point: runs {@link #init} and hooks the server start, tick and stop events. */
    @Override
    public void onInitialize() {
        init();
        ServerLifecycleEvents.SERVER_STARTED.register(LuminaryMod::onServerStarted);
        ServerTickEvents.END_SERVER_TICK.register(LuminaryMod::onServerTick);
        ServerLifecycleEvents.SERVER_STOPPING.register(LuminaryMod::onServerStopping);
        LOGGER.info("Luminary initialised.");
    }
//?}

    /** Loader-neutral startup: packet + command wiring. Each loader's entry calls this once. */
    public static void init() {
        LuminaryPackets.register();
        LuminaryCommand.register();
    }

    /**
     * Sets up the managers for a server that has just started and loads the world's files from
     * {@code world/luminary/}: lights, settings, scenes, groups, palettes, presets and projector
     * images. Missing files give an empty world. Runs on the server thread.
     */
    public static void onServerStarted(MinecraftServer server) {
        prevTimeOfDay = -1;   // static: a previous singleplayer session must not seed the trigger check
            LightManager.init(server);
            // The lights of a group named none or -, from an earlier build, are logged in one line
            // per group, though they are read again as scenes' stored looks of them.
            SceneSerializer.Loaded savedScenes;
            LightSerializer.beginNoGroupNotes();
            try {
                LightManager.get().setLights(LightSerializer.load(server));
                LightSerializer.loadConfig(server, LightManager.get());
                SceneManager.init();
                savedScenes = SceneSerializer.loadAll(server);
            } finally {
                LightSerializer.endNoGroupNotes();
            }
            SceneManager.get().setScenes(savedScenes.scenes());
            SceneManager.get().setSequence(savedScenes.sequence(), savedScenes.sequenceIndex());
            LightGroupManager.init();
            GroupSerializer.load(server, LightGroupManager.get());
            LightManager.get().notifyLoaded();
            PaletteManager.init(server);
            PresetManager.init();
            PresetManager.get().load(server);
            net.luminary.projector.ProjectorAssets.load(server);
            LOGGER.info("Luminary loaded {}, {}, {}, {}.",
                    Plural.of(LightManager.get().getAllLights().size(), "light"),
                    Plural.of(SceneManager.get().getAll().size(), "scene"),
                    Plural.of(PaletteManager.get().getAll().size(), "palette"),
                    Plural.of(PresetManager.get().getAll().size(), "preset"));
    }

    /**
     * Runs at the end of every server tick: sends a player who has changed level that level's lights,
     * plays the light animations, re-sends every light that is
     * not animating once a second (so a replay recorder always has the full state),
     * and with it tells operators of a world file it would not save over, fires scene time triggers
     * when the time of day passes them, and writes any changed file once something has been waiting
     * to save for 200 ticks (about ten seconds).
     */
    public static void onServerTick(MinecraftServer server) {
        {
            // First, so the animation syncs below already reach each player in the level they are in.
            LuminaryPackets.resyncDimensions(server);
            LightFalloffHandler.tick(server);
            net.luminary.projector.ProjectorAssets.tick(server);

            // Heartbeat: re-broadcast all lights once per second so a replay mod that records
            // S2C packets mid-session has current state for static lights, not just animated ones.
            flashbackCounter++;
            if (flashbackCounter >= FLASHBACK_HEARTBEAT_TICKS) {
                flashbackCounter = 0;
                LightManager hbm = LightManager.get();
                if (hbm != null && !hbm.getAllLights().isEmpty()) {
                    for (net.luminary.light.LuminaryLight l : hbm.getAllLights()) {
                        // Skip lights that are animating: LightFalloffHandler already sent them this
                        // tick. A fade counts only while it has ticks left, as one with none sends
                        // nothing and would otherwise never be sent here.
                        net.luminary.light.LuminaryLight.FalloffProfile.Mode mode = l.getFalloff().getMode();
                        boolean animating = mode == net.luminary.light.LuminaryLight.FalloffProfile.Mode.FLICKER
                                || mode == net.luminary.light.LuminaryLight.FalloffProfile.Mode.PULSE
                                || (mode == net.luminary.light.LuminaryLight.FalloffProfile.Mode.TRIGGERED
                                        && l.getFadeRemainingTicks() > 0)
                                || (l.getAnimSequence() != null && l.isAnimSeqPlaying());
                        if (!animating) LuminaryPackets.sendUpdateLight(server, l);
                    }
                }
                tellOpsOfRefusedSaves(server);
            }

            // Time-of-day scene triggers
            long tod = server.overworld().getDayTime() % 24000;
            if (prevTimeOfDay >= 0) {
                SceneManager todSm = SceneManager.get();
                LightManager todLm = LightManager.get();
                if (todSm != null && todLm != null) {
                    boolean synced = false;
                    for (net.luminary.scene.LuminaryScene scene : new java.util.ArrayList<>(todSm.getAll())) {
                        if (todSm.findById(scene.getId()).isEmpty()) continue;   // deleted by a listener
                        int trigger = scene.getTimeTriggerTick();
                        if (trigger < 0 || scene.isActive()) continue;
                        boolean crossed = prevTimeOfDay <= tod
                                ? (prevTimeOfDay < trigger && tod >= trigger)
                                : (prevTimeOfDay < trigger || tod >= trigger);
                        if (crossed) { todSm.activateWithFade(scene, todLm); synced = true; }
                    }
                    if (synced) LuminaryPackets.sendSyncScenes(server);
                }
            }
            prevTimeOfDay = tod;

            LightManager manager = LightManager.get();
            SceneManager sm = SceneManager.get();
            boolean lightsDirty = manager != null && manager.isDirty();
            boolean scenesDirty = sm != null && sm.isDirty();
            PaletteManager pm = PaletteManager.get();
            boolean palettesDirty = pm != null && pm.isDirty();
            PresetManager presetMgr = PresetManager.get();
            boolean presetsDirty = presetMgr != null && presetMgr.isDirty();
            LightGroupManager gmTick = LightGroupManager.get();
            boolean groupsDirty = gmTick != null && gmTick.isDirty();
            boolean ambientDirty = manager != null && manager.isAmbientDirty();
            boolean ppDirty = manager != null && manager.isPpDirty();

            if (lightsDirty || scenesDirty || palettesDirty || presetsDirty || groupsDirty || ambientDirty || ppDirty) {
                saveThrottle++;
                if (saveThrottle >= SAVE_INTERVAL_TICKS) {
                    if (lightsDirty)   { LightSerializer.save(server, manager.getAllLights()); manager.clearDirty(); }
                    if (scenesDirty)   { SceneSerializer.save(server, sm); sm.clearDirty(); }
                    if (palettesDirty) { pm.save(server); pm.clearDirty(); }
                    if (presetsDirty)  { presetMgr.save(server); }
                    if (groupsDirty)   { GroupSerializer.save(server, gmTick); }
                    if (ambientDirty || ppDirty) { LightSerializer.saveConfig(server, manager); manager.clearAmbientDirty(); manager.clearPpDirty(); }
                    saveThrottle = 0;
                }
            } else {
                saveThrottle = 0;
            }
        }
    }

    /**
     * Tells every operator online, once per file, about a world file Luminary would not save over
     * because it could not be read at load, and where the changes went instead (see
     * {@link net.luminary.io.SafeJsonFile}). With no operator online it waits for one to join.
     */
    private static void tellOpsOfRefusedSaves(MinecraftServer server) {
        java.util.List<net.minecraft.server.level.ServerPlayer> ops = new java.util.ArrayList<>();
        for (net.minecraft.server.level.ServerPlayer p : server.getPlayerList().getPlayers()) {
            if (isOp(p)) ops.add(p);
        }
        if (ops.isEmpty()) return;
        java.nio.file.Path dir = server.getWorldPath(net.minecraft.world.level.storage.LevelResource.ROOT).resolve("luminary");
        for (net.luminary.io.SafeJsonFile.RefusedSave r : net.luminary.io.SafeJsonFile.takeUntoldRefusals(dir)) {
            String name = r.file().getFileName().toString();
            String where = r.sideWritten()
                    ? " Changes since then are in " + r.side().getFileName() + " instead."
                    : " The changes could not be written anywhere else either; see the server log.";
            net.minecraft.network.chat.Component line = net.minecraft.network.chat.Component.literal(
                    "Luminary: " + name + " could not be read when the world loaded, so it is not being saved over."
                            + where + " Fix or remove " + name + " while the world is closed.");
            for (net.minecraft.server.level.ServerPlayer p : ops) p.sendSystemMessage(line);
        }
    }

    /** Operator: permission level 2, as the commands and the editor's packets need. */
    private static boolean isOp(net.minecraft.server.level.ServerPlayer p) {
//? if <1.21.11 {
        return p.hasPermissions(2);
//?} else {
        /*return p.permissions().hasPermission(net.minecraft.server.permissions.Permissions.COMMANDS_GAMEMASTER);
*///?}
    }

    /**
     * Saves lights, settings, scenes, groups, palettes and presets whether they changed or not, then
     * drops the managers so their {@code get()} returns null until the next server starts, and
     * forgets the projector images, so the next world in the same game starts without them.
     */
    public static void onServerStopping(MinecraftServer server) {
        {
            net.luminary.projector.ProjectorAssets.clear();
            LightManager manager = LightManager.get();
            if (manager != null) {
                LightSerializer.save(server, manager.getAllLights());
                LightSerializer.saveConfig(server, manager);
                LightManager.clear();
            }
            SceneManager sm = SceneManager.get();
            if (sm != null) {
                SceneSerializer.save(server, sm);
                SceneManager.clear();
            }
            LightGroupManager gm2 = LightGroupManager.get();
            if (gm2 != null) { GroupSerializer.save(server, gm2); LightGroupManager.clear(); }
            else LightGroupManager.clear();
            PaletteManager pm2 = PaletteManager.get();
            if (pm2 != null) { pm2.save(server); PaletteManager.clear(); }
            PresetManager prm = PresetManager.get();
            if (prm != null) { prm.save(server); PresetManager.clear(); }
        }
    }
}
