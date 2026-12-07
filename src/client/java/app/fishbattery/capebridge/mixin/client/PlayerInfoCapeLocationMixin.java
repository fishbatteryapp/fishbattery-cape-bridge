package app.fishbattery.capebridge.mixin.client;

import app.fishbattery.capebridge.LauncherCapeRuntime;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Minecraft 1.20 and 1.20.1: the cape comes from {@code PlayerInfo#getCapeLocation}, which returns
 * the texture's ResourceLocation. From 1.20.2 the cape is part of {@code PlayerInfo#getSkin}
 * instead (see PlayerInfoSkinMixin), and this method no longer exists, so nothing is applied there.
 */
@Mixin(targets = "net.minecraft.client.multiplayer.PlayerInfo")
abstract class PlayerInfoCapeLocationMixin {
  @Inject(method = "getCapeLocation", at = @At("HEAD"), cancellable = true, require = 0)
  private void fishbattery$replaceCapeLocation(CallbackInfoReturnable<Object> cir) {
    final Object texture = LauncherCapeRuntime.tryGetCapeTexture(this);
    if (texture != null) cir.setReturnValue(texture);
  }
}
