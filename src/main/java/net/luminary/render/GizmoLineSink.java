package net.luminary.render;

//? if >=26.1 {

/*import com.mojang.blaze3d.vertex.VertexConsumer;
import net.minecraft.gizmos.Gizmos;
import net.minecraft.world.phys.Vec3;

/^**
 * Adapts the wireframe/gizmo draw helpers onto 26.x's vanilla Gizmos collector. The
 * helpers emit camera-relative line vertices through the VertexConsumer surface (the
 * pose matrix is applied by addVertex's default method before this sink sees them);
 * every completed pair becomes one world-space line, sent twice (see addVertex). Everything except
 * position and colour is ignored, as lines carry no UVs, light or overlay worth forwarding.
 *
 * <p>Exists on 26.1 and later, on both loaders. Render thread only, and only while the game is
 * collecting gizmos ({@code DebugGizmosMixin}). Made anew for each use.
 *^/
final class GizmoLineSink implements VertexConsumer {

    private final double camX, camY, camZ;
    private final float width;
    // Vanilla LineGizmo default is 3; the 2 px the pre-26 pass uses is barely visible here.
    private static final float GIZMO_WIDTH = 4.0f;

    private boolean havePending;
    private double pendingX, pendingY, pendingZ;
    private int color = 0xFFFFFFFF;

    GizmoLineSink(Vec3 camPos, float width) {
        this.camX = camPos.x;
        this.camY = camPos.y;
        this.camZ = camPos.z;
        this.width = width;
    }

    /^* Takes vertices in pairs. The second of a pair finishes a world-space line from the first,
     *  which goes to the gizmo collector twice: once depth-tested and once always on top, so it
     *  still reads through walls. ^/
    @Override
    public VertexConsumer addVertex(float x, float y, float z) {
        if (havePending) {
            Vec3 a = new Vec3(camX + pendingX, camY + pendingY, camZ + pendingZ);
            Vec3 b = new Vec3(camX + x, camY + y, camZ + z);
            // Twice: a depth-tested line at full strength where it is visible, and an always-on-top
            // copy so the occluded part still reads through walls. The copy relies on
            // AlwaysOnTopDepthMixin to keep a shader pack's depthtex0.
            Gizmos.line(a, b, color, GIZMO_WIDTH);
            Gizmos.line(a, b, color, GIZMO_WIDTH).setAlwaysOnTop();
            havePending = false;
        } else {
            pendingX = x; pendingY = y; pendingZ = z;
            havePending = true;
        }
        return this;
    }

    /^* Colour, 0 to 255 per channel, for the line the next vertex finishes. ^/
    @Override
    public VertexConsumer setColor(int r, int g, int b, int a) {
        color = (a << 24) | (r << 16) | (g << 8) | b;
        return this;
    }

    @Override public VertexConsumer setColor(int argb)                   { color = argb; return this; }
    @Override public VertexConsumer setUv(float u, float v)              { return this; }
    @Override public VertexConsumer setUv1(int u, int v)                 { return this; }
    @Override public VertexConsumer setUv2(int u, int v)                 { return this; }
    @Override public VertexConsumer setNormal(float x, float y, float z) { return this; }
    @Override public VertexConsumer setLineWidth(float w)                { return this; }
}
*///?}
