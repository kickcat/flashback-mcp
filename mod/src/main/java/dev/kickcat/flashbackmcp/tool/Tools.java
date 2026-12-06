package dev.kickcat.flashbackmcp.tool;

import dev.kickcat.flashbackmcp.tool.impl.AnalysisTools;
import dev.kickcat.flashbackmcp.tool.impl.CaptureTools;
import dev.kickcat.flashbackmcp.tool.impl.EditTools;
import dev.kickcat.flashbackmcp.tool.impl.LiveTools;
import dev.kickcat.flashbackmcp.tool.impl.ReplayTools;
import dev.kickcat.flashbackmcp.tool.impl.VisualTools;

/** Registers every tool group. */
public final class Tools {

    private Tools() {
    }

    public static void registerAll(ToolRegistry registry) {
        ReplayTools.register(registry);
        EditTools.register(registry);
        VisualTools.register(registry);
        CaptureTools.register(registry);
        AnalysisTools.register(registry);
        LiveTools.register(registry);
    }
}
