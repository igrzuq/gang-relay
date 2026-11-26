package dev.gangrelay.client.mixin;

import dev.gangrelay.client.GangRelayClient;
import net.minecraft.client.Minecraft;
import net.minecraft.world.entity.Entity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Marked enemies glow, but only while we have line of sight to them. */
@Mixin(Minecraft.class)
abstract class GlowMixin {
    @Inject(method = "shouldEntityAppearGlowing", at = @At("HEAD"), cancellable = true)
    private void gangRelay$glow(Entity e, CallbackInfoReturnable<Boolean> cir) {
        if (GangRelayClient.markColor(e) != -1) cir.setReturnValue(true);
    }
}
