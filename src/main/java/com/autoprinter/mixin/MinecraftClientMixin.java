package com.autoprinter.mixin;

import com.autoprinter.PrinterEngine;
import net.minecraft.client.MinecraftClient;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(MinecraftClient.class)
public class MinecraftClientMixin {
    @Inject(method = "doItemUse", at = @At("HEAD"), cancellable = true)
    private void autoprinter$onDoItemUse(CallbackInfo ci) {
        MinecraftClient self = (MinecraftClient) (Object) this;
        if (PrinterEngine.onEasyPlaceUse(self)) {
            ci.cancel();
        }
    }
}
