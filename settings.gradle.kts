pluginManagement {
    repositories {
        mavenCentral()
        gradlePluginPortal()
        maven("https://maven.fabricmc.net/") { name = "FabricMC" }
        maven("https://maven.neoforged.net/releases/") { name = "NeoForged" }
        maven("https://maven.kikugie.dev/releases") { name = "KikuGie Releases" }
        maven("https://maven.kikugie.dev/snapshots") { name = "KikuGie Snapshots" }
    }
}

plugins {
    id("dev.kikugie.stonecutter") version "0.9.7"
    id("dev.kikugie.loom-back-compat") version "0.4.2"
    id("org.gradle.toolchains.foojay-resolver-convention") version "1.0.0"
}

stonecutter {
    create(rootProject) {
        fun match(project: String, vararg loaders: String, version: String = project) {
            for (loader in loaders) version("$project-$loader", version).buildscript("build.$loader.gradle.kts")
        }

        // 1.21.9 is skipped on purpose: no fabric-api build for it carries the
        // world-render event API Luminary's hooks need (see README). NeoForge skips
        // 1.21.2 (NeoForge never shipped for it) and 1.21 (no Iris NeoForge build
        // below 1.21.1, and Luminary's pipeline is built on Iris).
        match("1.21.1", "fabric", "neoforge")
        match("1.21", "fabric", "neoforge")
        match("1.21.2", "fabric", "neoforge")
        match("1.21.3", "fabric", "neoforge")
        match("1.21.4", "fabric", "neoforge")
        match("1.21.5", "fabric", "neoforge")
        match("1.21.6", "fabric", "neoforge")
        match("1.21.7", "fabric", "neoforge")
        match("1.21.8", "fabric", "neoforge")
        match("1.21.9", "neoforge")                  // fabric-api has no world-render events on 1.21.9; NeoForge has its own
        match("1.21.10", "fabric", "neoforge")
        match("1.21.11", "fabric", "neoforge")
        match("26.1", "fabric", "neoforge", version = "26.1.2")
        match("26.2", "fabric", "neoforge")
        match("26.3", "fabric", "neoforge")
        match("26.4", "fabric", "neoforge", version = "26.4.1")
        vcsVersion = "1.21.1-fabric"
    }
}

rootProject.name = "luminary"
