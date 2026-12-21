/**
 * Scenes: named sets of lights switched on and off together.
 *
 * <p>{@link LuminaryScene} is one scene: its lights, the look stored for each, its fade-in and its
 * time of day trigger. {@link SceneManager} is the server's registry of scenes, and also keeps the
 * sequence, saved with the scenes, and the scene blend, kept in memory only. {@link SceneSerializer} reads and writes
 * {@code world/luminary/scenes.json}. {@code LuminaryMod}'s server tick fires the time triggers.
 *
 * <p>Activating, deactivating and crossfading change the scene's lights through
 * {@code LightManager.markUpdated}, which syncs and saves them, and leave locked lights as they
 * are. The scene list itself is not sent from here: callers send
 * {@code LuminaryPackets.sendSyncScenes} after a change, and each client keeps a copy for the
 * editor and the scene HUD. Server thread only, apart from those client copies.
 */
package net.luminary.scene;
