plugins {
    id("dev.kikugie.stonecutter")
}

stonecutter active "1.21.1-fabric"

// 26.2 and 26.3 can run on Vulkan, where any raw GL call aborts the JVM. Each pair is a way in, as the
// exact source text and the guarded text it becomes. The vulkan rules below inject them, and the check
// at the end of this file makes sure every one reached the processed source.
val vulkan = setOf("26.2", "26.3", "26.4")
val vulkanGuards = listOf(
    "SsboUploader.init();" to
        "if (!net.luminary.compat.Backend.isOpenGl()) { net.luminary.render.shadow.GoboTexture.reloadCustom(); return; } SsboUploader.init();",
    "private void luminary\$rebindSsbo(CallbackInfo ci) {" to
        "private void luminary\$rebindSsbo(CallbackInfo ci) { if (!net.luminary.compat.Backend.isOpenGl()) return;",
    "private void luminary\$rebindAfterIris(CallbackInfo ci) {" to
        "private void luminary\$rebindAfterIris(CallbackInfo ci) { if (!net.luminary.compat.Backend.isOpenGl()) return;",
    "private static int uploadFrame(BufferedImage img) {" to
        "private static int uploadFrame(BufferedImage img) { if (!net.luminary.compat.Backend.isOpenGl()) return 0;",
    "for (int f : frames) GL11.glDeleteTextures(f);" to
        "if (net.luminary.compat.Backend.isOpenGl()) for (int f : frames) GL11.glDeleteTextures(f);",
)

