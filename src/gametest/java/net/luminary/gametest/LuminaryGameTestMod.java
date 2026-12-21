package net.luminary.gametest;

//? if neoforge {
/*import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.common.Mod;
//? if >=1.21.5 {
/^import net.minecraft.core.registries.Registries;
import net.minecraft.gametest.framework.FunctionGameTestInstance;
import net.minecraft.gametest.framework.TestData;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.neoforged.neoforge.event.RegisterGameTestsEvent;
import net.neoforged.neoforge.registries.RegisterEvent;
^///?} else {
import net.minecraft.gametest.framework.GlobalTestReporter;
import net.minecraft.gametest.framework.JUnitLikeTestReporter;
//?}

/^*
 * The game test mod on NeoForge, luminary_gametest. Only the gameTestServer run loads it (the client run
 * lists luminary alone), and it lives in the gametest source set, so no release jar carries it.
 * <p>
 * From 1.21.5 game tests are registry entries: each body in LuminaryTestBodies.TESTS becomes a test
 * function and a test instance named luminary_gametest:<name>, placed in minecraft:empty. Before 1.21.5
 * NeoForge finds the GameTestHolder on LuminaryGameTests by itself, and the server has no --report
 * option, so this only points the test reporter at the file the build asks for.
 ^/
@Mod(LuminaryTestBodies.NAMESPACE)
public final class LuminaryGameTestMod {

    public LuminaryGameTestMod(IEventBus modBus) {
//? if >=1.21.5 {
        /^modBus.addListener((RegisterEvent event) -> LuminaryTestBodies.TESTS.forEach((name, body) ->
                event.register(Registries.TEST_FUNCTION, id(name), () -> body)));
        modBus.addListener((RegisterGameTestsEvent event) -> {
            var environment = event.registerEnvironment(id("default"));
            LuminaryTestBodies.TESTS.keySet().forEach(name -> event.registerTest(id(name),
                    new FunctionGameTestInstance(ResourceKey.create(Registries.TEST_FUNCTION, id(name)),
                            new TestData<>(environment, ResourceLocation.withDefaultNamespace("empty"), 100, 0, true))));
        });
^///?} else {
        String report = System.getProperty("luminary.gametest.report");
        if (report != null) {
            try {
                java.io.File file = new java.io.File(report);
                file.getParentFile().mkdirs();
                GlobalTestReporter.replaceWith(new JUnitLikeTestReporter(file));
            } catch (javax.xml.parsers.ParserConfigurationException e) {
                throw new IllegalStateException(e);
            }
        }
//?}
    }

//? if >=1.21.5 {
    /^private static ResourceLocation id(String path) {
        return ResourceLocation.fromNamespaceAndPath(LuminaryTestBodies.NAMESPACE, path);
    }
^///?}
}
*///?}
