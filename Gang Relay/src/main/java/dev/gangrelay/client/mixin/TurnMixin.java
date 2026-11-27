package dev.gangrelay.client.mixin;

import dev.gangrelay.client.GangRelayClient;
import net.minecraft.client.Minecraft;
import net.minecraft.world.entity.Entity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * While the ping wheel is held, mouse movement moves the wheel's selector instead of the camera.
 * No screen is opened, so movement keys (WASD, sprint, jump) keep working.
 */
@Mixin(Entity.class)
abstract class TurnMixin {
    @Inject(method = "turn", at = @At("HEAD"), cancellable = true)
    private void gangRelay$wheelSteer(double yRot, double xRot, CallbackInfo ci) {
        if (GangRelayClient.wheelOpen && (Object) this == Minecraft.getInstance().player) {
            GangRelayClient.steerWheel(yRot * 0.15, xRot * 0.15); // same scale vanilla uses for degrees
            ci.cancel();
        }
    }
}
