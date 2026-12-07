package app.fishbattery.capebridge.mixin.client;

import app.fishbattery.capebridge.FpsRecorder;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

// One call per rendered frame, for FPS recording. require = 0: if a Minecraft version renames
// runTick, FPS recording is skipped instead of the game failing to start.
@Mixin(targets = "net.minecraft.client.Minecraft")
abstract class MinecraftFrameMixin {
  @Inject(method = "runTick", at = @At("HEAD"), require = 0)
  private void fishbattery$onFrame(boolean tick, CallbackInfo ci) {
    FpsRecorder.onFrame();
  }
}