stonecutter parameters {
    val (version, loader) = current.project.split('-', limit = 2)

    properties {
        tags(version, loader)
    }

    constants {
        match(loader, "fabric", "neoforge")
    }

    swaps["mod_version"] = "\"${properties.get<String>("mod.version")}\";"

    replacements {
        // Camera position accessor lost its get- prefix in 1.21.11 (1.21.9/1.21.10
        // still carry getPosition()); 26.2 dropped the get- from the camera accessor too, and 26.3 keeps that.
        // The 26.2+ rules are split so no two rule sources overlap: stonecutter silently
        // drops overlapping replacements.
        string(version in setOf("1.21.11", "26.1")) {
            replace("getMainCamera().getPosition()", "getMainCamera().position()")
        }
        string(version in setOf("26.2", "26.3", "26.4")) {
            replace("getMainCamera().getPosition()", "mainCamera().position()")
        }
        string(version in setOf("26.2", "26.3", "26.4")) {
            replace("getMainCamera(), ", "mainCamera(), ")
        }

        // Fabric API DELETED world-render events in the 1.21.9 rework and reintroduced
        // them as .world + START_MAIN in the builds shipped for 1.21.10 (0.137+) and
        // 1.21.11. 1.21.9 never got them back: it has no world-render event API at all.
        val worldApi = setOf("1.21.10", "1.21.11")   // 26.x has no world-render events at all
        string(version in worldApi) {
            replace("rendering.v1.WorldRenderEvents", "rendering.v1.world.WorldRenderEvents")
        }
        string(version in worldApi) {
            replace("rendering.v1.WorldRenderContext", "rendering.v1.world.WorldRenderContext")
        }
        string(version in worldApi) {
            replace("WorldRenderEvents.START.register", "WorldRenderEvents.START_MAIN.register")
        }

        // 1.21.9/1.21.10 renamed GuiGraphics.renderOutline to submitOutline; 1.21.11
        // renamed it straight back.
        string(version in setOf("1.21.9", "1.21.10")) {
            replace("renderOutline(", "submitOutline(")
        }

        // 26.x renames: HUD text/outline moved onto GuiGraphicsExtractor with new names,
        // and the overworld day clock got an explicit accessor.
        string(version in setOf("26.1", "26.2", "26.3", "26.4")) {
            replace("drawContext.drawString(", "drawContext.text(")
        }
        string(version in setOf("26.1", "26.2", "26.3", "26.4")) {
            replace("renderOutline(", "outline(")
        }
        string(version in setOf("26.1", "26.2", "26.3", "26.4")) {
            replace("getDayTime()", "getOverworldClockTime()")
        }

        // The delta tracker accessor was still getTimer() in the first 1.21 releases.
        string(version in setOf("1.21", "1.21.1")) {
            replace("getDeltaTracker()", "getTimer()")
        }

        // 26.x: the extracted HUD methods take the extractor type.
        string(version in setOf("26.1", "26.2", "26.3", "26.4")) {
            replace("gui.GuiGraphics drawContext", "gui.GuiGraphicsExtractor drawContext")
        }

        // Iris only grew the shared GlSampler constants in 1.8.1 (MC 1.21.3+); the two
        // older-Iris targets construct equivalent samplers via render.LuminarySamplers (kept out of
        // the mixin package: ModLauncher refuses to load a non-mixin class from there).
        string(version in setOf("1.21", "1.21.2")) {
            replace("GlSampler.NEAREST", "net.luminary.render.LuminarySamplers.nearest()")
        }
        string(version in setOf("1.21", "1.21.2")) {
            replace("GlSampler.LINEAR", "net.luminary.render.LuminarySamplers.linear()")
        }

        // authlib went record-style with MC 1.21.9: GameProfile.getName()/getId() became
        // name()/id(). Only the editor's PlayerInfo lookups touch it.
        val recordAuthlib = setOf("1.21.9", "1.21.10", "1.21.11", "26.1", "26.2", "26.3", "26.4")
        string(version in recordAuthlib) {
            replace(".getProfile().getName()", ".getProfile().name()")
        }
        string(version in recordAuthlib) {
            replace(".getProfile().getId()", ".getProfile().id()")
        }

        // Official mappings renamed ResourceLocation to Identifier in 1.21.11.
        string(version in setOf("1.21.11", "26.1", "26.2", "26.3", "26.4")) {
            replace("ResourceLocation", "Identifier")
        }

        // The 26.x rendering rework: HUD/screen drawing goes through the extractor.
        // Surgical on purpose: see Pane-Multiloader for why a bare rule breaks getters.
        string(version in setOf("26.1", "26.2", "26.3", "26.4")) {
            replace(".gui.GuiGraphics;", ".gui.GuiGraphicsExtractor;")
        }
        string(version in setOf("26.1", "26.2", "26.3", "26.4")) {
            replace("GuiGraphics ctx", "GuiGraphicsExtractor ctx")
        }

        // 26.2 moved the current-screen field behind the Gui accessor and dropped the
        // get- prefix from the camera accessor. 26.3 is the same.
        string(version in setOf("26.2", "26.3", "26.4")) {
            replace("Minecraft.getInstance().screen", "Minecraft.getInstance().gui.screen()")
        }
        string(version in setOf("26.2", "26.3", "26.4")) {
            replace("mc.screen", "mc.gui.screen()")
        }
        string(version in setOf("26.2", "26.3", "26.4")) {
            replace("client.screen", "client.gui.screen()")
        }
        // 26.2 moved the loading-overlay accessor behind Gui (Minecraft.getOverlay is gone on
        // both loaders; NeoForge's snapshot only has the Gui form, fabric has both).
        string(version in setOf("26.2", "26.3", "26.4")) {
            replace("client.getOverlay()", "client.gui.overlay()")
        }


        // 26.x fabric renames: the keybinding module became key-mapping, and the
        // payload registry's direction accessors grew vanilla-style names.
        val v26 = setOf("26.1", "26.2", "26.3", "26.4")
        string(version in v26) {
            replace("client.keybinding.v1.", "client.keymapping.v1.")
        }
        string(version in v26) {
            replace("KeyBindingHelper", "KeyMappingHelper")
        }
        string(version in v26) {
            replace("registerKeyBinding(", "registerKeyMapping(")
        }
        string(version in v26) {
            replace("PayloadTypeRegistry.playC2S()", "PayloadTypeRegistry.serverboundPlay()")
        }
        string(version in v26) {
            replace("PayloadTypeRegistry.playS2C()", "PayloadTypeRegistry.clientboundPlay()")
        }

        // 26.3 replaced GLFW with SDL3 and moved the GL backend out of blaze3d. These rules, and
        // compat/GLFW, keep the 26.3 changes here so the older targets compile the same source.
        val sdl = setOf("26.3", "26.4")
        string(version in sdl) {
            replace("org.lwjgl.glfw.GLFW", "net.luminary.compat.GLFW")
        }
        string(version in sdl) {
            replace("InputConstants.Type.KEYSYM", "InputConstants.Type.KEYBOARD")
        }
        string(version in sdl) {
            replace("InputConstants.isKeyDown(Minecraft.getInstance().getWindow(), keyCode)", "InputConstants.isKeyDown(keyCode)")
        }
        string(version in sdl) {
            replace("InputConstants.isKeyDown(Minecraft.getInstance().getWindow(), key)", "InputConstants.isKeyDown(key)")
        }
        string(version in sdl) {
            replace("InputConstants.isKeyDown(client.getWindow(), code)", "InputConstants.isKeyDown(code)")
        }
        string(version in sdl) {
            replace("com.mojang.blaze3d.opengl.GlTexture", "com.mojang.renderpearl.backend.opengl.GlTexture")
        }
        string(version in sdl) {
            replace("com.mojang.blaze3d.textures.FilterMode", "com.mojang.renderpearl.api.textures.FilterMode")
        }
        // 26.3 added a third UV set to VertexConsumer; line vertices have no use for it.
        string(version in sdl) {
            replace("@Override public VertexConsumer setLineWidth(float w)                { return this; }",
                "@Override public VertexConsumer setLineWidth(float w)                { return this; } @Override public VertexConsumer setUv3(float u, float v) { return this; }")
        }

        // 26.4: NeoForge renamed RenderGuiEvent to RenderHudEvent, SuggestionProviders moved to
        // commands.suggestions, Fabric HudElement dropped tickCounter, and VulkanStandIns uses TextureResources.
        val v264 = setOf("26.4")
        string(version in v264) {
            replace("RenderGuiEvent", "RenderHudEvent")
        }
        string(version in v264) {
            replace("StringArgumentType.word()", "net.minecraft.commands.arguments.StringArgument.word()")
        }
        string(version in v264) {
            replace("StringArgumentType.string()", "net.minecraft.commands.arguments.StringArgument.string()")
        }
        string(version in v264) {
            replace("StringArgumentType.greedyString()", "net.minecraft.commands.arguments.StringArgument.greedyString()")
        }
        string(version in v264) {
            replace("StringArgumentType.getString(", "net.minecraft.commands.arguments.StringArgument.getString(")
        }
        string(version in v264) {
            replace("com.mojang.brigadier.arguments.IntegerArgumentType", "net.minecraft.commands.arguments.IntegerArgument")
        }
        string(version in v264) {
            replace("IntegerArgumentType", "IntegerArgument")
        }
        string(version in v264) {
            replace("com.mojang.brigadier.arguments.FloatArgumentType", "net.minecraft.commands.arguments.FloatArgument")
        }
        string(version in v264) {
            replace("FloatArgumentType", "FloatArgument")
        }
        string(version in v264) {
            replace("com.mojang.brigadier.arguments.DoubleArgumentType", "net.minecraft.commands.arguments.DoubleArgument")
        }
        string(version in v264) {
            replace("DoubleArgumentType", "DoubleArgument")
        }
        string(version in v264) {
            replace("com.mojang.brigadier.arguments.BoolArgumentType", "net.minecraft.commands.arguments.BooleanArgument")
        }
        string(version in v264) {
            replace("BoolArgumentType", "BooleanArgument")
        }
        string(version in v264) {
            replace("com.mojang.brigadier.arguments.LongArgumentType", "net.minecraft.commands.arguments.LongArgument")
        }
        string(version in v264) {
            replace("LongArgumentType", "LongArgument")
        }

        string(version in v264) {
            replace("(drawContext, tickCounter) -> hud1(drawContext)", "drawContext -> hud1(drawContext)")
        }
        string(version in v264) {
            replace("(drawContext, tickCounter) -> hud2(drawContext)", "drawContext -> hud2(drawContext)")
        }
        string(version in v264) {
            replace("(drawContext, tickCounter) -> hud3(drawContext)", "drawContext -> hud3(drawContext)")
        }
        string(version in v264) {
            replace("import net.minecraft.client.renderer.texture.DynamicTexture;", "import net.minecraft.client.renderer.texture.TextureResources;")
        }
        string(version in v264) {
            replace("private static DynamicTexture white;", "private static TextureResources white;")
        }
        string(version in v264) {
            replace("DynamicTexture texture = white;", "TextureResources texture = white;")
        }
        string(version in v264) {
            replace("texture::getTextureView", "texture::textureView")
        }
        string(version in v264) {
            replace("white = new DynamicTexture(() -> \"Luminary Vulkan stand-in\", pixel);", "white = TextureResources.from2dImage(() -> \"Luminary Vulkan stand-in\", pixel); pixel.close();")
        }
        string(version in v264) {
            replace("arrayView(white.getTexture())", "arrayView(white.texture())")
        }

        // The Vulkan guards (vulkanGuards at the top of this file). Gobos skip only their GL calls, so
        // images are still listed and shared with players on OpenGL. A set of their own because the sdl
        // rules are 26.3 only. 26.1.2 has no Vulkan backend.
        for ((text, guarded) in vulkanGuards) {
            string(version in vulkan) {
                replace(text, guarded)
            }
        }
    }
}

