package net.luminary.render;

//? if fabric && <26.1 {
import net.fabricmc.fabric.api.client.rendering.v1.WorldRenderContext;
import net.fabricmc.fabric.api.client.rendering.v1.WorldRenderEvents;
//?}
import net.luminary.LuminaryModClient;
import net.luminary.light.LuminaryLight;
import net.minecraft.client.Minecraft;
//? if <26.1 {
import net.minecraft.client.gui.Font;
import net.minecraft.client.renderer.LightTexture;
import net.minecraft.client.renderer.MultiBufferSource;
//?}
//? if <1.21.11 {
import net.minecraft.client.renderer.RenderType;
//?}
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;
import org.joml.Quaternionf;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import java.util.Collection;
import java.util.UUID;

/**
 * The light visualiser: a wireframe in each light's own colour showing its shape (three circles at its
 * radius for a point light, a cone for a spot, a rectangle with arrows for a panel), a small cross at
 * its centre and its name above it. Lights in the scene being previewed get a brighter outline around
 * them as well. Only this client sees it, and only while it is toggled on. Before 26.1 it draws through
 * the world's line render type after entities; on 26.x it goes through vanilla's gizmo collector.
 */
public class WireframeRenderer {

    private static boolean enabled = false;
    private static final int CIRCLE_SEGMENTS = 32;
    private static final int CONE_SPOKES     = 8;
    private static final float CENTER_MARK   = 0.15f;
//? if >=1.21.11 {

    /*// 1.21.11's LINES vertex format carries a per-vertex line width; must be written on every vertex.
    private static final float LINE_WIDTH    = 2.0f;
*///?}

    /** Turns the visualiser on or off for this client. The gizmo only works while it is on. */
    public static void toggle() { enabled = !enabled; }
    /** True while the visualiser is on. */
    public static boolean isEnabled() { return enabled; }

    /** Hooks the draw call into the world render on Fabric before 26.1. On NeoForge and on 26.x the
     *  draw is called from elsewhere, so this does nothing there. Call once at client start. */
    public static void register() {
//? if fabric && <26.1 {
        WorldRenderEvents.AFTER_ENTITIES.register(WireframeRenderer::render);
//?}
        // 26.x: DebugGizmosMixin calls emitGizmos directly, so there is nothing to register.
    }

//? if fabric && <26.1 {
    private static void render(WorldRenderContext ctx) {
//? if <1.21.10 {
        renderWorld(ctx.consumers(), ctx.matrixStack(), ctx.camera().getPosition(), ctx.camera().rotation());
//?} else {

        /*net.minecraft.client.Camera camera = Minecraft.getInstance().gameRenderer.getMainCamera();
        renderWorld(ctx.consumers(), ctx.matrices(), camera.position(), camera.rotation());
*///?}
    }
//?}

//? if neoforge && <26.1 {

    /*// NeoForge draw path: the entry listens for RenderLevelStageEvent's AFTER_ENTITIES stage
    // and hands over the world-render pose stack; geometry goes through the shared render
    // buffers and is flushed at the end so nothing bleeds into later stages.
    public static void renderLevelStage(PoseStack matrices, net.minecraft.client.Camera camera) {
        MultiBufferSource.BufferSource consumers = Minecraft.getInstance().renderBuffers().bufferSource();
        renderWorld(consumers, matrices, cameraPos(camera), camera.rotation());
        consumers.endBatch();
    }
*///?}

//? if <26.1 {
    /** Camera world position with the 1.21.11 accessor rename resolved in one place. */
    static Vec3 cameraPos(net.minecraft.client.Camera camera) {
//? if <1.21.11 {
        return camera.getPosition();
//?} else {

        /*return camera.position();
*///?}
    }

