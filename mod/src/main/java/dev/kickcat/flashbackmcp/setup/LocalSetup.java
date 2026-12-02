package dev.kickcat.flashbackmcp.setup;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import dev.kickcat.flashbackmcp.FlashbackMcpMod;
import dev.kickcat.flashbackmcp.common.bridge.StdioBridge;
import dev.kickcat.flashbackmcp.common.mcp.Docs;
import dev.kickcat.flashbackmcp.common.mcp.ToolProfiles;
import dev.kickcat.flashbackmcp.common.setup.AgentConfigs;
import dev.kickcat.flashbackmcp.common.setup.AgentSetupDoc;
import dev.kickcat.flashbackmcp.config.ModConfig;
import net.fabricmc.loader.api.FabricLoader;
import net.fabricmc.loader.api.ModContainer;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

/**
 * Makes the mod easy to hook up to any AI client on this computer. On start it writes
 * {@code ~/.flashback-mcp/}:
 * <ul>
 *   <li>{@code connection.json}: local MCP URL + token (read by the stdio bridge and AI agents)</li>
 *   <li>{@code flashback-mcp-bridge.jar}: a stable copy of this jar, so client configs survive mod updates</li>
 *   <li>{@code tools-full.json}/{@code tools-core.json}: tool lists the bridge serves while the game is closed</li>
 *   <li>{@code AGENT_SETUP.md}: step-by-step setup any AI agent can follow</li>
 *   <li>{@code skill/flashback-director/}: the Claude Code skill, ready to copy</li>
 * </ul>
 */
public final class LocalSetup {

    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create();
    private static final String SKILL = "flashback-director";

    private LocalSetup() {
    }

    public static Path dir() {
        return StdioBridge.defaultDir();
    }

    public static Path connectionFile() {
        return dir().resolve("connection.json");
    }

    public static Path bridgeJar() {
        return dir().resolve("flashback-mcp-bridge.jar");
    }

    public static String httpUrl(ModConfig config) {
        return "http://127.0.0.1:" + config.directPort + "/mcp";
    }

    public static String javaPath() {
        boolean windows = System.getProperty("os.name", "").toLowerCase(Locale.ROOT).contains("win");
        Path java = Path.of(System.getProperty("java.home"), "bin", windows ? "java.exe" : "java");
        return Files.exists(java) ? java.toString() : "java";
    }

    public static AgentConfigs.Paths paths(ModConfig config) {
        return new AgentConfigs.Paths(javaPath(), bridgeJar().toString(), config.toolProfile, httpUrl(config),
            config.localToken, System.getProperty("os.name"));
    }

    /** Writes everything in ~/.flashback-mcp (local mode). Never throws. */
    public static void writeAll(ModConfig config, JsonArray tools) {
        try {
            Files.createDirectories(dir());
            writeConnection(config);
            copyBridgeJar();
            writeTools(tools);
            writeSkill();
            Files.writeString(dir().resolve("AGENT_SETUP.md"),
                AgentSetupDoc.render(paths(config), connectionFile().toString(), FlashbackMcpMod.version()), StandardCharsets.UTF_8);
        } catch (Throwable t) {
            FlashbackMcpMod.LOGGER.warn("Could not write {}", dir(), t);
        }
    }

    /** Removes the connection file so the bridge knows the local endpoint is off. */
    public static void clearConnection() {
        try {
            Files.deleteIfExists(connectionFile());
        } catch (IOException ignored) {
        }
    }

    private static void writeConnection(ModConfig config) throws IOException {
        JsonObject json = new JsonObject();
        json.addProperty("url", httpUrl(config));
        json.addProperty("token", config.localToken);
        json.addProperty("modVersion", FlashbackMcpMod.version());
        json.addProperty("java", javaPath());
        json.addProperty("bridgeJar", bridgeJar().toString());
        json.addProperty("setupGuide", dir().resolve("AGENT_SETUP.md").toString());
        json.addProperty("pid", ProcessHandle.current().pid());
        Path file = connectionFile();
        Path tmp = file.resolveSibling("connection.json.tmp");
        Files.writeString(tmp, GSON.toJson(json), StandardCharsets.UTF_8);
        try {
            Files.setPosixFilePermissions(tmp, PosixFilePermissions.fromString("rw-------"));
        } catch (UnsupportedOperationException | IOException ignored) {
            // Windows: the user profile folder is already private.
        }
        Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
    }

