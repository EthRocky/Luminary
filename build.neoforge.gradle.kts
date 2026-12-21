import java.time.Duration

plugins {
    id("net.neoforged.moddev") version "2.0.148"
    id("neoforge-mutex")
    // At most luminary.gametest.slots game test servers at once (buildSrc)
    id("gametest-slots")
}

version = "${property("mod.version")}+${sc.current.version}"
base.archivesName = "${property("mod.id") as String}-neoforge"

val requiredJava = when {
    sc.current.parsed >= "26.1" -> JavaVersion.VERSION_25
    else -> JavaVersion.VERSION_21
}

// The Iris 1.12 hooks, added to luminary-iris.mixins.json on 26.3 only (see processResources).
val modernIrisMixins = listOf("IrisProgramSamplersModernMixin", "IrisShaderBindingsModernMixin", "IrisPackSamplersModernMixin")

repositories {
    fun strictMaven(url: String, alias: String, vararg groups: String) = exclusiveContent {
        forRepository { maven(url) { name = alias } }
        filter { groups.forEach(::includeGroup) }
    }
    strictMaven("https://api.modrinth.com/maven", "Modrinth", "maven.modrinth")
}

// ---- Game tests: dev only, headless ---------------------------------------------------------------------
// src/gametest is a source set of its own, which Stonecutter processes like src/main, holding a dev-only
// mod, luminary_gametest, so none of it reaches the release jar. Run them with
// gradlew gametest gametestSummary --continue (all nodes) or gradlew :<node>:gametest (one node).
val gametest: SourceSet = sourceSets.create("gametest") {
    compileClasspath += sourceSets.main.get().output
    runtimeClasspath += sourceSets.main.get().output
}
configurations.named(gametest.implementationConfigurationName) { extendsFrom(configurations.implementation.get()) }
configurations.named(gametest.compileOnlyConfigurationName) { extendsFrom(configurations.compileOnly.get()) }
configurations.named(gametest.runtimeOnlyConfigurationName) { extendsFrom(configurations.runtimeOnly.get()) }

val gameTestDir = layout.buildDirectory.dir("run/gameTestServer")
val gameTestReport = layout.buildDirectory.file("gametest/junit.xml")
// Before 1.21.5 the game test server is the dedicated server's Main: it needs eula.txt, has no --report,
// keeps its world, and runs the GameTestHolder classes of the enabled namespaces. From 1.21.5 it is
// net.minecraft.gametest.Main: --report, --tests, and a new world (gametestserver/) every run.
val legacyGameTests = sc.current.parsed < "1.21.5"

// A clean game directory for each run, and no report left from the last one.
val prepareGameTestServerDir = tasks.register("prepareGameTestServerDir") {
    description = "Empties this node's game test server directory and removes the last game test report"
    val dir = gameTestDir
    val buildRoot = layout.buildDirectory
    val report = gameTestReport
    val eula = legacyGameTests
    doLast {
        val d = dir.get().asFile.canonicalFile
        // Only ever this node's own build/run/gameTestServer, never the shared run directory with the
        // worlds, configs and shader packs in it.
        val inBuild = d.toPath().startsWith(buildRoot.get().asFile.canonicalFile.toPath())
        check(inBuild && d.name == "gameTestServer") { "prepareGameTestServerDir would empty $d; only build/run/gameTestServer is allowed" }
        d.deleteRecursively()
        d.mkdirs()
        report.get().asFile.apply { delete(); parentFile.mkdirs() }
        // Before 1.21.5 the server stops at once without this and still exits 0. Writing it accepts the
        // Minecraft EULA for these test runs only, here and nowhere else: the owner's decision.
        if (eula) d.resolve("eula.txt").writeText("eula=true\n")
    }
}

