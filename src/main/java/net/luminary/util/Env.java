package net.luminary.util;

import java.nio.file.Path;

/**
 * Loader-neutral environment lookups, with the
 * loader-specific plumbing kept in one place.
 */
public final class Env {

    private Env() {}

    /** The game folder, which holds {@code options.txt}, {@code config/} and {@code shaderpacks/}, as
     *  the loader reports it. On a dedicated server it is the server's folder. */
    public static Path gameDir() {
//? if fabric {
        return net.fabricmc.loader.api.FabricLoader.getInstance().getGameDir();
//?} else {
        /*return net.neoforged.fml.loading.FMLPaths.GAMEDIR.get();
*///?}
    }

    /** The loader's config folder, normally {@code config/} in the game folder. Luminary's own files
     *  there are {@code luminary-client.json}, {@code luminary-server.json} and the
     *  {@code luminary/} folder. */
    public static Path configDir() {
//? if fabric {
        return net.fabricmc.loader.api.FabricLoader.getInstance().getConfigDir();
//?} else {
        /*return net.neoforged.fml.loading.FMLPaths.CONFIGDIR.get();
*///?}
    }

    /** A loaded mod's version as its loader reports it ("minecraft" gives the game version), or
     *  null when it isn't loaded. */
    public static String modVersion(String id) {
        try {
//? if fabric {
            return net.fabricmc.loader.api.FabricLoader.getInstance().getModContainer(id)
                    .map(c -> c.getMetadata().getVersion().getFriendlyString()).orElse(null);
//?} else {
            /*return net.neoforged.fml.ModList.get().getModContainerById(id)
                    .map(c -> c.getModInfo().getVersion().toString()).orElse(null);
*///?}
        } catch (RuntimeException e) {
            return null;
        }
    }

    /** True when a mod with this id is loaded. Call it once the loader has found the mods: before
     *  that NeoForge has no mod list, and this throws. */
    public static boolean isModLoaded(String id) {
//? if fabric {
        return net.fabricmc.loader.api.FabricLoader.getInstance().isModLoaded(id);
//?} else {
        /*return net.neoforged.fml.ModList.get().isLoaded(id);
*///?}
    }
}