    private static void renderWorld(MultiBufferSource consumers, PoseStack matrices,
                                    Vec3 camPos, Quaternionf camRotation) {
        if (!enabled) return;
        if (consumers == null) return;

        Collection<LuminaryLight> lights = LuminaryModClient.getLights();
        if (lights.isEmpty()) return;

        Minecraft client = Minecraft.getInstance();
        if (client.player == null) return;

        // Before 26.1 each line is drawn once, depth-tested, through the world's own line render type,
        // and the name tags below are see-through text, which never writes depth. Nothing on this path
        // clears or overwrites the depth buffer, so the shader-pack water loss that 26.x's
        // always-on-top gizmo pass would cause without AlwaysOnTopDepthMixin can't happen here.
//? if <1.21.11 {
        VertexConsumer lines = consumers.getBuffer(RenderType.lines());
//?} else {

        /*VertexConsumer lines = consumers.getBuffer(net.minecraft.client.renderer.rendertype.RenderTypes.LINES);
*///?}

        java.util.Set<UUID> previewLightIds = java.util.Collections.emptySet();
        UUID previewId = LuminaryModClient.getPreviewSceneId();
        if (previewId != null) {
            for (net.luminary.scene.LuminaryScene sc : LuminaryModClient.getScenes()) {
                if (sc.getId().equals(previewId)) {
                    previewLightIds = new java.util.HashSet<>(sc.getLightIds());
                    break;
                }
            }
        }

        for (LuminaryLight light : lights) {
            // The pose stack handed over is centred on the camera, so each light is drawn at its
            // offset from the camera, which also keeps float precision far from the world origin.
            // A camera-relative light already stores that offset.
            Vec3 lp = light.getRenderPosition();   // entity-attached lights ride per frame (LightAim)
            float dx = light.isCameraRelative() ? (float) lp.x : (float)(lp.x - camPos.x);
            float dy = light.isCameraRelative() ? (float) lp.y : (float)(lp.y - camPos.y);
            float dz = light.isCameraRelative() ? (float) lp.z : (float)(lp.z - camPos.z);

            float r   = light.getR();
            float g   = light.getG();
            float b   = light.getB();
            float rad = light.getRadius();

            matrices.pushPose();
            matrices.translate(dx, dy, dz);
            Matrix4f pm = matrices.last().pose();

            if (previewLightIds.contains(light.getId())) {
                float hr = Math.min(1f, r * 0.5f + 0.6f);
                float hg = Math.min(1f, g * 0.5f + 0.6f);
                float hb = Math.min(1f, b * 0.5f + 0.6f);
                switch (light.getType()) {
                    case POINT       -> drawPoint(lines, pm, rad * 1.06f, hr, hg, hb);
                    case DIRECTIONAL -> drawSpot (lines, pm, light,       hr, hg, hb);
                    case AREA        -> drawArea (lines, pm, light,       hr, hg, hb);
                }
            }

            switch (light.getType()) {
                case POINT -> drawPoint(lines, pm, rad, r, g, b);
                case DIRECTIONAL -> drawSpot(lines, pm, light, r, g, b);
                case AREA -> drawArea(lines, pm, light, r, g, b);
            }

            float cm = CENTER_MARK;
            drawLine(lines, pm, -cm, 0, 0, cm, 0, 0, r, g, b, 1f);
            drawLine(lines, pm, 0, -cm, 0, 0, cm, 0, r, g, b, 1f);
            drawLine(lines, pm, 0, 0, -cm, 0, 0, cm, r, g, b, 1f);

            matrices.popPose();
        }

        // Pass 2: name tags. They draw through the same buffer source, and switching it to the text
        // layer ends the line buffer, so a tag drawn between two lights would crash the next light's
        // lines with "Not building!" (Iris's batching would hide that on most versions, not all).
        for (LuminaryLight light : lights) {
            renderNametag(matrices, camRotation, light, camPos, client);
        }
    }
//?}

//? if >=26.1 {

