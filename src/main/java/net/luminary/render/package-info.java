/**
 * Client rendering: everything that gets Luminary's lights onto the screen.
 *
 * <p>At the start of every world render, in this order: {@link LightAim} sets each light's position
 * and aim for the frame (riding or tracking an entity, or easing to a new aim),
 * {@link ShaderBuffers} works out whether the shader pack in use reads Luminary's buffers and binds
 * them, the shadow baker in {@link net.luminary.render.shadow} draws its maps, and then
 * {@link SsboUploader} writes the lights ({@link LightCuller} drops those too far away to matter)
 * and {@link PostProcessUploader} the grade into the buffers the patched pack reads. {@code OldPatchBuffers} keeps a pack patched by an older build safe until it is
 * patched again. On Fabric before 26.1 this runs from Fabric's world render event; everywhere else
 * {@link FrameHooks} carries it, fired by {@code WorldRendererSsboMixin}. On 26.3 with Iris 1.12, Iris
 * binds a pack's textures and buffers itself: {@code IrisTextures} and {@code IrisStorage} hand it
 * Luminary's, and on Vulkan {@code VulkanStandIns} gives blank ones, so a patched pack still builds.
 *
 * <p>Also here: {@link WireframeRenderer}, the visualiser; {@link LuminaryGizmo}, the handles that
 * move the selected light; and the per-light effects {@link LensFlare}, {@link DustMotes} and
 * {@code MoteParticle}, which ask {@code ShownLight} how a light shows on this client. From 26.1
 * the wireframes and handles go through vanilla's gizmo collector ({@code GizmoLineSink} and
 * {@code AlwaysOnTopDepthGuard}, which exist on 26.1 and later only). {@code LuminarySamplers}
 * exists below 1.21.3 only, for the older Iris builds there.
 *
 * <p>Client only, on the render thread. Anything that calls GL needs the game's GL context current.
 */
package net.luminary.render;
