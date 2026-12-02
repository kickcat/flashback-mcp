package dev.kickcat.flashbackmcp.scan;

import com.moulberry.flashback.playback.ReplayServer;

import java.lang.reflect.Field;

/**
 * Reads ReplayServer's private "currentTick" (the tick whose packets have been applied;
 * getReplayTick() returns the target tick instead). Reflection rather than a mixin accessor so a
 * renamed field in a future Flashback only degrades scanning instead of crashing the game.
 */
public final class ReplayTicks {

    private static final Field CURRENT_TICK;

    static {
        Field field = null;
        try {
            field = ReplayServer.class.getDeclaredField("currentTick");
            field.setAccessible(true);
        } catch (Throwable ignored) {
        }
        CURRENT_TICK = field;
    }

    private ReplayTicks() {
    }

    public static int current(ReplayServer server) {
        if (CURRENT_TICK != null) {
            try {
                return CURRENT_TICK.getInt(server);
            } catch (Throwable ignored) {
            }
        }
        return server.getReplayTick();
    }
}
