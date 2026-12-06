package dev.kickcat.flashbackmcp.live;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import dev.kickcat.flashbackmcp.common.live.PathFinder;
import dev.kickcat.flashbackmcp.common.live.TourPlanner;
import dev.kickcat.flashbackmcp.common.plan.Vec3;
import dev.kickcat.flashbackmcp.mixin.AccessorTextDisplay;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.Display;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.decoration.ArmorStand;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.SignBlockEntity;
import net.minecraft.world.level.chunk.LevelChunk;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;

/**
 * Reads an area of the loaded world into something an AI can reason about: a character map of where
 * a player can walk, height levels, and points of interest (NPCs, holograms, signs, portals...).
 * Read-only: nothing is sent to the server.
 */
public final class WorldScanner {

    public static final int MAX_RADIUS = 128;
    private static final int MAX_CELLS = 129;
    private static final String MARKS = "123456789ABCDEFGHIJKLMNOPQRSTUVWXYZ";

    /** A point of interest found in the scan. */
    public record Found(String type, String label, Vec3 pos, int priority, JsonObject extra) {
        TourPlanner.Poi poi() {
            return new TourPlanner.Poi(this.label, this.type, this.pos, this.priority);
        }
    }

    public record Scan(JsonObject json, List<Found> pois) {
    }

    private WorldScanner() {
    }

    /** Points of interest only (no map), for tour planning. */
    public static List<Found> pointsOfInterest(Level level, Vec3 center, int radius, int refY) {
        return gather(level, center, radius, refY);
    }

