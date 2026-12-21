/**
 * Luminary's mixins, listed in {@code luminary.mixins.json} (the Iris ones in
 * {@code luminary-iris.mixins.json}), on the client side apart from {@link CommandSourceStackAccessor}.
 *
 * <ul>
 *   <li>Frame start: {@link WorldRendererSsboMixin} starts Luminary's frame work and binds its
 *       buffers before Iris starts the level render, and {@link WorldRendererSsboLateMixin} binds
 *       them again after Iris, which can clear the binding points there.</li>
 *   <li>Iris: {@link IrisProgramSamplersMixin} offers the shadow, glass and projector textures to
 *       every program Iris builds, and {@link IrisSamplerBindingCubeMixin} binds the array textures
 *       among them to the right target. On 26.3 three more do the same for Iris 1.12, which changed
 *       those classes: IrisProgramSamplersModernMixin, IrisShaderBindingsModernMixin, and
 *       IrisPackSamplersModernMixin, which also hands Iris Luminary's storage buffers. They are all in
 *       luminary-iris.mixins.json, which is not required, and its plugin
 *       {@code net.luminary.compat.IrisMixinGate} applies only the set whose Iris classes and members
 *       are all there, or none when Iris is missing or matches no set.</li>
 *   <li>Drawing: {@link DebugGizmosMixin} and {@link AlwaysOnTopDepthMixin} carry the wireframes
 *       and the gizmo through vanilla's gizmo collector from 26.1. {@link LensFlareMixin} draws the
 *       lens flare from the HUD's entry point, which still runs with the HUD hidden.</li>
 *   <li>Input and camera: {@link KeyboardHandlerMixin} gives the editor its undo, redo and Escape
 *       keys first. {@link GameRendererFovAccessor} reaches the game's private FOV and view
 *       bobbing, for the gizmo's pointer ray and the lens flare.</li>
 *   <li>Shadows: {@link ClientLevelBlockChangeMixin} tells the block shadow scans when the world
 *       near a light changes. {@link RenderTypeStateAccessor},
 *       {@link CompositeStateTextureAccessor} and {@link TextureShardInvoker} find an entity's
 *       texture for its shadow on 1.21.5 to 1.21.8.</li>
 *   <li>Commands: {@link CommandSourceStackAccessor} reads who really sent a command, so the
 *       patcher commands can tell a player typing them from a function, a command block, the
 *       console or another operator, projector create knows whether to say "you", and lists go to
 *       RCON as one message. It is in the {@code mixins} list, not {@code client}, as the
 *       server uses it, and runs on the server thread.</li>
 *   <li>{@code EarlyWindowBackendMixin} is on NeoForge 26.2 only, where its build script adds it to
 *       the config. It starts the game on OpenGL when NeoForge's loading screen would stop Vulkan
 *       from working.</li>
 * </ul>
 *
 * <p>Apart from {@code EarlyWindowBackendMixin}, a mixin that only some versions need is still
 * listed on every version, with no injectors (or as an empty interface) on the others, so the
 * shared mixin list stays the same everywhere. The client ones run on the render thread.
 */
package net.luminary.mixin;
