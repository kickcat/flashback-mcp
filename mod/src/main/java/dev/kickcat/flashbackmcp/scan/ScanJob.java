package dev.kickcat.flashbackmcp.scan;

import com.google.gson.JsonObject;
import com.moulberry.flashback.playback.ReplayServer;
import dev.kickcat.flashbackmcp.FlashbackMcpMod;
import dev.kickcat.flashbackmcp.common.mcp.ToolResults;
import dev.kickcat.flashbackmcp.common.scan.ReplayEvent;
import dev.kickcat.flashbackmcp.flashback.FB;
import dev.kickcat.flashbackmcp.job.Jobs;
import dev.kickcat.flashbackmcp.ui.ActivityLog;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * Fast-forwards the replay through a range while {@link PacketTap} and {@link PositionSampler}
 * record what happens. Forward jumps of up to a minute replay every packet, so nothing is skipped.
 */
public final class ScanJob implements Jobs.Job {

    /** Replay ticks to advance per client tick. Flashback replays every packet for jumps under 60s. */
    private static final int STEP = 400;

    private final ReplayServer server;
    private final UUID replayId;
    private final String replayName;
    private final int start;
    private final int end;
    private final int sampleInterval;
    private final int originalTick;
    private final boolean originalPaused;

    private enum Phase { SEEK_START, RUN, DONE }

    private Phase phase = Phase.SEEK_START;
    private int target;
    private int stuckTicks;
    private JsonObject result;
    private boolean cancelled;

    public ScanJob(int start, int end, int sampleInterval) {
        this.server = FB.server();
        this.replayId = this.server.getMetadata().replayIdentifier;
        this.replayName = this.server.getMetadata().name;
        this.start = start;
        this.end = end;
        this.sampleInterval = sampleInterval;
        this.originalTick = this.server.getReplayTick();
        this.originalPaused = this.server.replayPaused;

        this.server.replayPaused = true;
        // Start one tick early so packets at `start` are seen while advancing.
        this.server.goToReplayTick(Math.max(0, start - 1));
        ActivityLog.info("Scanning replay ticks " + start + "-" + end);
    }

    private int currentTick() {
        return ReplayTicks.current(this.server);
    }

    @Override
    public boolean tick() {
        if (this.phase == Phase.DONE) {
            return true;
        }
        if (this.cancelled || !FB.inReplay() || dev.kickcat.flashbackmcp.flashback.FB.server() != this.server) {
            stopTaps();
            this.result = ToolResults.error("Scan stopped: " + (this.cancelled ? "cancelled" : "the replay was closed"));
            this.phase = Phase.DONE;
            return true;
        }

        int current = currentTick();
        switch (this.phase) {
            case SEEK_START -> {
                if (current == Math.max(0, this.start - 1)) {
                    PacketTap.start(this.start, this.end);
                    PositionSampler.start(this.start, this.end, this.sampleInterval);
                    this.target = Math.min(this.end, current + STEP);
                    this.server.goToReplayTick(this.target);
                    this.phase = Phase.RUN;
                }
            }
            case RUN -> {
                if (current >= this.target) {
                    this.stuckTicks = 0;
                    if (current >= this.end) {
                        finish();
                        return true;
                    }
                    this.target = Math.min(this.end, current + STEP);
                    this.server.goToReplayTick(this.target);
                } else if (++this.stuckTicks > 20 * 60) {
                    stopTaps();
                    this.result = ToolResults.error("Scan stalled at tick " + current);
                    this.phase = Phase.DONE;
                    return true;
                }
            }
            default -> {
            }
        }
        return false;
    }

    private void stopTaps() {
        PacketTap.stop();
        PositionSampler.stop();
    }

    private void finish() {
        stopTaps();
        List<ReplayEvent> events = new ArrayList<>(PacketTap.events());
        List<PositionSampler.Sample> samples = new ArrayList<>(PositionSampler.samples());
        PacketTap.events().clear();
        PositionSampler.samples().clear();

        ScanStore.ScanData data = ScanStore.merge(this.replayId, this.replayName, this.server.getTotalReplayTicks(),
            this.start, this.end, events, samples);
        JsonObject summary = ScanStore.summary(data, 15);
        summary.addProperty("scannedNow", this.start + "-" + this.end);
        summary.addProperty("newEvents", events.size());
        summary.addProperty("positionSamples", samples.size());

        // Back to where the user was.
        this.server.goToReplayTick(this.originalTick);
        this.server.replayPaused = this.originalPaused;

        FlashbackMcpMod.uploadCache("scan-" + this.replayId, summary);
        ActivityLog.info("Scan finished: " + events.size() + " events, " + summary.getAsJsonArray("highlights").size() + " highlights");
        this.result = ToolResults.json(summary);
        this.phase = Phase.DONE;
    }

    @Override
    public double progress() {
        if (this.phase == Phase.SEEK_START) {
            return 0;
        }
        if (this.phase == Phase.DONE) {
            return 1;
        }
        return Math.max(0, Math.min(1, (currentTick() - this.start) / (double) Math.max(1, this.end - this.start)));
    }

    @Override
    public String describe() {
        return switch (this.phase) {
            case SEEK_START -> "seeking to start";
            case RUN -> "scanning tick " + currentTick() + " of " + this.end;
            case DONE -> "done";
        };
    }

    @Override
    public JsonObject result() {
        return this.result;
    }

    @Override
    public void cancel() {
        this.cancelled = true;
        stopTaps();
    }
}
