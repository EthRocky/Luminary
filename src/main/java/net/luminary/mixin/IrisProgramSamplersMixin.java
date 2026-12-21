package net.luminary.mixin;

//? if <26.4 {

import net.irisshaders.iris.gl.program.ProgramSamplers;
import net.irisshaders.iris.gl.sampler.GlSampler;
import net.irisshaders.iris.gl.texture.TextureType;
//? if <1.21.3 {
import net.luminary.render.LuminarySamplers;
//?}
import net.luminary.render.shadow.GlassShare;
import net.luminary.render.shadow.GoboTexture;
import net.luminary.render.shadow.PointShadowMap;
import net.luminary.render.shadow.ShadowSamplerUse;
import net.luminary.render.shadow.SpotShadowMap;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.util.function.IntSupplier;

/**
 * Offers Luminary's shadow, glass and projector textures to every program Iris builds for a shader
 * pack.
 *
 * <p>Every program Iris makes for a pack (gbuffers, deferred, composite and the rest) gets its samplers
 * from a ProgramSamplers.Builder, and build() is the last step for each, so this hook at the head of
 * build() covers them all. Iris only gives a unit to a sampler the program's GLSL declares, so a
 * program without these uniforms loses no texture unit. Every program is offered them: the patched pack
 * may read the maps in more than one pass (surfaces, subsurface, the light volume).
 *
 * <p>Iris stops building the pack when a declared sampler finds no texture unit left. So before adding
 * any, the hook counts the units this program has left against the Luminary uniforms it declares, and
 * when they don't all fit it adds none, logs once which program left them out, and points the declared
 * ones at units no sampler of the program is on, so they never share a unit with a texture of another
 * type (which would stop every draw with the program). It also tells
 * {@link ShadowSamplerUse} whether the program took a shadow map, so the maps are only drawn while a
 * program of the pack reads them.
 *
 * <p>All are added as TEXTURE_2D because Iris has no array texture type. The six array maps are put
 * on their units as 2D arrays by {@link IrisSamplerBindingCubeMixin}. Depth maps and the glass share
 * table ({@link GlassShare}) are read as exact values, so they use nearest filtering; glass colour and the
 * projector picture are filtered linearly.
 */
@Mixin(value = ProgramSamplers.Builder.class, remap = false)
public class IrisProgramSamplersMixin {

    @Inject(method = "build", at = @At("HEAD"))
    private void luminary$addLightTextures(CallbackInfoReturnable<ProgramSamplers> cir) {
        ProgramSamplers.Builder builder = (ProgramSamplers.Builder) (Object) this;
        int program = luminary$intField(builder, "program", -1);
        int left = luminary$intField(builder, "remainingUnits", Integer.MAX_VALUE);
        if (program > 0 && left != Integer.MAX_VALUE) {
            // The uniforms added below, counted where the program declares them.
            String[] uniforms = {"luminary_spotShadow", "luminary_pointShadow", "luminary_gobo", "luminary_spotTransDepth",
                    "luminary_spotTransColor", "luminary_pointTransDepth", "luminary_pointTransColor", "luminary_glassShare"};
            int wanted = 0;
            for (String uniform : uniforms) {
                if (org.lwjgl.opengl.GL20.glGetUniformLocation(program, uniform) != -1) wanted++;
            }
            if (wanted > left) {
                // Adding them would make Iris throw and the whole pack fail to load: leave them out here.
                ShadowSamplerUse.leftOut(program, wanted, left);
                ShadowSamplerUse.classicBuilt(program, false);
                luminary$parkLeftOut(builder, program, uniforms);
                return;
            }
        }
        // Iris gives out texture units in the order textures are added.
        boolean spotShadow  = luminary$addTexture(builder, "luminary_spotShadow", SpotShadowMap::getGlTextureId, false);
        boolean pointShadow = luminary$addTexture(builder, "luminary_pointShadow", PointShadowMap::getGlTextureId, false);
        boolean gobo        = luminary$addTexture(builder, "luminary_gobo", GoboTexture::getActiveTextureId, true);
        boolean glassDepth  = luminary$addTexture(builder, "luminary_spotTransDepth", SpotShadowMap::getTransDepthGlId, false);
        boolean glassColour = luminary$addTexture(builder, "luminary_spotTransColor", SpotShadowMap::getTransColorGlId, true);
        luminary$addTexture(builder, "luminary_pointTransDepth", PointShadowMap::getTransDepthGlId, false);
        luminary$addTexture(builder, "luminary_pointTransColor", PointShadowMap::getTransColorGlId, true);
        // The share of light each block texture lets through, read with texelFetch by a light volume's voxels.
        luminary$addTexture(builder, "luminary_glassShare", GlassShare::getGlTextureId, false);
        ShadowSamplerUse.classicBuilt(program, spotShadow || pointShadow);
//? if >=1.21.11 {

        /*luminary$reportAccepted(spotShadow, pointShadow, gobo, glassDepth, glassColour);
*///?}
    }

