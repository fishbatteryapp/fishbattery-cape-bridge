package app.fishbattery.capebridge;

import java.lang.reflect.Method;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;

// Opens a screen on every supported Minecraft version and loader. One source tree builds for 1.16
// through 26.x, and Minecraft 26.3 renamed Minecraft#setScreen to setScreenAndShow, so the call is
// resolved at runtime: Fabric's intermediary name or Forge's SRG name on obfuscated 1.x, then the
// plain names (NeoForge 1.20.5+ and 26.x run with Mojang's names).
final class ScreenNav {
  private static Method setScreen;
  private static boolean resolved;

  private ScreenNav() {}

  static void open(Minecraft mc, Screen screen) {
    if (mc == null) return;
    final Method method = resolve();
    if (method == null) return;
    try {
      method.invoke(mc, screen);
    } catch (Exception ignored) {}
  }

  private static synchronized Method resolve() {
    if (resolved) return setScreen;
    resolved = true;
    for (String name : candidateNames()) {
      try {
        setScreen = Minecraft.class.getMethod(name, Screen.class);
        return setScreen;
      } catch (Exception ignored) {}
    }
    return null;
  }

  private static String[] candidateNames() {
    final String intermediary = Platform.intermediaryMethodName(
        "net.minecraft.class_310", "method_1507", "(Lnet/minecraft/class_437;)V");
    // m_91152_ is Minecraft#setScreen on Forge 1.17 to 1.20.1.
    return intermediary == null
        ? new String[] {"setScreen", "setScreenAndShow", "m_91152_"}
        : new String[] {intermediary, "setScreen", "setScreenAndShow"};
  }
}
