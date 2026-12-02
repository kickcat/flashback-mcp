package dev.kickcat.flashbackmcp.common.setup;

import java.util.List;

/** Text of ~/.flashback-mcp/AGENT_SETUP.md: step-by-step setup any AI agent can follow. */
public final class AgentSetupDoc {

    private AgentSetupDoc() {
    }

    public static String render(AgentConfigs.Paths p, String connectionFile, String modVersion) {
        StringBuilder sb = new StringBuilder();
        sb.append("# flashback-mcp: setup for AI agents\n\n");
        sb.append("Written by the flashback-mcp mod ").append(modVersion).append(". It is regenerated every time Minecraft starts.\n\n");
        sb.append("""
            You are setting up an MCP server that lets an AI work as an assistant editor in **Flashback**,
            the Minecraft replay editor. It places camera keyframes, markers, in/out points and scenes;
            the user reviews and exports by hand. The AI never exports.

            ## Facts

            """);
        sb.append("- Server name to use: `").append(AgentConfigs.SERVER_NAME).append("`\n");
        sb.append("- Transport: **stdio** via the bridge: `").append(p.java()).append("` with args ")
            .append(AgentConfigs.jsonArray(p.bridgeArgs())).append("\n");
        sb.append("- The bridge reads the URL and token from `").append(connectionFile)
            .append("`. Never copy the token into configs or chat unless the user asks for the HTTP option.\n");
        sb.append("- Works only while Minecraft (with the mod) is running; otherwise tools answer `game offline`.\n");
        sb.append("- Test without any client: `").append(AgentConfigs.shell(List.of(p.java(), "-jar", p.bridgeJar()), p))
            .append("` prints whether the connection file exists.\n\n");
        sb.append("""
            ## Steps

            1. Find which AI client the user wants (ask if unclear). Configs for each are below.
            2. Prefer the client's own CLI (`claude mcp add`, `codex mcp add`) when it is installed; otherwise
               merge the JSON/TOML into the file shown, keeping existing entries (back the file up first).
            3. Restart or reload the client, then call the `get_status` tool. `game offline` means Minecraft is not running.
            4. Call `get_guide` (topic `guide`) before the first edit. Claude Code users can also install the
               `flashback-director` skill: copy the folder `skill/flashback-director` next to this file into `~/.claude/skills/`.

            """);
        for (AgentConfigs.AgentConfig c : AgentConfigs.all(p)) {
            if (c.id().equals("http")) {
                continue; // contains the token
            }
            sb.append("## ").append(c.name()).append("\n\n");
            sb.append("Where: ").append(c.where()).append("\n\n");
            sb.append("```\n").append(c.content()).append("\n```\n\n");
            if (c.notes() != null && !c.notes().isEmpty()) {
                sb.append(c.notes()).append("\n\n");
            }
        }
        sb.append("""
            ## HTTP instead of stdio

            The mod also serves Streamable HTTP at the `url` in the connection file, with
            `Authorization: Bearer <token>`. Only use it if the client cannot launch commands.
            Add `?profile=core` to the URL (or `--profile core` to the bridge) to offer ~20 essential tools
            instead of ~50, for clients with tool limits or small local models.
            """);
        return sb.toString();
    }
}