    /**
     * One of the builder's int fields, read by name, or {@code fallback} when this Iris has no such field.
     * This method becomes part of the builder, so its private fields are open to it. The field objects
     * are looked up once.
     */
    @Unique
    private static int luminary$intField(ProgramSamplers.Builder builder, String name, int fallback) {
        try {
            java.lang.reflect.Field f = "program".equals(name) ? luminary$programField : luminary$unitsField;
            if (f == null) {
                f = ProgramSamplers.Builder.class.getDeclaredField(name);
                f.setAccessible(true);
                if ("program".equals(name)) luminary$programField = f; else luminary$unitsField = f;
            }
            return f.getInt(builder);
        } catch (ReflectiveOperationException | RuntimeException e) {
            return fallback;
        }
    }

    @Unique
    private static java.lang.reflect.Field luminary$programField;
    @Unique
    private static java.lang.reflect.Field luminary$unitsField;

    /**
     * Points the Luminary samplers a program declares but was left without at texture units no sampler of
     * the program uses. GL starts every sampler uniform at unit 0, where Iris puts one of the pack's own
     * textures (in a world program, the block atlas). A sampler2DArray on the same unit as a sampler2D is
     * not allowed: every draw with the program would fail, and the pass would be missing from every frame.
     * The six array samplers share one free unit and luminary_gobo takes another (or stays on unit 0 when
     * only one is free). A unit is free when no sampler Iris set up for this program is on it: a reserved
     * unit the program doesn't use (1 and 2 in composite and deferred programs) is, and so is any unit past
     * the last one Iris gave out. Unit 0 never is, as every sampler Iris doesn't set stays there. Nothing
     * is bound there for this program, which doesn't count as reading the maps. Leaves the uniforms alone
     * when this Iris's builder can't be read.
     */
    @Unique
    private static void luminary$parkLeftOut(ProgramSamplers.Builder builder, int program, String[] uniforms) {
        try {
            java.util.Set<Integer> used = luminary$usedUnits(builder);
            if (used == null) return;
            int max = org.lwjgl.opengl.GL11.glGetInteger(org.lwjgl.opengl.GL20.GL_MAX_COMBINED_TEXTURE_IMAGE_UNITS);
            int arrays = luminary$freeUnit(used, -1, max);
            if (arrays < 0) return;
            int gobo = luminary$freeUnit(used, arrays, max);
            for (String uniform : uniforms) {
                int location = org.lwjgl.opengl.GL20.glGetUniformLocation(program, uniform);
                if (location == -1) continue;
                // The plain 2D samplers (the picture and the glass share table) share a unit; the arrays another.
                boolean flat = "luminary_gobo".equals(uniform) || "luminary_glassShare".equals(uniform);
                int unit = flat ? gobo : arrays;
                if (unit >= 0) luminary$setUnit(program, location, unit);
            }
        } catch (RuntimeException e) {
            // A uniform that can't be moved stays where GL put it; the warning has named the program.
        }
    }

