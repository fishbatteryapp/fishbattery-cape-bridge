package app.fishbattery.capebridge;

import java.lang.reflect.Method;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;

// Opens a screen on every supported Minecraft version. One source tree builds for 1.16 through
// 26.x, and Minecraft 26.3 renamed Minecraft#setScreen to setScreenAndShow, so the call is
// resolved at runtime: the intermediary name on obfuscated 1.x, then the plain names on 26.x.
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
    String intermediary = null;
    try {
      intermediary = FabricLoader.getInstance().getMappingResolver().mapMethodName(
          "intermediary", "net.minecraft.class_310", "method_1507", "(Lnet/minecraft/class_437;)V");
    } catch (Throwable ignored) {}
    return intermediary == null
        ? new String[] {"setScreen", "setScreenAndShow"}
        : new String[] {intermediary, "setScreen", "setScreenAndShow"};
  }
}