    /*// 26.x draw path: DebugGizmosMixin calls this inside the frame's gizmo collection
    // window. Geometry rides GizmoLineSink onto the vanilla Gizmos collector; nametags
    // become billboard text gizmos.
    public static void emitGizmos(double camX, double camY, double camZ) {
        if (!enabled) return;

        Collection<LuminaryLight> lights = LuminaryModClient.getLights();
        if (lights.isEmpty()) return;

        Minecraft client = Minecraft.getInstance();
        if (client.player == null) return;

        Vec3 camPos = new Vec3(camX, camY, camZ);
        PoseStack matrices = new PoseStack();
        VertexConsumer lines = new GizmoLineSink(camPos, LINE_WIDTH);

        java.util.Set<UUID> previewLightIds = java.util.Collections.emptySet();
        UUID previewId = LuminaryModClient.getPreviewSceneId();
        if (previewId != null) {
            for (net.luminary.scene.LuminaryScene sc : LuminaryModClient.getScenes()) {
                if (sc.getId().equals(previewId)) {
                    previewLightIds = new java.util.HashSet<>(sc.getLightIds());
                    break;
                }
            }
        }

        for (LuminaryLight light : lights) {
            Vec3 lp = light.getRenderPosition();   // entity-attached lights ride per frame (LightAim)
            float dx = light.isCameraRelative() ? (float) lp.x : (float)(lp.x - camPos.x);
            float dy = light.isCameraRelative() ? (float) lp.y : (float)(lp.y - camPos.y);
            float dz = light.isCameraRelative() ? (float) lp.z : (float)(lp.z - camPos.z);

            float r   = light.getR();
            float g   = light.getG();
            float b   = light.getB();
            float rad = light.getRadius();

            matrices.pushPose();
            matrices.translate(dx, dy, dz);
            Matrix4f pm = matrices.last().pose();

            if (previewLightIds.contains(light.getId())) {
                float hr = Math.min(1f, r * 0.5f + 0.6f);
                float hg = Math.min(1f, g * 0.5f + 0.6f);
                float hb = Math.min(1f, b * 0.5f + 0.6f);
                switch (light.getType()) {
                    case POINT       -> drawPoint(lines, pm, rad * 1.06f, hr, hg, hb);
                    case DIRECTIONAL -> drawSpot (lines, pm, light,       hr, hg, hb);
                    case AREA        -> drawArea (lines, pm, light,       hr, hg, hb);
                }
            }

            switch (light.getType()) {
                case POINT -> drawPoint(lines, pm, rad, r, g, b);
                case DIRECTIONAL -> drawSpot(lines, pm, light, r, g, b);
                case AREA -> drawArea(lines, pm, light, r, g, b);
            }

            float cm = CENTER_MARK;
            drawLine(lines, pm, -cm, 0, 0, cm, 0, 0, r, g, b, 1f);
            drawLine(lines, pm, 0, -cm, 0, 0, cm, 0, r, g, b, 1f);
            drawLine(lines, pm, 0, 0, -cm, 0, 0, cm, r, g, b, 1f);

            matrices.popPose();

            // Name tags are always-on-top gizmos too, so they rely on the same depth save and restore
            // as the through-wall line copies (AlwaysOnTopDepthMixin) to leave a shader pack's water alone.
            Vec3 tagPos = light.isCameraRelative() ? camPos.add(lp) : lp;
            net.minecraft.gizmos.Gizmos.billboardText(light.getName(), tagPos.add(0, 0.6, 0),
                    net.minecraft.gizmos.TextGizmo.Style.whiteAndCentered()).setAlwaysOnTop();
        }
    }
*///?}


    private static void drawPoint(VertexConsumer lines, Matrix4f pm,
                                   float rad, float r, float g, float b) {
        drawCircle(lines, pm, rad, r, g, b, 1f, CIRCLE_SEGMENTS, 0);
        drawCircle(lines, pm, rad, r, g, b, 1f, CIRCLE_SEGMENTS, 1);
        drawCircle(lines, pm, rad, r, g, b, 1f, CIRCLE_SEGMENTS, 2);
    }

    private static void drawSpot(VertexConsumer lines, Matrix4f pm,
                                  LuminaryLight light, float r, float g, float b) {
        Vec3 dir = light.getRenderDirection();   // follow the smoothed / entity-tracked aim
        float ddx = (float) dir.x, ddy = (float) dir.y, ddz = (float) dir.z;
        float rad = light.getRadius();
        float[][] basis = buildBasis(ddx, ddy, ddz);
        float[] u = basis[0], v = basis[1];

        drawCone(lines, pm, ddx, ddy, ddz, u, v, rad, light.getAngle(), r, g, b, 1f);

        if (light.getInnerAngle() > 0 && light.getInnerAngle() < light.getAngle()) {
            drawCone(lines, pm, ddx, ddy, ddz, u, v, rad, light.getInnerAngle(), r, g, b, 0.45f);
        }

        drawLine(lines, pm, 0, 0, 0,
                ddx * rad, ddy * rad, ddz * rad,
                r, g, b, 0.5f);
    }

