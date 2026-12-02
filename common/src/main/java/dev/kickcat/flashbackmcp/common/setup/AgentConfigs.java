package dev.kickcat.flashbackmcp.common.setup;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Ready-to-paste MCP configuration for popular AI clients. Every client launches the stdio bridge
 * ({@code java -jar <bridge> --stdio}), which reads the token itself, so nothing secret goes into
 * the generated text. An HTTP variant is offered for clients that prefer URLs.
 */
public final class AgentConfigs {

    /** How the setup is applied. */
    public enum Kind {
        /** A shell command (can be run for the user when the CLI is installed). */
        COMMAND,
        /** Text to merge into a config file. */
        FILE
    }

    /**
     * @param id         stable id, e.g. "claude-code"
     * @param name       display name
     * @param kind       command or file
     * @param where      where to paste it / what to run (human text)
     * @param content    the text to copy
     * @param runArgv    argv that applies the setup directly (COMMAND only, else empty)
     * @param executable CLI to look for on PATH before offering "run for me" (null = never)
     * @param notes      extra advice
     */
    public record AgentConfig(String id, String name, Kind kind, String where, String content,
                              List<String> runArgv, String executable, String notes) {
    }

    /** Where things are on this machine. */
    public record Paths(String java, String bridgeJar, String profile, String httpUrl, String token, String os) {
        boolean windows() {
            return this.os != null && this.os.toLowerCase(Locale.ROOT).contains("win");
        }

        boolean mac() {
            return this.os != null && this.os.toLowerCase(Locale.ROOT).contains("mac");
        }

        List<String> bridgeArgs() {
            List<String> args = new ArrayList<>(List.of("-jar", this.bridgeJar, "--stdio"));
            if (this.profile != null && this.profile.equalsIgnoreCase("core")) {
                args.add("--profile");
                args.add("core");
            }
            return args;
        }
    }

    public static final String SERVER_NAME = "flashback";

    private AgentConfigs() {
    }

    public static List<AgentConfig> all(Paths p) {
        List<AgentConfig> list = new ArrayList<>();
        List<String> args = p.bridgeArgs();

        // Claude Code: `claude mcp add` writes ~/.claude.json for us.
        List<String> claudeArgv = new ArrayList<>(List.of("claude", "mcp", "add", "--scope", "user", SERVER_NAME, "--", p.java));
        claudeArgv.addAll(args);
        list.add(new AgentConfig("claude-code", "Claude Code", Kind.COMMAND,
            "Run in a terminal (or press \"Run for me\")", shell(claudeArgv, p), claudeArgv, "claude",
            "Start a new Claude Code session afterwards. Also install the flashback-director skill for the best results. "
                + "If 'flashback' already exists, remove it first: claude mcp remove --scope user flashback"));

        // Codex CLI
        List<String> codexArgv = new ArrayList<>(List.of("codex", "mcp", "add", SERVER_NAME, "--", p.java));
        codexArgv.addAll(args);
        list.add(new AgentConfig("codex", "OpenAI Codex (CLI / IDE)", Kind.COMMAND,
            "Run in a terminal (or press \"Run for me\"); or paste the TOML below into ~/.codex/config.toml",
            shell(codexArgv, p) + "\n\n# or in ~/.codex/config.toml:\n" + toml(p, args), codexArgv, "codex",
            "Image results need a model with vision. Increase tool_timeout_sec if long tools time out."));

        list.add(new AgentConfig("claude-desktop", "Claude Desktop", Kind.FILE,
            p.windows() ? "%APPDATA%\\Claude\\claude_desktop_config.json"
                : p.mac() ? "~/Library/Application Support/Claude/claude_desktop_config.json"
                : "Claude Desktop config file (Settings > Developer > Edit Config)",
            mcpServersJson(p, args), List.of(), null,
            "Merge into the existing \"mcpServers\" object, then fully quit and restart Claude Desktop."));

        list.add(new AgentConfig("gemini", "Gemini CLI", Kind.FILE, "~/.gemini/settings.json",
            mcpServersJson(p, args), List.of(), null,
            "Merge into \"mcpServers\". Check with /mcp inside Gemini CLI."));

        list.add(new AgentConfig("cursor", "Cursor", Kind.FILE, "~/.cursor/mcp.json (global) or .cursor/mcp.json (project)",
            mcpServersJson(p, args), List.of(), null,
            "Cursor works best with fewer tools: the 'core' tool profile (Settings tab) is recommended."));

        list.add(new AgentConfig("vscode", "VS Code (GitHub Copilot)", Kind.FILE,
            "Command palette: \"MCP: Open User Configuration\" (mcp.json)",
            "{\n  \"servers\": {\n    \"" + SERVER_NAME + "\": {\n      \"type\": \"stdio\",\n      \"command\": " + json(p.java)
                + ",\n      \"args\": " + jsonArray(args) + "\n    }\n  }\n}", List.of(), null,
            "Merge into \"servers\". Use Agent mode in Copilot Chat."));

        list.add(new AgentConfig("windsurf", "Windsurf", Kind.FILE, "~/.codeium/windsurf/mcp_config.json",
            mcpServersJson(p, args), List.of(), null, "Merge into \"mcpServers\", then refresh MCP servers."));

        List<String> opencodeCommand = new ArrayList<>();
        opencodeCommand.add(p.java);
        opencodeCommand.addAll(args);
        list.add(new AgentConfig("opencode", "opencode", Kind.FILE, "opencode.json (project) or ~/.config/opencode/opencode.json",
            "{\n  \"mcp\": {\n    \"" + SERVER_NAME + "\": {\n      \"type\": \"local\",\n      \"command\": "
                + jsonArray(opencodeCommand) + "\n    }\n  }\n}", List.of(), null, "Merge into \"mcp\"."));

        list.add(new AgentConfig("zed", "Zed", Kind.FILE, "Zed settings.json",
            "{\n  \"context_servers\": {\n    \"" + SERVER_NAME + "\": {\n      \"command\": " + json(p.java)
                + ",\n      \"args\": " + jsonArray(args) + ",\n      \"env\": {}\n    }\n  }\n}", List.of(), null,
            "Merge into \"context_servers\" (Zed does not use \"mcpServers\")."));

        list.add(new AgentConfig("lmstudio", "LM Studio (local models)", Kind.FILE, "LM Studio: Program > Edit mcp.json",
            mcpServersJson(p, args), List.of(), null,
            "Pick a model that supports tool calling (and vision to see frames). Use the 'core' tool profile."));

        list.add(new AgentConfig("generic", "Other (Cline, Roo, Goose, ...)", Kind.FILE,
            "The client's MCP settings (most use this \"mcpServers\" format)",
            mcpServersJson(p, args) + "\n\n# Plain command:\n" + shell(prepend(p.java, args), p), List.of(), null,
            "Any MCP client that can launch a command (stdio) works."));

        String url = p.httpUrl + (p.profile != null && p.profile.equalsIgnoreCase("core") ? "?profile=core" : "");
        list.add(new AgentConfig("http", "Advanced: HTTP (no bridge)", Kind.FILE, "Clients that support Streamable HTTP with headers",
            "URL:    " + url + "\nHeader: Authorization: Bearer " + p.token + "\n\n"
                + "{\n  \"mcpServers\": {\n    \"" + SERVER_NAME + "\": {\n      \"url\": " + json(url)
                + ",\n      \"headers\": { \"Authorization\": " + json("Bearer " + p.token) + " }\n    }\n  }\n}\n\n"
                + "# Claude Code:\nclaude mcp add --scope user --transport http " + SERVER_NAME + " " + url
                + " --header \"Authorization: Bearer " + p.token + "\"",
            List.of(), null, "Contains the token: do not share it. The stdio options above keep the token out of configs."));
        return list;
    }

