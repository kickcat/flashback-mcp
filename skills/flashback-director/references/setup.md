# Setup and connection help

Use this when the user asks how to install or connect, says Claude can't see the game, or a tool returns `game offline`.

**Never write the token into any file in this repo** (it is public on GitHub). Read it from the relay config at the time you need it, and show it only to the user in chat.

## How the pieces connect

```
Claude Code (VPS) -> MCP 127.0.0.1:8765 -> relay (VPS) <- game on the user's PC connects OUT to VPS:8766
```

The PC only makes outgoing connections, so the user needs no port forwarding. The VPS must accept TCP 8766.

## What Claude can do on the VPS (do it, don't just describe it)

| Need | Command |
|---|---|
| Is the relay running? | `systemctl is-active flashback-mcp-relay` and `journalctl -u flashback-mcp-relay -n 30 --no-pager` |
| Restart it | `sudo systemctl restart flashback-mcp-relay` |
| Is the game port open locally? | `ss -ltn \| grep 8766` |
| Firewall | `sudo ufw status \| grep 8766` (allow with `sudo ufw allow 8766/tcp`) |
| Read the token | `python3 -c 'import json;print(json.load(open("/home/kickcat/.config/flashback-mcp-relay/config.json"))["token"])'` |
| Public IP | `curl -s -m 5 ifconfig.me` (the README lists the current one) |
| Is Claude Code wired to the relay? | `claude mcp list` (expects `flashback ... Connected`) |
| Add it if missing | `claude mcp add --scope user --transport http flashback http://127.0.0.1:8765/mcp --header "Authorization: Bearer <token>"` (then a new session is needed) |
| Is the game connected right now? | call `get_status`. `game offline` means no game is connected |

Tools added to Claude Code mid-session don't appear until a new session starts. Say so.

## What the user does on the PC

1. Minecraft 26.2 + Fabric Loader 0.19.3+. In `mods`: Fabric API, Flashback 0.43.x, and `flashback-mcp-<version>.jar` from https://github.com/kickcat/flashback-mcp/releases (Iris optional).
2. Start the game once, then close it, so the config file exists.
3. Put this in `.minecraft/config/flashback-mcp.json` (or the launcher instance folder), filling the real URL and token (generate this JSON for them):
   `{"mode":"relay","relayUrl":"http://<vps-ip>:8766","token":"<token>","captureWidth":960,"jpegQuality":0.82,"logWindowOpen":true}`
4. Start the game, open a replay, open **Claude Log** (menu bar, next to Keybinds). Green `Connected to relay` means ready.

Give the user the finished JSON with the real values filled in, ready to paste. Don't make them assemble it.

## Diagnosing "game offline"

Ask what the Claude Log window says, then:

| Claude Log says | Meaning | Fix |
|---|---|---|
| Nothing / window missing | mod not loaded | check the jar is in `mods`, Minecraft is 26.2, and Fabric API + Flashback are installed. Check `latest.log` for `flashback-mcp` |
| `token rejected` | wrong token | re-read the token on the VPS, update the JSON, restart the game |
| `cannot reach` / timeouts / reconnecting | network | check relay is active, port 8766 is listening and allowed in ufw, any cloud-provider firewall allows TCP 8766, and the URL has `http://` and the right IP |
| `Connected` but `game offline` on VPS | relay and game talk to different relays | compare the token and URL, and check `journalctl` |
| Connected, but tools error | no replay open, or fullscreen | `open_replay`, or leave fullscreen (F11) |
| Mode is `direct` | wrong mode | set `"mode":"relay"` |

The relay does not log game connections yet, so `journalctl` shows only start-up lines. Evidence of a connection is `get_status` working.

If the PC is off: say so in one line and stop.

## Security notes to give the user when relevant

- The link is plain HTTP protected by the token. Anyone with the token can drive the game, so it must not be shared or pasted into screenshots.
- To rotate it: edit `token` in the relay config, restart the service, update the game's JSON and the `claude mcp` header.
- HTTPS through Cloudflare or nginx is planned (PLAN.md, phase 5).
