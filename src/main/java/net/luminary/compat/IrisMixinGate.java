package net.luminary.compat;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.FieldNode;
import org.objectweb.asm.tree.MethodNode;
import org.slf4j.LoggerFactory;
import org.spongepowered.asm.mixin.extensibility.IMixinConfigPlugin;
import org.spongepowered.asm.mixin.extensibility.IMixinInfo;
import org.spongepowered.asm.service.MixinService;

/**
 * The mixin config plugin for luminary-iris.mixins.json, on every version and both loaders. It decides
 * which of Luminary's Iris mixins go in.
 *
 * <p>The Iris mixins come in sets, one for each shape Iris's shader classes have had, and a set only
 * works whole: a sampler added with no binding fix, or a pack buffer asked for with nothing to answer,
 * leaves the pack's light broken with no sign why. So before anything is applied this reads Iris's
 * classes and checks every class, method and field each set's code reaches in Iris. The first set that
 * finds them all goes in, and every other mixin in the config is skipped. With Iris not installed, or
 * installed but matching no set, none go in and the game starts as normal. The config is not required
 * and its injectors default to require 0, so even a target that changes after this check can't stop
 * the game.
 *
 * <p>The answer goes in the system property {@code luminary.iris.hooks} ({@link IrisHooks} reads it):
 * {@code absent}, {@code classic}, {@code modern} or {@code unmatched}. With {@code unmatched}, light
 * in shader packs is off for the session and the client says so, naming the Iris version, once it is
 * up. Mixin calls this while it loads classes, so it names no game class, and it reaches other Luminary
 * classes only through that property: on NeoForge they load apart from this one.
 */
public final class IrisMixinGate implements IMixinConfigPlugin {
    private static final String PROPERTY = "luminary.iris.hooks";
    private static final String IRIS_CLASS = "net/irisshaders/iris/Iris";
    private static final String MIXINS = "net.luminary.mixin.";

    /** A class Iris must have, or a method or field in it. A null member asks for the class alone. A
     *  member of "abstract" lists in desc, separated by spaces, every abstract method the class may
     *  have, as name plus descriptor: Luminary implements that interface, so Iris adding a method to it
     *  would leave Luminary's class without one. */
    private record Need(String owner, String member, String desc) {}

    /** Mixins that only work together, and what they reach in Iris. */
    private record HookSet(String name, List<String> mixins, List<Need> needs) {}

    private static boolean decided;
    private static Set<String> applied = Set.of();

    /** Decides once, before Mixin asks about any one mixin. */
    @Override
    public void onLoad(String mixinPackage) {
        decide();
    }

    /** True only for the mixins of the set that matched the installed Iris. */
    @Override
    public boolean shouldApplyMixin(String targetClassName, String mixinClassName) {
        decide();
        return applied.contains(mixinClassName);
    }

    private static synchronized void decide() {
        if (decided) return;
        decided = true;
        String state;
        try {
            Map<String, ClassNode> nodes = new HashMap<>();
            if (node(nodes, IRIS_CLASS) == null) {
                state = "absent";
                log().info("Luminary: Iris is not installed, so Luminary's Iris hooks are skipped.");
            } else {
                HookSet match = null;
                List<String> misses = new ArrayList<>();
                for (HookSet set : sets()) {
                    String miss = firstMissing(nodes, set);
                    if (miss == null) {
                        match = set;
                        break;
                    }
                    misses.add(set.name() + " hooks need " + miss);
                }
                if (match != null) {
                    applied = Set.copyOf(match.mixins());
                    state = match.name();
                    log().info("Luminary: using the {} Iris hooks.", match.name());
                } else {
                    state = "unmatched";
                    log().info("Luminary: no set of Iris hooks fits the installed Iris ({}), so none are applied.",
                            String.join("; ", misses));
                }
            }
        } catch (Throwable t) {
            applied = Set.of();
            state = "unmatched";
            log().warn("Luminary: couldn't read Iris's classes, so Luminary's Iris hooks are skipped.", t);
        }
        System.setProperty(PROPERTY, state);
    }

