package net.luminary.render.shadow;

import net.luminary.LuminaryMod;
import net.minecraft.world.entity.Entity;
import java.lang.reflect.Method;

/**
 * Flywheel takes over rendering for entities it "visualizes" (its LevelRenderer mixin cancels the
 * vanilla render for them). Our shadow pass calls the entity dispatcher directly, which bypasses
 * that cancel, so without this check we would force-run renderers Flywheel says must not run.
 * Mirrors Flywheel's own test: {@code VisualizationManager.supportsVisualization(level)
 * && VisualizationHelper.skipVanillaRender(entity)}. Resolved by reflection so Flywheel stays an
 * optional runtime neighbour, not a dependency.
 */
public final class FlywheelCompat {

    private static final boolean FLYWHEEL_LOADED = net.luminary.util.Env.isModLoaded("flywheel");

    private static Method supportsVisualization;   // VisualizationManager.supportsVisualization(LevelAccessor)
    private static Method skipVanillaRender;       // VisualizationHelper.skipVanillaRender(Entity)
    private static boolean resolved = false;
    private static boolean usable = false;

    private FlywheelCompat() {}

    /** True if Flywheel owns this entity's rendering and the vanilla renderer must not be called. */
    public static boolean skipEntity(Entity entity) {
        if (!FLYWHEEL_LOADED) return false;
        if (!resolved) resolve();
        if (!usable) return false;
        try {
            Object supports = supportsVisualization.invoke(null, entity.level());
            if (!(supports instanceof Boolean b) || !b) return false;
            Object skip = skipVanillaRender.invoke(null, entity);
            return skip instanceof Boolean s && s;
        } catch (Throwable t) {
            usable = false;   // never let compat checks break the shadow pass
            LuminaryMod.LOGGER.warn("Luminary: Flywheel compat check failed, disabling it", t);
            return false;
        }
    }

    private static synchronized void resolve() {
        if (resolved) return;
        resolved = true;
        try {
            Class<?> manager = Class.forName("dev.engine_room.flywheel.api.visualization.VisualizationManager");
            Class<?> helper  = Class.forName("dev.engine_room.flywheel.lib.visualization.VisualizationHelper");
            for (Method m : manager.getMethods()) {
                if (m.getName().equals("supportsVisualization") && m.getParameterCount() == 1) supportsVisualization = m;
            }
            for (Method m : helper.getMethods()) {
                if (m.getName().equals("skipVanillaRender") && m.getParameterCount() == 1) skipVanillaRender = m;
            }
            usable = supportsVisualization != null && skipVanillaRender != null;
            if (usable) LuminaryMod.LOGGER.info("Luminary: Flywheel detected, shadow pass will skip Flywheel-visualized entities.");
        } catch (Throwable t) {
            LuminaryMod.LOGGER.warn("Luminary: Flywheel present but compat hooks not found; shadow pass will not filter its entities.", t);
            usable = false;
        }
    }
}
