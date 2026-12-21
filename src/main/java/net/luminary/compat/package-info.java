/**
 * Stand-ins for parts of the game and of Iris that differ between versions, on both loaders.
 *
 * <ul>
 *   <li>{@code IrisMixinGate} (every version): the plugin of luminary-iris.mixins.json. It reads
 *       Iris's classes before any mixin goes in and applies the one set of Iris mixins whose classes
 *       and members are all there, or none when Iris is missing or matches no set, so a changed Iris
 *       can't stop the game.</li>
 *   <li>{@code IrisHooks} (every version): what the gate decided, for the rest of Luminary. Light in
 *       shader packs stays off for the session when no set fitted the installed Iris, or a call into
 *       Iris later fails to link.</li>
 *   <li>{@code Backend} (26.2 and later): says whether the game is running on OpenGL, and gives the
 *       chat line for when the graphics backend keeps light in shader packs off. The game can run on
 *       Vulkan from 26.2, and Luminary's raw OpenGL work (the light upload, shadows and gobos) stays
 *       off there. On 26.3, Iris 1.12 gets blank stand-ins instead, so a patched pack still draws.</li>
 *   <li>{@code GLFW} (26.3 and later): stands in for LWJGL's GLFW class, which the game replaced
 *       with SDL3. A build rule in {@code stonecutter.gradle.kts} points the shared source's GLFW
 *       names here.</li>
 * </ul>
 *
 * <p>{@code Backend}, {@code GLFW} and {@code IrisHooks} are called on the render thread. Mixin calls
 * {@code IrisMixinGate} while classes load, so it names no game or other Luminary class: on NeoForge
 * those load apart from it.
 */
package net.luminary.compat;
