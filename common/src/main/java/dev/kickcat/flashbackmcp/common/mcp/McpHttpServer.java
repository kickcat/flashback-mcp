package dev.kickcat.flashbackmcp.common.mcp;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * MCP "Streamable HTTP" endpoint (JSON responses only, no SSE stream) on top of the JDK's
 * built-in HTTP server. One POST per JSON-RPC message.
 */
public final class McpHttpServer {

    private static final int MAX_BODY_BYTES = 8 * 1024 * 1024;

    private final HttpServer server;
    private final ExecutorService executor;
    private final McpJsonRpc rpc;
    private final String token;
    private final boolean loopbackOnly;

    public McpHttpServer(String bindHost, int port, String path, String token, McpJsonRpc rpc) throws IOException {
        this.rpc = rpc;
        this.token = token;
        this.loopbackOnly = isLoopback(bindHost);
        this.server = HttpServer.create(new InetSocketAddress(bindHost, port), 0);
        this.executor = Executors.newFixedThreadPool(8, runnable -> {
            Thread thread = new Thread(runnable, "flashback-mcp-http");
            thread.setDaemon(true);
            return thread;
        });
        this.server.setExecutor(this.executor);
        this.server.createContext(path, this::handle);
    }

    public void start() {
        this.server.start();
    }

    public void stop() {
        this.server.stop(0);
        this.executor.shutdownNow();
    }

    public int port() {
        return this.server.getAddress().getPort();
    }

    private void handle(HttpExchange exchange) throws IOException {
        try (exchange) {
            if (this.loopbackOnly && !hostAllowed(exchange.getRequestHeaders().getFirst("Host"))) {
                send(exchange, 403, "text/plain", "Forbidden host");
                return;
            }
            if (!originAllowed(exchange.getRequestHeaders().getFirst("Origin"))) {
                send(exchange, 403, "text/plain", "Forbidden origin");
                return;
            }
            if (!HttpAuth.bearerMatches(exchange.getRequestHeaders().getFirst("Authorization"), this.token)) {
                send(exchange, 401, "text/plain", "Missing or wrong bearer token");
                return;
            }

            switch (exchange.getRequestMethod()) {
                case "POST" -> {
                    byte[] bodyBytes = readLimited(exchange.getRequestBody());
                    if (bodyBytes == null) {
                        send(exchange, 413, "text/plain", "Body too large");
                        return;
                    }
                    String body = new String(bodyBytes, StandardCharsets.UTF_8);
                    String response = this.rpc.handle(body, queryParam(exchange.getRequestURI(), "profile"));
                    if (body.contains("\"initialize\"")) {
                        exchange.getResponseHeaders().add("Mcp-Session-Id", UUID.randomUUID().toString());
                    }
                    if (response == null) {
                        exchange.sendResponseHeaders(202, -1);
                    } else {
                        send(exchange, 200, "application/json", response);
                    }
                }
                // No server-initiated stream: tell the client so it does not wait on one.
                case "GET" -> {
                    exchange.getResponseHeaders().add("Allow", "POST, DELETE");
                    exchange.sendResponseHeaders(405, -1);
                }
                case "DELETE" -> exchange.sendResponseHeaders(200, -1);
                default -> exchange.sendResponseHeaders(405, -1);
            }
        }
    }

    /** Browsers send Origin; only allow local pages so a website cannot drive the game (DNS rebinding). */
    static boolean originAllowed(String origin) {
        if (origin == null || origin.isEmpty() || origin.equals("null")) {
            return true;
        }
        try {
            String host = URI.create(origin).getHost();
            return host != null && (host.equals("localhost") || host.equals("127.0.0.1") || host.equals("[::1]") || host.equals("::1"));
        } catch (IllegalArgumentException e) {
            return false;
        }
    }

    /**
     * When bound to loopback, only accept Host headers naming loopback, so a malicious website
     * using DNS rebinding (attacker.com resolving to 127.0.0.1) is refused even without Origin.
     */
    static boolean hostAllowed(String hostHeader) {
        if (hostHeader == null || hostHeader.isEmpty()) {
            return true;
        }
        String host = hostHeader.trim().toLowerCase(java.util.Locale.ROOT);
        if (host.startsWith("[")) {
            int end = host.indexOf(']');
            host = end > 0 ? host.substring(0, end + 1) : host;
        } else if (host.indexOf(':') >= 0) {
            host = host.substring(0, host.indexOf(':'));
        }
        return host.equals("localhost") || host.equals("127.0.0.1") || host.equals("[::1]");
    }

    static boolean isLoopback(String bindHost) {
        return bindHost.equals("127.0.0.1") || bindHost.equals("localhost") || bindHost.equals("::1") || bindHost.equals("[::1]");
    }

    static String queryParam(URI uri, String name) {
        String query = uri.getRawQuery();
        if (query == null) {
            return null;
        }
        for (String part : query.split("&")) {
            int eq = part.indexOf('=');
            if (eq > 0 && part.substring(0, eq).equals(name)) {
                return java.net.URLDecoder.decode(part.substring(eq + 1), StandardCharsets.UTF_8);
            }
        }
        return null;
    }

    static byte[] readLimited(InputStream in) throws IOException {
        byte[] data = in.readNBytes(MAX_BODY_BYTES + 1);
        return data.length > MAX_BODY_BYTES ? null : data;
    }

    static void send(HttpExchange exchange, int status, String contentType, String body) throws IOException {
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().set("Content-Type", contentType + "; charset=utf-8");
        exchange.sendResponseHeaders(status, bytes.length);
        try (OutputStream out = exchange.getResponseBody()) {
            out.write(bytes);
        }
    }

    /** Constant-time token comparison helpers shared by the relay. */
    public static final class HttpAuth {
        private HttpAuth() {
        }

        public static boolean bearerMatches(String header, String expected) {
            if (expected == null || expected.isEmpty()) {
                return true;
            }
            if (header == null || !header.startsWith("Bearer ")) {
                return false;
            }
            byte[] given = header.substring("Bearer ".length()).trim().getBytes(StandardCharsets.UTF_8);
            return MessageDigest.isEqual(given, expected.getBytes(StandardCharsets.UTF_8));
        }
    }
}
