package app.fishbattery.capebridge;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardCopyOption;
import java.util.Locale;
import net.minecraft.client.Minecraft;
import net.minecraft.world.entity.player.Player;

/**
 * Records the frame rate while the player is actually playing, for the launcher's Performance tab
 * and FPS estimates. Called once per frame from {@code Minecraft#runTick}.
 *
 * <p>A frame counts only while a world is loaded, no menu is open, the game window is in front and
 * the player has moved or looked around in the last 20 seconds (Minecraft lowers its frame rate on
 * purpose when the player is away). Frame times go into a histogram of 0.1 ms buckets, so the
 * 1% and 0.1% lows cost nothing to keep for a session of any length.
 *
 * <p>The launcher turns this on with {@code -Dfishbattery.fps.out=<file>}; the summary is written
 * there every 30 seconds and when the game closes. With {@code -Dfishbattery.pcTest=1} the mod
 * runs the launcher's fixed PC test instead: after a warm-up it turns the view a full circle over
 * 60 seconds, writes the result and closes the game.
 */
public final class FpsRecorder {
  private static final String OUT_PROPERTY = "fishbattery.fps.out";
  private static final String PC_TEST_PROPERTY = "fishbattery.pcTest";

  private static final long MS = 1_000_000L;
  private static final long SECOND = 1_000_000_000L;
  private static final long BUCKET_NS = 100_000L; // 0.1 ms
  private static final int BUCKETS = 10_000; // up to 1 s; slower frames share the last bucket
  private static final long AFK_AFTER_NS = 20 * SECOND;
  private static final long WRITE_EVERY_NS = 30 * SECOND;
  private static final long PC_TEST_WARMUP_NS = 15 * SECOND;
  private static final long PC_TEST_RUN_NS = 60 * SECOND;

  private static final long[] histogram = new long[BUCKETS];
  private static final long startedAtMs = System.currentTimeMillis();

  private static boolean initialized;
  private static boolean enabled;
  private static boolean pcTest;
  private static Path outPath;

  private static long frames;
  private static long countedNs;
  private static long lastFrameNs;
  private static long lastWriteNs;
  private static long lastMemorySampleNs;
  private static long peakUsedBytes;
  private static int width;
  private static int height;
  private static String gpu = "";
  private static boolean gpuRead;

  private static long lastActivityNs;
  private static double lastX = Double.NaN;
  private static double lastY;
  private static double lastZ;
  private static float lastYaw;
  private static float lastPitch;

  // PC test state: 0 waiting for the world, 1 warming up, 2 recording, 3 done.
  private static int pcTestPhase;
  private static long pcTestPhaseStartNs;

  private FpsRecorder() {}

  public static void onFrame() {
    if (!initialized) initialize();
    if (!enabled) return;
    try {
      frame(System.nanoTime());
    } catch (Throwable t) {
      enabled = false;
      System.err.println("[fishbattery_cape_bridge] FPS recording stopped: " + t);
    }
  }

  private static void initialize() {
    initialized = true;
    final String out = System.getProperty(OUT_PROPERTY, "").trim();
    if (out.isEmpty()) return;
    try {
      outPath = Paths.get(out);
      if (outPath.getParent() != null) Files.createDirectories(outPath.getParent());
    } catch (Throwable t) {
      System.err.println("[fishbattery_cape_bridge] FPS recording off, bad output path: " + t);
      return;
    }
    pcTest = "1".equals(System.getProperty(PC_TEST_PROPERTY, "").trim());
    enabled = true;
    Runtime.getRuntime().addShutdownHook(new Thread(FpsRecorder::writeQuietly, "fishbattery-fps-write"));
    System.out.println("[fishbattery_cape_bridge] Recording FPS" + (pcTest ? " (PC test)" : ""));
  }

