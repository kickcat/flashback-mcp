package dev.kickcat.flashbackmcp;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.moulberry.flashback.Flashback;
import dev.kickcat.flashbackmcp.capture.FrameCapture;
import dev.kickcat.flashbackmcp.common.mcp.McpHttpServer;
import dev.kickcat.flashbackmcp.common.mcp.McpJsonRpc;
import dev.kickcat.flashbackmcp.config.ModConfig;
import dev.kickcat.flashbackmcp.flashback.MarkerStore;
import dev.kickcat.flashbackmcp.job.Jobs;
import dev.kickcat.flashbackmcp.common.relay.RelayClient;
import dev.kickcat.flashbackmcp.tool.ToolRegistry;
import dev.kickcat.flashbackmcp.tool.Tools;
import dev.kickcat.flashbackmcp.ui.ActivityLog;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientLifecycleEvents;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.loader.api.FabricLoader;
import net.fabricmc.loader.api.ModContainer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public class FlashbackMcpMod implements ClientModInitializer {

    public static final Logger LOGGER = LoggerFactory.getLogger("flashback-mcp");

    private static ModConfig config;
    private static ToolRegistry tools;
    private static RelayClient relay;
    private static McpHttpServer direct;
    private static String directStatus = "Off";

    @Override
    public void onInitializeClient() {
        config = ModConfig.load();
        tools = new ToolRegistry();
        Tools.registerAll(tools);

        String flashbackVersion = modVersion("flashback");
        if (!flashbackVersion.startsWith("0.43")) {
            LOGGER.warn("flashback-mcp was built for Flashback 0.43.x but found {}; some tools may not work", flashbackVersion);
            ActivityLog.error("Built for Flashback 0.43.x, found " + flashbackVersion + ": some tools may fail");
        }

        startConnection();

        ClientTickEvents.END_CLIENT_TICK.register(client -> {
            try {
                MarkerStore.tick(Flashback.getReplayServer());
                FrameCapture.tick();
                Jobs.tickAll();
            } catch (Throwable t) {
                LOGGER.error("flashback-mcp tick failed", t);
            }
        });
        ClientLifecycleEvents.CLIENT_STOPPING.register(client -> stopConnection());
    }

    private static void startConnection() {
        switch (config.mode) {
            case "relay" -> {
                if (config.token == null || config.token.isBlank()) {
                    ActivityLog.error("Relay mode needs \"token\" in config/flashback-mcp.json");
                }
                relay = new RelayClient(config.relayUrl, config.token, tools, FlashbackMcpMod::clientInfo, new RelayClient.Listener() {
                    @Override
                    public void info(String message) {
                        LOGGER.info(message);
                        ActivityLog.info(message);
                    }

                    @Override
                    public void error(String message, Throwable cause) {
                        LOGGER.warn(message, cause);
                        ActivityLog.error(message);
                    }
                });
                relay.start();
            }
            case "direct" -> {
                try {
                    direct = new McpHttpServer(config.directBind, config.directPort, "/mcp", config.token,
                        new McpJsonRpc(tools, 115_000));
                    direct.start();
                    directStatus = "Listening on http://" + config.directBind + ":" + config.directPort + "/mcp";
                    ActivityLog.info(directStatus);
                } catch (Throwable t) {
                    directStatus = "Could not open MCP endpoint: " + t;
                    LOGGER.error("Could not start direct MCP server", t);
                }
            }
            default -> directStatus = "Disabled (mode = " + config.mode + ")";
        }
    }

    private static void stopConnection() {
        if (relay != null) {
            relay.stop();
        }
        if (direct != null) {
            direct.stop();
        }
    }

    public static ModConfig config() {
        return config;
    }

    public static ToolRegistry tools() {
        return tools;
    }

    public static String connectionStatus() {
        return relay != null ? relay.status() : directStatus;
    }

    /** Sends data to the relay cache (no-op in direct mode). */
    public static void uploadCache(String key, JsonElement value) {
        if (relay != null) {
            relay.uploadCache(key, value);
        }
    }

    public static String version() {
        return modVersion("flashback-mcp");
    }

    public static String modVersion(String id) {
        return FabricLoader.getInstance().getModContainer(id).map(ModContainer::getMetadata)
            .map(m -> m.getVersion().getFriendlyString()).orElse("missing");
    }

    private static JsonObject clientInfo() {
        JsonObject info = new JsonObject();
        info.addProperty("modVersion", version());
        info.addProperty("flashbackVersion", modVersion("flashback"));
        info.addProperty("minecraftVersion", modVersion("minecraft"));
        info.addProperty("irisVersion", modVersion("iris"));
        info.addProperty("os", System.getProperty("os.name"));
        return info;
    }
}
