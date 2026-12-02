package dev.kickcat.flashbackmcp.common.scan;

import dev.kickcat.flashbackmcp.common.plan.Trajectory;
import dev.kickcat.flashbackmcp.common.plan.Vec3;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Finds "interesting" stretches of a replay by scoring events in a sliding window and adding
 * movement-based events (fast travel, big falls, players gathering) from position samples.
 */
public final class HighlightFinder {

    public record Highlight(int startTick, int endTick, double score, String label, List<String> players,
                            Map<String, Integer> eventCounts, Vec3 center) {
    }

    /** Default weight per event type. Unknown types count 0.5. */
    public static final Map<String, Double> DEFAULT_WEIGHTS = Map.ofEntries(
        Map.entry("player_death", 12.0),
        Map.entry("death", 3.0),
        Map.entry("kill_message", 8.0),
        Map.entry("damage", 1.5),
        Map.entry("player_damage", 3.0),
        Map.entry("explosion", 5.0),
        Map.entry("totem", 10.0),
        Map.entry("advancement", 6.0),
        Map.entry("challenge", 9.0),
        Map.entry("crit", 1.0),
        Map.entry("block_break", 0.15),
        Map.entry("chat", 0.3),
        Map.entry("title", 2.0),
        Map.entry("lightning", 4.0),
        Map.entry("fast_travel", 3.0),
        Map.entry("big_fall", 4.0),
        Map.entry("gathering", 2.0)
    );

    private HighlightFinder() {
    }

    /** Adds fast_travel, big_fall and gathering events derived from player trajectories. */
    public static List<ReplayEvent> movementEvents(Map<String, Trajectory> players) {
        List<ReplayEvent> events = new ArrayList<>();
        for (Map.Entry<String, Trajectory> entry : players.entrySet()) {
            Trajectory trajectory = entry.getValue();
            if (trajectory.size() < 3) {
                continue;
            }
            int lastFast = -1_000_000;
            int lastFall = -1_000_000;
            for (int tick = trajectory.firstTick(); tick + 60 <= trajectory.lastTick(); tick += 20) {
                double speed = trajectory.speedBetween(tick, tick + 60);
                Vec3 a = trajectory.positionAt(tick);
                Vec3 b = trajectory.positionAt(tick + 60);
                if (speed > 14 && tick - lastFast > 200) {
                    events.add(new ReplayEvent(tick, "fast_travel", entry.getKey(), null, a.x(), a.y(), a.z(),
                        String.format(java.util.Locale.ROOT, "%.1f blocks/s", speed)));
                    lastFast = tick;
                }
                if (a.y() - b.y() > 15 && tick - lastFall > 200) {
                    events.add(new ReplayEvent(tick, "big_fall", entry.getKey(), null, a.x(), a.y(), a.z(),
                        String.format(java.util.Locale.ROOT, "dropped %.0f blocks", a.y() - b.y())));
                    lastFall = tick;
                }
            }
        }

        // Gathering: 3+ players within 10 blocks of each other.
        if (players.size() >= 3) {
            int first = players.values().stream().filter(t -> !t.isEmpty()).mapToInt(Trajectory::firstTick).min().orElse(0);
            int last = players.values().stream().filter(t -> !t.isEmpty()).mapToInt(Trajectory::lastTick).max().orElse(0);
            int lastGathering = -1_000_000;
            for (int tick = first; tick <= last; tick += 40) {
                List<Map.Entry<String, Vec3>> present = new ArrayList<>();
                for (Map.Entry<String, Trajectory> e : players.entrySet()) {
                    Trajectory t = e.getValue();
                    if (!t.isEmpty() && tick >= t.firstTick() && tick <= t.lastTick()) {
                        present.add(Map.entry(e.getKey(), t.positionAt(tick)));
                    }
                }
                for (Map.Entry<String, Vec3> center : present) {
                    long near = present.stream().filter(o -> o.getValue().distance(center.getValue()) <= 10).count();
                    if (near >= 3 && tick - lastGathering > 600) {
                        Vec3 p = center.getValue();
                        events.add(new ReplayEvent(tick, "gathering", center.getKey(), null, p.x(), p.y(), p.z(), near + " players together"));
                        lastGathering = tick;
                        break;
                    }
                }
            }
        }
        return events;
    }

