/**
 * The light itself and the server's registry of lights.
 *
 * <ul>
 *   <li>{@link LuminaryLight}: one light, with its look, shape, animation and rig. The server holds
 *       the real lights; each client keeps copies decoded from the sync packets.</li>
 *   <li>{@link LightManager}: the server's registry, plus ambient, the global grade, per-player
 *       grades and light overrides, and the solo. Its changes sync to clients and set the save
 *       flags that {@code LuminaryMod}'s server tick writes out. It also calls the API's
 *       listeners.</li>
 *   <li>{@link LightSerializer}: reads and writes {@code world/luminary/lights.json} and
 *       {@code world/luminary/config.json}.</li>
 *   <li>{@link LightFalloffHandler}: plays timelines, fades, flickers, pulses, timed moves and
 *       turns, entity attachment and tracking every server tick, and holds the ease curves the
 *       client uses too.</li>
 *   <li>{@link LightFx}: a light's optional lens flare, dust and subsurface settings, as immutable
 *       data.</li>
 *   <li>{@link LightNames}: the rule for light and group names.</li>
 * </ul>
 *
 * <p>Server side, on the server thread, unless a class says otherwise: {@code LightFx} and
 * {@code LightNames} are safe on any thread, and the client changes its own copies of
 * {@code LuminaryLight} on the client thread. {@code LightManager} never checks the lock; its
 * callers (commands, packet handlers and the API) do.
 */
package net.luminary.light;
