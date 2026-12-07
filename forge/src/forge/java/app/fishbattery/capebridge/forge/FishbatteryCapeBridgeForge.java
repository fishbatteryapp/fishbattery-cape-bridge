package app.fishbattery.capebridge.forge;

import net.minecraftforge.fml.common.Mod;

/** Forge entry point. Everything the bridge does is in its mixins. */
@Mod("fishbattery_cape_bridge")
public final class FishbatteryCapeBridgeForge {
  public FishbatteryCapeBridgeForge() {
    System.out.println("[fishbattery_cape_bridge] Fishbattery cape bridge loaded (Forge)");
  }
}
