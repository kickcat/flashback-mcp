package dev.kickcat.flashbackmcp.common.bridge;

import java.io.BufferedReader;
import java.io.FileDescriptor;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.PrintStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * stdio MCP server for AI clients that launch a command (Claude Desktop, Codex, Cursor, ...):
 * {@code java -jar flashback-mcp.jar --stdio [--profile core] [--connection FILE]}.
 *
 * <p>It forwards each JSON-RPC line to the game's local HTTP endpoint, reading the URL and token
 * from {@code ~/.flashback-mcp/connection.json} (written by the mod), so no token ever goes into
 * an AI client's config. While Minecraft is closed it still answers initialize and tools/list
 * (from the last cached tool list), and tool calls return a clear "game offline" error instead
 * of the client marking the server as broken.
 *
 * <p>Uses only the JDK: this class runs outside Minecraft, without Gson.
 */
public final class StdioBridge {

    public static final String VERSION = "0.2.0";

    private final Path connectionFile;
    private final String profile;
    private final PrintStream out;
    private final HttpClient http;
    private final ExecutorService workers;
    private volatile String sessionId;

    public StdioBridge(Path connectionFile, String profile, PrintStream out) {
        this.connectionFile = connectionFile;
        this.profile = profile;
        this.out = out;
        this.http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(2)).build();
        this.workers = Executors.newFixedThreadPool(4, r -> {
            Thread t = new Thread(r, "flashback-mcp-bridge");
            t.setDaemon(true);
            return t;
        });
    }

    public static Path defaultDir() {
        return Path.of(System.getProperty("user.home"), ".flashback-mcp");
    }

    public static void main(String[] args) throws IOException {
        Path connection = defaultDir().resolve("connection.json");
        String profile = null;
        boolean stdio = false;
        for (int i = 0; i < args.length; i++) {
            switch (args[i]) {
                case "--stdio" -> stdio = true;
                case "--profile" -> profile = args[++i];
                case "--connection" -> connection = Path.of(args[++i]);
                default -> {
                }
            }
        }
        if (!stdio) {
            printHelp(connection);
            return;
        }
        // stdout carries the protocol only: everything else goes to stderr.
        PrintStream protocolOut = new PrintStream(new FileOutputStream(FileDescriptor.out), false, StandardCharsets.UTF_8);
        System.setOut(new PrintStream(new FileOutputStream(FileDescriptor.err), true, StandardCharsets.UTF_8));
        new StdioBridge(connection, profile, protocolOut).run(System.in);
    }

    private static void printHelp(Path connection) {
        System.out.println("flashback-mcp " + VERSION + ": MCP bridge between AI clients and Minecraft (Flashback).");
        System.out.println();
        System.out.println("  java -jar flashback-mcp.jar --stdio [--profile core|full] [--connection FILE]");
        System.out.println();
        System.out.println("Connection file: " + connection + (Files.exists(connection) ? " (found)" : " (missing: start Minecraft with the mod once)"));
        System.out.println("Setup guide for AI agents: " + connection.resolveSibling("AGENT_SETUP.md"));
    }

    /** Reads JSON-RPC messages (one per line) until stdin closes. */
    public void run(InputStream in) throws IOException {
        BufferedReader reader = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8));
        String line;
        while ((line = reader.readLine()) != null) {
            String message = line.trim();
            if (message.isEmpty()) {
                continue;
            }
            this.workers.submit(() -> {
                try {
                    String response = handle(message);
                    if (response != null) {
                        write(response);
                    }
                } catch (Throwable t) {
                    System.err.println("flashback-mcp bridge: " + t);
                }
            });
        }
        this.workers.shutdown();
        try {
            this.workers.awaitTermination(130, java.util.concurrent.TimeUnit.SECONDS);
        } catch (InterruptedException ignored) {
            Thread.currentThread().interrupt();
        }
    }

    private synchronized void write(String json) {
        // Responses must be single lines; the game sends compact JSON, but be safe.
        this.out.print(json.replace("\r", "").replace("\n", " "));
        this.out.print('\n');
        this.out.flush();
    }

    /** Handles one message; returns the response line or null (notifications). */
    public String handle(String message) {
        Map<String, String> top = topLevel(message);
        String id = top.get("id");
        String method = unquote(top.get("method"));

        Connection connection = readConnection();
        String problem = null;
        if (connection != null) {
            try {
                return forward(connection, message);
            } catch (HttpStatusException e) {
                problem = e.status == 401
                    ? "The game rejected the token in " + this.connectionFile + " (restart Minecraft so it rewrites the file)."
                    : "The game answered HTTP " + e.status + ".";
            } catch (IOException e) {
                // not running: fall through to the offline answers
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }
        if (id == null || "null".equals(id) || method == null) {
            return null; // notification or client response
        }
        return offline(id, method, message, connection == null, problem);
    }

    static final class HttpStatusException extends IOException {
        final int status;

        HttpStatusException(int status, String body) {
            super("HTTP " + status + ": " + body);
            this.status = status;
        }
    }

    private String forward(Connection connection, String message) throws IOException, InterruptedException {
        String url = connection.url;
        if (this.profile != null && !this.profile.isBlank()) {
            url += (url.contains("?") ? "&" : "?") + "profile=" + this.profile.trim();
        }
        HttpRequest.Builder request = HttpRequest.newBuilder(URI.create(url))
            .timeout(Duration.ofSeconds(125))
            .header("Content-Type", "application/json")
            .header("Accept", "application/json, text/event-stream")
            .POST(HttpRequest.BodyPublishers.ofString(message, StandardCharsets.UTF_8));
        if (connection.token != null && !connection.token.isEmpty()) {
            request.header("Authorization", "Bearer " + connection.token);
        }
        String session = this.sessionId;
        if (session != null) {
            request.header("Mcp-Session-Id", session);
        }
        HttpResponse<String> response = this.http.send(request.build(), HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
        response.headers().firstValue("Mcp-Session-Id").ifPresent(s -> this.sessionId = s);
        int status = response.statusCode();
        if (status == 202 || (status == 200 && response.body().isBlank())) {
            return null;
        }
        if (status == 200) {
            return response.body();
        }
        throw new HttpStatusException(status, response.body());
    }

    // ------------------------------------------------------------------ offline answers

    private String offline(String id, String method, String message, boolean neverStarted, String problem) {
        String hint = problem != null ? problem : neverStarted
            ? "Minecraft with flashback-mcp has not been started on this computer yet (no " + this.connectionFile + ")."
            : "Minecraft with flashback-mcp is not running (or its local MCP endpoint is off).";
        return switch (method) {
            case "initialize" -> {
                Matcher m = Pattern.compile("\"protocolVersion\"\\s*:\\s*\"([^\"]+)\"").matcher(message);
                String version = m.find() ? m.group(1) : "2025-06-18";
                yield result(id, "{\"protocolVersion\":" + quote(version)
                    + ",\"capabilities\":{\"tools\":{\"listChanged\":false},\"resources\":{\"listChanged\":false},\"prompts\":{\"listChanged\":false}}"
                    + ",\"serverInfo\":{\"name\":\"flashback-mcp\",\"version\":\"" + VERSION + "\"}"
                    + ",\"instructions\":" + quote("flashback-mcp controls the Flashback replay editor in Minecraft. " + hint
                    + " Ask the user to start Minecraft and open a replay; tools work as soon as the game is running.") + "}");
            }
            case "ping" -> result(id, "{}");
            case "tools/list" -> result(id, "{\"tools\":" + cachedTools() + "}");
            case "tools/call" -> result(id, "{\"isError\":true,\"content\":[{\"type\":\"text\",\"text\":"
                + quote("game offline: " + hint + " Start Minecraft (and open a replay in Flashback), then try again.") + "}]}");
            case "resources/list" -> result(id, "{\"resources\":[]}");
            case "resources/templates/list" -> result(id, "{\"resourceTemplates\":[]}");
            case "prompts/list" -> result(id, "{\"prompts\":[]}");
            default -> "{\"jsonrpc\":\"2.0\",\"id\":" + id + ",\"error\":{\"code\":-32000,\"message\":" + quote("game offline: " + hint) + "}}";
        };
    }

    private String cachedTools() {
        String name = "core".equalsIgnoreCase(this.profile == null ? "" : this.profile.trim()) ? "tools-core.json" : "tools-full.json";
        try {
            Path file = this.connectionFile.resolveSibling(name);
            if (Files.exists(file)) {
                String text = Files.readString(file, StandardCharsets.UTF_8).trim();
                if (text.startsWith("[")) {
                    return text;
                }
            }
        } catch (IOException ignored) {
        }
        return "[]";
    }

    private static String result(String id, String resultJson) {
        return "{\"jsonrpc\":\"2.0\",\"id\":" + id + ",\"result\":" + resultJson + "}";
    }

    // ------------------------------------------------------------------ connection file

    record Connection(String url, String token) {
    }

    Connection readConnection() {
        try {
            if (!Files.exists(this.connectionFile)) {
                return null;
            }
            String text = Files.readString(this.connectionFile, StandardCharsets.UTF_8);
            Map<String, String> top = topLevel(text);
            String url = unquote(top.get("url"));
            if (url == null || url.isBlank()) {
                return null;
            }
            return new Connection(url, unquote(top.get("token")));
        } catch (IOException e) {
            return null;
        }
    }

    // ------------------------------------------------------------------ tiny JSON helpers

    /**
     * Raw text of each top-level member of a JSON object (strings keep their quotes). Enough to
     * read "id"/"method" without a JSON library; nested objects are skipped correctly.
     */
    static Map<String, String> topLevel(String json) {
        Map<String, String> members = new LinkedHashMap<>();
        int i = skipWs(json, 0);
        if (i >= json.length() || json.charAt(i) != '{') {
            return members;
        }
        i++;
        while (true) {
            i = skipWs(json, i);
            if (i >= json.length() || json.charAt(i) == '}') {
                return members;
            }
            if (json.charAt(i) == ',') {
                i++;
                continue;
            }
            if (json.charAt(i) != '"') {
                return members;
            }
            int keyEnd = endOfString(json, i);
            String key = unquote(json.substring(i, keyEnd));
            i = skipWs(json, keyEnd);
            if (i >= json.length() || json.charAt(i) != ':') {
                return members;
            }
            i = skipWs(json, i + 1);
            int valueEnd = endOfValue(json, i);
            members.put(key, json.substring(i, valueEnd).trim());
            i = valueEnd;
        }
    }

    private static int skipWs(String s, int i) {
        while (i < s.length() && Character.isWhitespace(s.charAt(i))) {
            i++;
        }
        return i;
    }

    private static int endOfString(String s, int start) {
        int i = start + 1;
        while (i < s.length()) {
            char c = s.charAt(i);
            if (c == '\\') {
                i += 2;
            } else if (c == '"') {
                return i + 1;
            } else {
                i++;
            }
        }
        return s.length();
    }

    private static int endOfValue(String s, int start) {
        if (start >= s.length()) {
            return start;
        }
        char c = s.charAt(start);
        if (c == '"') {
            return endOfString(s, start);
        }
        if (c == '{' || c == '[') {
            int depth = 0;
            int i = start;
            while (i < s.length()) {
                char ch = s.charAt(i);
                if (ch == '"') {
                    i = endOfString(s, i);
                    continue;
                }
                if (ch == '{' || ch == '[') {
                    depth++;
                } else if (ch == '}' || ch == ']') {
                    depth--;
                    if (depth == 0) {
                        return i + 1;
                    }
                }
                i++;
            }
            return s.length();
        }
        int i = start;
        while (i < s.length() && s.charAt(i) != ',' && s.charAt(i) != '}') {
            i++;
        }
        return i;
    }

    static String unquote(String raw) {
        if (raw == null || raw.length() < 2 || raw.charAt(0) != '"') {
            return raw == null || raw.equals("null") ? null : raw;
        }
        StringBuilder sb = new StringBuilder();
        for (int i = 1; i < raw.length() - 1; i++) {
            char c = raw.charAt(i);
            if (c == '\\' && i + 1 < raw.length() - 1) {
                char n = raw.charAt(++i);
                switch (n) {
                    case 'n' -> sb.append('\n');
                    case 't' -> sb.append('\t');
                    case 'r' -> sb.append('\r');
                    case 'b' -> sb.append('\b');
                    case 'f' -> sb.append('\f');
                    case 'u' -> {
                        if (i + 4 < raw.length()) {
                            sb.append((char) Integer.parseInt(raw.substring(i + 1, i + 5), 16));
                            i += 4;
                        }
                    }
                    default -> sb.append(n);
                }
            } else {
                sb.append(c);
            }
        }
        return sb.toString();
    }

    static String quote(String text) {
        StringBuilder sb = new StringBuilder("\"");
        for (char c : text.toCharArray()) {
            switch (c) {
                case '"' -> sb.append("\\\"");
                case '\\' -> sb.append("\\\\");
                case '\n' -> sb.append("\\n");
                case '\r' -> sb.append("\\r");
                case '\t' -> sb.append("\\t");
                default -> {
                    if (c < 0x20) {
                        sb.append(String.format("\\u%04x", (int) c));
                    } else {
                        sb.append(c);
                    }
                }
            }
        }
        return sb.append('"').toString();
    }
}