    public static Scan scan(Level level, Vec3 center, int radius, Integer stepArg, Integer refYArg, boolean includeMap, Entity self) {
        radius = Math.max(4, Math.min(MAX_RADIUS, radius));
        int step = stepArg != null ? Math.max(1, stepArg) : Math.max(1, (int) Math.ceil(2.0 * radius / (MAX_CELLS - 1)));
        int cells = 2 * radius / step + 1;
        if (cells > MAX_CELLS) {
            step = (int) Math.ceil(2.0 * radius / (MAX_CELLS - 1));
            cells = 2 * radius / step + 1;
        }
        int cx = (int) Math.floor(center.x());
        int cz = (int) Math.floor(center.z());
        int refY = refYArg != null ? refYArg : (int) Math.floor(center.y() + 0.01);

        LevelGrid grid = new LevelGrid(level);
        PathFinder finder = new PathFinder(grid);
        char[][] map = new char[cells][cells];
        TreeMap<Integer, Integer> levels = new TreeMap<>();
        int walkable = 0;
        int unloaded = 0;
        int minX = cx - radius;
        int minZ = cz - radius;
        for (int row = 0; row < cells; row++) {
            int z = minZ + row * step;
            for (int col = 0; col < cells; col++) {
                int x = minX + col * step;
                char c;
                if (!grid.loaded(x, z)) {
                    c = ' ';
                    unloaded++;
                } else {
                    int y = finder.standableYNear(x, refY, z, 12);
                    if (y != Integer.MIN_VALUE) {
                        double floor = finder.floor(x, y, z);
                        double rel = floor - refY;
                        if (grid.water(x, y, z)) {
                            c = '~';
                        } else if (rel > 2.5 && solidAt(grid, x, refY, z)) {
                            // Top of a wall or roof right where a player at referenceY would stand.
                            c = '#';
                        } else if (rel > 1.01) {
                            c = '^';
                        } else if (rel < -1.01) {
                            c = 'v';
                        } else {
                            c = '.';
                        }
                        walkable++;
                        levels.merge((int) Math.floor(floor), 1, Integer::sum);
                    } else {
                        c = classifyBlocked(grid, x, refY, z);
                    }
                }
                map[row][col] = c;
            }
        }

        List<Found> pois = gather(level, center, radius, refY);
        JsonArray poiJson = new JsonArray();
        for (int i = 0; i < pois.size() && i < 50; i++) {
            Found f = pois.get(i);
            JsonObject o = new JsonObject();
            String mark = i < MARKS.length() ? String.valueOf(MARKS.charAt(i)) : null;
            if (mark != null) {
                o.addProperty("mark", mark);
                put(map, minX, minZ, step, cells, f.pos, MARKS.charAt(i));
            }
            o.addProperty("type", f.type);
            o.addProperty("label", f.label);
            o.add("pos", vec(f.pos));
            o.addProperty("distance", Math.round(f.pos.distance(center) * 10) / 10.0);
            o.addProperty("priority", f.priority);
            if (f.extra != null) {
                for (String key : f.extra.keySet()) {
                    o.add(key, f.extra.get(key));
                }
            }
            poiJson.add(o);
        }
        // Other players and the scan centre on top.
        for (Player p : level.players()) {
            if (p != self && !p.isSpectator()) {
                put(map, minX, minZ, step, cells, new Vec3(p.getX(), p.getY(), p.getZ()), 'p');
            }
        }
        put(map, minX, minZ, step, cells, center, '@');

        JsonObject json = new JsonObject();
        json.add("center", vec(center));
        json.addProperty("radius", radius);
        json.addProperty("cellSize", step);
        json.addProperty("referenceY", refY);
        JsonObject bounds = new JsonObject();
        bounds.addProperty("minX", minX);
        bounds.addProperty("maxX", minX + (cells - 1) * step);
        bounds.addProperty("minZ", minZ);
        bounds.addProperty("maxZ", minZ + (cells - 1) * step);
        json.add("bounds", bounds);
        json.addProperty("walkableCells", walkable);
        if (unloaded > 0) {
            json.addProperty("unloadedCells", unloaded);
        }
        JsonArray levelJson = new JsonArray();
        levels.entrySet().stream().sorted(Map.Entry.<Integer, Integer>comparingByValue().reversed()).limit(8).forEach(e -> {
            JsonObject l = new JsonObject();
            l.addProperty("floorY", e.getKey());
            l.addProperty("cells", e.getValue());
            levelJson.add(l);
        });
        json.add("floorLevels", levelJson);
        if (includeMap) {
            json.addProperty("mapLegend", "Top-down, north (-Z) at the top, west (-X) on the left; one character = " + step + "x" + step
                + " blocks; row r, column c is x = minX + c*" + step + ", z = minZ + r*" + step + ". "
                + "'.' walkable at about referenceY (+-1), '^' walkable higher, 'v' walkable lower, '~' water, '#' wall or solid, "
                + "'!' lava/fire/danger, ' ' drop, void or unloaded, '@' scan centre, 'p' player, 1-9/A-Z the numbered points of interest.");
            JsonArray rows = new JsonArray();
            for (char[] row : map) {
                rows.add(new String(row));
            }
            json.add("map", rows);
        }
        json.add("pointsOfInterest", poiJson);
        json.addProperty("pointsOfInterestTotal", pois.size());
        json.add("entityCounts", entityCounts(level, center, radius, self));
        return new Scan(json, pois);
    }

    private static boolean solidAt(LevelGrid grid, int x, int y, int z) {
        double t = grid.top(x, y, z);
        return !Double.isNaN(t) && t > 0.6;
    }

    private static char classifyBlocked(LevelGrid grid, int x, int refY, int z) {
        boolean solid = false;
        for (int y = refY - 2; y <= refY + 3; y++) {
            if (grid.danger(x, y, z)) {
                return '!';
            }
            if (grid.water(x, y, z)) {
                return '~';
            }
            double t = grid.top(x, y, z);
            if (!Double.isNaN(t) && t > 0) {
                solid = true;
            }
        }
        return solid ? '#' : ' ';
    }

    private static void put(char[][] map, int minX, int minZ, int step, int cells, Vec3 pos, char c) {
        int col = (int) Math.round((Math.floor(pos.x()) - minX) / step);
        int row = (int) Math.round((Math.floor(pos.z()) - minZ) / step);
        if (row >= 0 && row < cells && col >= 0 && col < cells) {
            map[row][col] = c;
        }
    }

    // ------------------------------------------------------------------ points of interest

    private record Kind(String type, int priority) {
    }