    /** The sets this version knows, the newest Iris first. */
    private static List<HookSet> sets() {
        List<HookSet> sets = new ArrayList<>();
//? if >=26.3 {
        /*// Iris 1.12: samplers on a heap, bound by GlShaderBindings, and pack storage buffers from PackSamplers.
        // On Vulkan the textures are blank stand-ins (net.luminary.render.VulkanStandIns). What only that path
        // reaches (ProgramSamplers.hasSampler, the three-argument TextureBinding, VulkanCommandBridge.getDevice)
        // is left out here on purpose: an Iris without one would otherwise turn the hooks off on OpenGL too.
        // That path catches a missing one itself, and the pack then fails on Vulkan alone, as before.
        sets.add(new HookSet("modern", List.of(
                MIXINS + "IrisProgramSamplersModernMixin",
                MIXINS + "IrisShaderBindingsModernMixin",
                MIXINS + "IrisPackSamplersModernMixin"), List.of(
                need("net/irisshaders/iris/samplers/ProgramSamplers", "finish", "()V"),
                need("net/irisshaders/iris/samplers/ProgramSamplers", "addTextureSampler", "(Lnet/irisshaders/iris/gl/sampler/SamplerHolder$TextureBinding;Z[Ljava/lang/String;)Z"),
                need("net/irisshaders/iris/gl/sampler/SamplerHolder$TextureBinding", "<init>", "(Ljava/lang/Object;Ljava/util/function/Supplier;Ljava/util/function/Supplier;Ljava/util/function/Supplier;Ljava/util/function/Supplier;)V"),
                need("net/irisshaders/iris/gl/sampler/GlSampler", "LINEAR", "Lnet/irisshaders/iris/gl/sampler/GlSampler;"),
                need("net/irisshaders/iris/gl/sampler/GlSampler", "NEAREST", "Lnet/irisshaders/iris/gl/sampler/GlSampler;"),
                need("net/irisshaders/iris/gl/texture/TextureType", "TEXTURE_2D", "Lnet/irisshaders/iris/gl/texture/TextureType;"),
                need("net/irisshaders/iris/backend/IrisImage", "abstract", "getType()Lnet/irisshaders/iris/gl/texture/TextureType; getWidth()I getHeight()I getDepth()I getView()J upload(Ljava/nio/ByteBuffer;)V clear()V close()V"),
                need("net/irisshaders/iris/opengl/GlShaderBindings", "bindTexture", "(II)V"),
                need("net/irisshaders/iris/samplers/PackSamplers", "getStorageBuffer", "(I)Lnet/irisshaders/iris/gl/buffer/ShaderStorageBuffer;"),
                need("net/irisshaders/iris/samplers/PackSamplers", "storageBuffers", "Lnet/irisshaders/iris/gl/buffer/ShaderStorageBufferHolder;"),
                need("net/irisshaders/iris/gl/buffer/ShaderStorageBufferHolder", "getBuffer", "(I)Lnet/irisshaders/iris/gl/buffer/ShaderStorageBuffer;"),
                need("net/irisshaders/iris/gl/buffer/ShaderStorageBuffer", "<init>", "(ILnet/irisshaders/iris/gl/buffer/BuiltShaderStorageInfo;II)V"),
                need("net/irisshaders/iris/gl/buffer/ShaderStorageBuffer", "buffer", "()Lcom/mojang/renderpearl/api/buffers/GpuBuffer;"),
                need("net/irisshaders/iris/gl/buffer/ShaderStorageBuffer", "close", "()V"),
                need("net/irisshaders/iris/gl/buffer/BuiltShaderStorageInfo", "<init>", "(JZFF[B)V"))));
*///?}
        // Iris up to 1.11: ProgramSamplers.Builder collects each program's samplers, SamplerBinding binds them.
        List<Need> classic = new ArrayList<>(List.of(
                need("net/irisshaders/iris/gl/program/ProgramSamplers$Builder", "build", "()Lnet/irisshaders/iris/gl/program/ProgramSamplers;"),
                need("net/irisshaders/iris/gl/sampler/SamplerBinding", "updateSampler", "()V"),
                need("net/irisshaders/iris/gl/sampler/SamplerBinding", "textureUnit", "I"),
                need("net/irisshaders/iris/gl/sampler/SamplerBinding", "texture", "Ljava/util/function/IntSupplier;"),
                need("net/irisshaders/iris/gl/IrisRenderSystem", "bindSamplerToUnit", "(II)V"),
                need("net/irisshaders/iris/gl/IrisRenderSystem", "bindTextureToUnit", "(III)V"),
                need("net/irisshaders/iris/gl/texture/TextureType", "TEXTURE_2D", "Lnet/irisshaders/iris/gl/texture/TextureType;")));
//? if <1.21.11 {
        classic.add(need("net/irisshaders/iris/gl/program/ProgramSamplers$Builder", "addDynamicSampler", "(Lnet/irisshaders/iris/gl/texture/TextureType;Ljava/util/function/IntSupplier;Lnet/irisshaders/iris/gl/sampler/GlSampler;[Ljava/lang/String;)Z"));
//?} else {
        /*classic.add(need("net/irisshaders/iris/gl/program/ProgramSamplers$Builder", "addDynamicSampler", "(Lnet/irisshaders/iris/gl/texture/TextureType;Ljava/util/function/IntSupplier;Ljava/util/function/Supplier;[Ljava/lang/String;)Z"));
*///?}
//? if <1.21.3 {
        // These versions make their two samplers themselves (net.luminary.render.LuminarySamplers).
        classic.add(need("net/irisshaders/iris/gl/sampler/GlSampler", "<init>", "(ZZZZ)V"));
//?} else {
        /*classic.add(need("net/irisshaders/iris/gl/sampler/GlSampler", "LINEAR", "Lnet/irisshaders/iris/gl/sampler/GlSampler;"));
        classic.add(need("net/irisshaders/iris/gl/sampler/GlSampler", "NEAREST", "Lnet/irisshaders/iris/gl/sampler/GlSampler;"));
*///?}
        // IrisSamplersUpdateMixin needs ProgramSamplers.update, but isn't a need: without it only the
        // Voxy rebind is missing, and its injector is optional.
        sets.add(new HookSet("classic", List.of(
                MIXINS + "IrisProgramSamplersMixin",
                MIXINS + "IrisSamplerBindingCubeMixin",
                MIXINS + "IrisSamplersUpdateMixin"), classic));
        return sets;
    }

