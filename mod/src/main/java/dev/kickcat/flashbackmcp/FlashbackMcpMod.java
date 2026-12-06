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
import dev.kickcat.flashbackmcp.live.LiveCommands;
import dev.kickcat.flashbackmcp.live.ScriptHud;
import dev.kickcat.flashbackmcp.live.ScriptRunner;
import dev.kickcat.flashbackmcp.setup.LocalSetup;
import dev.kickcat.flashbackmcp.common.relay.RelayClient;
import dev.kickcat.flashbackmcp.tool.ToolRegistry;
import dev.kickcat.flashbackmcp.tool.Tools;
import dev.kickcat.flashbackmcp.ui.ActivityLog;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.command.v2.ClientCommandRegistrationCallback;
import net.fabricmc.fabric.api.client.rendering.v1.hud.HudElementRegistry;
import net.minecraft.resources.Identifier;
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
    private static McpJsonRpc localRpc;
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
                markOnboarded();
                FrameCapture.tick();
                Jobs.tickAll();
                ScriptRunner.tickAll();
            } catch (Throwable t) {
                LOGGER.error("flashback-mcp tick failed", t);
            }
        });
        ClientLifecycleEvents.CLIENT_STOPPING.register(client -> stopConnection());
        ClientCommandRegistrationCallback.EVENT.register((dispatcher, context) -> LiveCommands.register(dispatcher));
        HudElementRegistry.addLast(Identifier.fromNamespaceAndPath("flashback-mcp", "script"), ScriptHud::render);
    }

    private static void startConnection() {
        directStatus = "Off";
        switch (config.mode) {
            case ModConfig.RELAY -> {
                if (config.token == null || config.token.isBlank()) {
                    ActivityLog.error("Remote mode needs the relay token (Connect AI tab)");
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
            case ModConfig.LOCAL -> {
                try {
                    if (!"127.0.0.1".equals(config.directBind) && !"localhost".equals(config.directBind)) {
                        LOGGER.warn("Local MCP endpoint bound to {}: other machines on the network can reach it (token still required)", config.directBind);
                        ActivityLog.error("Local endpoint is bound to " + config.directBind + " (reachable from the network)");
                    }
                    localRpc = new McpJsonRpc(tools, 115_000);
                    localRpc.setDefaultProfile(config.toolProfile);
                    direct = new McpHttpServer(config.directBind, config.directPort, "/mcp", config.localToken, localRpc);
                    direct.start();
                    directStatus = "Ready on http://" + config.directBind + ":" + config.directPort + "/mcp";
                    ActivityLog.info(directStatus);
                    LocalSetup.writeAll(config, tools.listTools());
                } catch (Throwable t) {
                    directStatus = "Could not open the local MCP endpoint on port " + config.directPort + ": " + t.getMessage()
                        + " (another program or a second Minecraft uses it? change the port in Settings)";
                    LOGGER.error("Could not start local MCP server", t);
                    ActivityLog.error(directStatus);
                    LocalSetup.clearConnection();
                }
            }
            default -> directStatus = "Off (mode = " + config.mode + ")";
        }
    }

    private static void stopConnection() {
        if (relay != null) {
            relay.stop();
            relay = null;
        }
        if (direct != null) {
            direct.stop();
            direct = null;
            LocalSetup.clearConnection();
        }
        localRpc = null;
    }

    /** Applies changed connection settings (mode, port, token, relay URL) without restarting the game. */
    public static synchronized void restartConnection() {
        config.save();
        stopConnection();
        startConnection();
    }

    /** True when an AI client used the local endpoint in the last 10 minutes, or the relay link is up. */
    public static boolean aiConnected() {
        if (relay != null) {
            return relay.isConnected();
        }
        return localRpc != null && localRpc.lastActivityMillis() > 0
            && System.currentTimeMillis() - localRpc.lastActivityMillis() < 600_000;
    }

    /** "Claude Code, 12 s ago" style text for the local endpoint, or null when nobody connected yet. */
    public static String lastClient() {
        if (localRpc == null || localRpc.lastActivityMillis() == 0) {
            return null;
        }
        long seconds = (System.currentTimeMillis() - localRpc.lastActivityMillis()) / 1000;
        String ago = seconds < 60 ? seconds + " s ago" : seconds < 3600 ? (seconds / 60) + " min ago" : (seconds / 3600) + " h ago";
        String name = localRpc.lastClientName();
        return (name == null ? "an AI client" : name) + ", last request " + ago;
    }

    private static void markOnboarded() {
        if (!config.onboarded && aiConnected()) {
            config.onboarded = true;
            config.save();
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

    public static boolean isLocalRunning() {
        return direct != null;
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
