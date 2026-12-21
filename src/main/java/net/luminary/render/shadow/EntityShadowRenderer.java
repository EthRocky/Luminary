package net.luminary.render.shadow;

//? if >=1.21.5 {


/*import net.luminary.LuminaryMod;
import net.luminary.light.LuminaryLight;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;
import com.mojang.blaze3d.vertex.VertexConsumer;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
//? if <1.21.9 {
import com.mojang.blaze3d.vertex.PoseStack;
import net.luminary.mixin.CompositeStateTextureAccessor;
import net.luminary.mixin.RenderTypeStateAccessor;
import net.luminary.mixin.TextureShardInvoker;
import net.minecraft.client.Camera;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.LightTexture;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.entity.EntityRenderDispatcher;
import net.minecraft.client.renderer.entity.EntityRenderer;
import net.minecraft.client.renderer.entity.state.EntityRenderState;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.LivingEntity;
import java.util.IdentityHashMap;
import java.util.Optional;
//?}

/^*
 * Bakes living-entity silhouettes into the shadow depth maps so mobs and players cast real,
 * model-shaped shadows. Each piece is alpha-tested against a texture, so see-through texels (the
 * second skin layer, ears and so on) cast nothing.
 *
 * <p>The geometry is caught once a frame and kept as one VBO per texture, shared by every caster;
 * each caster draws from it only the entities within its own reach, and its projection clips those.
 * Catching it is the part that changed with Minecraft:
 * <ul>
 *   <li><b>1.21.5 - 1.21.8:</b> renderers still write vertices straight into buffers picked by
 *       render type. We give the renderer a buffer source of our own and keep what it writes,
 *       grouped by the texture each render type binds (looked up through RenderTypeStateAccessor
 *       and its two partners). The body, armour and anything held are each tested against the
 *       texture they really use. Before 1.21.5 the baker draws entities through the game's own
 *       buffers with the light's matrices. From 1.21.5 it draws every occluder with its own depth
 *       programs, and the command queue below only arrived in 1.21.9, so this path covers the
 *       versions in between.</li>
 *   <li><b>1.21.9 and later, 26.x included:</b> renderers queue draw commands instead of writing
 *       vertices. {@code EntitySubmitCapture} hands each entity a queue that poses and writes every
 *       model on the spot.</li>
 * </ul>
 *
 * <p>Exists on 1.21.5 and later, on both loaders. Render thread only, with the game's GL context current.
 *^/
public final class EntityShadowRenderer {

    /^* texGlId -> reusable capture consumer / uploaded VBO / vertex count for this frame. A consumer
     *  no entity has drawn into for {@link #IDLE_NANOS} is dropped (see {@link #capture}), so the
     *  textures seen over a long session don't each keep one, with its arrays, for good. *^/
    private static final Map<Integer, CaptureConsumer> BUCKETS = new HashMap<>();
    private static final Map<Integer, Integer> VBOS   = new HashMap<>();
    private static final Map<Integer, Integer> COUNTS = new HashMap<>();
    /^* texGlId -> each captured entity's part of that texture's VBO this frame, three numbers a part: the
     *  entity's number (see {@link #beginEntity}), its first vertex and its vertex count, in VBO order. ^/
    private static final Map<Integer, int[]> PARTS = new HashMap<>();

    /^* How far past a light's block range, capped by the quality, a body still goes into its map, in
     *  blocks: one standing just outside the range can still reach into the light's view. The baker's
     *  record of which maps have bodies near uses the same margin. ^/
    static final double REACH_MARGIN = 3.0;

    // Where each entity of the running capture stands, x, y and z, by its number: renderInto keeps for
    // each caster only those within its own reach, as the baker does below 1.21.5.
    private static double[] entityAt = new double[3 * 32];
    private static int entities = 0;
    // The number of the entity being captured now, or -1 between entities.
    static int currentEntity = -1;

    /^* How long a texture's capture consumer is kept with nothing drawn into it: five seconds. *^/
    private static final long IDLE_NANOS = 5_000_000_000L;
    /^* When the running capture started, from System.nanoTime. {@link #bucket} stamps it on each
     *  consumer it hands out. *^/
    private static long captureNanos;

    private static float cutoff = 0.1f;   // set per-frame from quality (0 => solid, i.e. no discard)
    static boolean warnedFail = false;    // one warning per session for a renderer that throws here
    private static boolean loggedFirst = false;

    private EntityShadowRenderer() {}

    /^* Drops this frame's uploaded VBOs and every capture consumer. The baker calls it when no
     *  caster wants entity shadows, so nothing is kept while none do. Render thread only. *^/
    public static void clear() {
        dropVbos();
        BUCKETS.clear();
    }

    /^* Deletes the uploaded VBOs; the capture consumers stay for the next frame. *^/
    private static void dropVbos() {
        for (int vbo : VBOS.values()) LuminaryCutoutDepthProgram.deleteVbo(vbo);
        VBOS.clear();
        COUNTS.clear();
        PARTS.clear();
        entities = 0;
        currentEntity = -1;
    }

    /^*
     * Capture the depth geometry of every living entity near one of {@code entityCasters}, once per
     * frame, bucketed by texture. The VBOs are shared by all casters, so the cost is one capture, not
     * one per caster; each caster draws only the entities within its own reach (see
     * {@link #renderInto(LuminaryLight, Matrix4f)}). A texture's consumer that has had nothing drawn
     * into it for five seconds is dropped afterwards. Render thread only.
     *^/
    public static void capture(ClientLevel world, List<LuminaryLight> entityCasters, float tickDelta) {
        dropVbos();
        if (entityCasters.isEmpty()) {
            BUCKETS.clear();
            return;
        }
        captureNanos = System.nanoTime();
        for (CaptureConsumer c : BUCKETS.values()) c.reset();

        ShadowQuality q = ShadowSettings.getQuality();
        cutoff = q.cutout ? 0.1f : 0.0f;   // FAST: 0 => nothing discarded => solid silhouette
//? if <1.21.9 {
        captureDirect(world, entityCasters, q, tickDelta);
//?} else {
        /^EntitySubmitCapture.capture(world, entityCasters, q, tickDelta);
^///?}
        currentEntity = -1;

        int totalTris = 0;
        for (Map.Entry<Integer, CaptureConsumer> en : BUCKETS.entrySet()) {
            CaptureConsumer c = en.getValue();
            if (c.triFloats >= 15) {
                VBOS.put(en.getKey(), LuminaryCutoutDepthProgram.uploadVbo(Arrays.copyOf(c.tris, c.triFloats)));
                COUNTS.put(en.getKey(), c.triFloats / 5);
                PARTS.put(en.getKey(), c.parts());
                totalTris += c.triFloats / 15;
            }
        }
        // A texture no entity in range has used for a while (a mob that left, a skin that changed, the
        // ids a resource reload replaced) gives its consumer up; one used again later is made afresh.
        BUCKETS.values().removeIf(c -> captureNanos - c.lastUsed > IDLE_NANOS);
        if (totalTris > 0 && !loggedFirst) {
            loggedFirst = true;
            LuminaryMod.LOGGER.debug("Luminary entity cutout shadows active: {} across {}.",
                    net.luminary.util.Plural.of(totalTris, "triangle"), net.luminary.util.Plural.of(VBOS.size(), "texture"));
        }
    }

    /^* Draws every one of this frame's captured entity silhouettes into the bound depth FBO with
     *  {@code mvp}, one draw per texture, each alpha-tested against it. Call after {@link #capture}.
     *  The baker draws each caster's own with {@link #renderInto(LuminaryLight, Matrix4f)}. Render
     *  thread only. *^/
    public static void renderInto(Matrix4f mvp) {
        for (Map.Entry<Integer, Integer> en : VBOS.entrySet()) {
            int tex = en.getKey();
            LuminaryCutoutDepthProgram.draw(en.getValue(), COUNTS.getOrDefault(tex, 0), tex, mvp, cutoff);
        }
    }

    /^*
     * Draws into the bound depth FBO, with {@code mvp}, the silhouettes of this frame's captured entities
     * that stand within {@code caster}'s own reach: its block range capped by the quality, plus
     * {@link #REACH_MARGIN}, from where the light is drawn. The capture holds the bodies near any caster
     * drawn this frame, so without this one light's map would take a body near another, and keep it
     * after the body left, as the baker only redraws a map for the bodies near its own light. This is the
     * rule below 1.21.5 too. Call after {@link #capture}. Render thread only.
     ^/
    public static void renderInto(LuminaryLight caster, Matrix4f mvp) {
        if (entities == 0 || VBOS.isEmpty()) return;
        Vec3 lp = ShadowManager.worldPosition(caster, caster.getRenderPosition());
        double r = Math.min(caster.getShadowBlockRange(), ShadowSettings.getQuality().blockRangeCap) + REACH_MARGIN;
        double r2 = r * r;
        boolean[] keep = new boolean[entities];
        boolean any = false;
        for (int i = 0; i < entities; i++) {
            double dx = entityAt[i * 3] - lp.x, dy = entityAt[i * 3 + 1] - lp.y, dz = entityAt[i * 3 + 2] - lp.z;
            keep[i] = dx * dx + dy * dy + dz * dz <= r2;
            any |= keep[i];
        }
        if (!any) return;
        for (Map.Entry<Integer, Integer> en : VBOS.entrySet()) {
            int tex = en.getKey();
            int[] parts = PARTS.get(tex);
            if (parts == null) continue;
            // The kept parts as ranges, joining parts that follow on in the buffer into one draw.
            int[] ranges = new int[parts.length / 3 * 2];
            int n = 0;
            for (int i = 0; i + 2 < parts.length; i += 3) {
                int e = parts[i];
                if (e < 0 || e >= entities || !keep[e]) continue;
                if (n > 0 && ranges[n * 2 - 2] + ranges[n * 2 - 1] == parts[i + 1]) {
                    ranges[n * 2 - 1] += parts[i + 2];
                } else {
                    ranges[n * 2] = parts[i + 1];
                    ranges[n * 2 + 1] = parts[i + 2];
                    n++;
                }
            }
            if (n > 0) LuminaryCutoutDepthProgram.draw(en.getValue(), ranges, n, tex, mvp, cutoff);
        }
    }

    /^* Starts the capture of entity {@code e}: gives it the next number and notes where it stands, from
     *  its position as the baker's body check reads it. The capture paths call it before the entity draws. ^/
    static void beginEntity(Entity e) {
        if ((entities + 1) * 3 > entityAt.length) entityAt = Arrays.copyOf(entityAt, entityAt.length * 2);
        Vec3 p = e.position();
        entityAt[entities * 3] = p.x;
        entityAt[entities * 3 + 1] = p.y;
        entityAt[entities * 3 + 2] = p.z;
        currentEntity = entities++;
    }

    /^* The capture consumer collecting geometry drawn with texture {@code texGlId}, made on first use
     *  and marked as used by this capture. *^/
    static CaptureConsumer bucket(int texGlId) {
        CaptureConsumer c = BUCKETS.computeIfAbsent(texGlId, k -> new CaptureConsumer());
        c.lastUsed = captureNanos;
        return c;
    }

    /^* True when the entity is close enough to at least one caster to land in its shadow map, measured
     *  from where each light is drawn this frame, as renderInto measures it. *^/
    static boolean inRange(Entity e, List<LuminaryLight> casters, ShadowQuality q, double margin) {
        Vec3 ep = e.position();
        for (LuminaryLight c : casters) {
            double r = Math.min(c.getShadowBlockRange(), q.blockRangeCap) + margin;
            if (ep.distanceToSqr(ShadowManager.worldPosition(c, c.getRenderPosition())) <= r * r) return true;
        }
        return false;
    }

//? if <1.21.9 {
    // ---- 1.21.5 - 1.21.8: record what the renderer writes into our own buffer source ----------

    // Geometry with no texture to test against (leash ropes and the like) is written here and
    // dropped. It is cleared every frame so it never grows.
    private static final CaptureConsumer DISCARD = new CaptureConsumer();
    // Render type -> the texture id it binds, or NO_TEXTURE. Render types are made once per texture
    // and reused, so this stays small; it is still emptied if a mod keeps making new ones.
    private static final Map<RenderType, Object> TEXTURE_OF = new IdentityHashMap<>();
    private static final Object NO_TEXTURE = new Object();

    // Each getBuffer call starts a fresh quad in the bucket it returns. The game never leaves a
    // quad half written when it switches buffers, so that only guards against a mod that does.
    private static final MultiBufferSource SOURCE = type -> {
        int tex = textureId(type);
        CaptureConsumer c = tex > 0 ? bucket(tex) : DISCARD;
        c.newEntity();
        return c;
    };

    private static void captureDirect(ClientLevel world, List<LuminaryLight> casters, ShadowQuality q, float tickDelta) {
        Minecraft mc = Minecraft.getInstance();
        EntityRenderDispatcher mgr = mc.getEntityRenderDispatcher();
        Camera camera = mc.gameRenderer.getMainCamera();
        if (camera == null) return;
        mgr.prepare(world, camera, mc.getCameraEntity());
        DISCARD.reset();

        for (Entity e : world.entitiesForRendering()) {
            if (!(e instanceof LivingEntity)) continue;
            if (!inRange(e, casters, q, REACH_MARGIN)) continue;
            if (FlywheelCompat.skipEntity(e)) continue;   // Flywheel owns these renderers
            beginEntity(e);
            renderDirect(mgr, e, tickDelta);
        }
    }

    // What the dispatcher does for one entity, minus the parts that aren't the body: no name tag,
    // no fire, no ground shadow, no hitboxes. Positions are absolute world coordinates on a fresh
    // pose stack, the same space as the block occluders and the light's MVP.
    @SuppressWarnings({"rawtypes", "unchecked"})
    private static void renderDirect(EntityRenderDispatcher mgr, Entity e, float tickDelta) {
        EntityRenderer renderer = mgr.getRenderer(e);
        try {
            EntityRenderState state = renderer.createRenderState(e, tickDelta);
            state.nameTag = null;                 // text would cast letter-shaped shadows
            state.displayFireAnimation = false;
            Vec3 p = e.getPosition(tickDelta);
            Vec3 offset = renderer.getRenderOffset(state);
            PoseStack pose = new PoseStack();
            pose.translate(p.x + offset.x, p.y + offset.y, p.z + offset.z);
            renderer.render(state, pose, SOURCE, LightTexture.FULL_BRIGHT);
        } catch (Throwable t) {
            if (!warnedFail) {
                warnedFail = true;
                LuminaryMod.LOGGER.warn("Luminary: an entity renderer threw in the shadow pass; "
                        + "that entity won't cast a shadow.", t);
            }
        }
    }

    // GL id of the texture a render type draws with, or 0 when it has none we can test against.
    private static int textureId(RenderType type) {
        Object cached = TEXTURE_OF.get(type);
        if (cached == null) {
            cached = lookUpTexture(type);
            if (TEXTURE_OF.size() > 1024) TEXTURE_OF.clear();
            TEXTURE_OF.put(type, cached);
        }
        // Looked up each time rather than cached, so a resource reload's new GL ids are picked up.
        return cached instanceof ResourceLocation id ? LuminaryTextures.glId(id) : 0;
    }

    // The game's own render types are all "composite" ones, which carry the accessor. Anything else
    // (a mod's own class) has no texture we can find, so it casts nothing rather than garbage.
    private static Object lookUpTexture(RenderType type) {
        try {
            if (!(type instanceof RenderTypeStateAccessor holder)) return NO_TEXTURE;
            Object shard = ((CompositeStateTextureAccessor) (Object) holder.luminary$state()).luminary$textureState();
            Optional<ResourceLocation> id = ((TextureShardInvoker) shard).luminary$cutoutTexture();
            return id.isPresent() ? id.get() : NO_TEXTURE;
        } catch (Throwable t) {
            return NO_TEXTURE;
        }
    }
//?}

    // --- position+UV VertexConsumer: records world-transformed vertices, quads -> triangles --------
    //
    // ModelPart writes each vertex as vertex(x,y,z) THEN texture(u,v), so we stage the position with
    // a placeholder UV and patch it when the paired texture() call arrives (including the just-flushed
    // 4th quad vertex, whose texture() lands after the emit).

    static final class CaptureConsumer implements VertexConsumer {
        float[] tris = new float[5 * 6 * 512];
        int triFloats = 0;
        long lastUsed;   // System.nanoTime of the last capture that drew into it
        private final float[] quad = new float[20];   // 4 staged verts * (xyz,uv)
        private int qv = 0;
        // Where each entity's triangles start in tris: its number, then the float they start at, two ints
        // a part. Entities are captured one after another, so each one's triangles here are one run.
        private int[] starts = new int[2 * 16];
        private int startCount = 0;
        private int startEntity = -1;

        void reset()     { triFloats = 0; qv = 0; startCount = 0; startEntity = -1; }
        void newEntity() { qv = 0; }

        /^* Each entity's part of this frame's triangles: its number, first vertex and vertex count,
         *  three ints a part, in buffer order. ^/
        int[] parts() {
            int[] out = new int[startCount * 3];
            for (int i = 0; i < startCount; i++) {
                int from = starts[i * 2 + 1];
                int to = i + 1 < startCount ? starts[i * 2 + 3] : triFloats;
                out[i * 3] = starts[i * 2];
                out[i * 3 + 1] = from / 5;
                out[i * 3 + 2] = (to - from) / 5;
            }
            return out;
        }

        @Override
        public VertexConsumer addVertex(float x, float y, float z) {
            int b = qv * 5;
            quad[b] = x; quad[b + 1] = y; quad[b + 2] = z; quad[b + 3] = 0f; quad[b + 4] = 0f;
            if (++qv == 4) {                 // QUADS: emit two triangles
                emit(0, 1, 2);
                emit(0, 2, 3);
                qv = 0;
            }
            return this;
        }

        @Override
        public VertexConsumer setUv(float u, float v) {
            if (qv > 0) {                       // patch the just-staged vertex
                int b = (qv - 1) * 5;
                quad[b + 3] = u; quad[b + 4] = v;
            } else {                            // 4th vertex flushed: patch the last emitted vertex
                int base = triFloats - 5;
                if (base >= 0) { tris[base + 3] = u; tris[base + 4] = v; }
            }
            return this;
        }

        private void emit(int a, int b, int c) {
            if (currentEntity != startEntity) {
                // The first triangle of another entity in this texture: its part starts here.
                if ((startCount + 1) * 2 > starts.length) starts = Arrays.copyOf(starts, starts.length * 2);
                starts[startCount * 2] = currentEntity;
                starts[startCount * 2 + 1] = triFloats;
                startCount++;
                startEntity = currentEntity;
            }
            if (triFloats + 15 > tris.length) tris = Arrays.copyOf(tris, tris.length * 2);
            put(a); put(b); put(c);
        }

        private void put(int i) {
            int b = i * 5;
            tris[triFloats++] = quad[b];     tris[triFloats++] = quad[b + 1]; tris[triFloats++] = quad[b + 2];
            tris[triFloats++] = quad[b + 3]; tris[triFloats++] = quad[b + 4];
        }

        @Override public VertexConsumer setColor(int r, int g, int b, int a) { return this; }
        @Override public VertexConsumer setColor(int argb)                   { return this; }
        @Override public VertexConsumer setUv1(int u, int v)             { return this; }
        @Override public VertexConsumer setUv2(int u, int v)               { return this; }
        @Override public VertexConsumer setNormal(float x, float y, float z) { return this; }
//? if >=1.21.11 {
        /^@Override public VertexConsumer setLineWidth(float w)                { return this; }
^///?}
    }
}
*///?}
