/**
 * Luminary's entry points, and the client's copy of everything the server syncs.
 *
 * <p>{@link net.luminary.LuminaryMod} is the common entry, for dedicated and integrated servers
 * alike. It registers the packets and commands, loads each world's files from
 * {@code world/luminary/} when a server starts, runs the animations, scene time triggers and the
 * save timer every server tick, and saves everything when the server stops.
 * {@link net.luminary.LuminaryModClient} is the client entry. It keeps this client's copy of what
 * the server syncs (lights, scenes, presets, group data, ambient, the grades, the solo, a scene
 * blend and this player's light overrides), registers the packet handlers, key binds and frame
 * hooks, and draws the HUD.
 *
 * <p>On Fabric those two are the mod's entrypoints. On NeoForge, {@code LuminaryNeoForge} and
 * {@code LuminaryNeoForgeClient}, which exist on NeoForge builds only, hook the same static methods
 * to NeoForge's events.
 *
 * <p>Server work runs on the server thread. The client's state belongs to the client thread, which
 * is also the render thread, and is cleared whenever the player joins or leaves a world or server.
 */
package net.luminary;
