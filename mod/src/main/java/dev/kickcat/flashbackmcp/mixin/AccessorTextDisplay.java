package dev.kickcat.flashbackmcp.mixin;

import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.Display;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Invoker;

/** Reads the text of text-display entities (server holograms) for scan_area. */
@Mixin(Display.TextDisplay.class)
public interface AccessorTextDisplay {

    @Invoker("getText")
    Component fmcp$getText();
}