    private static final Map<String, Kind> BLOCK_ENTITY_KINDS = Map.ofEntries(
        Map.entry("minecraft:sign", new Kind("sign", 3)),
        Map.entry("minecraft:hanging_sign", new Kind("sign", 3)),
        Map.entry("minecraft:banner", new Kind("banner", 1)),
        Map.entry("minecraft:skull", new Kind("head", 2)),
        Map.entry("minecraft:beacon", new Kind("beacon", 5)),
        Map.entry("minecraft:end_gateway", new Kind("portal", 7)),
        Map.entry("minecraft:end_portal", new Kind("portal", 7)),
        Map.entry("minecraft:enchanting_table", new Kind("enchanting table", 2)),
        Map.entry("minecraft:lectern", new Kind("lectern", 1)),
        Map.entry("minecraft:bell", new Kind("bell", 2)),
        Map.entry("minecraft:jukebox", new Kind("jukebox", 1)),
        Map.entry("minecraft:mob_spawner", new Kind("spawner", 3)),
        Map.entry("minecraft:conduit", new Kind("conduit", 3)),
        Map.entry("minecraft:trial_spawner", new Kind("spawner", 3)),
        Map.entry("minecraft:vault", new Kind("vault", 3)),
        Map.entry("minecraft:chest", new Kind("chest", 1)),
        Map.entry("minecraft:ender_chest", new Kind("ender chest", 2)));

