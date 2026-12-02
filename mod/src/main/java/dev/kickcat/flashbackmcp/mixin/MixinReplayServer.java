package dev.kickcat.flashbackmcp.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.moulberry.flashback.playback.ReplayServer;
import dev.kickcat.flashbackmcp.scan.PacketTap;
import dev.kickcat.flashbackmcp.scan.PositionSampler;
import dev.kickcat.flashbackmcp.scan.ReplayTicks;
import net.minecraft.network.PacketListener;
import net.minecraft.network.protocol.Packet;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Lets a running scan see each replay packet and each replay tick (replay server thread). */
@Mixin(value = ReplayServer.class, remap = false)
public abstract class MixinReplayServer {

    @WrapOperation(method = "handleGamePacket",
        at = @At(value = "INVOKE", target = "Lnet/minecraft/network/protocol/Packet;handle(Lnet/minecraft/network/PacketListener;)V"),
        require = 0)
    private void flashbackMcp$tapPacket(Packet<?> packet, PacketListener listener, Operation<Void> original) {
        if (PacketTap.isActive()) {
            ReplayServer server = (ReplayServer) (Object) this;
            PacketTap.onPacket(server, ReplayTicks.current(server), packet);
        }
        original.call(packet, listener);
    }

    @Inject(method = "handleNextTick", at = @At("TAIL"), require = 0)
    private void flashbackMcp$afterTick(CallbackInfo ci) {
        ReplayServer server = (ReplayServer) (Object) this;
        PositionSampler.onTick(server, ReplayTicks.current(server));
    }
}