    private static void copyBridgeJar() {
        Path source = ownJar();
        if (source == null) {
            return; // dev environment: classes are not in a jar
        }
        Path target = bridgeJar();
        try {
            if (Files.exists(target) && Files.size(target) == Files.size(source) && Files.mismatch(target, source) < 0) {
                return;
            }
            Path tmp = target.resolveSibling("flashback-mcp-bridge.jar.tmp");
            Files.copy(source, tmp, StandardCopyOption.REPLACE_EXISTING);
            Files.move(tmp, target, StandardCopyOption.REPLACE_EXISTING);
        } catch (IOException e) {
            // On Windows a running bridge keeps the old jar locked; it still works.
            FlashbackMcpMod.LOGGER.info("Bridge jar not updated ({}); the existing copy keeps working", e.toString());
        }
    }

    /** This mod's jar file, or null when running from class directories. */
    public static Path ownJar() {
        return FabricLoader.getInstance().getModContainer("flashback-mcp").map(ModContainer::getOrigin)
            .flatMap(origin -> {
                try {
                    return origin.getPaths().stream().filter(p -> p.toString().endsWith(".jar")).findFirst();
                } catch (Exception e) {
                    return java.util.Optional.empty();
                }
            }).orElse(null);
    }

    private static void writeTools(JsonArray tools) throws IOException {
        JsonArray full = new JsonArray();
        full.add(Docs.guideToolDefinition());
        full.addAll(tools);
        Files.writeString(dir().resolve("tools-full.json"), full.toString(), StandardCharsets.UTF_8);
        Files.writeString(dir().resolve("tools-core.json"), ToolProfiles.filter(full, ToolProfiles.CORE).toString(), StandardCharsets.UTF_8);
    }

    private static void writeSkill() throws IOException {
        Path target = dir().resolve("skill").resolve(SKILL);
        copySkillTo(target);
    }

    /** Copies the bundled skill files into a folder (overwrites our files only). */
    static void copySkillTo(Path target) throws IOException {
        Files.createDirectories(target.resolve("references"));
        for (Docs.Doc doc : Docs.DOCS) {
            String relative = doc.path().substring((SKILL + "/").length());
            try (InputStream in = LocalSetup.class.getResourceAsStream("/flashback-mcp/docs/" + doc.path())) {
                if (in != null) {
                    Files.copy(in, target.resolve(relative), StandardCopyOption.REPLACE_EXISTING);
                }
            }
        }
    }

    // ------------------------------------------------------------------ Claude Code skill

    public static Path claudeSkillDir() {
        return Path.of(System.getProperty("user.home"), ".claude", "skills", SKILL);
    }

    /** Installs or updates the skill for Claude Code. Returns a message for the user. */
    public static String installClaudeSkill() {
        Path target = claudeSkillDir();
        try {
            if (Files.isSymbolicLink(target)) {
                return "Skill folder is a symlink (" + target + "): left alone";
            }
            Path skillFile = target.resolve("SKILL.md");
            if (Files.exists(skillFile) && !Files.readString(skillFile).contains("name: " + SKILL)) {
                return "A different skill already uses " + target + ": not overwritten";
            }
            copySkillTo(target);
            return "Installed the flashback-director skill in " + target + " (start a new Claude Code session)";
        } catch (IOException e) {
            return "Could not install the skill: " + e.getMessage();
        }
    }

    // ------------------------------------------------------------------ running AI CLIs

