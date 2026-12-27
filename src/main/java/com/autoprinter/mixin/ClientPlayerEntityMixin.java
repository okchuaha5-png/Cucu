package com.autoprinter.mixin;

import com.autoprinter.PrinterEngine;
import net.minecraft.client.network.ClientPlayerEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(ClientPlayerEntity.class)
public class ClientPlayerEntityMixin {
    @Unique
    private float autoprinter$savedYaw;
    @Unique
    private float autoprinter$savedPitch;
    @Unique
    private boolean autoprinter$swapped;

    @Inject(method = "sendMovementPackets", at = @At("HEAD"))
    private void autoprinter$beforeSendMovement(CallbackInfo ci) {
        ClientPlayerEntity self = (ClientPlayerEntity) (Object) this;
        if (PrinterEngine.onBeforeSendMovement(self)) {
            this.autoprinter$savedYaw = self.getYaw();
            this.autoprinter$savedPitch = self.getPitch();
            self.setYaw(PrinterEngine.getSilentYaw());
            self.setPitch(PrinterEngine.getSilentPitch());
            this.autoprinter$swapped = true;
        } else {
            this.autoprinter$swapped = false;
        }
        PrinterEngine.recordServerRotation(self.getYaw(), self.getPitch());
    }

    @Inject(method = "sendMovementPackets", at = @At("RETURN"))
    private void autoprinter$afterSendMovement(CallbackInfo ci) {
        if (this.autoprinter$swapped) {
            ClientPlayerEntity self = (ClientPlayerEntity) (Object) this;
            self.setYaw(this.autoprinter$savedYaw);
            self.setPitch(this.autoprinter$savedPitch);
            this.autoprinter$swapped = false;
        }
    }
}