  private static void frame(long now) {
    final long frameNs = lastFrameNs == 0 ? 0 : now - lastFrameNs;
    lastFrameNs = now;

    final Minecraft mc = Minecraft.getInstance();
    if (mc == null) return;
    final Player player = mc.player;
    final boolean playing = mc.level != null && player != null && !screenOpen(mc) && mc.isWindowActive();

    if (player != null) trackActivity(player, now);
    sampleMemory(now);

    if (pcTest) {
      pcTestFrame(mc, player, playing, frameNs, now);
    } else if (playing && frameNs > 0 && now - lastActivityNs < AFK_AFTER_NS) {
      count(mc, frameNs);
    }

    if (now - lastWriteNs >= WRITE_EVERY_NS) {
      lastWriteNs = now;
      writeQuietly();
    }
  }

  // Minecraft#screen was renamed in 26.3, so the open-menu field is found by its type instead.
  private static java.lang.reflect.Field screenField;
  private static boolean screenFieldResolved;

  private static boolean screenOpen(Minecraft mc) {
    if (!screenFieldResolved) {
      screenFieldResolved = true;
      for (java.lang.reflect.Field f : Minecraft.class.getDeclaredFields()) {
        if (java.lang.reflect.Modifier.isStatic(f.getModifiers())) continue;
        if (!net.minecraft.client.gui.screens.Screen.class.isAssignableFrom(f.getType())) continue;
        try {
          f.setAccessible(true);
          screenField = f;
        } catch (Throwable ignored) {}
        break;
      }
    }
    if (screenField == null) return false;
    try {
      return screenField.get(mc) != null;
    } catch (Throwable t) {
      return false;
    }
  }

  private static void count(Minecraft mc, long frameNs) {
    frames++;
    countedNs += frameNs;
    histogram[(int) Math.min(BUCKETS - 1, frameNs / BUCKET_NS)]++;
    if (!gpuRead) readGpu();
    if ((frames & 255) == 1 && mc.getWindow() != null) {
      width = mc.getWindow().getWidth();
      height = mc.getWindow().getHeight();
    }
  }

  // The graphics card's name, for estimates from players with the same card. Read through
  // reflection so a renderer without OpenGL just leaves it empty.
  private static void readGpu() {
    gpuRead = true;
    try {
      final Class<?> gl = Class.forName("org.lwjgl.opengl.GL11");
      final Object name = gl.getMethod("glGetString", int.class).invoke(null, 0x1F01); // GL_RENDERER
      if (name != null) gpu = name.toString().trim();
    } catch (Throwable ignored) {
      gpu = "";
    }
  }

  private static String jsonString(String value) {
    final StringBuilder out = new StringBuilder(value.length() + 2).append('"');
    for (char c : value.toCharArray()) {
      if (c == '"' || c == '\\') out.append('\\').append(c);
      else if (c < 0x20) out.append(' ');
      else out.append(c);
    }
    return out.append('"').toString();
  }

  private static void pcTestFrame(Minecraft mc, Player player, boolean playing, long frameNs, long now) {
    if (pcTestPhase == 3) return;
    if (pcTestPhase == 0) {
      if (!playing) return;
      pcTestPhase = 1;
      pcTestPhaseStartNs = now;
      System.out.println("[fishbattery_cape_bridge] PC test: world loaded, warming up");
      return;
    }
    if (player != null && frameNs > 0) {
      // A full circle over the recording. Entity#turn takes mouse units of 0.15 degrees.
      final double degrees = 360.0 * frameNs / PC_TEST_RUN_NS;
      player.turn(degrees / 0.15, 0.0);
    }
    if (pcTestPhase == 1) {
      if (now - pcTestPhaseStartNs < PC_TEST_WARMUP_NS) return;
      pcTestPhase = 2;
      pcTestPhaseStartNs = now;
      resetCounts();
      System.out.println("[fishbattery_cape_bridge] PC test: recording");
      return;
    }
    // Recording. Frames with a menu open or the window in the background don't count, and the
    // test runs until it has a full minute of frames that do.
    if (playing && frameNs > 0) count(mc, frameNs);
    if (countedNs >= PC_TEST_RUN_NS) {
      pcTestPhase = 3;
      writeQuietly();
      System.out.println("[fishbattery_cape_bridge] PC test: done, " + Math.round(averageFps()) + " FPS average");
      mc.stop();
    }
  }

