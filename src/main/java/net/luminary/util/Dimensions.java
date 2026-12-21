package net.luminary.util;

import net.minecraft.commands.CommandSourceStack;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.Level;

import java.util.Comparator;

/**
 * Dimension keys as lights keep, save and show them. A light belongs to the level it was placed in,
 * held as that level's key; saves write the full id ({@code minecraft:the_nether}), and commands show
 * the short name. Safe from any thread.
 */
public final class Dimensions {

    private Dimensions() {}

    /** The full id, such as {@code minecraft:the_nether}. */
    public static String id(ResourceKey<Level> key) {
//? if <1.21.11 {
        return key.location().toString();
//?} else {
        /*return key.identifier().toString();
*///?}
    }

    /**
     * The key for an id such as {@code minecraft:the_nether}, or {@code the_nether}, which reads as a
     * {@code minecraft:} id. Null for null, blank text, and text that is not a valid id or has nothing
     * after the colon. The dimension need not exist on this server.
     */
    public static ResourceKey<Level> parse(String id) {
        if (id == null || id.isBlank()) return null;
        ResourceLocation location = ResourceLocation.tryParse(id.trim());
        return location == null || location.getPath().isEmpty() ? null : ResourceKey.create(Registries.DIMENSION, location);
    }

    /** The dimension the entity is in now. */
    public static ResourceKey<Level> of(Entity entity) {
        return entity.level().dimension();
    }

    /** The dimension a command runs in: {@code execute in} changes it, and the console runs in the overworld. */
    public static ResourceKey<Level> of(CommandSourceStack source) {
        return source.getLevel().dimension();
    }

    /** {@code overworld}, {@code the_nether} or {@code the_end} for the three vanilla dimensions, otherwise the full id. */
    public static String shortName(ResourceKey<Level> key) {
        if (Level.OVERWORLD.equals(key)) return "overworld";
        if (Level.NETHER.equals(key)) return "the_nether";
        if (Level.END.equals(key)) return "the_end";
        return id(key);
    }

    /** The overworld, the Nether and the End first, in that order, then every other dimension by id. */
    public static final Comparator<ResourceKey<Level>> ORDER =
            Comparator.<ResourceKey<Level>>comparingInt(Dimensions::rank).thenComparing(Dimensions::id);

    private static int rank(ResourceKey<Level> key) {
        if (Level.OVERWORLD.equals(key)) return 0;
        if (Level.NETHER.equals(key)) return 1;
        if (Level.END.equals(key)) return 2;
        return 3;
    }
}
