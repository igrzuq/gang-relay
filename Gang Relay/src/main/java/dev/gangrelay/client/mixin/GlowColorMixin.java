package dev.gangrelay.client.mixin;

import dev.gangrelay.client.GangRelayClient;
import net.minecraft.world.entity.Entity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Outline colour = colour of the party member who marked them. */
@Mixin(Entity.class)
abstract class GlowColorMixin {
    @Inject(method = "getTeamColor", at = @At("HEAD"), cancellable = true)
    private void gangRelay$color(CallbackInfoReturnable<Integer> cir) {
        int c = GangRelayClient.markColor((Entity) (Object) this);
        if (c != -1) cir.setReturnValue(c);
    }
}
