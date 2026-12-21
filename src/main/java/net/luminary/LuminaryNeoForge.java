package net.luminary;

//? if neoforge {
/*import net.luminary.command.LuminaryCommand;
import net.luminary.network.LuminaryPackets;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.common.Mod;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.RegisterCommandsEvent;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.server.ServerStartedEvent;
import net.neoforged.neoforge.event.server.ServerStoppingEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

/^*
 * The NeoForge mod entry point, on NeoForge builds only. It hooks the server start, tick and stop events
 * and player login and logout to {@link LuminaryMod} and {@link LuminaryPackets}, registers the commands
 * and packets, and on a client also starts {@code LuminaryNeoForgeClient}. The server and player events
 * run on the server thread.
 ^/
@Mod("luminary")
public final class LuminaryNeoForge {

    public LuminaryNeoForge(IEventBus modBus, Dist dist) {
        LuminaryMod.init();

        modBus.addListener(LuminaryPackets::registerNeoForge);

        NeoForge.EVENT_BUS.addListener((ServerStartedEvent event) ->
                LuminaryMod.onServerStarted(event.getServer()));
        NeoForge.EVENT_BUS.addListener((ServerTickEvent.Post event) ->
                LuminaryMod.onServerTick(event.getServer()));
        NeoForge.EVENT_BUS.addListener((ServerStoppingEvent event) ->
                LuminaryMod.onServerStopping(event.getServer()));
        NeoForge.EVENT_BUS.addListener((PlayerEvent.PlayerLoggedInEvent event) -> {
            if (event.getEntity() instanceof ServerPlayer player) LuminaryPackets.onPlayerJoin(player);
        });
        NeoForge.EVENT_BUS.addListener((PlayerEvent.PlayerLoggedOutEvent event) -> {
            if (event.getEntity() instanceof ServerPlayer player) LuminaryPackets.onPlayerLeave(player);
        });
        NeoForge.EVENT_BUS.addListener((RegisterCommandsEvent event) ->
                LuminaryCommand.registerTo(event.getDispatcher()));

        // Classloading guard: LuminaryNeoForgeClient touches client-only classes, so a
        // dedicated server must never load it.
        if (dist.isClient()) LuminaryNeoForgeClient.init(modBus);

        LuminaryMod.LOGGER.info("Luminary initialised.");
    }
}
*///?}
