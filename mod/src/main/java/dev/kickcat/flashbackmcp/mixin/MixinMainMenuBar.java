package dev.kickcat.flashbackmcp.mixin;

import com.moulberry.flashback.editor.ui.windows.MainMenuBar;
import dev.kickcat.flashbackmcp.ui.ClaudeLogWindow;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Adds a "Claude Log" item next to Player List / Movement / Render Filter / Keybinds. */
@Mixin(value = MainMenuBar.class, remap = false)
public class MixinMainMenuBar {

    @Inject(method = "renderInner",
        at = @At(value = "INVOKE", target = "Limgui/moulberry90/ImGui;separator()V", ordinal = 2, shift = At.Shift.BEFORE),
        require = 0)
    private static void flashbackMcp$addMenuItem(CallbackInfo ci) {
        ClaudeLogWindow.renderMenuItem();
    }
}