    /** Draws a single cone outline (spokes + base ring). Package-visible for gizmo use. */
    static void drawCone(VertexConsumer lines, Matrix4f pm,
                         float ddx, float ddy, float ddz,
                         float[] u, float[] v,
                         float rad, float halfAngleDeg,
                         float r, float g, float b, float a) {
        float baseRadius = Math.min(rad * (float) Math.tan(Math.toRadians(halfAngleDeg)), rad * 2f);
        float bcx = ddx * rad, bcy = ddy * rad, bcz = ddz * rad;
        for (int i = 0; i < CONE_SPOKES; i++) {
            float t   = (float)(2 * Math.PI * i / CONE_SPOKES);
            float cos = (float) Math.cos(t) * baseRadius;
            float sin = (float) Math.sin(t) * baseRadius;
            drawLine(lines, pm, 0, 0, 0,
                    bcx + u[0]*cos + v[0]*sin,
                    bcy + u[1]*cos + v[1]*sin,
                    bcz + u[2]*cos + v[2]*sin,
                    r, g, b, a);
        }
        drawCircleDir(lines, pm, baseRadius, bcx, bcy, bcz, u, v, r, g, b, a, CIRCLE_SEGMENTS);
    }

    private static void drawArea(VertexConsumer lines, Matrix4f pm,
                                  LuminaryLight light, float r, float g, float b) {
        Vec3 dir = light.getRenderDirection();   // follow the smoothed / entity-tracked aim
        float ddx = (float) dir.x;
        float ddy = (float) dir.y;
        float ddz = (float) dir.z;

        float[][] basis = buildRolledBasis(ddx, ddy, ddz, (float) Math.toRadians(light.getRoll()));
        float[] u = basis[0];
        float[] v = basis[1];

        // Unset dimensions fall back to the radius (the same rule the shader and the shadow
        // baker use), so the wireframe always shows the rectangle the light actually is.
        float w = light.getWidth()  > 0 ? light.getWidth()  : light.getRadius();
        float h = light.getHeight() > 0 ? light.getHeight() : light.getRadius();

        if (w > 0 && h > 0) {
            float hw = w / 2, hh = h / 2;
            float arrowLen = Math.max(Math.min(w, h) * 0.2f, 0.3f);

            float c0x =  u[0]*hw + v[0]*hh, c0y =  u[1]*hw + v[1]*hh, c0z =  u[2]*hw + v[2]*hh;
            float c1x =  u[0]*hw - v[0]*hh, c1y =  u[1]*hw - v[1]*hh, c1z =  u[2]*hw - v[2]*hh;
            float c2x = -u[0]*hw - v[0]*hh, c2y = -u[1]*hw - v[1]*hh, c2z = -u[2]*hw - v[2]*hh;
            float c3x = -u[0]*hw + v[0]*hh, c3y = -u[1]*hw + v[1]*hh, c3z = -u[2]*hw + v[2]*hh;
            drawLine(lines, pm, c0x, c0y, c0z, c1x, c1y, c1z, r, g, b, 1f);
            drawLine(lines, pm, c1x, c1y, c1z, c2x, c2y, c2z, r, g, b, 1f);
            drawLine(lines, pm, c2x, c2y, c2z, c3x, c3y, c3z, r, g, b, 1f);
            drawLine(lines, pm, c3x, c3y, c3z, c0x, c0y, c0z, r, g, b, 1f);
            drawLine(lines, pm, -u[0]*hw, -u[1]*hw, -u[2]*hw, u[0]*hw, u[1]*hw, u[2]*hw, r, g, b, 0.35f);
            drawLine(lines, pm, -v[0]*hh, -v[1]*hh, -v[2]*hh, v[0]*hh, v[1]*hh, v[2]*hh, r, g, b, 0.35f);

            float[] edgeMids = {
                u[0]*hw, u[1]*hw, u[2]*hw,
               -u[0]*hw,-u[1]*hw,-u[2]*hw,
                v[0]*hh, v[1]*hh, v[2]*hh,
               -v[0]*hh,-v[1]*hh,-v[2]*hh
            };
            for (int i = 0; i < 4; i++) {
                float ox = edgeMids[i*3], oy = edgeMids[i*3+1], oz = edgeMids[i*3+2];
                drawLine(lines, pm, ox, oy, oz, ox+ddx*arrowLen, oy+ddy*arrowLen, oz+ddz*arrowLen, r, g, b, 0.8f);
            }
        } else {
            float discR = light.getRadius() * 0.5f;
            float arrowLen = Math.max(discR * 0.4f, 0.3f);

            drawCircleDir(lines, pm, discR, 0, 0, 0, u, v, r, g, b, 1f, CIRCLE_SEGMENTS);
            drawLine(lines, pm, -u[0]*discR, -u[1]*discR, -u[2]*discR,
                                  u[0]*discR,  u[1]*discR,  u[2]*discR, r, g, b, 0.6f);
            drawLine(lines, pm, -v[0]*discR, -v[1]*discR, -v[2]*discR,
                                  v[0]*discR,  v[1]*discR,  v[2]*discR, r, g, b, 0.6f);
            for (int i = 0; i < 4; i++) {
                float t   = (float)(2 * Math.PI * i / 4);
                float cos = (float) Math.cos(t) * discR;
                float sin = (float) Math.sin(t) * discR;
                float ox  = u[0]*cos + v[0]*sin;
                float oy  = u[1]*cos + v[1]*sin;
                float oz  = u[2]*cos + v[2]*sin;
                drawLine(lines, pm, ox, oy, oz, ox+ddx*arrowLen, oy+ddy*arrowLen, oz+ddz*arrowLen, r, g, b, 0.8f);
            }
        }
    }


