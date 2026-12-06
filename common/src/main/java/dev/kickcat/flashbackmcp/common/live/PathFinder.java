package dev.kickcat.flashbackmcp.common.live;

import dev.kickcat.flashbackmcp.common.plan.Vec3;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.PriorityQueue;

/**
 * A* over the blocks a player can stand on. Moves are what a player does with the keyboard: walk to
 * one of 8 neighbours, jump up one block, or drop down up to three. The raw block path is then
 * shortened to a few waypoints that can be walked in a straight line.
 */
public final class PathFinder {

    /** Highest step up (blocks) that needs a jump; stairs and slabs (up to 0.6) are walked up. */
    public static final double JUMP_HEIGHT = 1.25;
    public static final double STEP_HEIGHT = 0.6;
    public static final int MAX_DROP = 3;
    private static final double PLAYER_HEIGHT = 1.8;

    private final WalkGrid grid;

    public PathFinder(WalkGrid grid) {
        this.grid = grid;
    }

    /** A point of the walked path: feet position (block centre, floor height). */
    public record Waypoint(Vec3 pos, boolean jump) {
    }

    /**
     * @param waypoints simplified path, starting after the start point and ending at the goal
     * @param partial   true when the goal was not reachable and the path ends at the closest point
     * @param length    walked length in blocks
     * @param jumps     number of jumps needed
     * @param explored  nodes searched
     */
    public record Result(List<Waypoint> waypoints, boolean partial, double length, int jumps, int explored, Vec3 goal,
                         boolean goalStandable) {
        public boolean found() {
            return !this.waypoints.isEmpty() || this.length == 0;
        }
    }

    // ------------------------------------------------------------------ standing rules

    /**
     * Floor height (absolute Y of the feet) when a player can stand with feet in this cell, or NaN.
     */
    public double floor(int x, int y, int z) {
        double t = this.grid.top(x, y, z);
        if (Double.isNaN(t)) {
            return Double.NaN;
        }
        double floor;
        if (t == 0) {
            double below = this.grid.top(x, y - 1, z);
            if (Double.isNaN(below) || below < 0.9 || below > 1.0) {
                return Double.NaN;
            }
            if (this.grid.danger(x, y - 1, z)) {
                return Double.NaN;
            }
            floor = y - 1 + below;
        } else if (t <= STEP_HEIGHT) {
            floor = y + t;
        } else {
            return Double.NaN;
        }
        if (this.grid.danger(x, y, z)) {
            return Double.NaN;
        }
        // Head room for a 1.8 tall player.
        int topCell = (int) Math.floor(floor + PLAYER_HEIGHT - 1e-6);
        for (int cy = y + 1; cy <= topCell; cy++) {
            double c = this.grid.top(x, cy, z);
            if (Double.isNaN(c) || c != 0 || this.grid.danger(x, cy, z)) {
                return Double.NaN;
            }
        }
        return floor;
    }

    public boolean standable(int x, int y, int z) {
        return !Double.isNaN(floor(x, y, z));
    }

    /** True if the cell has nothing a body bumps into. */
    private boolean open(int x, int y, int z) {
        double t = this.grid.top(x, y, z);
        return !Double.isNaN(t) && t == 0 && !this.grid.danger(x, y, z);
    }

    /** The standable cell nearest to (x, y, z) in a small box, or null. */
    public int[] nearestStandable(int x, int y, int z, int radius, int vertical) {
        int[] best = null;
        double bestScore = Double.MAX_VALUE;
        for (int dy = 0; dy <= vertical; dy++) {
            for (int sign = 1; sign >= -1; sign -= 2) {
                int cy = y + dy * sign;
                for (int dx = -radius; dx <= radius; dx++) {
                    for (int dz = -radius; dz <= radius; dz++) {
                        double score = dx * dx + dz * dz + dy * dy * 1.5;
                        if (score >= bestScore) {
                            continue;
                        }
                        if (standable(x + dx, cy, z + dz)) {
                            best = new int[]{x + dx, cy, z + dz};
                            bestScore = score;
                        }
                    }
                }
                if (dy == 0) {
                    break;
                }
            }
        }
        return best;
    }

