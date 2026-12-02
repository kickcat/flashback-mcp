package dev.kickcat.flashbackmcp.ui;

import java.time.LocalTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.List;

/** In-memory log of what Claude did, shown in the Claude Log window. */
public final class ActivityLog {

    public enum Kind { INFO, TOOL, ERROR }

    /**
     * @param tick replay tick the entry relates to, or -1 (clicking an entry seeks there)
     */
    public record Entry(String time, Kind kind, String tool, String message, int tick) {
    }

    private static final int MAX = 300;
    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("HH:mm:ss");
    private static final Deque<Entry> ENTRIES = new ArrayDeque<>();

    private ActivityLog() {
    }

    public static synchronized void add(Kind kind, String tool, String message, int tick) {
        ENTRIES.addLast(new Entry(LocalTime.now().format(TIME), kind, tool, message, tick));
        while (ENTRIES.size() > MAX) {
            ENTRIES.removeFirst();
        }
    }

    public static void info(String message) {
        add(Kind.INFO, null, message, -1);
    }

    public static void error(String message) {
        add(Kind.ERROR, null, message, -1);
    }

    public static synchronized List<Entry> snapshot() {
        return new ArrayList<>(ENTRIES);
    }

    public static synchronized void clear() {
        ENTRIES.clear();
    }
}