neoForge {
    version = property("deps.neo_loader") as String

    addModdingDependenciesTo(gametest)

    mods {
        register("luminary") {
            sourceSet(sourceSets.main.get())
        }
        register("luminary_gametest") {
            sourceSet(gametest)
        }
    }

    runs {
        register("client") {
            gameDirectory = file("../../run/")
            client()
            // The client never loads the test mod.
            loadedMods.set(listOf(mods.getByName("luminary")))
        }
        register("gameTestServer") {
            type = "gameTestServer"
            sourceSet = gametest
            gameDirectory = gameTestDir
            if (legacyGameTests) {
                // Only the luminary_gametest GameTestHolder runs, and LuminaryGameTestMod points the test
                // reporter at the report file, as this server has no --report.
                systemProperty("neoforge.enabledGameTestNamespaces", "luminary_gametest")
                systemProperty("luminary.gametest.report", gameTestReport.get().asFile.absolutePath)
            } else {
                programArguments.addAll("--report", gameTestReport.get().asFile.absolutePath, "--tests", "luminary_gametest:*")
            }
            jvmArguments.addAll("-Xmx1G", "-Djava.awt.headless=true")
            taskBefore(prepareGameTestServerDir)
        }
    }
}

// A server that hangs (the game's own mock player can wait for a chunk forever) fails the node
// instead of holding the whole run. The tests themselves take seconds.
tasks.matching { it.name == "runGameTestServer" }.configureEach {
    timeout.set(Duration.ofMinutes(6))
}

tasks.register("gametest") {
    group = "verification"
    description = "Runs Luminary's game tests on a headless server; the result is build/gametest/junit.xml"
    dependsOn("runGameTestServer")
}

tasks.named<ProcessResources>("processGametestResources") {
    exclude("fabric.mod.json")
}

dependencies {
    // NeoForge ships and runs in Mojang mappings, same as the shared source; the Pane and
    // Iris NeoForge jars are directly usable with no remapping step.
    implementation(files(rootProject.file(sc.properties.get<String>("deps.pane_jar"))))

    // 26.3 also compiles against Iris 1.12 (deps.iris_modern), whose hooks differ from the older ones. It is
    // a plain file list so Gradle keeps both Iris versions, and it is declared first so the names both
    // versions share resolve to the 1.12 shapes. The 1.11 classes the older hooks need exist only in 1.11.
    sc.properties.rawOrNull("deps", "iris_modern")?.let {
        val irisModern = configurations.create("irisModern") { isTransitive = false }
        dependencies.add(irisModern.name, "maven.modrinth:iris:" + it.toString())
        compileOnly(files(irisModern))
    }
    // Compile target of the Iris hooks; not a shipped dependency.
    compileOnly("maven.modrinth:iris:" + sc.properties.get<String>("deps.iris"))
}

java {
    withSourcesJar()
    targetCompatibility = requiredJava
    sourceCompatibility = requiredJava

    toolchain {
        vendor = JvmVendorSpec.ADOPTIUM
        languageVersion = JavaLanguageVersion.of(requiredJava.majorVersion)
    }
}

// A jar holds the code and its resources, never notes kept in the working tree: no markdown files but
// the third-party notices, nothing whose name starts with a dot, and nothing from docs/. The sources
// jar included.
tasks.withType<Jar>().configureEach {
    exclude("**/.*", "**/.*/**", "docs/**")
    exclude { it.name.endsWith(".md") && it.name != "THIRD_PARTY_NOTICES.md" }
}

// The MIT licence goes in every mod jar, as it asks to be kept with every copy, and the credits for the
// shader packs the patch files quote go beside it.
tasks.named<Jar>("jar") {
    from(rootProject.file("LICENSE")) { rename { "LICENSE_luminary" } }
    from(rootProject.file("THIRD_PARTY_NOTICES.md"))
}

