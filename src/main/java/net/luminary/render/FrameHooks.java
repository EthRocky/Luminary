package net.luminary.render;

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * Luminary's own frame-start surface, for wherever fabric-api's world-render events don't
 * exist: NeoForge on every version, and Fabric on 26.x, where fabric-api removed them for
 * good. Consumers register Runnables; WorldRendererSsboMixin fires them at the head of the
 * level render, in registration order. Unused (never fired) on Fabric before 26.1.
 */
public final class FrameHooks {

    private static final List<Runnable> START = new CopyOnWriteArrayList<>();

    private FrameHooks() {}

    /** Adds a hook to run at the start of every level render. Hooks can't be removed. Safe from any
     *  thread; the hook itself runs on the render thread. */
    public static void onStart(Runnable hook) {
        START.add(hook);
    }

    /** Runs every hook in the order it was added. Called by the level render mixin on the render
     *  thread; a hook that throws stops the ones after it. */
    public static void fireStart() {
        for (Runnable hook : START) hook.run();
    }
}
