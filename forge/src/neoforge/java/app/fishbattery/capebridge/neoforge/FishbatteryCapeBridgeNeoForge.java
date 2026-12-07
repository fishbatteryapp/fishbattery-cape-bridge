package app.fishbattery.capebridge.neoforge;

import net.neoforged.fml.common.Mod;

/** NeoForge entry point. Everything the bridge does is in its mixins. */
@Mod("fishbattery_cape_bridge")
public final class FishbatteryCapeBridgeNeoForge {
  public FishbatteryCapeBridgeNeoForge() {
    System.out.println("[fishbattery_cape_bridge] Fishbattery cape bridge loaded (NeoForge)");
  }
}
