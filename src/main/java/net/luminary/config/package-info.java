/**
 * Luminary's key binds.
 *
 * <p>{@link LuminaryConfig} declares them. Each player sets them in the game's Controls screen, and
 * the game keeps them in its own {@code options.txt}; they never reach the server.
 * {@link RobustKeybind} reads a bind even when another mod has claimed the same key, which in a
 * large modpack would otherwise leave Luminary's keys silent.
 *
 * <p>Client only, on the client thread. Luminary's other settings are kept elsewhere: per client in
 * {@code config/luminary-client.json} ({@code net.luminary.render.shadow.ShadowSettings}), per
 * world in {@code world/luminary/config.json} ({@code net.luminary.light.LightSerializer}), and per
 * server in {@code config/luminary-server.json} ({@code net.luminary.projector.ProjectorAssets}).
 */
package net.luminary.config;