    /**
     * The texture units the builder's samplers are on: the unit of every sampler uniform Iris will set for
     * this program, read from its list of uniform calls. Where this Iris keeps no such list, every reserved
     * unit and every unit below the next one it would give out. Null when neither can be read.
     */
    @Unique
    private static java.util.Set<Integer> luminary$usedUnits(ProgramSamplers.Builder builder) {
        java.util.Set<Integer> used = new java.util.HashSet<>();
        try {
            java.lang.reflect.Field calls = ProgramSamplers.Builder.class.getDeclaredField("calls");
            calls.setAccessible(true);
            for (Object call : (java.util.List<?>) calls.get(builder)) {
                java.lang.reflect.Field value = call.getClass().getDeclaredField("value");
                value.setAccessible(true);
                used.add(value.getInt(call));
            }
            return used;
        } catch (ReflectiveOperationException | RuntimeException e) {
            used.clear();
        }
        try {
            java.lang.reflect.Field reserved = ProgramSamplers.Builder.class.getDeclaredField("reservedTextureUnits");
            reserved.setAccessible(true);
            for (Object unit : (java.util.Collection<?>) reserved.get(builder)) {
                if (unit instanceof Integer u) used.add(u);
            }
            java.lang.reflect.Field next = ProgramSamplers.Builder.class.getDeclaredField("nextUnit");
            next.setAccessible(true);
            for (int u = 0, end = next.getInt(builder); u < end; u++) used.add(u);
            return used;
        } catch (ReflectiveOperationException | RuntimeException e) {
            return null;
        }
    }

    /** The lowest unit from 1 up to below {@code max} that is not in {@code used} and not {@code besides},
     *  or -1. */
    @Unique
    private static int luminary$freeUnit(java.util.Set<Integer> used, int besides, int max) {
        for (int u = 1; u < max; u++) {
            if (u != besides && !used.contains(u)) return u;
        }
        return -1;
    }

    /** Sets a sampler uniform of {@code program}, which need not be bound: directly where GL can, else by
     *  binding it for the call and putting the bound program back. */
    @Unique
    private static void luminary$setUnit(int program, int location, int unit) {
        org.lwjgl.opengl.GLCapabilities caps = org.lwjgl.opengl.GL.getCapabilities();
        if (caps.OpenGL41) {
            org.lwjgl.opengl.GL41.glProgramUniform1i(program, location, unit);
        } else if (caps.GL_ARB_separate_shader_objects) {
            org.lwjgl.opengl.ARBSeparateShaderObjects.glProgramUniform1i(program, location, unit);
        } else {
            int previous = org.lwjgl.opengl.GL11.glGetInteger(org.lwjgl.opengl.GL20.GL_CURRENT_PROGRAM);
            org.lwjgl.opengl.GL20.glUseProgram(program);
            org.lwjgl.opengl.GL20.glUniform1i(location, unit);
            org.lwjgl.opengl.GL20.glUseProgram(previous);
        }
    }

    /**
     * Adds one texture under its uniform name. Returns false when the program has no such uniform,
     * because the pack doesn't declare it or the driver optimised it away.
     */
    @Unique
    private static boolean luminary$addTexture(ProgramSamplers.Builder builder, String uniform,
                                               IntSupplier textureId, boolean linear) {
//? if <1.21.3 {
        // Iris before 1.8.1 has no shared sampler constants, and these versions still load Iris
        // 1.7.x and the 1.8.0 betas, so the samplers are made here instead.
        return builder.addDynamicSampler(TextureType.TEXTURE_2D, textureId,
                linear ? LuminarySamplers.linear() : LuminarySamplers.nearest(), uniform);
//?} else if <1.21.11 {
        /*return builder.addDynamicSampler(TextureType.TEXTURE_2D, textureId,
                linear ? GlSampler.LINEAR : GlSampler.NEAREST, uniform);
*///?} else {

        /*// Iris 1.10 and later take the sampler as a Supplier.
        return builder.addDynamicSampler(TextureType.TEXTURE_2D, textureId,
                () -> linear ? GlSampler.LINEAR : GlSampler.NEAREST, uniform);
*///?}
    }
//? if >=1.21.11 {

    /*@Unique
    private static boolean luminary$reported;

    // The first program that takes the spot shadow map logs which of the deferred pass's textures it
    // took, so one the pack doesn't declare, or the driver optimised away, shows in the log.
    @Unique
    private static void luminary$reportAccepted(boolean spotShadow, boolean pointShadow, boolean gobo,
                                                boolean glassDepth, boolean glassColour) {
        if (!spotShadow || luminary$reported) return;
        luminary$reported = true;
        net.luminary.LuminaryMod.LOGGER.info(
                "Luminary deferred samplers accepted: spotShadow={} pointShadow={} gobo={} transDepth={} transColor={}",
                spotShadow, pointShadow, gobo, glassDepth, glassColour);
    }
*///?}
}
//?}
