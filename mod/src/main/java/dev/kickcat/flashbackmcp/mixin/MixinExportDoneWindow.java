package dev.kickcat.flashbackmcp.mixin;

import com.moulberry.flashback.editor.ui.windows.ExportDoneWindow;
import dev.kickcat.flashbackmcp.capture.FrameCapture;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Claude's preview captures should not pop up Flashback's "export finished" window. */
@Mixin(value = ExportDoneWindow.class, remap = false)
public class MixinExportDoneWindow {

    @Inject(method = "addFinishedExportEntry", at = @At("HEAD"), cancellable = true, require = 0)
    private static void flashbackMcp$skipOurCaptures(ExportDoneWindow.FinishedExportEntry entry, CallbackInfo ci) {
        if (FrameCapture.isCapturing()) {
            FrameCapture.discardThumbnail(entry);
            ci.cancel();
        }
    }
}
