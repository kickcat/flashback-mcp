# Setup and connection help

Use this when the user asks how to install or connect, says the AI can't see the game, or a tool returns `game offline`. **Do the checks yourself** when you have a shell on the machine involved, instead of only describing them.

## Two ways to connect

**Local (the default, the usual case).** The AI client runs on the same computer as Minecraft.

```
AI client --stdio--> java -jar ~/.flashback-mcp/flashback-mcp-bridge.jar --stdio --HTTP 127.0.0.1:8765--> game
```

- The mod opens a local MCP endpoint (`127.0.0.1:8765/mcp`, token required) as soon as Minecraft starts.
- It writes `~/.flashback-mcp/` (on Windows: `C:\Users\<name>\.flashback-mcp\`), containing:

  | File | What it is |
  |---|---|
  | `connection.json` | URL and token (private) |
  | `flashback-mcp-bridge.jar` | the stdio bridge, a stable copy of the mod jar |
  | `AGENT_SETUP.md` | exact configs for every AI client, with this computer's paths |
  | `tools-full.json` / `tools-core.json` | cached tool lists |
  | `skill/flashback-director/` | this skill |

- The bridge reads the token from `connection.json`, so AI client configs contain no secret. While the game is closed, the bridge still starts and lists tools, and calls answer `game offline`.

**Remote relay (advanced).** The AI runs on another machine, e.g. a VPS.

```
AI client --MCP--> relay 127.0.0.1:8765 (server)  <--HTTP long-poll--  game (connects OUT to server:8766)
```

The game only makes outgoing connections, so no port forwarding is needed at home. The server must accept TCP 8766.

## Local setup (what to do)

1. **Prerequisites:** Minecraft 26.2, Fabric Loader 0.19.3+, Fabric API, Flashback 0.43.x, and `flashback-mcp-<version>.jar` in `mods` (from https://github.com/kickcat/flashback-mcp/releases). Iris is optional.
2. The user starts Minecraft once. Check that `~/.flashback-mcp/connection.json` exists. If it doesn't, the mod isn't loaded: check `logs/latest.log` for `flashback-mcp`.
3. **Read `~/.flashback-mcp/AGENT_SETUP.md`** and apply the section for the user's AI client:
   - **Claude Code:** `claude mcp add --scope user flashback -- "<java>" -jar "<home>/.flashback-mcp/flashback-mcp-bridge.jar" --stdio`. Use the exact java path from `connection.json` (`"java"`). Then copy `~/.flashback-mcp/skill/flashback-director` to `~/.claude/skills/`.
   - **Codex:** `codex mcp add flashback -- "<java>" -jar "<bridge>" --stdio`
   - **JSON clients:** merge into their file, backing it up first and keeping the existing entries. These are Claude Desktop, Gemini CLI, Cursor, VS Code, Windsurf, Zed, opencode and LM Studio.
4. The client usually needs a restart or a new session. Then call `get_status`.

**The in-game way** needs no files: in a replay open **AI Log → Connect AI**, pick the app, then press **Copy** (or **Run for me** for Claude Code / Codex). **Copy setup prompt** gives a sentence the user can paste into any agent.

**Quick bridge self-test** without any client: `"<java>" -jar ~/.flashback-mcp/flashback-mcp-bridge.jar` prints whether the connection file exists.

## Remote relay setup

On the server:
- Run the relay with `java -jar flashback-mcp-relay.jar`. The first start creates `~/.config/flashback-mcp-relay/config.json` with a random token.
- Allow TCP 8766 in the firewall (ufw or the cloud provider's).
- Print the one-paste link with `java -jar flashback-mcp-relay.jar --print-connect-string [--host <ip-or-domain>]`, which gives `fmcp://host:8766#token`.
- Register it in the AI client: `claude mcp add --scope user --transport http flashback http://127.0.0.1:8765/mcp --header "Authorization: Bearer <token>"`.

In the game: **AI Log → Connect AI → On another machine**, then **Paste** and **Connect**. Green means connected.

Server checks:

| Need | Command |
|---|---|
| Relay running? | `systemctl is-active flashback-mcp-relay` (if installed as a service) |
| Connection events | `journalctl -u flashback-mcp-relay -n 30 --no-pager` shows `game connected`, `game disconnected`, `rejected ... wrong token` |
| Port listening | `ss -ltn \| grep 8766` |
| Is the game online? | the `relay_status` tool (works while the game is off) |

## Diagnosing "game offline" or no tools

| Symptom | Meaning | Fix |
|---|---|---|
| No `~/.flashback-mcp/connection.json` | mod never started in local mode | check that the mod is installed, Minecraft is 26.2, and Fabric API and Flashback are present. Check mode in AI Log → Connect AI |
| File exists, `game offline` | Minecraft closed, or a crash left an old file | start Minecraft. The file is rewritten at every start |
| `rejected the token` | file and game disagree | restart Minecraft (it rewrites the file) |
| AI Log says "Could not open the local MCP endpoint on port 8765" | port taken (a second Minecraft, or another app) | change the port in AI Log → Settings → Advanced. stdio setups follow automatically |
| Client lists no tools | client not restarted, or config not merged | restart the client; check the JSON is valid and that the `java` path exists |
| Tools appear but captures fail | game is fullscreen, or no replay is open | leave fullscreen (F11); `open_replay` |
| Remote: `token rejected` / reconnecting | wrong link or port blocked | print the connect string again, check the firewall, look at `journalctl` |
| Game freezes or can't be restored while the AI works (slow PC) | every capture renders through Flashback's exporter, which pauses the game | AI Log → Settings → **Low-end PC mode**. Lower render distance (6–8), give Minecraft 3–4 GB, close the browser, don't minimize the game while the AI works |
| Too many tools for the client (Cursor, small local models) | tool limits | AI Log → Settings → Tools offered → **Core**, or add `--profile core` to the bridge args |

If the computer running Minecraft is off: say so in one line and stop.

## Security notes (tell the user when relevant)

- The local endpoint listens on 127.0.0.1 only and needs the token. It refuses browser origins and foreign Host headers, so websites can't drive the game.
- `connection.json` holds the token. Don't paste it into chats or screenshots. Make a new token with AI Log → Settings → Advanced → New token. stdio setups pick it up automatically.
- The remote relay link is plain HTTP plus a token unless it is put behind HTTPS (e.g. a Cloudflare tunnel or nginx), then `fmcps://`. Anyone with the token can drive the game.
- **Never write a real token into files that get shared or committed.**
