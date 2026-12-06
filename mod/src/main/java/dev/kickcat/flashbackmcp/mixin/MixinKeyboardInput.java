package dev.kickcat.flashbackmcp.mixin;

import dev.kickcat.flashbackmcp.live.ScriptRunner;
import net.minecraft.client.player.ClientInput;
import net.minecraft.client.player.KeyboardInput;
import net.minecraft.world.entity.player.Input;
import net.minecraft.world.phys.Vec2;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * While an AI script drives the player, replaces the keys read from the keyboard with the script's
 * keys. The game then moves the player exactly as if those keys were held, so the server sees a
 * normal player. If the user presses a movement key the script stops and the user has control.
 */
@Mixin(KeyboardInput.class)
public abstract class MixinKeyboardInput extends ClientInput {

    @Inject(method = "tick", at = @At("TAIL"))
    private void fmcp$scriptInput(CallbackInfo ci) {
        Input keys = ScriptRunner.overrideInput(this.keyPresses);
        if (keys != null) {
            this.keyPresses = keys;
            this.moveVector = new Vec2(impulse(keys.left(), keys.right()), impulse(keys.forward(), keys.backward())).normalized();
        }
    }

    private static float impulse(boolean positive, boolean negative) {
        return positive == negative ? 0 : positive ? 1 : -1;
    }
}
