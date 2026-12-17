package dev.kickcat.flashbackmcp.scan;

import com.moulberry.flashback.playback.ReplayPlayer;
import com.moulberry.flashback.playback.ReplayServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;

import java.util.concurrent.ConcurrentLinkedQueue;

/**
 * Records where every recorded player is, every N ticks, while a scan runs. Called on the replay
 * server thread each time the replay advances one tick.
 */
public final class PositionSampler {

    /** One sample: player name/uuid, dimension, position, yaw, health. */
    public record Sample(int tick, String name, String uuid, String dimension, double x, double y, double z,
                         float yaw, float health) {
    }

    private static volatile boolean active = false;
    private static volatile int interval = 10;
    private static volatile int rangeStart;
    private static volatile int rangeEnd;
    private static final ConcurrentLinkedQueue<Sample> SAMPLES = new ConcurrentLinkedQueue<>();

    private PositionSampler() {
    }

    public static void start(int start, int end, int everyTicks) {
        SAMPLES.clear();
        rangeStart = start;
        rangeEnd = end;
        interval = Math.max(1, everyTicks);
        active = true;
    }

    public static void stop() {
        active = false;
    }

    public static ConcurrentLinkedQueue<Sample> samples() {
        return SAMPLES;
    }

    public static void onTick(ReplayServer server, int tick) {
        if (!active || tick < rangeStart || tick > rangeEnd || (tick - rangeStart) % interval != 0) {
            return;
        }
        try {
            for (ServerLevel level : server.getAllLevels()) {
                String dimension = level.dimension().identifier().toString();
                for (Entity entity : level.getAllEntities()) {
                    if (entity instanceof Player player && !(entity instanceof ReplayPlayer)) {
                        SAMPLES.add(new Sample(tick, player.getName().getString(), player.getUUID().toString(), dimension,
                            player.getX(), player.getY(), player.getZ(), finite(player.getYRot()), finite(player.getHealth())));
                    }
                }
            }
        } catch (Throwable ignored) {
        }
    }

    /** Replays can carry NaN health or rotation (server-side custom health); keep scan data JSON-safe. */
    private static float finite(float value) {
        return Float.isFinite(value) ? value : 0f;
    }
}
