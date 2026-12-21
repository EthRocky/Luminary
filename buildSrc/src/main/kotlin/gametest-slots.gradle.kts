import org.gradle.api.services.BuildService
import org.gradle.api.services.BuildServiceParameters

// Each game test run is a whole Minecraft server of about 1 GB. However many nodes Gradle runs at once,
// only this many servers run at the same time: the Gradle property luminary.gametest.slots, 2 if unset
// (gradlew gametest -Pluminary.gametest.slots=3).
interface GameTestSlots : BuildService<BuildServiceParameters.None>

val slots = gradle.sharedServices.registerIfAbsent("luminaryGameTestSlots", GameTestSlots::class.java) {
    maxParallelUsages.set(providers.gradleProperty("luminary.gametest.slots").map { it.toInt() }.orElse(2))
}

// runGameTest is Loom's game test run on Fabric, runGameTestServer the ModDevGradle one on NeoForge.
tasks.named { it == "runGameTest" || it == "runGameTestServer" }.configureEach {
    usesService(slots)
}
