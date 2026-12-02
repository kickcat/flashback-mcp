package dev.kickcat.flashbackmcp.ui;

import com.moulberry.flashback.Flashback;
import com.moulberry.flashback.playback.ReplayServer;
import com.moulberry.flashback.state.EditorState;
import dev.kickcat.flashbackmcp.FlashbackMcpMod;
import dev.kickcat.flashbackmcp.flashback.FB;
import imgui.moulberry90.ImGui;
import imgui.moulberry90.ImGuiViewport;
import imgui.moulberry90.flag.ImGuiCond;
import imgui.moulberry90.flag.ImGuiWindowFlags;
import imgui.moulberry90.type.ImBoolean;

import java.util.List;

/**
 * Editor window listing what Claude did, toggled from the menu bar like Player List. ImGui is
 * never drawn into exports, so this cannot end up in a video.
 */
public final class ClaudeLogWindow {

    private static final ImBoolean OPEN = new ImBoolean(true);
    private static boolean autoScroll = true;
    private static boolean firstFrame = true;
    private static int lastCount = 0;
    /** First run (no AI connected yet): open on the Connect AI tab once. */
    private static boolean selectConnectTab = !FlashbackMcpMod.config().onboarded;

    private ClaudeLogWindow() {
    }

    public static void renderMenuItem() {
        boolean open = FlashbackMcpMod.config().logWindowOpen;
        if (ImGui.menuItem("AI Log##ClaudeLog", "", open)) {
            FlashbackMcpMod.config().logWindowOpen = !open;
            FlashbackMcpMod.config().save();
            firstFrame = true;
        }
    }

    public static void render() {
        if (!FlashbackMcpMod.config().logWindowOpen) {
            return;
        }
        try {
            renderInner();
        } catch (Throwable t) {
            // Never break Flashback's UI because of this window.
            FlashbackMcpMod.LOGGER.error("AI Log window failed; closing it", t);
            FlashbackMcpMod.config().logWindowOpen = false;
        }
    }

    private static void renderInner() {
        ImGuiViewport viewport = ImGui.getMainViewport();
        if (firstFrame) {
            ImGui.setNextWindowPos(viewport.getCenterX() + viewport.getSizeX() / 4f, viewport.getCenterY(), ImGuiCond.FirstUseEver, 0.5f, 0.5f);
            ImGui.setNextWindowSize(Math.max(420, viewport.getSizeX() / 3f), Math.max(320, viewport.getSizeY() / 2f), ImGuiCond.FirstUseEver);
            firstFrame = false;
        }
        ImGui.setNextWindowSizeConstraints(360, 200, 5000, 5000);

        OPEN.set(true);
        if (ImGui.begin("AI Log###FlashbackMcpAiLog", OPEN, ImGuiWindowFlags.NoFocusOnAppearing)) {
            renderStatusLine();
            if (ImGui.beginTabBar("##claudeTabs")) {
                int connectFlags = selectConnectTab ? imgui.moulberry90.flag.ImGuiTabItemFlags.SetSelected : 0;
                selectConnectTab = false;
                if (ImGui.beginTabItem("Log##tabLog")) {
                    renderLog();
                    ImGui.endTabItem();
                }
                if (ImGui.beginTabItem("Connect AI##tabConnect", connectFlags)) {
                    ConnectPanel.renderConnect();
                    ImGui.endTabItem();
                }
                if (ImGui.beginTabItem("Settings##tabSettings")) {
                    ConnectPanel.renderSettings();
                    ImGui.endTabItem();
                }
                ImGui.endTabBar();
            }
        }
        ImGui.end();

        if (!OPEN.get()) {
            FlashbackMcpMod.config().logWindowOpen = false;
            FlashbackMcpMod.config().save();
        }
    }

    private static void renderLog() {

        List<ActivityLog.Entry> entries = ActivityLog.snapshot();
        if (ImGui.beginChild("##entries", 0, -ImGui.getFrameHeightWithSpacing(), false)) {
            for (int i = 0; i < entries.size(); i++) {
                ActivityLog.Entry entry = entries.get(i);
                String label = entry.time() + "  " + (entry.tool() != null ? entry.tool() + ": " : "") + entry.message();
                int colour = switch (entry.kind()) {
                    case ERROR -> 0xFF6666FF;
                    case TOOL -> 0xFFFFFFFF;
                    case INFO -> 0xFFAAAAAA;
                };
                ImGui.pushStyleColor(imgui.moulberry90.flag.ImGuiCol.Text, colour);
                if (ImGui.selectable(label + "##log" + i, false) && entry.tick() >= 0) {
                    ReplayServer server = Flashback.getReplayServer();
                    if (server != null && entry.tick() <= server.getTotalReplayTicks()) {
                        server.goToReplayTick(entry.tick());
                    }
                }
                ImGui.popStyleColor();
                if (entry.tick() >= 0 && ImGui.isItemHovered()) {
                    ImGui.setTooltip("Click to go to tick " + entry.tick());
                }
            }
            if (autoScroll && entries.size() != lastCount) {
                ImGui.setScrollHereY(1.0f);
            }
            lastCount = entries.size();
        }
        ImGui.endChild();

        if (ImGui.smallButton("Undo last change")) {
            undoLast();
        }
        ImGui.sameLine();
        if (ImGui.smallButton("Clear")) {
            ActivityLog.clear();
        }
        ImGui.sameLine();
        if (ImGui.checkbox("Auto-scroll", autoScroll)) {
            autoScroll = !autoScroll;
        }
    }

    private static void renderStatusLine() {
        String status = FlashbackMcpMod.connectionStatus();
        if (FlashbackMcpMod.isLocalRunning()) {
            String client = FlashbackMcpMod.lastClient();
            status = client != null ? "AI connected: " + client : "Ready: waiting for an AI client (see Connect AI)";
        }
        boolean ok = status.startsWith("Connected") || status.startsWith("AI connected");
        ImGui.pushStyleColor(imgui.moulberry90.flag.ImGuiCol.Text, ok ? 0xFF66DD66 : 0xFF66AAFF);
        ImGui.textWrapped(status);
        ImGui.popStyleColor();
    }

    private static void undoLast() {
        try {
            EditorState state = FB.editor();
            long stamp = state.acquireWrite();
            try {
                state.getCurrentScene(stamp).undo(description -> ActivityLog.info(description));
            } finally {
                state.release(stamp);
                state.markDirty();
            }
        } catch (Throwable t) {
            ActivityLog.error("Undo failed: " + t.getMessage());
        }
    }
}
