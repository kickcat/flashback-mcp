package dev.kickcat.flashbackmcp.ui;

import dev.kickcat.flashbackmcp.FlashbackMcpMod;
import dev.kickcat.flashbackmcp.common.setup.AgentConfigs;
import dev.kickcat.flashbackmcp.common.setup.RemoteLink;
import dev.kickcat.flashbackmcp.config.ModConfig;
import dev.kickcat.flashbackmcp.setup.LocalSetup;
import imgui.moulberry90.ImGui;
import imgui.moulberry90.flag.ImGuiCol;
import imgui.moulberry90.flag.ImGuiInputTextFlags;
import imgui.moulberry90.flag.ImGuiWindowFlags;
import imgui.moulberry90.type.ImInt;
import imgui.moulberry90.type.ImString;
import net.minecraft.client.Minecraft;

import java.util.List;

/**
 * "Connect AI" and "Settings" tabs of the Claude Log window: no JSON editing needed. Local mode
 * shows ready-to-paste configs for each AI client (and can run the CLI setup itself); remote
 * mode takes a one-paste connection string from the relay.
 */
final class ConnectPanel {

    private static final int GREEN = 0xFF66DD66;
    private static final int ORANGE = 0xFF66AAFF;
    private static final int GREY = 0xFFAAAAAA;
    private static final int RED = 0xFF6666FF;

    private static final ImInt agentIndex = new ImInt(0);
    private static final ImString relayUrl = new ImString(256);
    private static final ImString relayToken = new ImString(256);
    private static final ImString connectString = new ImString(512);
    private static final ImInt port = new ImInt(8765);
    private static final ImInt profileIndex = new ImInt(0);
    private static final int[] captureWidth = new int[1];
    private static final float[] jpegQuality = new float[1];
    private static boolean loaded;
    private static boolean showToken;

    private static ImString configText = new ImString(1);
    private static String configTextSource = "";

    private static AgentConfigs.AgentConfig pendingRun;
    private static volatile String actionMessage;
    private static volatile boolean actionOk;
    private static volatile boolean busy;

    private ConnectPanel() {
    }

    private static void loadFromConfig() {
        ModConfig c = FlashbackMcpMod.config();
        relayUrl.set(c.relayUrl == null ? "" : c.relayUrl);
        relayToken.set(c.token == null ? "" : c.token);
        port.set(c.directPort);
        profileIndex.set("core".equalsIgnoreCase(c.toolProfile) ? 1 : 0);
        captureWidth[0] = c.captureWidth;
        jpegQuality[0] = c.jpegQuality;
        loaded = true;
    }

    // ------------------------------------------------------------------ Connect AI tab

    static void renderConnect() {
        if (!loaded) {
            loadFromConfig();
        }
        ModConfig config = FlashbackMcpMod.config();
        boolean local = !ModConfig.RELAY.equals(config.mode);

        ImGui.text("Where does your AI run?");
        if (ImGui.radioButton("On this computer##modeLocal", local) && !local) {
            config.mode = ModConfig.LOCAL;
            FlashbackMcpMod.restartConnection();
            local = true;
        }
        ImGui.sameLine();
        if (ImGui.radioButton("On another machine (relay)##modeRelay", !local) && local) {
            config.mode = ModConfig.RELAY;
            FlashbackMcpMod.restartConnection();
            local = false;
        }
        ImGui.separator();

        if (local) {
            renderLocal(config);
        } else {
            renderRemote(config);
        }

        if (actionMessage != null) {
            ImGui.separator();
            coloured(actionOk ? GREEN : RED, actionMessage);
        }
        renderRunPopup();
    }