// A guard rule whose source text stops matching, after a reformat say, injects nothing and the build
// still passes, and raw GL on Vulkan then aborts the JVM. So every node the guards apply to checks its
// processed source for each of them, the same way the loader scripts check luminary.mixins.json.
subprojects {
    if (name.substringBefore('-') !in vulkan) return@subprojects
    val node = name
    tasks.withType<Sync>().configureEach {
        if (name != "stonecutterGenerate") return@configureEach
        doLast {
            val processed = destinationDir.walk().filter { it.isFile && it.extension == "java" }
                .joinToString("\n") { it.readText() }
            for ((text, guarded) in vulkanGuards) {
                check(guarded in processed) { "$node: the Vulkan guard for \"$text\" is not in the processed source" }
            }
        }
    }
}

// ---- Game tests on every node ------------------------------------------------------------------------
// gradlew gametest gametestSummary --continue
// Each node's gametest task runs Luminary's game tests on a headless server and leaves
// build/gametest/junit.xml. This reads them all, prints a line for each node and writes the same to
// build/gametest/summary.txt. A node with no report, fewer tests than LuminaryTestBodies.TESTS holds, or
// any failure fails it.
tasks.register("gametestSummary") {
    group = "verification"
    description = "Reads every node's game test report and fails when any node failed"
    val nodes = subprojects.filter { '-' in it.name }.sortedBy { it.name }
    mustRunAfter(nodes.map { "${it.path}:gametest" })
    val reports = nodes.map { it.name to it.layout.buildDirectory.file("gametest/junit.xml") }
    val bodies = file("src/gametest/java/net/luminary/gametest/LuminaryTestBodies.java")
    val summary = layout.buildDirectory.file("gametest/summary.txt")
    doLast {
        // Each TESTS.put line in LuminaryTestBodies is one test every node has to run.
        val expected = Regex("""TESTS\.put\(""").findAll(bodies.readText()).count()
        check(expected > 0) { "found no tests in $bodies" }
        val factory = javax.xml.parsers.DocumentBuilderFactory.newInstance()
        val out = mutableListOf<String>()
        var bad = 0
        for ((node, report) in reports) {
            val file = report.get().asFile
            val failures = mutableListOf<String>()
            val status = if (!file.isFile) {
                "NO REPORT: the server did not start, crashed, or stopped before testing"
            } else {
                val cases = factory.newDocumentBuilder().parse(file).getElementsByTagName("testcase")
                var ran = 0
                var failed = 0
                for (i in 0 until cases.length) {
                    val testCase = cases.item(i) as org.w3c.dom.Element
                    if (testCase.getAttribute("name").startsWith("minecraft:")) continue
                    ran++
                    val failure = testCase.getElementsByTagName("failure")
                    if (failure.length > 0) {
                        failed++
                        failures += "    " + testCase.getAttribute("name") + ": " +
                            (failure.item(0) as org.w3c.dom.Element).getAttribute("message")
                    }
                }
                if (failed == 0 && ran >= expected) "PASS ($ran tests)" else "FAIL ($ran run, $failed failed, $expected expected)"
            }
            if (!status.startsWith("PASS")) bad++
            out += "%-18s %s".format(node, status)
            out += failures
        }
        out.forEach(::println)
        summary.get().asFile.apply { parentFile.mkdirs(); writeText(out.joinToString("\n", postfix = "\n")) }
        if (bad > 0) throw GradleException("$bad of ${reports.size} nodes failed their game tests (see build/gametest/summary.txt)")
    }
}