    /** Standable Y nearest to {@code y} in this column within +-range, or Integer.MIN_VALUE. */
    public int standableYNear(int x, int y, int z, int range) {
        for (int d = 0; d <= range; d++) {
            if (standable(x, y - d, z)) {
                return y - d;
            }
            if (d > 0 && standable(x, y + d, z)) {
                return y + d;
            }
        }
        return Integer.MIN_VALUE;
    }

    // ------------------------------------------------------------------ search

    private static final int[][] DIRS = {{1, 0}, {-1, 0}, {0, 1}, {0, -1}, {1, 1}, {1, -1}, {-1, 1}, {-1, -1}};

    private static final class Node implements Comparable<Node> {
        final int x, y, z;
        final double floor;
        double g;
        double f;
        Node parent;
        boolean closed;

        Node(int x, int y, int z, double floor) {
            this.x = x;
            this.y = y;
            this.z = z;
            this.floor = floor;
        }

        @Override
        public int compareTo(Node o) {
            return Double.compare(this.f, o.f);
        }
    }

    private static long key(int x, int y, int z) {
        return ((long) (x & 0x3FFFFFF) << 38) | ((long) (z & 0x3FFFFFF) << 12) | (y & 0xFFF);
    }

    /**
     * Finds a path between two feet positions. The start and goal are snapped to the nearest
     * standable cells (goal within {@code goalRadius} blocks).
     */
    public Result find(Vec3 from, Vec3 to, int maxNodes, int goalRadius) {
        int[] start = nearestStandable(fl(from.x()), fl(from.y() + 0.01), fl(from.z()), 1, 2);
        if (start == null) {
            throw new IllegalArgumentException("The start point is not a place a player can stand");
        }
        int[] goal = nearestStandable(fl(to.x()), fl(to.y() + 0.01), fl(to.z()), Math.max(0, goalRadius), Math.max(2, goalRadius));
        Vec3 goalPos = goal == null ? to : center(goal[0], floor(goal[0], goal[1], goal[2]), goal[2]);
        int gx = goal == null ? fl(to.x()) : goal[0];
        int gy = goal == null ? fl(to.y()) : goal[1];
        int gz = goal == null ? fl(to.z()) : goal[2];

        Map<Long, Node> nodes = new HashMap<>();
        PriorityQueue<Node> open = new PriorityQueue<>();
        Node first = new Node(start[0], start[1], start[2], floor(start[0], start[1], start[2]));
        first.f = heuristic(first, gx, gy, gz);
        nodes.put(key(first.x, first.y, first.z), first);
        open.add(first);

        Node best = first;
        double bestH = first.f;
        Node reached = null;
        int explored = 0;
        while (!open.isEmpty() && explored < maxNodes) {
            Node cur = open.poll();
            if (cur.closed) {
                continue;
            }
            cur.closed = true;
            explored++;
            if (cur.x == gx && cur.y == gy && cur.z == gz) {
                reached = cur;
                break;
            }
            double h = heuristic(cur, gx, gy, gz);
            if (h < bestH) {
                bestH = h;
                best = cur;
            }
            for (int[] d : DIRS) {
                boolean diagonal = d[0] != 0 && d[1] != 0;
                for (int dy = 1; dy >= -MAX_DROP; dy--) {
                    int nx = cur.x + d[0];
                    int ny = cur.y + dy;
                    int nz = cur.z + d[1];
                    double nf = floor(nx, ny, nz);
                    if (Double.isNaN(nf)) {
                        continue;
                    }
                    // Only the highest standable cell of this column is a candidate (lower ones are
                    // under the floor); whatever happens next, stop looking further down.
                    double rise = nf - cur.floor;
                    if (rise > JUMP_HEIGHT || rise < -MAX_DROP - 0.5 || !canMove(cur, nx, ny, nz, rise, diagonal, d)) {
                        break;
                    }
                    double cost = diagonal ? 1.4142 : 1.0;
                    if (rise > STEP_HEIGHT) {
                        cost += 0.6;
                    } else if (rise < -STEP_HEIGHT) {
                        cost += 0.25 * -rise;
                    }
                    if (this.grid.water(nx, ny, nz)) {
                        cost += 3;
                    }
                    cost += edgePenalty(nx, ny, nz);
                    long k = key(nx, ny, nz);
                    Node next = nodes.get(k);
                    double g = cur.g + cost;
                    if (next == null) {
                        next = new Node(nx, ny, nz, nf);
                        nodes.put(k, next);
                    } else if (next.closed || g >= next.g) {
                        break;
                    }
                    next.g = g;
                    next.parent = cur;
                    next.f = g + heuristic(next, gx, gy, gz);
                    open.add(next);
                    break;
                }
            }
        }

        boolean partial = reached == null;
        Node end = partial ? best : reached;
        List<Node> raw = new ArrayList<>();
        for (Node n = end; n != null; n = n.parent) {
            raw.add(n);
        }
        Collections.reverse(raw);
        List<Waypoint> waypoints = simplify(raw);
        double length = 0;
        int jumps = 0;
        for (int i = 1; i < raw.size(); i++) {
            Node a = raw.get(i - 1);
            Node b = raw.get(i);
            length += Math.sqrt(sq(b.x - a.x) + sq(b.z - a.z) + sq(b.floor - a.floor));
            if (b.floor - a.floor > STEP_HEIGHT) {
                jumps++;
            }
        }
        return new Result(waypoints, partial, length, jumps, explored, partial ? center(end.x, end.floor, end.z) : goalPos, goal != null);
    }

