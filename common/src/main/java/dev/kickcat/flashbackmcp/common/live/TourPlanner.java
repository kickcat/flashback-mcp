package dev.kickcat.flashbackmcp.common.live;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import dev.kickcat.flashbackmcp.common.plan.Vec3;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/**
 * Plans a walking tour past points of interest: picks well spread stops, orders them into a short
 * loop, finds a spot to stand and look at each one, and checks every leg can be walked.
 */
public final class TourPlanner {

    /** Something worth showing. Higher priority is picked first. */
    public record Poi(String label, String type, Vec3 pos, int priority) {
    }

    /** A stop on the tour: where to stand, what to look at, and the walk there. */
    public record Stop(Poi poi, Vec3 standAt, double walkLength, int jumps) {
    }

    public record Plan(List<Stop> stops, List<String> skipped, double walkLength, int estimatedTicks) {
    }

    public record Options(int maxStops, double minSpacing, double viewDistance, int dwellTicks, boolean sprint,
                          boolean returnToStart, int maxNodes) {
        public static Options defaults() {
            return new Options(8, 8, 4, 40, false, false, 30_000);
        }
    }

    /** Walking speed in blocks per tick (4.3 m/s) and sprinting (5.6 m/s). */
    private static final double WALK_PER_TICK = 4.317 / 20;
    private static final double SPRINT_PER_TICK = 5.612 / 20;

    private TourPlanner() {
    }

    public static Plan plan(WalkGrid grid, Vec3 start, List<Poi> pois, Options options) {
        PathFinder finder = new PathFinder(grid);
        List<String> skipped = new ArrayList<>();

        // 1. Pick: by priority, then nearest, keeping stops apart.
        List<Poi> sorted = new ArrayList<>(pois);
        sorted.sort(Comparator.comparingInt((Poi p) -> -p.priority).thenComparingDouble(p -> p.pos.distance(start)));
        List<Poi> picked = new ArrayList<>();
        for (Poi poi : sorted) {
            if (picked.size() >= options.maxStops) {
                break;
            }
            boolean tooClose = false;
            for (Poi other : picked) {
                if (other.pos.horizontalDistance(poi.pos) < options.minSpacing) {
                    tooClose = true;
                    break;
                }
            }
            if (!tooClose) {
                picked.add(poi);
            }
        }

        // 2. Order: nearest neighbour from the start, improved with 2-opt.
        List<Poi> order = nearestNeighbour(start, picked);
        twoOpt(start, order, options.returnToStart);

        // 3. Stand spots and walkable legs.
        List<Stop> stops = new ArrayList<>();
        Vec3 at = start;
        double total = 0;
        int ticks = 0;
        double perTick = options.sprint ? SPRINT_PER_TICK : WALK_PER_TICK;
        for (Poi poi : order) {
            Vec3 spot = standSpot(finder, grid, poi.pos, at, options.viewDistance);
            if (spot == null) {
                skipped.add(poi.label + " (no place to stand near it)");
                continue;
            }
            PathFinder.Result leg;
            try {
                leg = finder.find(at, spot, options.maxNodes, 1);
            } catch (IllegalArgumentException e) {
                skipped.add(poi.label + " (" + e.getMessage() + ")");
                continue;
            }
            if (leg.partial()) {
                skipped.add(poi.label + " (no walkable way there from the previous stop)");
                continue;
            }
            stops.add(new Stop(poi, leg.goal(), leg.length(), leg.jumps()));
            total += leg.length();
            ticks += (int) Math.ceil(leg.length() / perTick) + 20 + options.dwellTicks;
            at = leg.goal();
        }
        if (options.returnToStart && !stops.isEmpty()) {
            try {
                PathFinder.Result back = finder.find(at, start, options.maxNodes, 1);
                total += back.length();
                ticks += (int) Math.ceil(back.length() / perTick);
            } catch (IllegalArgumentException ignored) {
            }
        }
        return new Plan(stops, skipped, total, ticks);
    }

    /**
     * A standable spot about {@code distance} blocks from the target, preferring the side facing
     * {@code from} and spots with a clear view.
     */
    static Vec3 standSpot(PathFinder finder, WalkGrid grid, Vec3 target, Vec3 from, double distance) {
        Vec3 best = null;
        double bestScore = Double.MAX_VALUE;
        double baseAngle = Math.atan2(from.z() - target.z(), from.x() - target.x());
        for (double r : new double[]{distance, distance * 0.7, distance * 1.4, distance * 2}) {
            for (int a = 0; a < 16; a++) {
                double angle = baseAngle + (a % 2 == 0 ? 1 : -1) * ((a + 1) / 2) * (Math.PI / 8);
                int x = (int) Math.floor(target.x() + Math.cos(angle) * r);
                int z = (int) Math.floor(target.z() + Math.sin(angle) * r);
                int y = finder.standableYNear(x, (int) Math.floor(target.y()), z, 4);
                if (y == Integer.MIN_VALUE) {
                    continue;
                }
                double floor = finder.floor(x, y, z);
                Vec3 spot = new Vec3(x + 0.5, floor, z + 0.5);
                double score = Math.abs(((a + 1) / 2)) * 0.6 + Math.abs(r - distance) * 0.8 + Math.abs(floor - target.y()) * 0.5;
                if (!clearView(grid, spot.add(0, 1.62, 0), target.add(0, 0.8, 0))) {
                    score += 6;
                }
                if (score < bestScore) {
                    bestScore = score;
                    best = spot;
                }
            }
            if (best != null && bestScore < 4) {
                break;
            }
        }
        return best;
    }

