package dev.kickcat.flashbackmcp.common.live;

import com.google.gson.JsonArray;
import com.google.gson.JsonParser;
import dev.kickcat.flashbackmcp.common.plan.Vec3;
import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class LiveTest {

    /** A tiny world: a floor at y=63 (feet at 64) over a 40x40 area, plus whatever tests add. */
    static final class World implements WalkGrid {
        final Map<Long, Double> tops = new HashMap<>();
        final Map<Long, String> kinds = new HashMap<>();
        final int size;

        World(int size) {
            this.size = size;
            for (int x = 0; x < size; x++) {
                for (int z = 0; z < size; z++) {
                    set(x, 63, z, 1.0);
                }
            }
        }

        static long k(int x, int y, int z) {
            return ((long) x << 40) ^ ((long) y << 20) ^ z;
        }

        void set(int x, int y, int z, double top) {
            this.tops.put(k(x, y, z), top);
        }

        void wall(int x, int z, int fromY, int toY) {
            for (int y = fromY; y <= toY; y++) {
                set(x, y, z, 1.0);
            }
        }

        @Override
        public double top(int x, int y, int z) {
            if (x < 0 || z < 0 || x >= this.size || z >= this.size) {
                return UNKNOWN;
            }
            return this.tops.getOrDefault(k(x, y, z), 0.0);
        }

        @Override
        public boolean danger(int x, int y, int z) {
            return "lava".equals(this.kinds.get(k(x, y, z)));
        }

        @Override
        public boolean water(int x, int y, int z) {
            return "water".equals(this.kinds.get(k(x, y, z)));
        }
    }

    @Test
    void walksAroundAWall() {
        World w = new World(30);
        for (int z = 0; z < 25; z++) {
            w.wall(15, z, 64, 66);
        }
        PathFinder pf = new PathFinder(w);
        PathFinder.Result r = pf.find(new Vec3(5.5, 64, 5.5), new Vec3(25.5, 64, 5.5), 50_000, 0);
        assertFalse(r.partial());
        assertTrue(r.length() > 40, "must go around the wall, length " + r.length());
        Vec3 last = r.waypoints().getLast().pos();
        assertEquals(25.5, last.x(), 1e-6);
        assertEquals(64, last.y(), 1e-6);
        // Simplified: far fewer waypoints than blocks walked.
        assertTrue(r.waypoints().size() < 12, "waypoints " + r.waypoints().size());
        // No waypoint inside the wall column.
        for (PathFinder.Waypoint wp : r.waypoints()) {
            assertFalse(Math.floor(wp.pos().x()) == 15 && wp.pos().z() < 25);
        }
    }

    @Test
    void jumpsUpOneBlockButNotTwo() {
        World w = new World(20);
        // Step of one block at x >= 10.
        for (int x = 10; x < 20; x++) {
            for (int z = 0; z < 20; z++) {
                w.set(x, 64, z, 1.0);
            }
        }
        PathFinder pf = new PathFinder(w);
        PathFinder.Result r = pf.find(new Vec3(2.5, 64, 2.5), new Vec3(15.5, 65, 2.5), 20_000, 0);
        assertFalse(r.partial());
        assertEquals(1, r.jumps());
        assertTrue(r.waypoints().stream().anyMatch(PathFinder.Waypoint::jump));

        // Make it a two block step: unreachable.
        for (int x = 10; x < 20; x++) {
            for (int z = 0; z < 20; z++) {
                w.set(x, 65, z, 1.0);
            }
        }
        PathFinder.Result r2 = pf.find(new Vec3(2.5, 64, 2.5), new Vec3(15.5, 66, 2.5), 20_000, 0);
        assertTrue(r2.partial());
    }

    @Test
    void slabsAreWalkedUpWithoutJumping() {
        World w = new World(20);
        for (int z = 0; z < 20; z++) {
            w.set(10, 64, z, 0.5);
            for (int x = 11; x < 20; x++) {
                w.set(x, 64, z, 1.0);
            }
        }
        PathFinder pf = new PathFinder(w);
        assertEquals(64.5, pf.floor(10, 64, 3), 1e-9);
        PathFinder.Result r = pf.find(new Vec3(2.5, 64, 3.5), new Vec3(15.5, 65, 3.5), 20_000, 0);
        assertFalse(r.partial());
        assertEquals(0, r.jumps());
    }

    @Test
    void avoidsLavaAndNeedsHeadRoom() {
        World w = new World(20);
        for (int z = 0; z < 20; z++) {
            w.kinds.put(World.k(10, 63, z), "lava");
        }
        w.kinds.remove(World.k(10, 63, 15));
        PathFinder pf = new PathFinder(w);
        PathFinder.Result r = pf.find(new Vec3(5.5, 64, 5.5), new Vec3(15.5, 64, 5.5), 20_000, 0);
        assertFalse(r.partial());
        // Crossing only at z=15.
        assertTrue(r.length() > 18);
        // A one-block-high gap is not standable.
        w.set(3, 65, 3, 1.0);
        assertFalse(pf.standable(3, 64, 3));
    }

    @Test
    void scriptParsesAndRejectsUnknownOptions() {
        JsonArray steps = JsonParser.parseString("""
            [{"record": "start"},
             {"walk_to": [10, 64, 5], "sprint": true, "label": "fountain"},
             {"look_at_entity": "Alice", "ticks": 30},
             {"repeat": {"times": 2, "steps": [{"jump": 1}, {"wait": 10}]}},
             {"look": {"yaw": 90, "pitch": 10}},
             {"marker": "here", "color": "#ff0000"},
             {"command": "/lobby"},
             {"record": "stop"}]
            """).getAsJsonArray();
        List<ScriptSpec.Step> parsed = ScriptSpec.parse(steps);
        assertEquals(11, parsed.size());
        assertEquals(ScriptSpec.Action.WALK_TO, parsed.get(1).action());
        assertEquals(Boolean.TRUE, parsed.get(1).sprint());
        assertEquals("Alice", parsed.get(2).entity());
        assertEquals(0xFF0000, parsed.get(8).color());
        assertEquals("lobby", parsed.get(9).text());
        assertEquals("finish", parsed.get(10).text());

        ScriptSpec.SpecException e = assertThrows(ScriptSpec.SpecException.class,
            () -> ScriptSpec.parse(JsonParser.parseString("[{\"walk_to\": [1,2,3], \"speed\": 4}]").getAsJsonArray()));
        assertTrue(e.getMessage().contains("unknown option 'speed'"), e.getMessage());
        assertThrows(ScriptSpec.SpecException.class,
            () -> ScriptSpec.parse(JsonParser.parseString("[{\"run\": \"rm -rf /\"}]").getAsJsonArray()));
        assertThrows(ScriptSpec.SpecException.class,
            () -> ScriptSpec.parse(JsonParser.parseString("[{\"walk_to\": [1,2,3], \"wait\": 3}]").getAsJsonArray()));
    }

    @Test
    void tourVisitsReachableStopsAndBuildsAScript() {
        World w = new World(40);
        // A closed box around (35, 35): unreachable.
        for (int x = 32; x <= 38; x++) {
            w.wall(x, 32, 64, 67);
            w.wall(x, 38, 64, 67);
        }
        for (int z = 32; z <= 38; z++) {
            w.wall(32, z, 64, 67);
            w.wall(38, z, 64, 67);
        }
        List<TourPlanner.Poi> pois = List.of(
            new TourPlanner.Poi("fountain", "block", new Vec3(10, 64, 10), 5),
            new TourPlanner.Poi("npc", "npc", new Vec3(25, 64, 8), 8),
            new TourPlanner.Poi("sign", "sign", new Vec3(11, 64, 11), 2),
            new TourPlanner.Poi("vault", "block", new Vec3(35, 64, 35), 9));
        TourPlanner.Options options = TourPlanner.Options.defaults();
        TourPlanner.Plan plan = TourPlanner.plan(w, new Vec3(2.5, 64, 2.5), pois, options);
        // sign is too close to the fountain, vault is walled in.
        assertEquals(2, plan.stops().size(), "stops " + plan.stops() + " skipped " + plan.skipped());
        assertTrue(plan.skipped().stream().anyMatch(s -> s.startsWith("vault")));
        assertEquals("fountain", plan.stops().getFirst().poi().label());
        assertTrue(plan.estimatedTicks() > 0);
        JsonArray script = TourPlanner.toScript(plan, options, true, new Vec3(2.5, 64, 2.5));
        List<ScriptSpec.Step> steps = ScriptSpec.parse(script);
        assertEquals("start", steps.getFirst().text());
        assertEquals("finish", steps.getLast().text());
        assertNotNull(steps.stream().filter(s -> s.action() == ScriptSpec.Action.MARKER).findFirst().orElse(null));
    }
}
