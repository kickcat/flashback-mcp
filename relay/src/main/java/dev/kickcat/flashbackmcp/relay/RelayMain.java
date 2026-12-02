package dev.kickcat.flashbackmcp.relay;

import dev.kickcat.flashbackmcp.common.mcp.McpHttpServer;
import dev.kickcat.flashbackmcp.common.mcp.McpJsonRpc;

import dev.kickcat.flashbackmcp.common.setup.RemoteLink;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Path;
import java.time.Duration;
import java.util.concurrent.CountDownLatch;

/**
 * Entry point: java -jar flashback-mcp-relay.jar [--config PATH] [--print-token]
 * [--print-connect-string [--host PUBLIC_HOST_OR_IP]]
 *
 * Runs two HTTP listeners: the MCP endpoint for Claude Code (loopback) and the long-poll
 * endpoint the game connects to.
 */
public final class RelayMain {

    public static void main(String[] args) throws Exception {
        Path configPath = Path.of(System.getProperty("user.home"), ".config", "flashback-mcp-relay", "config.json");
        boolean printToken = false;
        boolean printConnect = false;
        String host = null;
        for (int i = 0; i < args.length; i++) {
            switch (args[i]) {
                case "--config" -> configPath = Path.of(args[++i]);
                case "--print-token" -> printToken = true;
                case "--print-connect-string" -> printConnect = true;
                case "--host" -> host = args[++i];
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
        if (printConnect) {
            String publicHost = host != null ? host : config.publicUrl != null && !config.publicUrl.isBlank() ? null : detectPublicIp();
            String url = publicHost != null ? "http://" + publicHost + ":" + config.gamePort : config.publicUrl;
            System.out.println(RemoteLink.format(url, config.token));
            System.err.println("Paste this into Minecraft: AI Log > Connect AI > On another machine. It contains the token: keep it private.");
            return;
        }

        Relay relay = Relay.start(config);
        System.out.println("flashback-mcp relay running");
        System.out.println("  MCP  (AI client) : http://" + config.mcpBind + ":" + relay.mcpPort() + "/mcp");
        System.out.println("  Game (Minecraft)  : http://" + config.gameBind + ":" + relay.gamePort() + "/game/");
        System.out.println("  Config: " + configPath);

        CountDownLatch latch = new CountDownLatch(1);
        Runtime.getRuntime().addShutdownHook(new Thread(() -> {
            relay.stop();
            latch.countDown();
        }));
        latch.await();
    }

    /** Asks a public echo service for this machine's address; falls back to a placeholder. */
    static String detectPublicIp() {
        try {
            HttpClient client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(4)).build();
            HttpResponse<String> response = client.send(HttpRequest.newBuilder(URI.create("https://api.ipify.org"))
                .timeout(Duration.ofSeconds(5)).build(), HttpResponse.BodyHandlers.ofString());
            String ip = response.body().trim();
            if (response.statusCode() == 200 && ip.matches("[0-9a-fA-F.:]+")) {
                return ip.contains(":") ? "[" + ip + "]" : ip;
            }
        } catch (Exception ignored) {
        }
        System.err.println("Could not detect the public IP; pass --host <ip-or-domain>.");
        return "YOUR-SERVER-IP";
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
