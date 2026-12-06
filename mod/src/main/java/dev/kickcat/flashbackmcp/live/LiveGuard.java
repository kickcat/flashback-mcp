package dev.kickcat.flashbackmcp.live;

import dev.kickcat.flashbackmcp.FlashbackMcpMod;
import dev.kickcat.flashbackmcp.config.ModConfig;
import dev.kickcat.flashbackmcp.flashback.FB;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ServerData;

import java.util.Locale;

/**
 * Who may do what in a live world. Reading the world is always allowed (it never sends anything to
 * the server). Moving the player is allowed in singleplayer and on servers the user added with
 * /fmcp allow. Server commands need a separate opt-in and a per-command allowlist.
 */
public final class LiveGuard {

    public static final String SINGLEPLAYER = "singleplayer";

    private LiveGuard() {
    }

    /** "singleplayer", "host" or "host:port"; null when not in a world. */
    public static String serverKey() {
        Minecraft mc = Minecraft.getInstance();
        if (mc.level == null) {
            return null;
        }
        if (mc.hasSingleplayerServer()) {
            return SINGLEPLAYER;
        }
        ServerData data = mc.getCurrentServer();
        if (data == null || data.ip == null) {
            return "unknown server";
        }
        return normalize(data.ip);
    }

    public static String normalize(String address) {
        String key = address.trim().toLowerCase(Locale.ROOT);
        if (key.endsWith(":25565")) {
            key = key.substring(0, key.length() - 6);
        }
        if (key.endsWith(".")) {
            key = key.substring(0, key.length() - 1);
        }
        return key;
    }

    /** Display name of the current server (from the server list), or the key. */
    public static String serverName() {
        ServerData data = Minecraft.getInstance().getCurrentServer();
        return data != null && data.name != null && !data.name.isBlank() ? data.name : serverKey();
    }

    public static boolean autoMoveAllowed() {
        String key = serverKey();
        return key != null && (key.equals(SINGLEPLAYER) || FlashbackMcpMod.config().scriptServers.contains(key));
    }

    /** Null when the script may move the player here, else why not (with how to allow it). */
    public static String autoMoveRefusal() {
        if (FB.inReplay()) {
            return "Scripts run in a live world, not inside a replay. Close the replay and join the world or server first.";
        }
        String key = serverKey();
        if (key == null || Minecraft.getInstance().player == null) {
            return "Not in a world. The user must join a world or server first.";
        }
        if (autoMoveAllowed()) {
            return null;
        }
        return "Auto mode (the AI moves the player) is not allowed on " + key + ". Only the user can allow it: they type "
            + "/fmcp allow in Minecraft chat (many servers forbid automated movement; the user should check the rules). "
            + "Until then use mode \"guide\": the user walks and the screen shows where to go.";
    }

    /** Null when the command may be sent, else why not. */
    public static String commandRefusal(String command) {
        ModConfig config = FlashbackMcpMod.config();
        String name = command.trim().split("\\s+")[0].toLowerCase(Locale.ROOT);
        if (name.startsWith("/")) {
            name = name.substring(1);
        }
        if (!config.scriptCommands) {
            return "Scripts may not send commands. The user can turn this on with /fmcp commands on (then only allowed commands: "
                + String.join(", ", config.scriptAllowedCommands) + ").";
        }
        if (!config.scriptAllowedCommands.contains(name)) {
            return "The command '" + name + "' is not on the user's allowlist (" + String.join(", ", config.scriptAllowedCommands)
                + "). The user can add it with /fmcp commands add " + name + ".";
        }
        return null;
    }
}