    /**
     * Finds an executable (e.g. "claude") on PATH or in the usual npm/Homebrew folders. Minecraft
     * launchers often start the game with a reduced PATH, hence the extra folders.
     */
    public static Path findExecutable(String name) {
        boolean windows = System.getProperty("os.name", "").toLowerCase(Locale.ROOT).contains("win");
        List<String> names = windows ? List.of(name + ".cmd", name + ".exe", name + ".bat", name) : List.of(name);
        List<Path> dirs = new ArrayList<>();
        String pathEnv = System.getenv("PATH");
        if (pathEnv != null) {
            for (String part : pathEnv.split(java.io.File.pathSeparator)) {
                if (!part.isBlank()) {
                    dirs.add(Path.of(part.trim()));
                }
            }
        }
        String home = System.getProperty("user.home");
        if (windows) {
            String appData = System.getenv("APPDATA");
            if (appData != null) {
                dirs.add(Path.of(appData, "npm"));
            }
            dirs.add(Path.of(home, ".local", "bin"));
        } else {
            for (String d : Arrays.asList(home + "/.local/bin", home + "/.npm-global/bin", home + "/.claude/local",
                home + "/.bun/bin", home + "/.volta/bin", "/usr/local/bin", "/opt/homebrew/bin", "/usr/bin")) {
                dirs.add(Path.of(d));
            }
            // nvm installs: ~/.nvm/versions/node/<v>/bin
            Path nvm = Path.of(home, ".nvm", "versions", "node");
            if (Files.isDirectory(nvm)) {
                try (var versions = Files.list(nvm)) {
                    versions.forEach(v -> dirs.add(v.resolve("bin")));
                } catch (IOException ignored) {
                }
            }
        }
        for (Path dir : dirs) {
            for (String n : names) {
                Path candidate = dir.resolve(n);
                if (Files.isRegularFile(candidate) && (windows || Files.isExecutable(candidate))) {
                    return candidate;
                }
            }
        }
        return null;
    }

    public record RunResult(int exitCode, String output) {
        public boolean ok() {
            return this.exitCode == 0;
        }
    }

    /** Runs argv (argv[0] resolved with {@link #findExecutable}) in the background. */
    public static CompletableFuture<RunResult> run(List<String> argv) {
        return CompletableFuture.supplyAsync(() -> {
            Path exe = findExecutable(argv.get(0));
            if (exe == null) {
                return new RunResult(-1, argv.get(0) + " was not found on this computer");
            }
            List<String> command = new ArrayList<>(argv);
            command.set(0, exe.toString());
            boolean windows = System.getProperty("os.name", "").toLowerCase(Locale.ROOT).contains("win");
            if (windows && (exe.toString().endsWith(".cmd") || exe.toString().endsWith(".bat"))) {
                command.addAll(0, List.of("cmd.exe", "/c"));
            }
            try {
                ProcessBuilder builder = new ProcessBuilder(command).redirectErrorStream(true);
                // Make node-based CLIs findable for their own child processes too.
                String path = builder.environment().getOrDefault("PATH", "");
                builder.environment().put("PATH", exe.getParent() + java.io.File.pathSeparator + path);
                Process process = builder.start();
                process.getOutputStream().close();
                byte[] output = process.getInputStream().readAllBytes();
                if (!process.waitFor(60, TimeUnit.SECONDS)) {
                    process.destroyForcibly();
                    return new RunResult(-1, "Timed out");
                }
                return new RunResult(process.exitValue(), new String(output, StandardCharsets.UTF_8).trim());
            } catch (Exception e) {
                return new RunResult(-1, e.toString());
            }
        });
    }

    /**
     * Registers flashback-mcp in Claude Code (replacing an older "flashback" entry if needed) and
     * installs the skill.
     */
    public static CompletableFuture<String> connectClaudeCode(AgentConfigs.AgentConfig config) {
        return run(config.runArgv()).thenCompose(first -> {
            if (first.ok()) {
                return CompletableFuture.completedFuture(first);
            }
            if (first.output().toLowerCase(Locale.ROOT).contains("already exists")) {
                return run(List.of("claude", "mcp", "remove", "--scope", "user", AgentConfigs.SERVER_NAME))
                    .thenCompose(removed -> run(config.runArgv()));
            }
            return CompletableFuture.completedFuture(first);
        }).thenApply(result -> result.ok()
            ? "Claude Code is set up (" + firstLine(result.output()) + "). " + installClaudeSkill()
            : "Claude Code setup failed: " + firstLine(result.output()));
    }

    /** Generic "run for me" for other CLIs (Codex). */
    public static CompletableFuture<String> runSetup(AgentConfigs.AgentConfig config) {
        if (config.id().equals("claude-code")) {
            return connectClaudeCode(config);
        }
        return run(config.runArgv()).thenApply(result -> result.ok()
            ? config.name() + " is set up. " + firstLine(result.output())
            : config.name() + " setup failed: " + firstLine(result.output()));
    }

    private static String firstLine(String text) {
        if (text == null || text.isBlank()) {
            return "no output";
        }
        String line = text.strip().lines().reduce((a, b) -> b).orElse("");
        return line.length() > 200 ? line.substring(0, 197) + "..." : line;
    }
}
