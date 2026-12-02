package dev.kickcat.flashbackmcp.relay;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import dev.kickcat.flashbackmcp.common.relay.RelayProtocol;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.security.SecureRandom;
import java.util.HexFormat;

/** Relay settings, stored as JSON. A random token is generated on first run. */
public final class RelayConfig {

    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();

    /** Shared secret: the mod and Claude Code both send it as a bearer token. */
    public String token;

    /** MCP endpoint for Claude Code. Keep it on loopback. */
    public String mcpBind = "127.0.0.1";
    public int mcpPort = RelayProtocol.DEFAULT_MCP_PORT;

    /** Endpoint the game connects to from home. */
    public String gameBind = "0.0.0.0";
    public int gamePort = RelayProtocol.DEFAULT_GAME_PORT;

    /** Where cached tool lists and scan results are kept. */
    public String dataDir;

    /** How long a forwarded tool call may take before the relay gives up (ms). */
    public long callTimeoutMillis = 115_000;

    /** Optional: how the game reaches this relay, e.g. https://relay.example.com (for --print-connect-string). */
    public String publicUrl;

    public static RelayConfig loadOrCreate(Path file) throws IOException {
        RelayConfig config;
        if (Files.exists(file)) {
            config = GSON.fromJson(Files.readString(file), RelayConfig.class);
        } else {
            config = new RelayConfig();
        }

        boolean changed = false;
        if (config.token == null || config.token.isBlank()) {
            config.token = newToken();
            changed = true;
        }
        if (config.dataDir == null || config.dataDir.isBlank()) {
            config.dataDir = file.getParent().resolve("data").toString();
            changed = true;
        }
        if (changed || !Files.exists(file)) {
            Files.createDirectories(file.getParent());
            Files.writeString(file, GSON.toJson(config));
            try {
                Files.setPosixFilePermissions(file, PosixFilePermissions.fromString("rw-------"));
            } catch (UnsupportedOperationException ignored) {
            }
        }
        return config;
    }

    public static String newToken() {
        byte[] bytes = new byte[24];
        new SecureRandom().nextBytes(bytes);
        return HexFormat.of().formatHex(bytes);
    }
}
