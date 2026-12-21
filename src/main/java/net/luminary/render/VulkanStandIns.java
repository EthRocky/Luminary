package net.luminary.render;

//? if >=26.3 {

/*import com.mojang.blaze3d.platform.NativeImage;
import com.mojang.renderpearl.api.textures.GpuTexture;
import com.mojang.renderpearl.backend.vulkan.VulkanConst;
import com.mojang.renderpearl.backend.vulkan.VulkanGpuTexture;
import java.nio.ByteBuffer;
import java.nio.LongBuffer;
import net.irisshaders.iris.backend.IrisImage;
import net.irisshaders.iris.gl.sampler.GlSampler;
import net.irisshaders.iris.gl.sampler.SamplerHolder;
import net.irisshaders.iris.gl.texture.TextureType;
import net.irisshaders.iris.vulkan.VulkanCommandBridge;
import net.luminary.LuminaryMod;
import net.minecraft.client.renderer.texture.DynamicTexture;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.vulkan.VK10;
import org.lwjgl.vulkan.VkDevice;
import org.lwjgl.vulkan.VkImageViewCreateInfo;

/^*
 * Blank stand-ins for Luminary's textures and buffers while the game runs on Vulkan. 26.3 only, used by
 * {@link IrisTextures} and {@link IrisStorage} while the Iris 1.12 hooks are on, and only once the game is
 * known to run on Vulkan, so nothing here is loaded on OpenGL. Render thread only.
 *
 * <p>Iris 1.12 draws shader packs on Vulkan too, and stops building a pack when a sampler or storage
 * block the pack declares has nothing behind it. Luminary's own textures and its light upload are
 * OpenGL work, so neither exists on Vulkan, and a pack Luminary patched would never build. So Iris gets
 * blank ones instead: the patched pack builds and draws as the plain pack does, with no Luminary lights.
 * Every read of the textures in Luminary's GLSL sits behind the light count, which the empty light buffer
 * holds at 0, so the textures only have to be valid, not useful.
 *
 * <p>All seven textures share one opaque white pixel, made the way Iris makes its own white pixel. White
 * reads as no shadow in a depth map, no tint in a glass colour map and a blank projector picture, which
 * is what Luminary's GLSL assumes when nothing is there. The projector picture is a sampler2D and takes
 * the pixel's own view. The six shadow and glass maps are sampler2DArray, which Vulkan reads through a 2D
 * array view only, and neither the game nor Iris makes one, so one is made here over the same pixel.
 * Should that fail, the six take the plain view, which is legal while it is never read.
 *
 * <p>Everything is made once, the first time a program declares one of the textures, which is while
 * Iris builds the pack, the point where Iris makes and fills textures of its own. It is kept until the
 * game closes: Iris keeps what it is given in its descriptor heap without owning it, so nothing here is
 * ever closed or replaced. The storage buffers are made by {@link IrisStorage} as on OpenGL, and only
 * noted in the log here.
 ^/
final class VulkanStandIns {

    private static boolean tried;
    private static boolean announced;
    /^* The white pixel. Null before it is made, or when making it failed. ^/
    private static DynamicTexture white;
    /^* The white pixel seen as a 2D array, for the six maps. Null when that view couldn't be made. ^/
    private static IrisImage arrayImage;

    private VulkanStandIns() {}

    /^*
     * A binding with a blank texture for one of Luminary's uniforms, filed under {@code key}, or null when
     * the stand-ins couldn't be made. {@code array} asks for the 2D array view, {@code linear} for linear
     * filtering. Makes the stand-ins the first time.
     ^/
    static SamplerHolder.TextureBinding binding(Object key, boolean linear, boolean array) {
        if (!make()) return null;
        GlSampler sampler = linear ? GlSampler.LINEAR : GlSampler.NEAREST;
        if (array && arrayImage != null) {
            IrisImage image = arrayImage;
            return new SamplerHolder.TextureBinding(key, null, () -> sampler, null, () -> image);
        }
        DynamicTexture texture = white;
        return new SamplerHolder.TextureBinding(key, texture::getTextureView, () -> sampler);
    }

    /^* Says once in the log that shader packs get stand-ins on Vulkan. Called when the first is made. ^/
    static void announce() {
        if (announced) return;
        announced = true;
        LuminaryMod.LOGGER.info("Luminary: shader packs get blank stand-ins for Luminary's textures and buffers "
                + "on Vulkan, so they draw without Luminary lights.");
    }

    /^* Makes the white pixel and its array view the first time it is called. True once the pixel exists. ^/
    private static boolean make() {
        if (tried) return white != null;
        tried = true;
        NativeImage pixel = null;
        try {
            pixel = new NativeImage(NativeImage.Format.RGBA, 1, 1, false);
            pixel.setPixel(0, 0, 0xFFFFFFFF);
            white = new DynamicTexture(() -> "Luminary Vulkan stand-in", pixel);
        } catch (RuntimeException e) {
            if (pixel != null) pixel.close();
            LuminaryMod.LOGGER.warn("Luminary: couldn't make the blank textures a shader pack Luminary patched needs "
                    + "on Vulkan, so Iris can't build that pack this session and draws without it.", e);
            return false;
        }
        arrayImage = arrayView(white.getTexture());
        announce();
        return true;
    }

    /^*
     * The white pixel as a one-layer 2D array view, or null when it can't be made. The game made the pixel
     * as a plain 2D image with one layer, which a 2D array view may cover, and owns it. The view is
     * Luminary's and lives until the game closes. The device comes from Iris, as the game's own device
     * keeps its Vulkan backend in a private field with no getter.
     ^/
    private static IrisImage arrayView(GpuTexture texture) {
        try (MemoryStack stack = MemoryStack.stackPush()) {
            VulkanGpuTexture image = (VulkanGpuTexture) texture;
            VkDevice device = VulkanCommandBridge.getDevice().vkDevice();
            VkImageViewCreateInfo info = VkImageViewCreateInfo.calloc(stack)
                    .sType$Default()
                    .image(image.vkImage())
                    .viewType(VK10.VK_IMAGE_VIEW_TYPE_2D_ARRAY)
                    .format(VulkanConst.toVk(image.getFormat()));
            info.subresourceRange()
                    .aspectMask(VK10.VK_IMAGE_ASPECT_COLOR_BIT)
                    .baseMipLevel(0)
                    .levelCount(1)
                    .baseArrayLayer(0)
                    .layerCount(1);
            LongBuffer view = stack.mallocLong(1);
            int result = VK10.vkCreateImageView(device, info, null, view);
            if (result != VK10.VK_SUCCESS) throw new IllegalStateException("vkCreateImageView returned " + result);
            return new ArrayImage(view.get(0));
        } catch (RuntimeException | LinkageError e) {
            // Every read of the six maps in Luminary's GLSL sits behind the light count, which stays 0 here,
            // so the plain view behind them is never read and the pack still builds and draws.
            LuminaryMod.LOGGER.warn("Luminary: couldn't make a 2D array view for the blank shadow and glass maps "
                    + "on Vulkan, so they use the plain one. Shader packs still draw, as Luminary's GLSL doesn't "
                    + "read them while there are no lights.", e);
            return null;
        }
    }

    /^* The array view seen as an Iris image. Iris only reads its view when it binds it. The image belongs
     *  to the game and the view lives until the game closes, so the rest does nothing. ^/
    private static final class ArrayImage implements IrisImage {
        private final long view;

        ArrayImage(long view) {
            this.view = view;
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
            return view;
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