    private static void renderLocal(ModConfig config) {
        if (FlashbackMcpMod.isLocalRunning()) {
            String client = FlashbackMcpMod.lastClient();
            coloured(GREEN, FlashbackMcpMod.connectionStatus());
            coloured(client != null ? GREEN : GREY, client != null ? "Connected: " + client : "Waiting for an AI client to connect...");
        } else {
            coloured(RED, FlashbackMcpMod.connectionStatus());
            if (ImGui.button("Retry##retryLocal")) {
                FlashbackMcpMod.restartConnection();
            }
        }
        ImGui.spacing();

        AgentConfigs.Paths paths = LocalSetup.paths(config);
        List<AgentConfigs.AgentConfig> agents = AgentConfigs.all(paths);
        String[] names = agents.stream().map(AgentConfigs.AgentConfig::name).toArray(String[]::new);
        agentIndex.set(Math.max(0, Math.min(agentIndex.get(), names.length - 1)));
        ImGui.text("1. Pick your AI app:");
        ImGui.sameLine();
        ImGui.setNextItemWidth(Math.max(160, ImGui.getContentRegionAvailX() * 0.6f));
        ImGui.combo("##agent", agentIndex, names);
        AgentConfigs.AgentConfig agent = agents.get(agentIndex.get());

        ImGui.textWrapped("2. " + (agent.kind() == AgentConfigs.Kind.COMMAND ? "" : "Paste into: ") + agent.where());
        setConfigText(agent.content());
        float height = Math.min(ImGui.getTextLineHeightWithSpacing() * (agent.content().lines().count() + 1.5f), 220);
        ImGui.inputTextMultiline("##config", configText, -1, height, ImGuiInputTextFlags.ReadOnly);

        if (ImGui.button("Copy##copyConfig")) {
            copy(agent.content(), "Copied the " + agent.name() + " setup");
        }
        if (agent.executable() != null) {
            ImGui.sameLine();
            boolean found = LocalSetup.findExecutable(agent.executable()) != null;
            ImGui.beginDisabled(!found || busy);
            if (ImGui.button((busy ? "Working..." : "Run for me") + "##runSetup")) {
                pendingRun = agent;
                ImGui.openPopup("Run setup command?##runPopup");
            }
            ImGui.endDisabled();
            if (!found && ImGui.isItemHovered(imgui.moulberry90.flag.ImGuiHoveredFlags.AllowWhenDisabled)) {
                ImGui.setTooltip(agent.executable() + " was not found on this computer: copy the command into a terminal instead");
            }
        }
        if (agent.id().equals("claude-code")) {
            ImGui.sameLine();
            if (ImGui.button("Install skill##installSkill")) {
                String message = LocalSetup.installClaudeSkill();
                setAction(!message.startsWith("Could not") && !message.startsWith("A different"), message);
            }
            if (ImGui.isItemHovered()) {
                ImGui.setTooltip("Copies the flashback-director skill (editing workflow and camera techniques) to ~/.claude/skills");
            }
        }
        if (agent.notes() != null && !agent.notes().isEmpty()) {
            coloured(GREY, agent.notes());
        }
        ImGui.textWrapped("3. Restart the AI app and ask it something like \"What's open in Flashback?\"");

        ImGui.spacing();
        ImGui.separator();
        ImGui.textWrapped("Let an AI agent do it: copy this prompt into any AI agent (Claude Code, Codex, ...) on this computer.");
        if (ImGui.button("Copy setup prompt##copyPrompt")) {
            copy("Set up the \"flashback\" MCP server for me (it controls the Flashback replay editor in Minecraft). "
                + "Follow the instructions in " + LocalSetup.dir().resolve("AGENT_SETUP.md") + " and tell me when it works.",
                "Copied the setup prompt: paste it into your AI agent");
        }
        ImGui.sameLine();
        if (ImGui.button("Copy folder path##copyDir")) {
            copy(LocalSetup.dir().toString(), "Copied " + LocalSetup.dir());
        }
    }

