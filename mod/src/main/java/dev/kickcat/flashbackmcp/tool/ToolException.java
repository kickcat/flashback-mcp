package dev.kickcat.flashbackmcp.tool;

/** A tool failure with a message meant for the model (becomes an isError result). */
public class ToolException extends RuntimeException {
    public ToolException(String message) {
        super(message);
    }
}