    private boolean canMove(Node cur, int nx, int ny, int nz, double rise, boolean diagonal, int[] d) {
        if (rise > STEP_HEIGHT) {
            // Jumping: room above the head at the start.
            int headTop = (int) Math.floor(cur.floor + PLAYER_HEIGHT + rise - 1e-6);
            for (int cy = cur.y + 1; cy <= headTop; cy++) {
                if (!open(cur.x, cy, cur.z)) {
                    return false;
                }
            }
        }
        if (rise < -STEP_HEIGHT) {
            // Walking off an edge: the body must pass through the target column above the landing.
            int bodyTop = (int) Math.floor(cur.floor + PLAYER_HEIGHT - 1e-6);
            for (int cy = ny + 1; cy <= bodyTop; cy++) {
                if (cy == ny + 1 && !open(nx, cy, nz)) {
                    return false;
                }
                if (cy > ny + 1 && !open(nx, cy, nz)) {
                    return false;
                }
            }
        }
        if (diagonal) {
            // No corner cutting: both side cells must be passable at body height.
            int low = Math.max(cur.y, ny);
            int bodyTop = (int) Math.floor(Math.max(cur.floor, cur.floor + rise) + PLAYER_HEIGHT - 1e-6);
            for (int cy = low; cy <= bodyTop; cy++) {
                if (cy == low) {
                    if (this.grid.top(cur.x + d[0], cy, cur.z) > STEP_HEIGHT || this.grid.top(cur.x, cy, cur.z + d[1]) > STEP_HEIGHT
                        || Double.isNaN(this.grid.top(cur.x + d[0], cy, cur.z)) || Double.isNaN(this.grid.top(cur.x, cy, cur.z + d[1]))) {
                        return false;
                    }
                } else if (!open(cur.x + d[0], cy, cur.z) || !open(cur.x, cy, cur.z + d[1])) {
                    return false;
                }
            }
        }
        return true;
    }

    /** Small cost near drops and dangers, so paths keep away from edges. */
    private double edgePenalty(int x, int y, int z) {
        double penalty = 0;
        for (int[] d : DIRS) {
            int ax = x + d[0];
            int az = z + d[1];
            if (nearDanger(ax, y, az)) {
                // Keep a clear block between the player and lava/fire: a nudge must not be fatal.
                penalty += 8;
            } else if (d[0] == 0 || d[1] == 0) {
                if (open(ax, y, az) && open(ax, y - 1, az) && open(ax, y - 2, az)) {
                    penalty += 0.3;
                }
            }
        }
        return penalty;
    }

    private boolean nearDanger(int x, int y, int z) {
        return this.grid.danger(x, y, z) || this.grid.danger(x, y - 1, z) || this.grid.danger(x, y + 1, z);
    }

