package app.fishbattery.capebridge;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.Scanner;

/**
 * The few things that differ between Fabric/Quilt and Forge/NeoForge. Fabric's API is reached
 * through reflection, so this code compiles and runs on every loader.
 */
public final class Platform {
  public static final String MOD_ID = "fishbattery_cape_bridge";
  private static String version;

  private Platform() {}

  /** The bridge's version, from a file the build writes into the jar. */
  public static synchronized String modVersion() {
    if (version != null) return version;
    version = "";
    try (InputStream in = Platform.class.getResourceAsStream("/assets/fishbattery_cape_bridge/version.txt")) {
      if (in != null) {
        try (Scanner scanner = new Scanner(in, StandardCharsets.UTF_8.name())) {
          version = scanner.hasNextLine() ? scanner.nextLine().trim() : "";
        }
      }
    } catch (Throwable ignored) {}
    return version;
  }

  /** A Fabric intermediary method name mapped to the running game's names, or null off Fabric. */
  static String intermediaryMethodName(String owner, String name, String descriptor) {
    try {
      final Class<?> loaderClass = Class.forName("net.fabricmc.loader.api.FabricLoader");
      final Object loader = loaderClass.getMethod("getInstance").invoke(null);
      final Object resolver = loaderClass.getMethod("getMappingResolver").invoke(loader);
      final Object mapped = resolver.getClass()
          .getMethod("mapMethodName", String.class, String.class, String.class, String.class)
          .invoke(resolver, "intermediary", owner, name, descriptor);
      return mapped == null ? null : mapped.toString();
    } catch (Throwable t) {
      return null;
    }
  }
}
