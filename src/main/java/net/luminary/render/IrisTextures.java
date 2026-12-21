package net.luminary.render;

//? if >=26.3 {

/*import java.nio.ByteBuffer;
import java.util.function.IntSupplier;
import net.irisshaders.iris.backend.IrisImage;
import net.irisshaders.iris.gl.sampler.GlSampler;
import net.irisshaders.iris.gl.sampler.SamplerHolder;
import net.irisshaders.iris.gl.texture.TextureType;
import net.irisshaders.iris.pipeline.transform.ShaderResourceLayout;
import net.irisshaders.iris.samplers.ProgramSamplers;
import net.luminary.LuminaryMod;
import net.luminary.compat.Backend;
import net.luminary.compat.IrisHooks;
import net.luminary.render.shadow.GlassShare;
import net.luminary.render.shadow.GoboTexture;
import net.luminary.render.shadow.PointShadowMap;
import net.luminary.render.shadow.ShadowSamplerUse;
import net.luminary.render.shadow.SpotShadowMap;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL20;

/^*
 * Luminary's shadow, glass and projector textures as Iris 1.12 takes them. 26.3 only, used by
 * {@code IrisProgramSamplersModernMixin} and {@code IrisShaderBindingsModernMixin} while the Iris 1.12
 * hooks are on. Render thread only.
 *
 * <p>Iris 1.12 asks each program for a texture behind every sampler it declares when the program is
 * finished, and stops building the pack when one has none. The textures here are plain OpenGL ones, so
 * each is handed over as an Iris image whose view is the texture's current id, read every time Iris
 * binds it. A program that doesn't declare one of these uniforms doesn't take it.
 *
 * <p>Iris has no array texture type, so all eight are offered as TEXTURE_2D and the six array maps are
 * put on their units as 2D arrays by the binding hook. Depth maps and the glass share table
 * ({@link GlassShare}) are read as exact values, so they use nearest filtering; glass colour and the
 * projector picture are filtered linearly.
 *
 * <p>Iris 1.12 gives a program's samplers texture units in the order its layout lists them and checks
 * no limit, and finish() needs a texture behind every declared sampler, so Luminary's can't be left out
 * of a program short of units. Instead such a program is logged once and doesn't count as reading the
 * maps ({@link ShadowSamplerUse}); the maps are only drawn while a program of the pack takes one.
 *
 * <p>On Vulkan these ids mean nothing, and Luminary draws no shadows there. Each uniform gets a blank
 * stand-in from {@link VulkanStandIns} instead, with the same key and filtering, so a patched pack still
 * builds and draws as the plain pack does, without Luminary's lights.
 ^/
public final class IrisTextures {

    private static final Entry[] ENTRIES = {
            new Entry("luminary_spotShadow", SpotShadowMap::getGlTextureId, false, true),
            new Entry("luminary_pointShadow", PointShadowMap::getGlTextureId, false, true),
            new Entry("luminary_gobo", GoboTexture::getActiveTextureId, true, false),
            new Entry("luminary_spotTransDepth", SpotShadowMap::getTransDepthGlId, false, true),
            new Entry("luminary_spotTransColor", SpotShadowMap::getTransColorGlId, true, true),
            new Entry("luminary_pointTransDepth", PointShadowMap::getTransDepthGlId, false, true),
            new Entry("luminary_pointTransColor", PointShadowMap::getTransColorGlId, true, true),
            new Entry("luminary_glassShare", GlassShare::getGlTextureId, false, false),
    };

    private static boolean reported;

    private IrisTextures() {}

    /^* Offers every texture to a program Iris is finishing. Called at the start of its finish(). ^/
    public static void offer(ProgramSamplers samplers) {
        try {
            if (!Backend.isOpenGl()) {
                offerStandIns(samplers);
                return;
            }
            boolean[] took = new boolean[ENTRIES.length];
            for (int i = 0; i < ENTRIES.length; i++) {
                took[i] = samplers.addTextureSampler(ENTRIES[i].binding, false, ENTRIES[i].uniform);
            }
            report(took);
            boolean readsMaps = took[0] || took[1];
            if (readsMaps && !unitsFit(samplers)) readsMaps = false;
            ShadowSamplerUse.modernBuilt(samplers.getPackSamplers(), readsMaps);
        } catch (LinkageError e) {
            IrisHooks.linkFailed("the Iris 1.12 sampler classes", e);
        }
    }

    /^*
     * Vulkan: offers a blank stand-in for every texture, once the program declares at least one of them.
     * Waiting for that keeps the stand-ins from being made for a pack Luminary didn't patch, and makes them
     * while Iris builds the pack, the point where Iris makes and fills textures of its own.
     ^/
    private static void offerStandIns(ProgramSamplers samplers) {
        boolean declared = false;
        for (Entry entry : ENTRIES) {
            if (samplers.hasSampler(entry.uniform)) declared = true;
        }
        if (!declared) return;
        for (Entry entry : ENTRIES) {
            SamplerHolder.TextureBinding standIn = entry.standIn();
            if (standIn != null) samplers.addTextureSampler(standIn, false, entry.uniform);
        }
    }

    /^*
     * True when every Luminary sampler the program declares falls on a texture unit GL has. Iris 1.12
     * numbers a program's samplers from 0 in the order its layout lists them, an array taking one unit
     * for each element. A Luminary sampler past the last unit is logged once for the program.
     ^/
    private static boolean unitsFit(ProgramSamplers samplers) {
        int max = GL11.glGetInteger(GL20.GL_MAX_TEXTURE_IMAGE_UNITS);
        int unit = 0, wanted = 0, first = -1;
        boolean fits = true;
        for (ShaderResourceLayout.Descriptor d : samplers.getLayout().descriptors()) {
            if (d.kind() != ShaderResourceLayout.Kind.SAMPLER) continue;
            if (isEntry(d.name())) {
                wanted++;
                if (first < 0) first = unit;
                if (unit + d.count() > max) fits = false;
            }
            unit += d.count();
        }
        if (!fits) ShadowSamplerUse.pastLastUnit(wanted, Math.max(0, max - first));
        return fits;
    }

    private static boolean isEntry(String uniform) {
        for (Entry entry : ENTRIES) {
            if (entry.uniform.equals(uniform)) return true;
        }
        return false;
    }

    /^*
     * Whether the id belongs to one of the six array textures. A shadow map reports 0 until its textures
     * exist, so 0 never counts.
     ^/
    public static boolean isArrayTexture(int textureId) {
        if (textureId <= 0) return false;
        return textureId == SpotShadowMap.getGlTextureId()
                || textureId == SpotShadowMap.getTransDepthGlId()
                || textureId == SpotShadowMap.getTransColorGlId()
                || textureId == PointShadowMap.getGlTextureId()
                || textureId == PointShadowMap.getTransDepthGlId()
                || textureId == PointShadowMap.getTransColorGlId();
    }

    // The first program that takes the spot shadow map logs which of the deferred pass's textures it
    // took, so one the pack doesn't declare, or the driver optimised away, shows in the log.
    private static void report(boolean[] took) {
        if (!took[0] || reported) return;
        reported = true;
        LuminaryMod.LOGGER.info(
                "Luminary deferred samplers accepted (Iris 1.12): spotShadow={} pointShadow={} gobo={} transDepth={} transColor={}",
                took[0], took[1], took[2], took[3], took[4]);
    }

    /^* One texture: the uniform it is read through, and how Iris finds and filters it. The entry itself is
     *  the key Iris files it under, so no key of Iris's own can match it. {@code array} marks the six maps
     *  the GLSL reads as sampler2DArray. ^/
    private static final class Entry {
        final String uniform;
        final SamplerHolder.TextureBinding binding;
        private final boolean linear;
        private final boolean array;
        /^* The Vulkan binding, made the first time it is asked for. ^/
        private SamplerHolder.TextureBinding standIn;

        Entry(String uniform, IntSupplier id, boolean linear, boolean array) {
            this.uniform = uniform;
            this.linear = linear;
            this.array = array;
            Image image = new Image(id);
            this.binding = new SamplerHolder.TextureBinding(this, null,
                    () -> linear ? GlSampler.LINEAR : GlSampler.NEAREST, null, () -> image);
        }

        /^* The binding with a blank texture used on Vulkan, under the same key as the OpenGL one, or null
         *  when the stand-ins couldn't be made. Made once and offered to every program, as the OpenGL one is. ^/
        SamplerHolder.TextureBinding standIn() {
            if (standIn == null) standIn = VulkanStandIns.binding(this, linear, array);
            return standIn;
        }
    }

    /^* A Luminary texture seen as an Iris image. Iris only reads its type and view when it binds it; the
     *  texture belongs to Luminary, so the rest does nothing. ^/
    private static final class Image implements IrisImage {
        private final IntSupplier id;

        Image(IntSupplier id) {
            this.id = id;
        }

        @Override
        public TextureType getType() {
            return TextureType.TEXTURE_2D;
        }

        @Override
        public int getWidth() {
            return 1;
        }

        @Override
        public int getHeight() {
            return 1;
        }

        @Override
        public int getDepth() {
            return 1;
        }

        @Override
        public long getView() {
            return Math.max(0, id.getAsInt());
        }

        @Override
        public void upload(ByteBuffer data) {
        }

        @Override
        public void clear() {
        }

        @Override
        public void close() {
        }
    }
}
*///?}
