package dev.kickcat.flashbackmcp.flashback;

import com.moulberry.flashback.Flashback;
import com.moulberry.flashback.playback.ReplayServer;
import com.moulberry.flashback.record.FlashbackMeta;
import com.moulberry.flashback.state.EditorScene;
import com.moulberry.flashback.state.EditorState;
import com.moulberry.flashback.state.EditorStateManager;
import dev.kickcat.flashbackmcp.tool.ToolException;

import java.util.List;
import java.util.function.BiFunction;
import java.util.function.Function;

/** Access to Flashback's replay state, with readable errors when no replay is open. */
public final class FB {

    private FB() {
    }

    public static boolean inReplay() {
        return Flashback.isInReplay() && Flashback.getReplayServer() != null;
    }

    public static ReplayServer server() {
        ReplayServer server = Flashback.getReplayServer();
        if (server == null || !Flashback.isInReplay()) {
            throw new ToolException("No replay is open in Flashback. Open a replay first (Flashback > Select Replay).");
        }
        return server;
    }

    public static FlashbackMeta meta() {
        return server().getMetadata();
    }

    public static EditorState editor() {
        if (Flashback.isExporting()) {
            throw new ToolException("Flashback is exporting right now; try again when it finishes.");
        }
        return EditorStateManager.get(meta().replayIdentifier);
    }

    public static void requireNotExporting() {
        if (Flashback.isExporting()) {
            throw new ToolException("Flashback is exporting right now; try again when it finishes.");
        }
    }

    /** Runs with the current scene under the write lock, then marks the editor dirty. */
    public static <T> T writeScene(BiFunction<EditorState, EditorScene, T> action) {
        EditorState state = editor();
        long stamp = state.acquireWrite();
        try {
            return action.apply(state, state.getCurrentScene(stamp));
        } finally {
            state.release(stamp);
            state.markDirty();
        }
    }

    /** Runs with the current scene under the read lock. */
    public static <T> T readScene(BiFunction<EditorState, EditorScene, T> action) {
        EditorState state = editor();
        long stamp = state.acquireRead();
        try {
            return action.apply(state, state.getCurrentScene(stamp));
        } finally {
            state.release(stamp);
        }
    }

    /** Runs with the scene list under the write lock (for adding/switching scenes). */
    public static <T> T writeScenes(Function<ScenesAccess, T> action) {
        EditorState state = editor();
        long stamp = state.acquireWrite();
        try {
            return action.apply(new ScenesAccess(state, stamp));
        } finally {
            state.release(stamp);
            state.markDirty();
        }
    }

    public static <T> T readScenes(Function<ScenesAccess, T> action) {
        EditorState state = editor();
        long stamp = state.acquireRead();
        try {
            return action.apply(new ScenesAccess(state, stamp));
        } finally {
            state.release(stamp);
        }
    }

    public record ScenesAccess(EditorState state, long stamp) {
        public List<EditorScene> scenes() {
            return this.state.getScenes(this.stamp);
        }

        public int index() {
            return this.state.getSceneIndex();
        }

        public void select(int index) {
            this.state.setSceneIndex(index, this.stamp);
        }
    }

    public static int clampTick(int tick) {
        int total = server().getTotalReplayTicks();
        if (tick < 0 || tick > total) {
            throw new ToolException("Tick " + tick + " is outside the replay (0.." + total + ")");
        }
        return tick;
    }

    public static String timecode(int tick) {
        int totalSeconds = tick / 20;
        return String.format("%d:%02d.%02d", totalSeconds / 60, totalSeconds % 60, (tick % 20) * 5);
    }
}