tasks {
    processResources {
        fun MutableMap<String, String>.register(key: String, property: String) {
            val value: String = sc.properties[property]
            inputs.property(key, value)
            set(key, value)
        }

        val props = buildMap {
            register("id", "mod.id")
            register("name", "mod.name")
            register("version", "mod.version")
            register("minecraft", "mod.mc_compat")
        }

        filesMatching("META-INF/neoforge.mods.toml") { expand(props) }

        // 26.3 only: the Iris 1.12 hooks, as on Fabric. Their classes exist only there, so they are listed
        // here and not in the shared file. net.luminary.compat.IrisMixinGate picks the set that fits the
        // installed Iris.
        if (sc.current.parsed >= "26.4") {
            val classicIrisMixins = setOf("IrisProgramSamplersMixin", "IrisSamplerBindingCubeMixin", "IrisSamplersUpdateMixin")
            inputs.property("iris_modern_mixins", modernIrisMixins.joinToString())
            filesMatching("luminary-iris.mixins.json") {
                filter { line: String ->
                    if (classicIrisMixins.any { "\"$it\"" in line }) null
                    else line.replace("\"client\": [", "\"client\": [\n" + modernIrisMixins.joinToString(",\n") { "\t\t\"$it\"" })
                }
            }
            doLast {
                val text = destinationDir.resolve("luminary-iris.mixins.json").readText()
                check(modernIrisMixins.all { "\"$it\"" in text }) { "luminary-iris.mixins.json did not get the Iris 1.12 mixins" }
                check(classicIrisMixins.none { "\"$it\"" in text }) { "luminary-iris.mixins.json still lists classic Iris mixins on 26.4+" }
            }
        } else if (sc.current.parsed >= "26.3") {
            inputs.property("iris_modern_mixins", modernIrisMixins.joinToString())
            filesMatching("luminary-iris.mixins.json") {
                filter { line: String -> line.replace("\"client\": [", "\"client\": [\n" + modernIrisMixins.joinToString("") { "\t\t\"$it\",\n" }.trimEnd('\n')) }
            }
            doLast {
                val text = destinationDir.resolve("luminary-iris.mixins.json").readText()
                check(modernIrisMixins.all { "\"$it\"" in text }) { "luminary-iris.mixins.json did not get the Iris 1.12 mixins" }
            }
        }

        // 26.2 only: NeoForge's loading screen hands the game an OpenGL window, so Vulkan is left out of
        // the backends to try while it is up. The mixin compiles empty everywhere else, so it is listed
        // here and not in the shared file. See net.luminary.mixin.EarlyWindowBackendMixin.
        if (sc.current.parsed >= "26.2" && sc.current.parsed < "26.3") {
            inputs.property("early_window_backend_mixin", "net.luminary.mixin.EarlyWindowBackendMixin")
            filesMatching("luminary.mixins.json") {
                filter { line: String -> line.replace("\"client\": [", "\"client\": [\n\t\t\"EarlyWindowBackendMixin\",") }
            }
            doLast {
                check("EarlyWindowBackendMixin" in destinationDir.resolve("luminary.mixins.json").readText()) { "luminary.mixins.json did not get EarlyWindowBackendMixin" }
            }
        }

        // 1.21, 1.21.2 and 1.21.3 only: those NeoForge builds don't run a client command clicked in chat on
        // the client. The mixin compiles on every NeoForge node before 1.21.4, so it is listed here and not
        // in the shared file. See net.luminary.mixin.ClickCommandMixin.
        if (sc.current.version in setOf("1.21", "1.21.2", "1.21.3")) {
            inputs.property("click_command_mixin", "net.luminary.mixin.ClickCommandMixin")
            filesMatching("luminary.mixins.json") {
                filter { line: String -> line.replace("\"client\": [", "\"client\": [\n\t\t\"ClickCommandMixin\",") }
            }
            doLast {
                check("ClickCommandMixin" in destinationDir.resolve("luminary.mixins.json").readText()) { "luminary.mixins.json did not get ClickCommandMixin" }
            }
        }

        exclude("fabric.mod.json")
    }

    named("createMinecraftArtifacts") {
        dependsOn("stonecutterGenerate")
    }

    register<Copy>("buildAndCollect") {
        group = "build"
        description = "Builds mod jars and copies results to `build/libs/{mod version}/`"

        inputs.property("version", project.property("mod.version"))
        from(jar.flatMap { it.archiveFile }, named<Jar>("sourcesJar").flatMap { it.archiveFile })
        into(rootProject.layout.buildDirectory.file("libs/${project.property("mod.version")}"))
    }
}