    private static void renderRemote(ModConfig config) {
        String status = FlashbackMcpMod.connectionStatus();
        coloured(status.startsWith("Connected") ? GREEN : ORANGE, status);
        ImGui.spacing();
        ImGui.textWrapped("Paste the connection string from the relay (java -jar flashback-mcp-relay.jar --print-connect-string):");
        ImGui.setNextItemWidth(-90);
        ImGui.inputText("##connectString", connectString, ImGuiInputTextFlags.Password);
        ImGui.sameLine();
        if (ImGui.button("Paste##pasteConnect")) {
            String clip = Minecraft.getInstance().keyboardHandler.getClipboard();
            connectString.set(clip == null ? "" : clip.trim());
        }
        if (ImGui.button("Connect##connectRemote")) {
            try {
                RemoteLink link = RemoteLink.parse(connectString.get());
                config.relayUrl = link.relayUrl();
                config.token = link.token();
                relayUrl.set(link.relayUrl());
                relayToken.set(link.token());
                connectString.set("");
                FlashbackMcpMod.restartConnection();
                setAction(true, "Connecting to " + link.relayUrl());
            } catch (IllegalArgumentException e) {
                setAction(false, e.getMessage());
            }
        }

        if (ImGui.collapsingHeader("Or enter URL and token##remoteManual")) {
            ImGui.inputText("Relay URL##relayUrl", relayUrl);
            ImGui.inputText("Token##relayToken", relayToken, showToken ? 0 : ImGuiInputTextFlags.Password);
            ImGui.sameLine();
            if (ImGui.checkbox("Show##showRelayToken", showToken)) {
                showToken = !showToken;
            }
            if (ImGui.button("Save and connect##saveRemote")) {
                config.relayUrl = relayUrl.get().trim();
                config.token = relayToken.get().trim();
                FlashbackMcpMod.restartConnection();
                setAction(true, "Connecting to " + config.relayUrl);
            }
        }
    }

    private static void renderRunPopup() {
        if (ImGui.beginPopupModal("Run setup command?##runPopup", ImGuiWindowFlags.AlwaysAutoResize)) {
            AgentConfigs.AgentConfig agent = pendingRun;
            if (agent == null) {
                ImGui.closeCurrentPopup();
            } else {
                ImGui.text("This will run on your computer:");
                ImGui.textWrapped(String.join(" ", agent.runArgv()));
                if (agent.id().equals("claude-code")) {
                    ImGui.textWrapped("An existing \"flashback\" entry in Claude Code is replaced, and the skill is installed.");
                }
                if (ImGui.button("Run##confirmRun")) {
                    busy = true;
                    setAction(true, "Running " + agent.runArgv().get(0) + "...");
                    LocalSetup.runSetup(agent).whenComplete((message, error) -> {
                        busy = false;
                        if (error != null) {
                            setAction(false, "Failed: " + error);
                        } else {
                            setAction(!message.contains("failed"), message);
                        }
                    });
                    pendingRun = null;
                    ImGui.closeCurrentPopup();
                }
                ImGui.sameLine();
                if (ImGui.button("Cancel##cancelRun")) {
                    pendingRun = null;
                    ImGui.closeCurrentPopup();
                }
            }
            ImGui.endPopup();
        }
    }

    // ------------------------------------------------------------------ Settings tab

