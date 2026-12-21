/**
 * Luminary's public API for other mods: {@link net.luminary.api.LuminaryLights}.
 *
 * <p>Get it with {@code LuminaryLights.get(server)} once a world has loaded. Its handles reach
 * lights, scenes, groups, players, palettes and presets, and anything the editor or a command can
 * change on the server can be changed through them. Calls go through the same managers the commands
 * use ({@code LightManager}, {@code SceneManager}, {@code LightGroupManager},
 * {@code PaletteManager} and {@code PresetManager}), so changes sync to clients and save the same
 * way, and the same lock rules apply. {@code LuminaryLights.listen} registers a listener that hears
 * light changes from any source. {@code LuminaryLights.API_VERSION} says which calls exist; code
 * built against an older version runs unchanged.
 *
 * <p>Server side, on the server thread. {@code listen} is the one call that is safe from any
 * thread. The nested {@code Impl}, {@code Handle} and other classes implement the interfaces and
 * may change between versions: use the interfaces.
 */
package net.luminary.api;
