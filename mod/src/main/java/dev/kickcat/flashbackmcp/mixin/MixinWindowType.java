package dev.kickcat.flashbackmcp.mixin;

import com.moulberry.flashback.editor.ui.windows.WindowType;
import dev.kickcat.flashbackmcp.ui.ClaudeLogWindow;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Renders the Claude Log window alongside Flashback's own editor windows. */
@Mixin(value = WindowType.class, remap = false)
public class MixinWindowType {

    @Inject(method = "renderAll", at = @At("TAIL"), require = 0)
    private static void flashbackMcp$renderClaudeLog(CallbackInfo ci) {
        ClaudeLogWindow.render();
    }
}
