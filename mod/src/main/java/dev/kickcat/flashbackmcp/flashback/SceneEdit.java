package dev.kickcat.flashbackmcp.flashback;

import com.moulberry.flashback.keyframe.Keyframe;
import com.moulberry.flashback.keyframe.KeyframeType;
import com.moulberry.flashback.state.EditorScene;
import com.moulberry.flashback.state.EditorSceneHistoryAction;
import com.moulberry.flashback.state.EditorSceneHistoryEntry;
import com.moulberry.flashback.state.KeyframeTrack;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * Collects keyframe/track changes into one Flashback history entry, so a whole tool call is a
 * single Ctrl+Z in the editor. Changes are applied when {@link #commit} pushes the entry.
 *
 * Track indices refer to the scene as it will be after earlier changes in the same edit.
 */
public final class SceneEdit {

    private final EditorScene scene;
    private final List<EditorSceneHistoryAction> redo = new ArrayList<>();
    private final List<EditorSceneHistoryAction> undo = new ArrayList<>();
    /** Track types as they will be after this edit, to resolve indices for queued additions. */
    private final List<KeyframeType<?>> plannedTracks = new ArrayList<>();
    private final List<KeyframeTrack> realTracks;
    private int changes = 0;

    public SceneEdit(EditorScene scene) {
        this.scene = scene;
        this.realTracks = new ArrayList<>(scene.keyframeTracks);
        for (KeyframeTrack track : scene.keyframeTracks) {
            this.plannedTracks.add(track.keyframeType);
        }
    }

    public EditorScene scene() {
        return this.scene;
    }

    public int changes() {
        return this.changes;
    }

    /** Appends a new track at the end and returns its index. */
    public int addTrack(KeyframeType<?> type) {
        int index = this.plannedTracks.size();
        this.redo.add(new EditorSceneHistoryAction.AddTrack(type, index));
        this.undo.add(new EditorSceneHistoryAction.RemoveTrack(type, index));
        this.plannedTracks.add(type);
        this.changes++;
        return index;
    }

    /** First enabled track of this type, else first of this type, else a new one. */
    public int findOrAddTrack(KeyframeType<?> type) {
        int disabled = -1;
        for (int i = 0; i < this.realTracks.size(); i++) {
            KeyframeTrack track = this.realTracks.get(i);
            if (track.keyframeType == type) {
                if (track.enabled) {
                    return i;
                }
                if (disabled < 0) {
                    disabled = i;
                }
            }
        }
        for (int i = this.realTracks.size(); i < this.plannedTracks.size(); i++) {
            if (this.plannedTracks.get(i) == type) {
                return i;
            }
        }
        return disabled >= 0 ? disabled : addTrack(type);
    }

    public KeyframeType<?> trackType(int index) {
        if (index < 0 || index >= this.plannedTracks.size()) {
            throw new dev.kickcat.flashbackmcp.tool.ToolException("No track with index " + index
                + " (scene has " + this.plannedTracks.size() + " tracks)");
        }
        return this.plannedTracks.get(index);
    }

    public void setKeyframe(int trackIndex, int tick, Keyframe keyframe) {
        KeyframeType<?> type = trackType(trackIndex);
        if (keyframe.keyframeType() != type) {
            throw new dev.kickcat.flashbackmcp.tool.ToolException("Track " + trackIndex + " holds " + type.id()
                + " keyframes, not " + keyframe.keyframeType().id());
        }
        Keyframe old = trackIndex < this.realTracks.size() ? this.realTracks.get(trackIndex).keyframesByTick.get(tick) : null;
        if (old != null) {
            this.undo.add(new EditorSceneHistoryAction.SetKeyframe(type, trackIndex, tick, old.copy()));
        } else {
            this.undo.add(new EditorSceneHistoryAction.RemoveKeyframe(type, trackIndex, tick));
        }
        this.redo.add(new EditorSceneHistoryAction.SetKeyframe(type, trackIndex, tick, keyframe.copy()));
        this.changes++;
    }

    public boolean removeKeyframe(int trackIndex, int tick) {
        if (trackIndex >= this.realTracks.size()) {
            return false;
        }
        KeyframeTrack track = this.realTracks.get(trackIndex);
        Keyframe old = track.keyframesByTick.get(tick);
        if (old == null) {
            return false;
        }
        this.undo.add(new EditorSceneHistoryAction.SetKeyframe(track.keyframeType, trackIndex, tick, old.copy()));
        this.redo.add(new EditorSceneHistoryAction.RemoveKeyframe(track.keyframeType, trackIndex, tick));
        this.changes++;
        return true;
    }

    /** Removes a whole existing track (with its keyframes restorable by undo). */
    public void removeTrack(int trackIndex) {
        if (trackIndex >= this.realTracks.size()) {
            throw new dev.kickcat.flashbackmcp.tool.ToolException("No existing track with index " + trackIndex);
        }
        KeyframeTrack track = this.realTracks.get(trackIndex);
        List<EditorSceneHistoryAction> restore = new ArrayList<>();
        restore.add(new EditorSceneHistoryAction.AddTrack(track.keyframeType, trackIndex));
        track.keyframesByTick.forEach((tick, keyframe) ->
            restore.add(new EditorSceneHistoryAction.SetKeyframe(track.keyframeType, trackIndex, tick, keyframe.copy())));
        // Undo runs in list order, so restoring needs its own forward order inside the reversed list.
        Collections.reverse(restore);
        this.undo.addAll(restore);
        this.redo.add(new EditorSceneHistoryAction.RemoveTrack(track.keyframeType, trackIndex));
        this.changes++;
    }

    /** Pushes everything as one history entry (applies the changes). */
    public void commit(String description) {
        if (this.changes == 0) {
            return;
        }
        List<EditorSceneHistoryAction> undoInOrder = new ArrayList<>(this.undo);
        // Undo must run in reverse order of the changes.
        Collections.reverse(undoInOrder);
        this.scene.push(new EditorSceneHistoryEntry(undoInOrder, new ArrayList<>(this.redo), "Claude: " + description));
    }
}