    private static Need need(String owner, String member, String desc) {
        return new Need(owner, member, desc);
    }

    /** The first need of the set Iris lacks, as text for the log, or null when it has them all. */
    private static String firstMissing(Map<String, ClassNode> nodes, HookSet set) {
        for (Need need : set.needs()) {
            ClassNode node = node(nodes, need.owner());
            if (node == null) return need.owner();
            if (need.member() == null) continue;
            if (need.member().equals("abstract")) {
                List<String> allowed = List.of(need.desc().split(" "));
                for (MethodNode m : node.methods) {
                    if ((m.access & Opcodes.ACC_ABSTRACT) != 0 && !allowed.contains(m.name + m.desc)) {
                        return need.owner() + "." + m.name + m.desc + " (new)";
                    }
                }
                continue;
            }
            if (!hasMember(node, need.member(), need.desc())) return need.owner() + "." + need.member() + " " + need.desc();
        }
        return null;
    }

    private static boolean hasMember(ClassNode node, String name, String desc) {
        for (MethodNode m : node.methods) {
            if (m.name.equals(name) && m.desc.equals(desc)) return true;
        }
        for (FieldNode f : node.fields) {
            if (f.name.equals(name) && f.desc.equals(desc)) return true;
        }
        return false;
    }

    /** Iris's class as Mixin itself reads it, without loading it, or null when there is none. */
    private static ClassNode node(Map<String, ClassNode> nodes, String internalName) {
        if (nodes.containsKey(internalName)) return nodes.get(internalName);
        ClassNode node;
        try {
            node = MixinService.getService().getBytecodeProvider().getClassNode(internalName);
        } catch (Exception e) {
            node = null;
        }
        nodes.put(internalName, node);
        return node;
    }

    private static org.slf4j.Logger log() {
        return LoggerFactory.getLogger("luminary");
    }

    /** Null keeps Mixin's default refmap. */
    @Override
    public String getRefMapperConfig() {
        return null;
    }

    /** Does nothing: the target list stays as it is. */
    @Override
    public void acceptTargets(Set<String> myTargets, Set<String> otherTargets) {
    }

    /** Null adds no mixins to those the config lists. */
    @Override
    public List<String> getMixins() {
        return null;
    }

    /** Does nothing before a mixin is applied. */
    @Override
    public void preApply(String targetClassName, ClassNode targetClass, String mixinClassName, IMixinInfo mixinInfo) {
    }

    /** Does nothing after a mixin is applied. */
    @Override
    public void postApply(String targetClassName, ClassNode targetClass, String mixinClassName, IMixinInfo mixinInfo) {
    }
}