    /** Builds a tangent basis for the given direction, then rotates it by roll radians around that direction. */
    static float[][] buildRolledBasis(float dx, float dy, float dz, float roll) {
        float len = (float) Math.sqrt(dx*dx + dy*dy + dz*dz);
        if (len < 1e-6f) return new float[][]{{1,0,0},{0,1,0}};
        dx /= len; dy /= len; dz /= len;

        // Same up-vector switch as the shader and the shadow baker (0.999), so a steep panel's
        // outline lines up with the lit rectangle instead of turning against it.
        float refX, refY, refZ;
        if (Math.abs(dy) < 0.999f) { refX = 0; refY = 1; refZ = 0; }
        else                       { refX = 1; refY = 0; refZ = 0; }

        float ux = dy*refZ - dz*refY, uy = dz*refX - dx*refZ, uz = dx*refY - dy*refX;
        float uLen = (float) Math.sqrt(ux*ux + uy*uy + uz*uz);
        ux /= uLen; uy /= uLen; uz /= uLen;

        float vx = dy*uz - dz*uy, vy = dz*ux - dx*uz, vz = dx*uy - dy*ux;

        float cos = (float) Math.cos(roll), sin = (float) Math.sin(roll);
        return new float[][] {
            { ux*cos + vx*sin, uy*cos + vy*sin, uz*cos + vz*sin },
            { vx*cos - ux*sin, vy*cos - uy*sin, vz*cos - uz*sin }
        };
    }

    /** Two unit vectors at right angles to the direction and to each other, for a spot's round cone,
     *  where how the pair is turned doesn't show. A panel needs {@link #buildRolledBasis}. */
    private static float[][] buildBasis(float dx, float dy, float dz) {
        float len = (float) Math.sqrt(dx*dx + dy*dy + dz*dz);
        if (len < 1e-6f) return new float[][]{{1,0,0},{0,1,0}};
        dx /= len; dy /= len; dz /= len;

        float refX, refY, refZ;
        if (Math.abs(dy) < 0.9f) { refX = 0; refY = 1; refZ = 0; }
        else                     { refX = 1; refY = 0; refZ = 0; }

        float ux = dy*refZ - dz*refY;
        float uy = dz*refX - dx*refZ;
        float uz = dx*refY - dy*refX;
        float uLen = (float) Math.sqrt(ux*ux + uy*uy + uz*uz);
        ux /= uLen; uy /= uLen; uz /= uLen;

        float vx = dy*uz - dz*uy;
        float vy = dz*ux - dx*uz;
        float vz = dx*uy - dy*ux;

        return new float[][]{{ux, uy, uz}, {vx, vy, vz}};
    }

    private static void drawCircleDir(VertexConsumer lines, Matrix4f pm,
                                       float radius,
                                       float cx, float cy, float cz,
                                       float[] u, float[] v,
                                       float r, float g, float b, float a,
                                       int segments) {
        float px = 0, py = 0, pz = 0;
        for (int i = 0; i <= segments; i++) {
            float t   = (float)(2 * Math.PI * i / segments);
            float cos = (float) Math.cos(t) * radius;
            float sin = (float) Math.sin(t) * radius;
            float x   = cx + u[0]*cos + v[0]*sin;
            float y   = cy + u[1]*cos + v[1]*sin;
            float z   = cz + u[2]*cos + v[2]*sin;
            if (i > 0) drawLine(lines, pm, px, py, pz, x, y, z, r, g, b, a);
            px = x; py = y; pz = z;
        }
    }

