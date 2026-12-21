/**
 * Shadows and projector images for Luminary's lights, baked on the client for the patched shader
 * pack to sample.
 *
 * <p>{@link SpotlightShadowBaker} runs at the start of every frame while a shader pack is in use.
 * It asks {@link ShadowManager} which lights cast shadows this frame, within the caps of this
 * client's {@link ShadowQuality} tier, and draws each caster's depth into {@link SpotShadowMap}
 * (one layer per spot or panel light) or {@link PointShadowMap} (six faces per point light).
 * {@link BlockShadowRenderer} draws the blocks around a caster and {@code EntityShadowRenderer} the
 * living entities. On the quality tiers with coloured shadows, stained glass and other see-through
 * blocks go into colour layers through {@link LuminaryColorDepthProgram}, so light passing through
 * them takes their colour. The baker
 * then publishes each caster's slot to {@code ShadowManager}, where {@code SsboUploader} reads it.
 * {@link GoboTexture} holds the projector patterns and custom images, and {@code BakeGlState} puts
 * back the GL state the bake changed.
 *
 * <p>The bake differs between game versions. From 1.21.5 it draws with its own small GL programs
 * ({@code LuminaryDepthProgram} and {@code LuminaryCutoutDepthProgram}), and entities are caught by
 * {@code EntityShadowRenderer}, with {@code EntitySubmitCapture} doing the catching from 1.21.9.
 * Those classes exist on those versions only.
 *
 * <p>{@link ShadowSettings} keeps this client's shadow quality and its other per-client settings in
 * {@code config/luminary-client.json}.
 *
 * <p>Client only, on the render thread with the game's GL context current.
 */
package net.luminary.render.shadow;
