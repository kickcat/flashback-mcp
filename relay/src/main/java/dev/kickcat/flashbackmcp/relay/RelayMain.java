package dev.kickcat.flashbackmcp.relay;

import dev.kickcat.flashbackmcp.common.mcp.McpHttpServer;
import dev.kickcat.flashbackmcp.common.mcp.McpJsonRpc;

import java.nio.file.Path;
import java.util.concurrent.CountDownLatch;

/**
 * Entry point: java -jar flashback-mcp-relay.jar [--config PATH] [--print-token]
 *
 * Runs two HTTP listeners: the MCP endpoint for Claude Code (loopback) and the long-poll
 * endpoint the game connects to.
 */
public final class RelayMain {

    public static void main(String[] args) throws Exception {
        Path configPath = Path.of(System.getProperty("user.home"), ".config", "flashback-mcp-relay", "config.json");
        boolean printToken = false;
        for (int i = 0; i < args.length; i++) {
            switch (args[i]) {
                case "--config" -> configPath = Path.of(args[++i]);
                case "--print-token" -> printToken = true;
                default -> {
                    System.err.println("Unknown argument: " + args[i]);
                    System.exit(2);
                }
            }
        }

        RelayConfig config = RelayConfig.loadOrCreate(configPath);
        if (printToken) {
            System.out.println(config.token);
            return;
        }

        Relay relay = Relay.start(config);
        System.out.println("flashback-mcp relay running");
        System.out.println("  MCP  (Claude Code): http://" + config.mcpBind + ":" + relay.mcpPort() + "/mcp");
        System.out.println("  Game (Minecraft)  : http://" + config.gameBind + ":" + relay.gamePort() + "/game/");
        System.out.println("  Config: " + configPath);

        CountDownLatch latch = new CountDownLatch(1);
        Runtime.getRuntime().addShutdownHook(new Thread(() -> {
            relay.stop();
            latch.countDown();
        }));
        latch.await();
    }

    /** A running relay (also used by tests). */
    public record Relay(RelayHub hub, McpHttpServer mcp, GameEndpoint game) {

        public static Relay start(RelayConfig config) throws Exception {
            RelayHub hub = new RelayHub(Path.of(config.dataDir));
            McpHttpServer mcp = new McpHttpServer(config.mcpBind, config.mcpPort, "/mcp", config.token,
                new McpJsonRpc(hub, config.callTimeoutMillis));
            GameEndpoint game = new GameEndpoint(config.gameBind, config.gamePort, config.token, hub);
            mcp.start();
            game.start();
            return new Relay(hub, mcp, game);
        }

        public int mcpPort() {
            return this.mcp.port();
        }

        public int gamePort() {
            return this.game.port();
        }

        public void stop() {
            this.mcp.stop();
            this.game.stop();
        }
    }
}