  private static void resetCounts() {
    frames = 0;
    countedNs = 0;
    peakUsedBytes = 0;
    java.util.Arrays.fill(histogram, 0);
  }

  private static void trackActivity(Player player, long now) {
    final double x = player.getX();
    final double y = player.getY();
    final double z = player.getZ();
    final float yaw = player.getViewYRot(1.0F);
    final float pitch = player.getViewXRot(1.0F);
    if (Double.isNaN(lastX)
        || Math.abs(x - lastX) > 0.01
        || Math.abs(y - lastY) > 0.01
        || Math.abs(z - lastZ) > 0.01
        || Math.abs(yaw - lastYaw) > 0.1F
        || Math.abs(pitch - lastPitch) > 0.1F) {
      lastActivityNs = now;
    }
    lastX = x;
    lastY = y;
    lastZ = z;
    lastYaw = yaw;
    lastPitch = pitch;
  }

  private static void sampleMemory(long now) {
    if (now - lastMemorySampleNs < SECOND) return;
    lastMemorySampleNs = now;
    final Runtime rt = Runtime.getRuntime();
    peakUsedBytes = Math.max(peakUsedBytes, rt.totalMemory() - rt.freeMemory());
  }

  private static double averageFps() {
    return countedNs <= 0 ? 0 : frames * (double) SECOND / countedNs;
  }

  /** FPS of the frame that the slowest {@code fraction} of frames are at or above. */
  private static double lowFps(double fraction) {
    if (frames == 0) return 0;
    final long target = Math.max(1, (long) Math.ceil(frames * fraction));
    long seen = 0;
    for (int i = BUCKETS - 1; i >= 0; i--) {
      seen += histogram[i];
      if (seen >= target) {
        final double frameMs = (i + 0.5) * BUCKET_NS / (double) MS;
        return 1000.0 / frameMs;
      }
    }
    return 0;
  }

  private static synchronized void writeQuietly() {
    if (outPath == null) return;
    try {
      final String json = String.format(
          Locale.ROOT,
          "{\"schema\":1,\"mod\":\"%s\",\"pcTest\":%s,\"pcTestComplete\":%s,\"startedAt\":%d,\"updatedAt\":%d,"
              + "\"activeMs\":%d,\"frames\":%d,\"avgFps\":%.1f,\"low1Fps\":%.1f,\"low01Fps\":%.1f,"
              + "\"peakMemoryMb\":%d,\"width\":%d,\"height\":%d,\"gpu\":%s}",
          modVersion(),
          pcTest,
          pcTest && pcTestPhase == 3,
          startedAtMs,
          System.currentTimeMillis(),
          countedNs / MS,
          frames,
          averageFps(),
          lowFps(0.01),
          lowFps(0.001),
          peakUsedBytes / (1024 * 1024),
          width,
          height,
          jsonString(gpu));
      final Path tmp = outPath.resolveSibling(outPath.getFileName() + ".tmp");
      Files.write(tmp, json.getBytes(StandardCharsets.UTF_8));
      Files.move(tmp, outPath, StandardCopyOption.REPLACE_EXISTING);
    } catch (Throwable t) {
      System.err.println("[fishbattery_cape_bridge] Could not write FPS summary: " + t);
    }
  }

  private static String modVersion() {
    try {
      return net.fabricmc.loader.api.FabricLoader.getInstance()
          .getModContainer(FishbatteryCapeBridgeMod.MOD_ID)
          .map(c -> c.getMetadata().getVersion().getFriendlyString())
          .orElse("");
    } catch (Throwable t) {
      return "";
    }
  }
}