    private static List<Found> gather(Level level, Vec3 center, int radius, int refY) {
        List<Found> found = new ArrayList<>();
        int cx = (int) Math.floor(center.x());
        int cz = (int) Math.floor(center.z());
        int minY = refY - 16;
        int maxY = refY + 40;

        // Block entities.
        Map<String, List<Found>> clusters = new LinkedHashMap<>();
        for (int chunkX = (cx - radius) >> 4; chunkX <= (cx + radius) >> 4; chunkX++) {
            for (int chunkZ = (cz - radius) >> 4; chunkZ <= (cz + radius) >> 4; chunkZ++) {
                if (!level.hasChunk(chunkX, chunkZ)) {
                    continue;
                }
                LevelChunk chunk = level.getChunk(chunkX, chunkZ);
                for (BlockEntity be : chunk.getBlockEntities().values()) {
                    BlockPos p = be.getBlockPos();
                    if (p.getY() < minY || p.getY() > maxY || Math.hypot(p.getX() - cx, p.getZ() - cz) > radius) {
                        continue;
                    }
                    String id = String.valueOf(BuiltInRegistries.BLOCK_ENTITY_TYPE.getKey(be.getType()));
                    Kind kind = BLOCK_ENTITY_KINDS.get(id);
                    if (kind == null) {
                        continue;
                    }
                    Vec3 pos = new Vec3(p.getX() + 0.5, p.getY(), p.getZ() + 0.5);
                    if (be instanceof SignBlockEntity sign) {
                        String text = signText(sign);
                        if (text.isEmpty()) {
                            continue;
                        }
                        JsonObject extra = new JsonObject();
                        extra.addProperty("text", text);
                        found.add(new Found("sign", "sign: " + shorten(text, 50), pos, kind.priority, extra));
                    } else {
                        clusters.computeIfAbsent(kind.type, k -> new ArrayList<>()).add(new Found(kind.type, kind.type, pos, kind.priority, null));
                    }
                }
            }
        }

        // Notable blocks (portals) from a block scan.
        LevelGrid grid = new LevelGrid(level);
        int step = radius > 64 ? 2 : 1;
        for (int x = cx - radius; x <= cx + radius; x += step) {
            for (int z = cz - radius; z <= cz + radius; z += step) {
                if (!grid.loaded(x, z) || Math.hypot(x - cx, z - cz) > radius) {
                    continue;
                }
                for (int y = minY; y <= maxY; y++) {
                    var state = grid.blockState(x, y, z);
                    if (state.isAir()) {
                        continue;
                    }
                    if (state.is(net.minecraft.world.level.block.Blocks.NETHER_PORTAL)) {
                        clusters.computeIfAbsent("portal", k -> new ArrayList<>()).add(new Found("portal", "nether portal", new Vec3(x + 0.5, y, z + 0.5), 7, null));
                    } else if (state.is(net.minecraft.world.level.block.Blocks.END_PORTAL)) {
                        clusters.computeIfAbsent("portal", k -> new ArrayList<>()).add(new Found("portal", "end portal", new Vec3(x + 0.5, y, z + 0.5), 7, null));
                    }
                }
            }
        }
        for (List<Found> list : clusters.values()) {
            found.addAll(cluster(list, 5));
        }

        // Entities: NPCs, holograms, named mobs, players.
        Minecraft mc = Minecraft.getInstance();
        ClientPacketListener connection = mc.getConnection();
        List<Found> holograms = new ArrayList<>();
        for (Entity e : entities(level)) {
            if (e == mc.player || e.position().y < minY || e.position().y > maxY
                || Math.hypot(e.getX() - cx, e.getZ() - cz) > radius) {
                continue;
            }
            Vec3 pos = new Vec3(e.getX(), e.getY(), e.getZ());
            if (e instanceof Player p) {
                if (p.isSpectator()) {
                    continue;
                }
                boolean listed = connection != null && connection.getPlayerInfo(p.getUUID()) != null;
                JsonObject extra = new JsonObject();
                extra.addProperty("uuid", p.getUUID().toString());
                found.add(new Found(listed ? "player" : "npc", (listed ? "player " : "NPC ") + p.getName().getString(), pos, listed ? 4 : 8, extra));
            } else if (e instanceof Display.TextDisplay text) {
                String t = plain(((AccessorTextDisplay) text).fmcp$getText());
                if (!t.isBlank()) {
                    holograms.add(new Found("hologram", t, pos, 6, null));
                }
            } else if (e instanceof ArmorStand stand) {
                Component name = stand.getCustomName();
                if (name != null && (stand.isCustomNameVisible() || stand.isInvisible())) {
                    String t = plain(name);
                    if (!t.isBlank()) {
                        holograms.add(new Found("hologram", t, pos.add(0, stand.getBbHeight(), 0), 6, null));
                    }
                }
            } else if (e instanceof Mob mob && mob.getCustomName() != null) {
                JsonObject extra = new JsonObject();
                extra.addProperty("entityType", EntityType.getKey(e.getType()).toString());
                extra.addProperty("uuid", e.getUUID().toString());
                found.add(new Found("npc", "NPC " + plain(mob.getCustomName()), pos, 7, extra));
            }
        }
        // Stack hologram lines that share a column; attach them to an NPC right below.
        for (Found h : stackHolograms(holograms)) {
            Found owner = null;
            for (Found f : found) {
                if (f.type.equals("npc") && f.pos.horizontalDistance(h.pos) < 1.2 && h.pos.y() - f.pos.y() > -0.5 && h.pos.y() - f.pos.y() < 5) {
                    owner = f;
                    break;
                }
            }
            if (owner != null) {
                found.remove(owner);
                JsonObject extra = owner.extra == null ? new JsonObject() : owner.extra;
                extra.addProperty("hologram", h.label);
                found.add(new Found(owner.type, owner.label + " (" + shorten(h.label, 60) + ")", owner.pos, owner.priority + 1, extra));
            } else {
                JsonObject extra = new JsonObject();
                extra.addProperty("text", h.label);
                found.add(new Found("hologram", "hologram: " + shorten(h.label, 60), new Vec3(h.pos.x(), h.pos.y() - 1, h.pos.z()), 6, extra));
            }
        }

        found.sort(Comparator.comparingInt((Found f) -> -f.priority).thenComparingDouble(f -> f.pos.distance(center)));
        return found;
    }