    /** True when a danger block is in the 3x3 around this cell. */
    private boolean dangerAround(int x, int y, int z) {
        for (int dx = -1; dx <= 1; dx++) {
            for (int dz = -1; dz <= 1; dz++) {
                if (nearDanger(x + dx, y, z + dz)) {
                    return true;
                }
            }
        }
        return false;
    }

    private static double heuristic(Node n, int gx, int gy, int gz) {
        return Math.sqrt(sq(n.x - gx) + sq(n.z - gz) + sq(n.y - gy));
    }

    // ------------------------------------------------------------------ simplification

    /** Drops raw nodes that can be skipped by walking straight; keeps jumps and drops as waypoints. */
    private List<Waypoint> simplify(List<Node> raw) {
        List<Waypoint> out = new ArrayList<>();
        if (raw.size() < 2) {
            return out;
        }
        int i = 0;
        while (i < raw.size() - 1) {
            int j = i + 1;
            // A jump or a drop is its own waypoint.
            if (Math.abs(raw.get(j).floor - raw.get(i).floor) > STEP_HEIGHT) {
                out.add(new Waypoint(center(raw.get(j)), raw.get(j).floor - raw.get(i).floor > STEP_HEIGHT));
                i = j;
                continue;
            }
            int far = j;
            for (int k = j + 1; k < raw.size() && k - i <= 24; k++) {
                if (Math.abs(raw.get(k).floor - raw.get(k - 1).floor) > STEP_HEIGHT) {
                    break;
                }
                if (straightWalkable(raw.get(i), raw.get(k))) {
                    far = k;
                }
            }
            out.add(new Waypoint(center(raw.get(far)), false));
            i = far;
        }
        return out;
    }

    /** Samples the straight line between two nodes: every point must be standable without a jump. */
    boolean straightWalkable(Node a, Node b) {
        double ax = a.x + 0.5;
        double az = a.z + 0.5;
        double bx = b.x + 0.5;
        double bz = b.z + 0.5;
        double dist = Math.hypot(bx - ax, bz - az);
        int steps = Math.max(1, (int) Math.ceil(dist / 0.25));
        double px = -(bz - az) / Math.max(dist, 1e-6) * 0.3;
        double pz = (bx - ax) / Math.max(dist, 1e-6) * 0.3;
        double lastFloor = a.floor;
        int y = a.y;
        for (int s = 1; s <= steps; s++) {
            double t = s / (double) steps;
            double x = ax + (bx - ax) * t;
            double z = az + (bz - az) * t;
            double floorHere = Double.NaN;
            for (double side = -1; side <= 1; side += 1) {
                int cx = fl(x + px * side);
                int cz = fl(z + pz * side);
                int cy = standableYNearFloor(cx, y, cz, lastFloor);
                if (cy == Integer.MIN_VALUE) {
                    return false;
                }
                double f = floor(cx, cy, cz);
                if (Math.abs(f - lastFloor) > STEP_HEIGHT || this.grid.water(cx, cy, cz)) {
                    return false;
                }
                // Straight shortcuts never run along lava or fire; the raw path keeps its distance.
                if (side == 0 && dangerAround(cx, cy, cz) && !dangerAround(a.x, a.y, a.z)) {
                    return false;
                }
                if (side == 0) {
                    floorHere = f;
                    y = cy;
                }
            }
            lastFloor = floorHere;
        }
        return true;
    }

    private int standableYNearFloor(int x, int y, int z, double floor) {
        for (int dy : new int[]{0, 1, -1}) {
            double f = floor(x, y + dy, z);
            if (!Double.isNaN(f) && Math.abs(f - floor) <= STEP_HEIGHT) {
                return y + dy;
            }
        }
        return Integer.MIN_VALUE;
    }

    private static Vec3 center(Node n) {
        return center(n.x, n.floor, n.z);
    }

    private static Vec3 center(int x, double floor, int z) {
        return new Vec3(x + 0.5, floor, z + 0.5);
    }

    private static int fl(double v) {
        return (int) Math.floor(v);
    }

    private static double sq(double v) {
        return v * v;
    }
}
