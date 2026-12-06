package dev.kickcat.flashbackmcp.config;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import dev.kickcat.flashbackmcp.FlashbackMcpMod;
import net.fabricmc.loader.api.FabricLoader;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.SecureRandom;
import java.util.HexFormat;

/** Settings in .minecraft/config/flashback-mcp.json. */
public final class ModConfig {

    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create();

    public static final String LOCAL = "local";
    public static final String RELAY = "relay";
    public static final String OFF = "off";

    /**
     * "local" (default): open an MCP endpoint on this computer for AI clients on the same machine
     * ("direct" is accepted as an old name).
     * "relay": connect out to a relay (AI client on another machine, e.g. a VPS).
     * "off": do nothing.
     */
    public String mode = LOCAL;

    /** Relay base URL, e.g. http://your-vps:8766 or https://relay.example.com. */
    public String relayUrl = "http://127.0.0.1:8766";

    /** Must match the relay's token (java -jar flashback-mcp-relay.jar --print-token). */
    public String token = "";

    /** Local mode: token AI clients must send (generated; the stdio bridge reads it automatically). */
    public String localToken = "";

    /** Local mode only. Keep 127.0.0.1 unless you know why not (anything else exposes the game to the network). */
    public String directBind = "127.0.0.1";
    public int directPort = 8765;

    /** Default tool set for clients that do not ask for one: "full" or "core" (~20 essential tools). */
    public String toolProfile = "full";

    /** False until an AI client has connected once; the log window then opens on the Connect tab. */
    public boolean onboarded = false;

    /** Default width of screenshots sent to Claude (height follows 16:9). */
    public int captureWidth = 960;

    /** JPEG quality 0..1 for images sent to Claude (PNG is used if JPEG is unavailable). */
    public float jpegQuality = 0.82f;

    /**
     * For slow computers: smaller captures, fewer frames, a pause between captures so the game stays
     * responsive, and a gentler replay scan.
     */
    public boolean lowEndMode = false;

    public int maxCaptureWidth() {
        return this.lowEndMode ? 480 : 1920;
    }

    public int maxFrames() {
        return this.lowEndMode ? 4 : 12;
    }

    /** Client ticks to wait between two captures. */
    public int captureGapTicks() {
        return this.lowEndMode ? 40 : 3;
    }

    /** Replay ticks the scan advances per client tick. */
    public int scanStep() {
        return this.lowEndMode ? 60 : 400;
    }

    /**
     * Servers where AI scripts may move the player ("host" or "host:port", lower case). Singleplayer
     * worlds are always allowed. Only the user can add servers (/fmcp allow), never the AI.
     */
    public java.util.List<String> scriptServers = new java.util.ArrayList<>();

    /** Whether scripts may send server commands at all (only those in scriptAllowedCommands). */
    public boolean scriptCommands = false;

    /** Command names scripts may send, without the slash (e.g. "lobby"). */
    public java.util.List<String> scriptAllowedCommands = new java.util.ArrayList<>(java.util.List.of("lobby", "hub", "spawn"));

    /** Longest a script may run. */
    public int scriptMaxMinutes = 20;

    /** Whether the AI Log window is open in the editor. */
    public boolean logWindowOpen = true;

    private transient Path path;

    public static Path file() {
        return FabricLoader.getInstance().getConfigDir().resolve("flashback-mcp.json");
    }

    public static ModConfig load() {
        Path path = file();
        ModConfig config = new ModConfig();
        try {
            if (Files.exists(path)) {
                config = GSON.fromJson(Files.readString(path), ModConfig.class);
            }
        } catch (Exception e) {
            FlashbackMcpMod.LOGGER.error("Could not read {}, using defaults", path, e);
            config = new ModConfig();
        }
        config.path = path;
        if (config.mode == null || config.mode.equals("direct")) {
            config.mode = LOCAL;
            // 0.1.x stored the direct-mode token in "token".
            if ((config.localToken == null || config.localToken.isBlank()) && config.token != null && !config.token.isBlank()
                && (config.relayUrl == null || config.relayUrl.contains("127.0.0.1"))) {
                config.localToken = config.token;
            }
        }
        if (config.localToken == null || config.localToken.isBlank()) {
            config.localToken = newToken();
        }
        if (config.scriptServers == null) {
            config.scriptServers = new java.util.ArrayList<>();
        }
        if (config.scriptAllowedCommands == null) {
            config.scriptAllowedCommands = new java.util.ArrayList<>();
        }
        if (config.scriptMaxMinutes <= 0) {
            config.scriptMaxMinutes = 20;
        }
        if (config.toolProfile == null) {
            config.toolProfile = "full";
        }
        config.save();
        return config;
    }

    public static String newToken() {
        byte[] bytes = new byte[24];
        new SecureRandom().nextBytes(bytes);
        return HexFormat.of().formatHex(bytes);
    }

    public void save() {
        try {
            Files.createDirectories(this.path.getParent());
            Files.writeString(this.path, GSON.toJson(this));
        } catch (IOException e) {
            FlashbackMcpMod.LOGGER.error("Could not save {}", this.path, e);
        }
    }
}