    /**
     * Scores events in sliding windows and returns the best non-overlapping stretches, highest
     * score first.
     */
    public static List<Highlight> find(List<ReplayEvent> events, int totalTicks, int windowTicks, int maxResults,
                                       Map<String, Double> weights) {
        if (events.isEmpty() || totalTicks <= 0) {
            return List.of();
        }
        Map<String, Double> w = weights == null ? DEFAULT_WEIGHTS : weights;
        int step = Math.max(20, windowTicks / 5);
        int buckets = totalTicks / step + 1;
        double[] bucketScore = new double[buckets];
        for (ReplayEvent event : events) {
            int b = Math.max(0, Math.min(buckets - 1, event.tick() / step));
            bucketScore[b] += w.getOrDefault(event.type(), 0.5);
        }

        int windowBuckets = Math.max(1, windowTicks / step);
        List<double[]> windows = new ArrayList<>(); // [startBucket, score]
        for (int b = 0; b + windowBuckets <= buckets || b == 0; b++) {
            double score = 0;
            for (int i = b; i < Math.min(buckets, b + windowBuckets); i++) {
                score += bucketScore[i];
            }
            if (score > 0) {
                windows.add(new double[]{b, score});
            }
            if (b + windowBuckets >= buckets) {
                break;
            }
        }
        windows.sort(Comparator.comparingDouble((double[] a) -> a[1]).reversed());

        List<Highlight> result = new ArrayList<>();
        List<int[]> taken = new ArrayList<>();
        for (double[] window : windows) {
            if (result.size() >= maxResults) {
                break;
            }
            int startTick = (int) window[0] * step;
            int endTick = Math.min(totalTicks, startTick + windowBuckets * step);
            boolean overlaps = taken.stream().anyMatch(r -> startTick < r[1] && endTick > r[0]);
            if (overlaps) {
                continue;
            }
            // Tighten to the events inside, with a little lead-in and tail.
            List<ReplayEvent> inside = events.stream().filter(e -> e.tick() >= startTick && e.tick() < endTick).toList();
            if (inside.isEmpty()) {
                continue;
            }
            int firstEvent = inside.stream().mapToInt(ReplayEvent::tick).min().orElse(startTick);
            int lastEvent = inside.stream().mapToInt(ReplayEvent::tick).max().orElse(endTick);
            int s = Math.max(0, firstEvent - 60);
            int e = Math.min(totalTicks, lastEvent + 40);
            taken.add(new int[]{startTick, endTick});
            result.add(describe(s, e, window[1], inside));
        }
        return result;
    }

    private static Highlight describe(int start, int end, double score, List<ReplayEvent> inside) {
        Map<String, Integer> counts = new LinkedHashMap<>();
        Set<String> players = new LinkedHashSet<>();
        double sx = 0, sy = 0, sz = 0;
        int positioned = 0;
        for (ReplayEvent e : inside) {
            counts.merge(e.type(), 1, Integer::sum);
            if (e.actor() != null) {
                players.add(e.actor());
            }
            if (e.target() != null) {
                players.add(e.target());
            }
            if (e.hasPosition()) {
                sx += e.x();
                sy += e.y();
                sz += e.z();
                positioned++;
            }
        }
        Vec3 center = positioned > 0 ? new Vec3(sx / positioned, sy / positioned, sz / positioned) : null;
        return new Highlight(start, end, Math.round(score * 10) / 10.0, label(counts), new ArrayList<>(players), counts, center);
    }

    static String label(Map<String, Integer> counts) {
        Map<String, Integer> c = new HashMap<>(counts);
        if (c.getOrDefault("player_death", 0) + c.getOrDefault("kill_message", 0) > 0) {
            return c.getOrDefault("player_damage", 0) + c.getOrDefault("damage", 0) > 3 ? "fight ending in a kill" : "player death";
        }
        if (c.getOrDefault("totem", 0) > 0) {
            return "totem pop";
        }
        if (c.getOrDefault("explosion", 0) > 0) {
            return "explosions";
        }
        if (c.getOrDefault("player_damage", 0) + c.getOrDefault("damage", 0) >= 5) {
            return "fight";
        }
        if (c.getOrDefault("challenge", 0) + c.getOrDefault("advancement", 0) > 0) {
            return "advancement";
        }
        if (c.getOrDefault("big_fall", 0) > 0) {
            return "big fall";
        }
        if (c.getOrDefault("fast_travel", 0) > 0) {
            return "fast travel";
        }
        if (c.getOrDefault("gathering", 0) > 0) {
            return "players together";
        }
        if (c.getOrDefault("block_break", 0) > 20) {
            return "mining/building";
        }
        return "activity";
    }
}