    public static AgentConfig byId(Paths p, String id) {
        for (AgentConfig c : all(p)) {
            if (c.id.equals(id)) {
                return c;
            }
        }
        return null;
    }

    // ------------------------------------------------------------------ formatting

    static String mcpServersJson(Paths p, List<String> args) {
        return "{\n  \"mcpServers\": {\n    \"" + SERVER_NAME + "\": {\n      \"command\": " + json(p.java)
            + ",\n      \"args\": " + jsonArray(args) + "\n    }\n  }\n}";
    }

    static String toml(Paths p, List<String> args) {
        StringBuilder sb = new StringBuilder("[mcp_servers." + SERVER_NAME + "]\ncommand = " + tomlString(p.java) + "\nargs = [");
        for (int i = 0; i < args.size(); i++) {
            sb.append(i == 0 ? "" : ", ").append(tomlString(args.get(i)));
        }
        return sb.append("]\ntool_timeout_sec = 130").toString();
    }

    /** TOML literal string ('...': no escapes, so Windows paths stay readable). */
    static String tomlString(String s) {
        return s.contains("'") ? json(s) : "'" + s + "'";
    }

    public static String json(String s) {
        StringBuilder sb = new StringBuilder("\"");
        for (char c : s.toCharArray()) {
            switch (c) {
                case '"' -> sb.append("\\\"");
                case '\\' -> sb.append("\\\\");
                case '\n' -> sb.append("\\n");
                case '\t' -> sb.append("\\t");
                default -> sb.append(c);
            }
        }
        return sb.append('"').toString();
    }

    static String jsonArray(List<String> items) {
        StringBuilder sb = new StringBuilder("[");
        for (int i = 0; i < items.size(); i++) {
            sb.append(i == 0 ? "" : ", ").append(json(items.get(i)));
        }
        return sb.append(']').toString();
    }

    /** A command line a user can paste into their shell. */
    static String shell(List<String> argv, Paths p) {
        StringBuilder sb = new StringBuilder();
        for (String arg : argv) {
            if (sb.length() > 0) {
                sb.append(' ');
            }
            boolean plain = arg.matches("[A-Za-z0-9_./:=@+-]+");
            if (plain) {
                sb.append(arg);
            } else if (p.windows()) {
                sb.append('"').append(arg.replace("\"", "\\\"")).append('"');
            } else {
                sb.append('\'').append(arg.replace("'", "'\\''")).append('\'');
            }
        }
        return sb.toString();
    }

    private static List<String> prepend(String first, List<String> rest) {
        List<String> list = new ArrayList<>();
        list.add(first);
        list.addAll(rest);
        return list;
    }
}