    static void renderSettings() {
        if (!loaded) {
            loadFromConfig();
        }
        ModConfig config = FlashbackMcpMod.config();

        ImGui.text("Tools offered to the AI");
        if (ImGui.combo("##profile", profileIndex, new String[]{"Full (~50 tools)", "Core (~20 tools: for Cursor or small local models)"})) {
            config.toolProfile = profileIndex.get() == 1 ? "core" : "full";
            FlashbackMcpMod.restartConnection();
            setAction(true, "Tool set: " + config.toolProfile + " (restart your AI app to see the change)");
        }

        ImGui.spacing();
        ImGui.text("Images sent to the AI");
        if (ImGui.sliderInt("Width##captureWidth", captureWidth, 480, 1920)) {
            config.captureWidth = captureWidth[0];
            config.save();
        }
        if (ImGui.sliderFloat("JPEG quality##jpeg", jpegQuality, 0.5f, 1.0f, "%.2f")) {
            config.jpegQuality = jpegQuality[0];
            config.save();
        }
        coloured(GREY, "Smaller images are faster and use less of the AI's context.");

        ImGui.spacing();
        ImGui.text("Performance");
        if (ImGui.checkbox("Low-end PC mode##lowEnd", config.lowEndMode)) {
            config.lowEndMode = !config.lowEndMode;
            config.save();
        }
        coloured(GREY, "For slow computers (e.g. 8 GB RAM, laptop graphics): images up to 480 px, at most 4 frames, "
            + "a 2 s pause between captures so the game can respond, and a slower, lighter replay scan. "
            + "The game still pauses briefly while each frame renders. Don't minimize Minecraft while the AI works.");

        ImGui.spacing();
        ImGui.text("Live-world scripts (AI walks or guides you while recording)");
        coloured(GREY, "Guide mode (you walk, the screen shows where) works everywhere. Auto mode (the AI presses the movement keys) "
            + "works in singleplayer and on servers you allow by typing /fmcp allow in chat while on that server. "
            + "Many servers forbid automated movement: check their rules. W/A/S/D, Space, Esc or /fmcp stop always stops a script.");
        if (config.scriptServers.isEmpty()) {
            coloured(GREY, "Allowed servers: none besides singleplayer");
        } else {
            String remove = null;
            for (String server : config.scriptServers) {
                ImGui.bulletText(server);
                ImGui.sameLine();
                if (ImGui.smallButton("Remove##srv" + server)) {
                    remove = server;
                }
            }
            if (remove != null) {
                config.scriptServers.remove(remove);
                config.save();
                setAction(true, "AI scripts may no longer move the player on " + remove);
            }
        }
        if (ImGui.checkbox("Scripts may send these commands##scriptCommands", config.scriptCommands)) {
            config.scriptCommands = !config.scriptCommands;
            config.save();
        }
        ImGui.sameLine();
        ImGui.text(config.scriptAllowedCommands.isEmpty() ? "(none)" : "/" + String.join(", /", config.scriptAllowedCommands));
        coloured(GREY, "Change the list with /fmcp commands add <name> or /fmcp commands remove <name>. Scripts never send chat messages.");

        if (ImGui.collapsingHeader("Advanced##advanced")) {
            ImGui.inputInt("Local port##port", port);
            if (port.get() != config.directPort && ImGui.button("Apply port##applyPort")) {
                config.directPort = Math.max(1024, Math.min(65535, port.get()));
                port.set(config.directPort);
                FlashbackMcpMod.restartConnection();
                setAction(true, "Local endpoint moved to port " + config.directPort + " (stdio setups update automatically; HTTP setups need the new URL)");
            }

            ImGui.text("Local token:");
            ImGui.sameLine();
            ImGui.text(showToken ? config.localToken : "************");
            ImGui.sameLine();
            if (ImGui.smallButton((showToken ? "Hide" : "Show") + "##showLocalToken")) {
                showToken = !showToken;
            }
            ImGui.sameLine();
            if (ImGui.smallButton("Copy##copyLocalToken")) {
                copy(config.localToken, "Copied the local token");
            }
            ImGui.sameLine();
            if (ImGui.smallButton("New token##newLocalToken")) {
                config.localToken = ModConfig.newToken();
                FlashbackMcpMod.restartConnection();
                setAction(true, "New token made. stdio setups pick it up automatically; HTTP setups must be updated.");
            }
            coloured(GREY, "Files for AI agents: " + LocalSetup.dir());
        }
    }

    // ------------------------------------------------------------------ helpers

    private static void setConfigText(String text) {
        if (!text.equals(configTextSource)) {
            configTextSource = text;
            configText = new ImString(text, text.length() + 16);
        }
    }

    private static void copy(String text, String message) {
        Minecraft.getInstance().keyboardHandler.setClipboard(text);
        setAction(true, message);
    }

    private static void setAction(boolean ok, String message) {
        actionOk = ok;
        actionMessage = message;
        if (ok) {
            ActivityLog.info(message);
        } else {
            ActivityLog.error(message);
        }
    }

    private static void coloured(int colour, String text) {
        ImGui.pushStyleColor(ImGuiCol.Text, colour);
        ImGui.textWrapped(text);
        ImGui.popStyleColor();
    }
}
