import java.time.Duration

plugins {
    // This plugin applies the correct loom variant based on the Minecraft version
    id("dev.kikugie.loom-back-compat")
    // At most luminary.gametest.slots game test servers at once (buildSrc)
    id("gametest-slots")
}

// DO NOT set group = ...!
version = "${property("mod.version")}+${sc.current.version}"
base.archivesName = "${property("mod.id") as String}-fabric"

val requiredJava: JavaVersion = when {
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

dependencies {
    minecraft("com.mojang:minecraft:${sc.current.version}")
    // The shared source is written in Mojang mappings for every version and loader.
    loomx.applyMojangMappings()

    modImplementation("net.fabricmc:fabric-loader:${property("deps.fabric_loader")}")
    modImplementation("net.fabricmc.fabric-api:fabric-api:${sc.properties.get<String>("deps.fabric_api")}")

    // Pane is a hard runtime dependency (the editor is built on it).
    modImplementation(files(rootProject.file(sc.properties.get<String>("deps.pane_jar"))))

    // 26.3 also compiles against Iris 1.12 (deps.iris_modern), whose hooks differ from the older ones. It is
    // a plain file list so Gradle keeps both Iris versions, and it is declared first so the names both
    // versions share resolve to the 1.12 shapes. The 1.11 classes the older hooks need exist only in 1.11.
    sc.properties.rawOrNull("deps", "iris_modern")?.let {
        val irisModern = configurations.create("irisModern") { isTransitive = false }
        dependencies.add(irisModern.name, "maven.modrinth:iris:" + it.toString())
        compileOnly(files(irisModern))
    }
    // Iris (compile target of its hooks) and Sodium (runtime interplay), from Modrinth Maven, at the
    // versions stonecutter.properties.toml pins for each node. Compile-only: neither ships with Luminary.
    sc.properties.rawOrNull("deps", "iris")?.let {
        modCompileOnly("maven.modrinth:iris:" + it.toString())
        // Dev runs get real Iris so shaders are testable in runClient; not a shipped dep.
        modLocalRuntime("maven.modrinth:iris:" + it.toString())
    }
    sc.properties.rawOrNull("deps", "sodium")?.let {
        modCompileOnly("maven.modrinth:sodium:" + it.toString())
        // Sodium for dev runs, which Iris needs at runtime.
        modLocalRuntime("maven.modrinth:sodium:" + it.toString())
    }
    // Iris's nested libraries (jcpp, antlr, glsl-transformer) are not extracted for dev runs, so they are
    // added here: from the folder deps.iris_libs names when it is there, otherwise from Maven Central.
    // Iris 1.9.6+ needs glsl-transformer 3 (the folders ending -3).
    if (sc.properties.rawOrNull("deps", "iris") != null) {
        val libs = sc.properties.rawOrNull("deps", "iris_libs")?.toString() ?: "devlibs/iris-libs"
        if (rootProject.file(libs).isDirectory) {
            localRuntime(rootProject.fileTree(libs) { include("*.jar") })
        } else {
            localRuntime("org.antlr:antlr4-runtime:4.13.1")
            localRuntime("org.anarres:jcpp:1.4.14")
            localRuntime("io.github.douira:glsl-transformer:" + (if (libs.endsWith("-3")) "3.0.0-pre3" else "2.0.1"))
        }
    }
}

loom {
    fabricModJsonPath = rootProject.file("src/main/resources/fabric.mod.json")

    // Every run but the game test one shares the run directory. Loom deletes the game test run's
    // directory before each run, so that run must never point here (see the game tests below).
    runConfigs.matching { it.name != "gameTest" }.configureEach {
        preferGradleTask = true
        generateRunConfig = true
        runDirectory = rootProject.file("run") // Shares the run directory between versions
    }

    // The game tests add a second mod, luminary_gametest. Once this list has any mod in it, Loom
    // groups the dev run classpath by it, so Luminary itself has to be named here too.
    mods {
        register("luminary") { sourceSet(sourceSets.main.get()) }
    }
}

// ---- Game tests: dev only, headless ---------------------------------------------------------------------
// src/gametest is a source set of its own, which Stonecutter processes like src/main, holding a dev-only
// mod, luminary_gametest, so none of it reaches the release jar. Run them with
// gradlew gametest gametestSummary --continue (all nodes) or gradlew :<node>:gametest (one node).
extensions.configure<net.fabricmc.loom.api.fabricapi.FabricApiExtension> {
    configureTests {
        createSourceSet = true          // the gametest source set
        modId = "luminary_gametest"
        enableGameTests = true          // runGameTest: a game test server, no window
        enableClientGameTests = false   // a client game test opens a game window
        eula = false                    // the fabric-api.gametest server skips the EULA check itself
        clearRunDirectory = true        // deleteGameTestRunDir runs before each run; pinned and checked below
    }
}

val gameTestRunDir = layout.buildDirectory.dir("run/gameTest")
val gameTestReport = layout.buildDirectory.file("gametest/junit.xml")

// Pinned after configureTests: this node's own build/run/gameTest, never the shared run directory.
loom.runConfigs.named("gameTest") {
    runDirectory = gameTestRunDir
    property("fabric-api.gametest.report-file", gameTestReport.get().asFile.absolutePath)
    property("fabric-api.gametest.filter", "luminary_gametest:*")   // read from 1.21.5 on, ignored before
    vmArgs("-Xmx1G", "-Djava.awt.headless=true")
    generateRunConfig = false
}

// Loom deletes the game test run directory before each run. It may only ever be this node's
// build/run/gameTest, never the shared run directory with the worlds, configs and shader packs in it.
tasks.withType<Delete>().matching { it.name == "deleteGameTestRunDir" }.configureEach {
    val targets = targetFiles
    val allowed = gameTestRunDir
    doFirst {
        val found = targets.files.map { it.canonicalFile }
        val ok = allowed.get().asFile.canonicalFile
        check(found == listOf(ok)) { "deleteGameTestRunDir would delete $found; only $ok is allowed" }
    }
}

// Loom makes check depend on runGameTest, so build would run the game tests; they run from gametest.
// Loom may add that dependency late, so it is taken off once the project is evaluated.
afterEvaluate {
    tasks.named("check") {
        setDependsOn(dependsOn.filterNot {
            it == "runGameTest" || (it is TaskProvider<*> && it.name == "runGameTest") || (it is Task && it.name == "runGameTest")
        })
    }
}

tasks.matching { it.name == "runGameTest" }.configureEach {
    val report = gameTestReport
    // A run that crashes must not leave the last run's report behind for gametestSummary to read.
    doFirst { report.get().asFile.apply { delete(); parentFile.mkdirs() } }
    // A server that hangs (the game's own mock player can wait for a chunk forever) fails the node
    // instead of holding the whole run. The tests themselves take seconds.
    timeout.set(Duration.ofMinutes(6))
}

tasks.register("gametest") {
    group = "verification"
    description = "Runs Luminary's game tests on a headless server; the result is build/gametest/junit.xml"
    dependsOn("runGameTest")
}

tasks.withType<ProcessResources>().matching { it.name == "processGametestResources" }.configureEach {
    exclude("META-INF/neoforge.mods.toml")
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
            register("fabric_api", "mod.fabric_api_range")
            register("fabric_loader", "mod.fabric_loader_range")
        }

        filesMatching("fabric.mod.json") { expand(props) }

        // 26.3 only: the Iris 1.12 hooks. Their classes exist only there, so they are listed here and not in
        // the shared file. net.luminary.compat.IrisMixinGate picks the set that fits the installed Iris.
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

        exclude("META-INF/neoforge.mods.toml")
    }

    register<Copy>("buildAndCollect") {
        group = "build"
        description = "Builds mod jars and copies results to `build/libs/{mod version}/`"

        inputs.property("version", project.property("mod.version"))
        from(loomx.modJar.flatMap { it.archiveFile }, loomx.modSourcesJar.flatMap { it.archiveFile })
        into(rootProject.layout.buildDirectory.file("libs/${project.property("mod.version")}"))
    }
}
