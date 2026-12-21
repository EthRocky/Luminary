package net.luminary;

//? if neoforge {
/*import net.luminary.config.LuminaryConfig;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.client.event.RegisterKeyMappingsEvent;
import net.neoforged.neoforge.client.event.RenderGuiEvent;
//? if <26.1 {
import net.neoforged.neoforge.client.event.RenderLevelStageEvent;
//?}
import net.neoforged.neoforge.common.NeoForge;

/^*
 * The client half of the NeoForge entry point, on NeoForge builds only. It hooks joining and leaving a
 * world, the key binds, the client commands, the client tick and the HUD to the shared client code, and
 * below 26.1 the world render too. It names client-only classes, so a dedicated server must never load
 * it. The tick, HUD and world render events run on the render thread.
 ^/
final class LuminaryNeoForgeClient {

    /^* One-shot latch for the GL-side init: NeoForge has no CLIENT_STARTED equivalent, so it
     *  runs on the first client tick, safely after the window and GL context exist. ^/
    private static boolean glReady = false;

    private LuminaryNeoForgeClient() {}

    static void init(IEventBus modBus) {
        LuminaryModClient.initClient();

        // Leaving a world or server drops everything it sent us, so the next world starts clean.
        NeoForge.EVENT_BUS.addListener((ClientPlayerNetworkEvent.LoggingOut event) -> LuminaryModClient.clearClientState());
        // Joining starts clean too, before the new server's sync: a proxy moving the player to
        // another server fires no LoggingOut. Then the hello tells the server which protocol this
        // client speaks.
        NeoForge.EVENT_BUS.addListener((ClientPlayerNetworkEvent.LoggingIn event) -> {
            LuminaryModClient.clearClientState();
            net.luminary.network.ClientNet.sayHello();
        });

        // Fires after mod construction, so LuminaryConfig.ALL_KEYS is fully populated: the eight
        // binds LuminaryConfig.register makes, the free-mouse key among them, plus the second editor
        // key that LuminaryPaneEditor.init makes.
        modBus.addListener((RegisterKeyMappingsEvent event) -> {
            for (KeyMapping key : LuminaryConfig.ALL_KEYS) event.register(key);
        });

        // /luminarypack is client-side, so any player can request or patch a shader pack whatever the
        // server runs.
        NeoForge.EVENT_BUS.addListener((net.neoforged.neoforge.client.event.RegisterClientCommandsEvent event) ->
                net.luminary.patcher.PackRequestCommand.register(event.getDispatcher()));

        NeoForge.EVENT_BUS.addListener((ClientTickEvent.Post event) -> {
            Minecraft client = Minecraft.getInstance();
            if (!glReady) {
                // Wait out the initial resource reload: ticks fire while the loading overlay
                // is still up, and creating our textures mid-reload (atlas churn, driver
                // pixel-transfer state in flux) access-violates some drivers.
                if (client.getOverlay() != null) return;
                LuminaryModClient.clientStarted();
                glReady = true;
            }
            LuminaryModClient.clientTick(client);
            net.luminary.ui.LuminaryPaneEditor.paneTick();
        });

        NeoForge.EVENT_BUS.addListener((RenderGuiEvent.Post event) -> {
            LuminaryModClient.hud1(event.getGuiGraphics());
            LuminaryModClient.hud2(event.getGuiGraphics());
            LuminaryModClient.hud3(event.getGuiGraphics());
        });

        // NeoForge's world-render event changed shape twice: 21.6 replaced the Stage enum
        // with per-stage event subclasses, and 21.9 dropped getCamera() from the event.
//? if <26.1 {
    //? if <1.21.6 {
        NeoForge.EVENT_BUS.addListener((RenderLevelStageEvent event) -> {
            if (event.getStage() != RenderLevelStageEvent.Stage.AFTER_ENTITIES) return;
            net.luminary.render.WireframeRenderer.renderLevelStage(event.getPoseStack(), event.getCamera());
            net.luminary.render.LuminaryGizmo.renderLevelStage(event.getPoseStack(), event.getCamera());
        });
    //?} else if <1.21.9 {
        /^NeoForge.EVENT_BUS.addListener((RenderLevelStageEvent.AfterEntities event) -> {
            net.luminary.render.WireframeRenderer.renderLevelStage(event.getPoseStack(), event.getCamera());
            net.luminary.render.LuminaryGizmo.renderLevelStage(event.getPoseStack(), event.getCamera());
        });
    ^///?} else {
        /^NeoForge.EVENT_BUS.addListener((RenderLevelStageEvent.AfterEntities event) -> {
            net.minecraft.client.Camera camera = Minecraft.getInstance().gameRenderer.getMainCamera();
            net.luminary.render.WireframeRenderer.renderLevelStage(event.getPoseStack(), camera);
            net.luminary.render.LuminaryGizmo.renderLevelStage(event.getPoseStack(), camera);
        });
    ^///?}
//?}
        // 26.x: DebugGizmosMixin drives WireframeRenderer/LuminaryGizmo.emitGizmos directly.
    }
}
*///?}
