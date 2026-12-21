package net.luminary.render;

//? if >=26.3 {

/*import com.mojang.blaze3d.systems.RenderSystem;
import java.nio.ByteBuffer;
import net.irisshaders.iris.gl.buffer.BuiltShaderStorageInfo;
import net.irisshaders.iris.gl.buffer.ShaderStorageBuffer;
import net.luminary.LuminaryMod;
import net.luminary.compat.Backend;
import net.luminary.compat.IrisHooks;
import net.luminary.patcher.ShaderPackPatcher;
import org.lwjgl.system.MemoryUtil;

/^*
 * Luminary's shader storage buffers while Iris 1.12 binds them. 26.3 only. Render thread only.
 *
 * <p>Iris 1.12 binds every storage buffer a pack's GLSL reads itself, at points of its own choosing, and
 * asks the pack for a buffer behind each one when it builds a program and, on OpenGL, again every time
 * it binds one. A raw bind at Luminary's points is never read. So the buffers here are made the way Iris
 * makes a pack's own, and {@code IrisPackSamplersModernMixin} hands them over for each of Luminary's
 * points the pack doesn't fill itself: the light list and grading at the current points, and an empty
 * light list and neutral grading at the points earlier patches read.
 *
 * <p>On OpenGL they hold an empty light list and neutral grading until the pack in use carries this
 * build's GLSL, and go back to that when it no longer does. The light buffer grows in powers of two as
 * lights are added; Iris asks for it on every bind, so a grown one takes over at once. A buffer Iris has
 * seen is never taken back while the game runs, as a program built with it asks for it again on every
 * bind.
 *
 * <p>On Vulkan the same buffers are made, through Iris's own Vulkan path, and keep the empty light list
 * and neutral grading they start with, so a patched pack builds and draws without Luminary's lights.
 * Iris builds its descriptor heap from them once per pack and finds them again by identity, so there
 * they are never written, grown, replaced or closed. {@link VulkanStandIns} has the textures.
 ^/
public final class IrisStorage {

    /^* The points Luminary's GLSL reads, in slot order: light list, grading, and the two earlier ones. ^/
    private static final int[] BINDINGS = {
            ShaderBuffers.LIGHTS, ShaderBuffers.POST,
            ShaderPackPatcher.OLD_LIGHTS_BINDING, ShaderPackPatcher.OLD_POST_BINDING
    };
    private static final int LIGHTS = 0;
    private static final int POST = 1;
    /^* The light buffer's first size: the 16-byte header and 73 lights of 112 bytes. ^/
    private static final long FIRST_LIGHTS_SIZE = 8192;

    private static final ShaderStorageBuffer[] buffers = new ShaderStorageBuffer[BINDINGS.length];
    private static final long[] sizes = new long[BINDINGS.length];
    /^* True while the light and grading buffers hold uploaded values rather than the empty ones. ^/
    private static boolean live;
    private static boolean failed;
    private static boolean warned;

    private IrisStorage() {}

    /^* The slot of one of Luminary's binding points, or -1 for any other point. ^/
    public static int slot(int binding) {
        for (int i = 0; i < BINDINGS.length; i++) {
            if (BINDINGS[i] == binding) return i;
        }
        return -1;
    }

    /^*
     * The buffer behind one of Luminary's points, made with empty values the first time it is asked for,
     * on OpenGL and Vulkan alike. Null for any other point, or when making it failed, which leaves Iris to
     * say the pack lacks it: Iris then draws without the pack. A buffer once made is always returned.
     ^/
    public static ShaderStorageBuffer buffer(int binding) {
        int slot = slot(binding);
        if (slot < 0) return null;
        if (buffers[slot] != null) return buffers[slot];
        if (failed) return null;
        try {
            long size = slot == LIGHTS ? FIRST_LIGHTS_SIZE : 16;
            buffers[slot] = make(slot, size);
            sizes[slot] = size;
            if (!Backend.isOpenGl()) VulkanStandIns.announce();
            return buffers[slot];
        } catch (LinkageError e) {
            failed = true;
            IrisHooks.linkFailed("the Iris 1.12 storage buffer classes", e);
        } catch (RuntimeException e) {
            failed = true;
            warn(e);
        }
        return null;
    }

    /^* Called at the start of every world render with whether the pack in use carries this build's GLSL.
     *  Puts the empty values back once it no longer does. Does nothing on Vulkan, where they never left. ^/
    static void prepare(boolean ready) {
        if (!Backend.isOpenGl()) return;
        if (ready || !live) return;
        live = false;
        ByteBuffer data = MemoryUtil.memAlloc(16);
        try {
            if (buffers[LIGHTS] != null) {
                emptyLights(data);
                write(LIGHTS, data);
            }
            if (buffers[POST] != null) {
                neutralGrade(data.clear());
                write(POST, data);
            }
        } finally {
            MemoryUtil.memFree(data);
        }
    }

    /^* Writes this frame's values into the buffer at {@code binding}, from the data's position to its
     *  limit, growing the light buffer first if they don't fit. Does nothing on Vulkan, where Iris holds
     *  the buffers as they were made. ^/
    static void upload(int binding, ByteBuffer data) {
        if (!Backend.isOpenGl()) return;
        int slot = slot(binding);
        if (slot != LIGHTS && slot != POST) return;
        if (buffer(binding) == null) return;
        live = true;
        write(slot, data);
    }

    /^* Writes into one buffer, replacing it with a larger one first if needed. OpenGL only: on Vulkan Iris
     *  finds the buffers by identity in a heap it built once, so a replaced or closed one would break the
     *  pack. ^/
    private static void write(int slot, ByteBuffer data) {
        if (failed || !Backend.isOpenGl()) return;
        try {
            int length = data.remaining();
            if (length > sizes[slot]) {
                long size = Long.highestOneBit(length - 1L) << 1;
                ShaderStorageBuffer grown = make(slot, size);
                ShaderStorageBuffer old = buffers[slot];
                buffers[slot] = grown;
                sizes[slot] = size;
                if (old != null) old.close();
            }
            if (length == 0) return;
            RenderSystem.getDevice().createCommandEncoder()
                    .writeToBuffer(buffers[slot].buffer().slice(0, length), data);
        } catch (LinkageError e) {
            failed = true;
            IrisHooks.linkFailed("the Iris 1.12 storage buffer classes", e);
        } catch (RuntimeException e) {
            // The buffers already made stay where Iris finds them, with what they last held.
            failed = true;
            warn(e);
        }
    }

    /^* Makes a buffer the way Iris makes a pack's own, starting with the empty values for its slot. ^/
    private static ShaderStorageBuffer make(int slot, long size) {
        byte[] content = new byte[16];
        ByteBuffer data = ByteBuffer.wrap(content).order(java.nio.ByteOrder.nativeOrder());
        if (slot == LIGHTS || slot == 2) emptyLights(data);
        else neutralGrade(data);
        return new ShaderStorageBuffer(BINDINGS[slot], new BuiltShaderStorageInfo(size, false, 1f, 1f, content), 1, 1);
    }

    /^* Count 0, ambient 0, no gobo owner, glass tint 1, ready to read. ^/
    private static void emptyLights(ByteBuffer data) {
        data.putInt(0).putFloat(0f).putInt(-1).putFloat(1f).flip();
    }

    /^* Exposure 0, then saturation, contrast and bloom at 1: no change, ready to read. ^/
    private static void neutralGrade(ByteBuffer data) {
        data.putFloat(0f).putFloat(1f).putFloat(1f).putFloat(1f).flip();
    }

    private static void warn(RuntimeException e) {
        if (warned) return;
        warned = true;
        LuminaryMod.LOGGER.warn("Luminary: Iris couldn't make or fill Luminary's shader buffers, so its lights stay "
                + "off in shader packs this session.", e);
    }
}
*///?}
