package dev.kickcat.flashbackmcp.live;

import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.context.CommandContext;
import dev.kickcat.flashbackmcp.FlashbackMcpMod;
import dev.kickcat.flashbackmcp.config.ModConfig;
import net.fabricmc.fabric.api.client.command.v2.FabricClientCommandSource;
import net.minecraft.network.chat.Component;

import java.util.Locale;

import static net.fabricmc.fabric.api.client.command.v2.ClientCommands.argument;
import static net.fabricmc.fabric.api.client.command.v2.ClientCommands.literal;

/**
 * /fmcp: the user's controls for AI scripts in live worlds. These are client-side commands (never
 * sent to the server). Permissions can only be granted here or in the AI Log settings, never by the AI.
 */
public final class LiveCommands {

    private LiveCommands() {
    }

    public static void register(CommandDispatcher<FabricClientCommandSource> dispatcher) {
        dispatcher.register(literal("fmcp")
            .executes(LiveCommands::status)
            .then(literal("status").executes(LiveCommands::status))
            .then(literal("stop").executes(c -> {
                boolean stopped = ScriptRunner.stop("stopped by the user (/fmcp stop)");
                reply(c, stopped ? "Stopping the AI script." : "No AI script is running.");
                return 1;
            }))
            .then(literal("allow")
                .executes(c -> {
                    String key = LiveGuard.serverKey();
                    if (key == null) {
                        reply(c, "Join a world or server first.");
                        return 0;
                    }
                    if (LiveGuard.autoMoveAllowed()) {
                        reply(c, "AI scripts may already move your player on " + key + ".");
                        return 1;
                    }
                    reply(c, "This lets AI scripts walk your player on " + key + " (keys are pressed for you, like a player). "
                        + "Many servers forbid automated movement and may kick or ban for it: check this server's rules. "
                        + "Guide mode (you walk, the screen shows where) is always allowed. To allow it, type: /fmcp allow confirm");
                    return 1;
                })
                .then(literal("confirm").executes(c -> {
                    String key = LiveGuard.serverKey();
                    if (key == null || key.equals(LiveGuard.SINGLEPLAYER)) {
                        reply(c, key == null ? "Join a world or server first." : "Singleplayer is always allowed.");
                        return 0;
                    }
                    ModConfig config = FlashbackMcpMod.config();
                    if (!config.scriptServers.contains(key)) {
                        config.scriptServers.add(key);
                        config.save();
                    }
                    reply(c, "AI scripts may now move your player on " + key + ". Undo with /fmcp deny.");
                    return 1;
                })))
            .then(literal("deny").executes(c -> {
                String key = LiveGuard.serverKey();
                ModConfig config = FlashbackMcpMod.config();
                if (key != null && config.scriptServers.remove(key)) {
                    config.save();
                    ScriptRunner.stop("the user removed permission (/fmcp deny)");
                    reply(c, "AI scripts may no longer move your player on " + key + ".");
                } else {
                    reply(c, "This server was not allowed. Allowed: " + list(config));
                }
                return 1;
            }))
            .then(literal("commands")
                .executes(LiveCommands::commandsStatus)
                .then(literal("on").executes(c -> {
                    FlashbackMcpMod.config().scriptCommands = true;
                    FlashbackMcpMod.config().save();
                    reply(c, "Scripts may send these commands: " + String.join(", ", FlashbackMcpMod.config().scriptAllowedCommands));
                    return 1;
                }))
                .then(literal("off").executes(c -> {
                    FlashbackMcpMod.config().scriptCommands = false;
                    FlashbackMcpMod.config().save();
                    reply(c, "Scripts may not send commands.");
                    return 1;
                }))
                .then(literal("add").then(argument("name", StringArgumentType.word()).executes(c -> {
                    String name = clean(StringArgumentType.getString(c, "name"));
                    ModConfig config = FlashbackMcpMod.config();
                    if (!config.scriptAllowedCommands.contains(name)) {
                        config.scriptAllowedCommands.add(name);
                        config.save();
                    }
                    return commandsStatus(c);
                })))
                .then(literal("remove").then(argument("name", StringArgumentType.word()).executes(c -> {
                    ModConfig config = FlashbackMcpMod.config();
                    config.scriptAllowedCommands.remove(clean(StringArgumentType.getString(c, "name")));
                    config.save();
                    return commandsStatus(c);
                })))));
    }

    private static int status(CommandContext<FabricClientCommandSource> c) {
        String key = LiveGuard.serverKey();
        ScriptRunner r = ScriptRunner.current();
        reply(c, "Here: " + (key == null ? "not in a world" : key) + " | AI may move the player: "
            + (LiveGuard.autoMoveAllowed() ? "yes" : "no (/fmcp allow)") + " | script: "
            + (r == null ? "none" : r.name + " (" + r.state.name().toLowerCase(Locale.ROOT) + ")")
            + " | commands: " + (FlashbackMcpMod.config().scriptCommands ? "on" : "off"));
        reply(c, "/fmcp stop, /fmcp allow, /fmcp deny, /fmcp commands on|off|add <name>|remove <name>");
        return 1;
    }

    private static int commandsStatus(CommandContext<FabricClientCommandSource> c) {
        ModConfig config = FlashbackMcpMod.config();
        reply(c, "Script commands are " + (config.scriptCommands ? "ON" : "OFF") + "; allowed: "
            + (config.scriptAllowedCommands.isEmpty() ? "(none)" : String.join(", ", config.scriptAllowedCommands)));
        return 1;
    }

    private static String list(ModConfig config) {
        return config.scriptServers.isEmpty() ? "(none besides singleplayer)" : String.join(", ", config.scriptServers);
    }

    private static String clean(String name) {
        String n = name.trim().toLowerCase(Locale.ROOT);
        return n.startsWith("/") ? n.substring(1) : n;
    }

    private static void reply(CommandContext<FabricClientCommandSource> c, String text) {
        c.getSource().sendFeedback(Component.literal("[flashback-mcp] " + text));
    }
}
