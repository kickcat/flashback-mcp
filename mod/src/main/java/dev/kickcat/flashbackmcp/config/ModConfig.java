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

    /**
     * "relay": connect out to the relay (Claude Code on another machine, e.g. a VPS).
     * "direct": open an MCP endpoint on this machine (Claude Code on the same computer).
     * "off": do nothing.
     */
    public String mode = "relay";

    /** Relay base URL, e.g. http://your-vps:8766 or https://relay.example.com. */
    public String relayUrl = "http://127.0.0.1:8766";

    /** Must match the relay's token (java -jar flashback-mcp-relay.jar --print-token). */
    public String token = "";

    /** Direct mode only. Keep 127.0.0.1 unless you know why not. */
    public String directBind = "127.0.0.1";
    public int directPort = 8765;

    /** Default width of screenshots sent to Claude (height follows 16:9). */
    public int captureWidth = 960;

    /** JPEG quality 0..1 for images sent to Claude (PNG is used if JPEG is unavailable). */
    public float jpegQuality = 0.82f;

    /** Whether the Claude Log window is open in the editor. */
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
        if (config.mode.equals("direct") && (config.token == null || config.token.isBlank())) {
            byte[] bytes = new byte[24];
            new SecureRandom().nextBytes(bytes);
            config.token = HexFormat.of().formatHex(bytes);
        }
        config.save();
        return config;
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
