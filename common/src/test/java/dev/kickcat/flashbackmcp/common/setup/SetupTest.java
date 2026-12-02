package dev.kickcat.flashbackmcp.common.setup;

import com.google.gson.JsonParser;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class SetupTest {

    private static final AgentConfigs.Paths WIN = new AgentConfigs.Paths(
        "C:\\Users\\Ann Lee\\AppData\\Roaming\\.minecraft\\runtime\\java.exe",
        "C:\\Users\\Ann Lee\\.flashback-mcp\\flashback-mcp-bridge.jar", "full",
        "http://127.0.0.1:8765/mcp", "secret123token", "Windows 11");
    private static final AgentConfigs.Paths MAC = new AgentConfigs.Paths(
        "/Users/ann/Library/Application Support/minecraft/runtime/bin/java",
        "/Users/ann/.flashback-mcp/flashback-mcp-bridge.jar", "core",
        "http://127.0.0.1:8765/mcp", "secret123token", "Mac OS X");

    @Test
    void jsonConfigsParseAndKeepTokenOut() {
        for (AgentConfigs.Paths p : List.of(WIN, MAC)) {
            for (AgentConfigs.AgentConfig c : AgentConfigs.all(p)) {
                if (!c.id().equals("http")) {
                    assertFalse(c.content().contains("secret123token"), c.id() + " must not contain the token");
                }
                String content = c.content();
                if (content.startsWith("{")) {
                    String json = content.contains("\n\n") ? content.substring(0, content.indexOf("\n\n")) : content;
                    JsonParser.parseString(json); // throws if invalid
                }
            }
        }
    }

    @Test
    void windowsPathsAreEscaped() {
        String cursor = AgentConfigs.byId(WIN, "cursor").content();
        var args = JsonParser.parseString(cursor).getAsJsonObject().getAsJsonObject("mcpServers").getAsJsonObject("flashback");
        assertEquals(WIN.java(), args.get("command").getAsString());
        assertEquals(WIN.bridgeJar(), args.getAsJsonArray("args").get(1).getAsString());
        String codex = AgentConfigs.byId(WIN, "codex").content();
        assertTrue(codex.contains("command = 'C:\\Users\\Ann Lee"), codex);
        assertTrue(AgentConfigs.byId(WIN, "claude-code").content().contains("\"C:\\Users\\Ann Lee\\AppData"));
    }

    @Test
    void coreProfileAddsBridgeFlagAndRunArgv() {
        AgentConfigs.AgentConfig claude = AgentConfigs.byId(MAC, "claude-code");
        assertEquals(List.of("claude", "mcp", "add", "--scope", "user", "flashback", "--", MAC.java(), "-jar", MAC.bridgeJar(),
            "--stdio", "--profile", "core"), claude.runArgv());
        assertTrue(claude.content().contains("'/Users/ann/Library/Application Support/minecraft/runtime/bin/java'"));
        assertTrue(AgentConfigs.byId(MAC, "http").content().contains("/mcp?profile=core"));
        assertTrue(AgentConfigs.byId(MAC, "claude-desktop").where().contains("Library/Application Support/Claude"));
    }

    @Test
    void agentSetupDocHasEveryClientButNoToken() {
        String doc = AgentSetupDoc.render(WIN, "C:\\Users\\Ann Lee\\.flashback-mcp\\connection.json", "0.2.0");
        assertTrue(doc.contains("## Claude Code") && doc.contains("## Zed") && doc.contains("## OpenAI Codex"));
        assertFalse(doc.contains("secret123token"));
    }

    @Test
    void remoteLinks() {
        RemoteLink link = RemoteLink.parse("  fmcp://198.51.100.2:8766#abcdef0123456789  ");
        assertEquals("http://198.51.100.2:8766", link.relayUrl());
        assertEquals("abcdef0123456789", link.token());
        assertEquals("https://relay.example.com", RemoteLink.parse("fmcps://relay.example.com/#abcdef0123456789").relayUrl());
        assertEquals("fmcp://1.2.3.4:8766#tok12345678", RemoteLink.format("http://1.2.3.4:8766", "tok12345678"));
        assertThrows(IllegalArgumentException.class, () -> RemoteLink.parse("fmcp://host:8766"));
        assertThrows(IllegalArgumentException.class, () -> RemoteLink.parse("ftp://host#abcdef0123456789"));
        assertThrows(IllegalArgumentException.class, () -> RemoteLink.parse("fmcp://host#short"));
    }
}