    /** True when no solid block is on the line (sampled every 0.3 blocks, ignoring the last block). */
    static boolean clearView(WalkGrid grid, Vec3 eye, Vec3 target) {
        double dist = eye.distance(target);
        int steps = (int) Math.ceil(dist / 0.3);
        for (int i = 1; i < steps; i++) {
            Vec3 p = eye.lerp(target, i / (double) steps);
            if (p.distance(target) < 1.0) {
                break;
            }
            double t = grid.top((int) Math.floor(p.x()), (int) Math.floor(p.y()), (int) Math.floor(p.z()));
            if (!Double.isNaN(t) && t > 0 && p.y() - Math.floor(p.y()) < t) {
                return false;
            }
        }
        return true;
    }

    private static List<Poi> nearestNeighbour(Vec3 start, List<Poi> pois) {
        List<Poi> left = new ArrayList<>(pois);
        List<Poi> order = new ArrayList<>();
        Vec3 at = start;
        while (!left.isEmpty()) {
            Vec3 from = at;
            Poi next = left.stream().min(Comparator.comparingDouble(p -> p.pos.horizontalDistance(from))).orElseThrow();
            order.add(next);
            left.remove(next);
            at = next.pos;
        }
        return order;
    }

    private static void twoOpt(Vec3 start, List<Poi> order, boolean loop) {
        boolean improved = true;
        int rounds = 0;
        while (improved && rounds++ < 50) {
            improved = false;
            for (int i = 0; i < order.size() - 1; i++) {
                for (int j = i + 1; j < order.size(); j++) {
                    double before = tourLength(start, order, loop);
                    reverse(order, i, j);
                    if (tourLength(start, order, loop) + 1e-6 < before) {
                        improved = true;
                    } else {
                        reverse(order, i, j);
                    }
                }
            }
        }
    }

    private static double tourLength(Vec3 start, List<Poi> order, boolean loop) {
        double length = 0;
        Vec3 at = start;
        for (Poi p : order) {
            length += at.horizontalDistance(p.pos);
            at = p.pos;
        }
        if (loop) {
            length += at.horizontalDistance(start);
        }
        return length;
    }

    private static void reverse(List<Poi> list, int i, int j) {
        while (i < j) {
            Poi tmp = list.get(i);
            list.set(i, list.get(j));
            list.set(j, tmp);
            i++;
            j--;
        }
    }

    /** The plan as script steps for run_script. */
    public static JsonArray toScript(Plan plan, Options options, boolean record, Vec3 start) {
        JsonArray steps = new JsonArray();
        if (record) {
            steps.add(step("record", "start"));
        }
        if (!options.sprint) {
            JsonObject s = new JsonObject();
            s.addProperty("sprint", false);
            steps.add(s);
        }
        int n = 1;
        for (Stop stop : plan.stops) {
            String label = String.format("%02d %s", n++, stop.poi.label);
            JsonObject walk = new JsonObject();
            walk.add("walk_to", vec(stop.standAt));
            walk.addProperty("label", label);
            if (options.sprint) {
                walk.addProperty("sprint", true);
            }
            steps.add(walk);
            JsonObject look = new JsonObject();
            look.add("look_at", vec(stop.poi.pos));
            look.addProperty("ticks", 20);
            steps.add(look);
            JsonObject marker = new JsonObject();
            marker.addProperty("marker", label);
            steps.add(marker);
            if (options.dwellTicks > 0) {
                steps.add(step("wait", options.dwellTicks));
            }
        }
        if (options.returnToStart && start != null) {
            JsonObject back = new JsonObject();
            back.add("walk_to", vec(start));
            back.addProperty("label", "back to start");
            steps.add(back);
        }
        if (record) {
            steps.add(step("record", "finish"));
        }
        return steps;
    }

    private static JsonObject step(String key, String value) {
        JsonObject o = new JsonObject();
        o.addProperty(key, value);
        return o;
    }

    private static JsonObject step(String key, int value) {
        JsonObject o = new JsonObject();
        o.addProperty(key, value);
        return o;
    }

    private static JsonArray vec(Vec3 v) {
        JsonArray a = new JsonArray();
        a.add(Math.round(v.x() * 100) / 100.0);
        a.add(Math.round(v.y() * 100) / 100.0);
        a.add(Math.round(v.z() * 100) / 100.0);
        return a;
    }
}