    private static List<Found> stackHolograms(List<Found> lines) {
        List<List<Found>> stacks = new ArrayList<>();
        for (Found line : lines) {
            List<Found> home = null;
            for (List<Found> stack : stacks) {
                Found first = stack.getFirst();
                if (first.pos.horizontalDistance(line.pos) < 0.6 && Math.abs(first.pos.y() - line.pos.y()) < 4) {
                    home = stack;
                    break;
                }
            }
            if (home == null) {
                home = new ArrayList<>();
                stacks.add(home);
            }
            home.add(line);
        }
        List<Found> out = new ArrayList<>();
        for (List<Found> stack : stacks) {
            stack.sort(Comparator.comparingDouble((Found f) -> -f.pos.y()));
            StringBuilder text = new StringBuilder();
            for (Found f : stack) {
                if (!text.isEmpty()) {
                    text.append(" | ");
                }
                text.append(f.label.replace('\n', ' '));
            }
            Found lowest = stack.getLast();
            out.add(new Found("hologram", text.toString(), lowest.pos, 6, null));
        }
        return out;
    }

    /** Merges same-type points within {@code distance} blocks into one, with a count. */
    private static List<Found> cluster(List<Found> list, double distance) {
        List<List<Found>> groups = new ArrayList<>();
        for (Found f : list) {
            List<Found> home = null;
            for (List<Found> g : groups) {
                if (g.getFirst().pos.distance(f.pos) < distance) {
                    home = g;
                    break;
                }
            }
            if (home == null) {
                home = new ArrayList<>();
                groups.add(home);
            }
            home.add(f);
        }
        List<Found> out = new ArrayList<>();
        for (List<Found> g : groups) {
            double x = 0;
            double y = Double.MAX_VALUE;
            double z = 0;
            for (Found f : g) {
                x += f.pos.x();
                z += f.pos.z();
                y = Math.min(y, f.pos.y());
            }
            Found first = g.getFirst();
            JsonObject extra = null;
            if (g.size() > 1) {
                extra = new JsonObject();
                extra.addProperty("count", g.size());
            }
            out.add(new Found(first.type, first.label + (g.size() > 1 ? " x" + g.size() : ""),
                new Vec3(x / g.size(), y, z / g.size()), first.priority + Math.min(2, g.size() / 6), extra));
        }
        return out;
    }

    private static JsonObject entityCounts(Level level, Vec3 center, int radius, Entity self) {
        Map<String, Integer> counts = new HashMap<>();
        for (Entity e : entities(level)) {
            if (e == self || e.position().distanceTo(new net.minecraft.world.phys.Vec3(center.x(), center.y(), center.z())) > radius) {
                continue;
            }
            counts.merge(EntityType.getKey(e.getType()).getPath(), 1, Integer::sum);
        }
        JsonObject json = new JsonObject();
        counts.entrySet().stream().sorted(Map.Entry.<String, Integer>comparingByValue().reversed()).limit(20)
            .forEach(e -> json.addProperty(e.getKey(), e.getValue()));
        return json;
    }

    static Iterable<Entity> entities(Level level) {
        if (level instanceof net.minecraft.client.multiplayer.ClientLevel client) {
            return client.entitiesForRendering();
        }
        return List.of();
    }

    private static String signText(SignBlockEntity sign) {
        StringBuilder sb = new StringBuilder();
        for (var side : new net.minecraft.world.level.block.entity.SignText[]{sign.getFrontText(), sign.getBackText()}) {
            for (Component line : side.getMessages(false)) {
                String s = line.getString().trim();
                if (!s.isEmpty()) {
                    if (!sb.isEmpty()) {
                        sb.append(" / ");
                    }
                    sb.append(s);
                }
            }
        }
        return sb.toString();
    }

    static String plain(Component c) {
        return c == null ? "" : c.getString().replaceAll("§.", "").trim();
    }

    static String shorten(String s, int max) {
        return s.length() <= max ? s : s.substring(0, max - 3) + "...";
    }

    static JsonArray vec(Vec3 v) {
        JsonArray a = new JsonArray();
        a.add(Math.round(v.x() * 100) / 100.0);
        a.add(Math.round(v.y() * 100) / 100.0);
        a.add(Math.round(v.z() * 100) / 100.0);
        return a;
    }

    static String fmt(Vec3 v) {
        return String.format(Locale.ROOT, "[%.1f, %.1f, %.1f]", v.x(), v.y(), v.z());
    }
}
