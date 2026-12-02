package dev.kickcat.flashbackmcp.common.relay;

/**
 * HTTP long-poll protocol between the mod (in the game, at home) and the relay (on the VPS).
 * The game always connects out, so nothing has to be opened on the home network.
 *
 * <pre>
 * POST /game/hello   {client:{...}, tools:[...], instructions}  -> {session}
 * GET  /game/poll?session=S   -> 200 {id, name, arguments} | 204 (nothing within ~25s) | 409 (unknown session: hello again)
 * POST /game/result?session=S {id, result}
 * POST /game/cache?session=S  {key, value}
 * POST /game/bye?session=S
 * </pre>
 * Every request carries "Authorization: Bearer &lt;token&gt;".
 */
public final class RelayProtocol {

    public static final String HELLO = "/game/hello";
    public static final String POLL = "/game/poll";
    public static final String RESULT = "/game/result";
    public static final String CACHE = "/game/cache";
    public static final String BYE = "/game/bye";

    /** How long the relay holds a poll open before answering 204. */
    public static final long POLL_HOLD_MILLIS = 25_000;

    /** The game counts as offline when it has not polled for this long. */
    public static final long OFFLINE_AFTER_MILLIS = 40_000;

    public static final int DEFAULT_MCP_PORT = 8765;
    public static final int DEFAULT_GAME_PORT = 8766;

    private RelayProtocol() {
    }
}
