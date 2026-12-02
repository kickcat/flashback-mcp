package dev.kickcat.flashbackmcp.common;

import dev.kickcat.flashbackmcp.common.plan.ShotPlanner;
import dev.kickcat.flashbackmcp.common.plan.ShotPlanner.CameraKey;
import dev.kickcat.flashbackmcp.common.plan.ShotPlanner.ShotPlan;
import dev.kickcat.flashbackmcp.common.plan.ShotPlanner.ShotRequest;
import dev.kickcat.flashbackmcp.common.plan.ShotPlanner.ShotType;
import dev.kickcat.flashbackmcp.common.plan.Trajectory;
import dev.kickcat.flashbackmcp.common.plan.Vec3;
import dev.kickcat.flashbackmcp.common.plan.WorldProbe;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class ShotPlannerTest {

    /** Player walking south (+Z) at 4 blocks/s from (0,64,0). */
    private static Trajectory walkingSouth(int ticks) {
        Trajectory t = new Trajectory();
        for (int tick = 0; tick <= ticks; tick += 5) {
            t.add(tick, new Vec3(0, 64, tick * 0.2), 0f);
        }
        return t;
    }

    private static ShotRequest request(ShotType type, int start, int end) {
        ShotRequest r = new ShotRequest();
        r.type = type;
        r.startTick = start;
        r.endTick = end;
        return r;
    }

    @Test
    void yawPitchConventionsMatchMinecraft() {
        Vec3 south = Vec3.fromYawPitch(0, 0);
        assertEquals(1, south.z(), 1e-9);
        Vec3 west = Vec3.fromYawPitch(90, 0);
        assertEquals(-1, west.x(), 1e-9);
        assertEquals(-1, Vec3.fromYawPitch(0, 90).y(), 1e-9, "pitch 90 looks straight down");
        assertEquals(90, new Vec3(-1, 0, 0).yawDegrees(), 1e-9);
        assertEquals(-45, new Vec3(0, 1, 1).pitchDegrees(), 1e-9, "looking up is negative pitch");
    }

    @Test
    void projectionPutsPointsInTheRightPlace() {
        Vec3 camera = new Vec3(0, 0, 0);
        double[] center = ShotPlanner.project(camera, 0, 0, new Vec3(0, 0, 10), 70, 16 / 9.0);
        assertNotNull(center);
        assertEquals(0, center[0], 1e-9);
        assertEquals(0, center[1], 1e-9);
        // Facing south, the right-hand side is -X.
        double[] right = ShotPlanner.project(camera, 0, 0, new Vec3(-2, 0, 10), 70, 16 / 9.0);
        assertTrue(right[0] > 0, "point at -X should be on the right of the screen");
        double[] above = ShotPlanner.project(camera, 0, 0, new Vec3(0, 2, 10), 70, 16 / 9.0);
        assertTrue(above[1] > 0, "point above should be up on screen");
        assertNull(ShotPlanner.project(camera, 0, 0, new Vec3(0, 0, -5), 70, 16 / 9.0), "behind camera");
    }

    @Test
    void orbitCirclesAndKeepsTargetFramed() {
        Trajectory t = walkingSouth(200);
        ShotPlan plan = ShotPlanner.plan(request(ShotType.ORBIT, 0, 200), t, WorldProbe.EMPTY);
        assertTrue(plan.keys().size() >= 3, "orbit needs several keyframes");
        assertTrue(plan.keys().size() <= 11, "keyframes are simplified");
        assertTrue(plan.framing().inFramePercent() >= 95, "target framed: " + plan.framing());
        CameraKey first = plan.keys().get(0);
        CameraKey last = plan.keys().get(plan.keys().size() - 1);
        // Starts behind (north of) the walker and ends in front (south of) after 180 degrees.
        assertTrue(first.position().z() < t.positionAt(0).z(), "starts behind");
        assertTrue(last.position().z() > t.positionAt(200).z(), "ends in front");
        assertEquals(0, first.tick());
        assertEquals(200, last.tick());
    }

    @Test
    void sideShotSitsOnTheRequestedSide() {
        Trajectory t = walkingSouth(100);
        ShotRequest r = request(ShotType.SIDE, 0, 100);
        r.angle = 90.0;
        ShotPlan plan = ShotPlanner.plan(r, t, WorldProbe.EMPTY);
        // Walking south, right-hand side is -X.
        for (CameraKey key : plan.keys()) {
            assertTrue(key.position().x() < -3, "camera on the right (-X): " + key.position());
        }
        assertEquals(2, plan.keys().size(), "a straight dolly simplifies to two keyframes");
    }

    @Test
    void cameraAvoidsWallBehindTarget() {
        Trajectory t = new Trajectory();
        for (int tick = 0; tick <= 100; tick += 5) {
            t.add(tick, new Vec3(0, 64, 0), 0f); // standing still, facing south
        }
        // Solid wall filling z <= -2 (directly behind the player).
        WorldProbe wall = new WorldProbe() {
            @Override
            public boolean isSolidAt(Vec3 p) {
                return p.z() <= -2;
            }

            @Override
            public Vec3 raycast(Vec3 from, Vec3 to) {
                for (double s = 0; s <= 1; s += 0.01) {
                    Vec3 p = from.lerp(to, s);
                    if (isSolidAt(p)) {
                        return p;
                    }
                }
                return null;
            }

            @Override
            public boolean hasTerrain(Vec3 p) {
                return true;
            }
        };
        ShotRequest r = request(ShotType.FOLLOW, 0, 100);
        r.angle = 0.0;
        ShotPlan plan = ShotPlanner.plan(r, t, wall);
        for (CameraKey key : plan.keys()) {
            assertFalse(wall.isSolidAt(key.position()), "camera inside wall: " + key.position());
            assertNull(wall.raycast(t.positionAt(key.tick()).add(0, 1.6, 0), key.position()), "view blocked");
        }
        assertTrue(plan.notes().stream().anyMatch(n -> n.contains("moved to avoid blocks")), plan.notes().toString());
    }

    @Test
    void simplifyKeepsEndsAndDropsRedundantKeys() {
        List<CameraKey> keys = new ArrayList<>();
        for (int i = 0; i <= 10; i++) {
            keys.add(new CameraKey(i * 10, new Vec3(i, 0, 0), 0, 0));
        }
        List<CameraKey> simple = ShotPlanner.simplify(keys, 0.1, 1);
        assertEquals(2, simple.size());
        assertEquals(0, simple.get(0).tick());
        assertEquals(100, simple.get(1).tick());
    }

    @Test
    void topDownLooksStraightDown() {
        ShotPlan plan = ShotPlanner.plan(request(ShotType.TOP_DOWN, 0, 100), walkingSouth(100), WorldProbe.EMPTY);
        for (CameraKey key : plan.keys()) {
            assertEquals(90f, key.pitch());
        }
    }

    @Test
    void rejectsEmptyRange() {
        assertThrows(IllegalArgumentException.class,
            () -> ShotPlanner.plan(request(ShotType.ORBIT, 10, 10), walkingSouth(20), WorldProbe.EMPTY));
    }
}