    /** A circle around the origin in plane 0 (XY), 1 (XZ) or 2 (YZ). */
    private static void drawCircle(VertexConsumer lines, Matrix4f pm,
                                    float radius, float r, float g, float b, float a,
                                    int segments, int plane) {
        float prevX = 0, prevY = 0, prevZ = 0;
        for (int i = 0; i <= segments; i++) {
            float angle = (float)(2 * Math.PI * i / segments);
            float cos   = (float) Math.cos(angle) * radius;
            float sin   = (float) Math.sin(angle) * radius;
            float x, y, z;
            if (plane == 0)      { x = cos; y = sin; z = 0; }
            else if (plane == 1) { x = cos; y = 0;   z = sin; }
            else                 { x = 0;   y = cos; z = sin; }

            if (i > 0) drawLine(lines, pm, prevX, prevY, prevZ, x, y, z, r, g, b, a);
            prevX = x; prevY = y; prevZ = z;
        }
    }

    private static void drawLine(VertexConsumer lines, Matrix4f pm,
                                  float x1, float y1, float z1,
                                  float x2, float y2, float z2,
                                  float r, float g, float b, float a) {
        // The line shader reads the normal as the line's direction to widen it on screen. A fixed
        // normal (such as an area panel's facing) thins or drops edges seen face-on, so pass the
        // segment's own direction. A zero-length segment has none and draws nothing anyway.
        float nx = x2 - x1, ny = y2 - y1, nz = z2 - z1;
        float len = (float) Math.sqrt(nx * nx + ny * ny + nz * nz);
        if (len < 1e-6f) return;
        nx /= len; ny /= len; nz /= len;
//? if <1.21.11 {
        lines.addVertex(pm, x1, y1, z1).setColor(r, g, b, a).setNormal(nx, ny, nz);
        lines.addVertex(pm, x2, y2, z2).setColor(r, g, b, a).setNormal(nx, ny, nz);
//?} else {

        /*lines.addVertex(pm, x1, y1, z1).setColor(r, g, b, a).setNormal(nx, ny, nz).setLineWidth(LINE_WIDTH);
        lines.addVertex(pm, x2, y2, z2).setColor(r, g, b, a).setNormal(nx, ny, nz).setLineWidth(LINE_WIDTH);
*///?}
    }


//? if <26.1 {
    private static void renderNametag(PoseStack matrices, Quaternionf camRotation,
                                       LuminaryLight light, Vec3 camPos, Minecraft client) {
        Vec3 lp = light.getRenderPosition();
        float dx = light.isCameraRelative() ? (float) lp.x : (float)(lp.x - camPos.x);
        float dy = light.isCameraRelative() ? (float) lp.y : (float)(lp.y - camPos.y);
        float dz = light.isCameraRelative() ? (float) lp.z : (float)(lp.z - camPos.z);

        float r = light.getR();
        float g = light.getG();
        float b = light.getB();

        matrices.pushPose();
        matrices.translate(dx, dy + 0.6f, dz);
        // Face the camera, then shrink font pixels to world size. The negative x and y flip the
        // text's y-down screen layout the right way round in the world.
        matrices.mulPose(camRotation);
        matrices.scale(-0.025f, -0.025f, 0.025f);

        Matrix4f textMat = matrices.last().pose();
        Font tr  = client.font;
        String name      = light.getName();
        float tx         = -tr.width(name) / 2f;

        int color = 0xFF000000
                | ((int)(r * 255) << 16)
                | ((int)(g * 255) << 8)
                | (int)(b * 255);

        // Entity vertex consumers are flushed after AFTER_ENTITIES, so text drawn here appears
        // with them in this frame.
        MultiBufferSource.BufferSource immediate = client.renderBuffers().bufferSource();
        tr.drawInBatch(name, tx, 0, color, false, textMat, immediate,
                Font.DisplayMode.SEE_THROUGH, 0x40000000,
                LightTexture.FULL_BRIGHT);

        matrices.popPose();
    }
//?}
}
