package app.fishbattery.capebridge;

import com.google.gson.Gson;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.mojang.blaze3d.platform.NativeImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URI;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import net.minecraft.client.Minecraft;

/**
 * Shows the capes other Fishbattery players picked in the launcher.
 *
 * <p>The launcher passes the Fishbattery API base as {@code -Dfishbattery.capeApi.base}. Players
 * seen in the tab list are looked up in batches via the public {@code GET /v1/capes/players}
 * endpoint on a background thread; results are cached, and cape images are downloaded off the
 * render thread and uploaded as textures on it. Nothing here ever blocks a frame: until a lookup
 * finishes the player simply shows their normal (vanilla) cape.
 */
final class SharedCapes {
  static final String API_BASE_PROPERTY = "fishbattery.capeApi.base";
  static final String ENABLED_PROPERTY = "fishbattery.sharedCapes.enabled";

  private static final long FOUND_TTL_MS = TimeUnit.MINUTES.toMillis(10);
  private static final long NOT_FOUND_TTL_MS = TimeUnit.MINUTES.toMillis(5);
  private static final long ERROR_RETRY_MS = TimeUnit.MINUTES.toMillis(1);
  private static final int BATCH_SIZE = 100; // the API's per-request limit
  private static final int MAX_PLAYERS = 4096;
  private static final int MAX_TEXTURES = 128;
  private static final int MAX_CAPE_BYTES = 1024 * 1024;
  private static final long TEXTURE_RETRY_MS = TimeUnit.MINUTES.toMillis(2);

  /** A cape image that could not be loaded; tried again after {@code retryAt}. */
  private static final class Failed {
    final long retryAt = System.currentTimeMillis() + TEXTURE_RETRY_MS;
  }

  private static final class Entry {
    volatile String url; // null = no shared cape
    volatile long expiresAt;
    volatile boolean queued;
  }

  private static final Map<UUID, Entry> PLAYERS = new ConcurrentHashMap<>();
  private static final Map<String, Object> TEXTURES = new ConcurrentHashMap<>(); // url -> texture id | Failed
  private static final Set<String> LOADING = ConcurrentHashMap.newKeySet();
  private static final ConcurrentLinkedQueue<UUID> QUEUE = new ConcurrentLinkedQueue<>();
  private static final Gson GSON = new Gson();

  private static volatile ScheduledExecutorService worker;
  private static volatile long backoffUntil = 0L;

  private SharedCapes() {}

  /** Render thread. Returns the cape texture id for this player, or null for "use vanilla". */
  static Object textureFor(UUID uuid) {
    // Mojang accounts always have random (version 4) UUIDs; offline-mode players and NPCs don't,
    // and can never have a linked Fishbattery account, so don't spend lookups on them.
    if (uuid == null || uuid.version() != 4) return null;
    final String apiBase = apiBase();
    if (apiBase == null) return null;

    final long now = System.currentTimeMillis();
    Entry entry = PLAYERS.get(uuid);
    if (entry == null) {
      if (PLAYERS.size() >= MAX_PLAYERS) PLAYERS.clear();
      entry = PLAYERS.computeIfAbsent(uuid, k -> new Entry());
    }
    if (!entry.queued && now >= entry.expiresAt) {
      entry.queued = true;
      QUEUE.add(uuid);
      ensureWorker();
    }

    final String url = entry.url; // a stale answer is fine while the refresh runs
    if (url == null) return null;
    final Object texture = TEXTURES.get(url);
    if (texture instanceof Failed) {
      if (now < ((Failed) texture).retryAt) return null;
      TEXTURES.remove(url, texture);
      requestTexture(url);
      return null;
    }
    if (texture == null) {
      requestTexture(url);
      return null;
    }
    return texture;
  }

  private static String apiBase() {
    if ("false".equalsIgnoreCase(System.getProperty(ENABLED_PROPERTY, "").trim())) return null;
    String base = System.getProperty(API_BASE_PROPERTY, "").trim();
    while (base.endsWith("/")) base = base.substring(0, base.length() - 1);
    return isAllowedUrl(base) ? base : null;
  }

  /** HTTPS only, except plain HTTP to this machine (local API development). */
  private static boolean isAllowedUrl(String raw) {
    if (raw == null || raw.isEmpty()) return false;
    try {
      final URI uri = URI.create(raw);
      final String scheme = String.valueOf(uri.getScheme()).toLowerCase(Locale.ROOT);
      final String host = String.valueOf(uri.getHost()).toLowerCase(Locale.ROOT);
      if (scheme.equals("https")) return !host.isEmpty() && !host.equals("null");
      return scheme.equals("http") && (host.equals("localhost") || host.equals("127.0.0.1"));
    } catch (Exception e) {
      return false;
    }
  }

  private static void ensureWorker() {
    if (worker != null) return;
    synchronized (SharedCapes.class) {
      if (worker != null) return;
      final ScheduledExecutorService service = Executors.newSingleThreadScheduledExecutor(r -> {
        final Thread t = new Thread(r, "Fishbattery shared capes");
        t.setDaemon(true);
        return t;
      });
      // Short delay so players joining together (e.g. the whole tab list on server join) share one request.
      service.scheduleWithFixedDelay(SharedCapes::flushQueue, 250, 500, TimeUnit.MILLISECONDS);
      worker = service;
    }
  }

  // ---- player lookups (worker thread) ----

  private static void flushQueue() {
    try {
      if (QUEUE.isEmpty() || System.currentTimeMillis() < backoffUntil) return;
      final String apiBase = apiBase();
      final List<UUID> batch = new ArrayList<>(BATCH_SIZE);
      UUID next;
      while (batch.size() < BATCH_SIZE && (next = QUEUE.poll()) != null) {
        if (!batch.contains(next)) batch.add(next);
      }
      if (batch.isEmpty()) return;
      if (apiBase == null) {
        settle(batch, ERROR_RETRY_MS);
        return;
      }
      lookup(apiBase, batch);
    } catch (Throwable t) {
      // Never let an exception cancel the scheduled task.
    }
  }

  private static void lookup(String apiBase, List<UUID> batch) {
    final StringBuilder ids = new StringBuilder();
    for (UUID id : batch) {
      if (ids.length() > 0) ids.append(',');
      ids.append(undashed(id));
    }
    HttpURLConnection conn = null;
    try {
      conn = open(apiBase + "/v1/capes/players?uuids=" + ids);
      final int status = conn.getResponseCode();
      if (status == 429 || status >= 500) {
        backoffUntil = System.currentTimeMillis() + ERROR_RETRY_MS;
        settle(batch, ERROR_RETRY_MS);
        return;
      }
      if (status < 200 || status >= 300) {
        settle(batch, ERROR_RETRY_MS);
        return;
      }
      final String body;
      try (InputStream in = conn.getInputStream()) {
        body = new String(readLimited(in, 512 * 1024), StandardCharsets.UTF_8);
      }
      final JsonObject root = GSON.fromJson(body, JsonObject.class);
      final JsonElement playersElement = root == null ? null : root.get("players");
      final JsonObject players = playersElement != null && playersElement.isJsonObject() ? playersElement.getAsJsonObject() : new JsonObject();
      final long now = System.currentTimeMillis();
      for (UUID id : batch) {
        final Entry entry = PLAYERS.get(id);
        if (entry == null) continue;
        final String url = capeUrlOf(players.get(undashed(id)));
        entry.url = url;
        entry.expiresAt = now + (url != null ? FOUND_TTL_MS : NOT_FOUND_TTL_MS);
        entry.queued = false;
      }
    } catch (Throwable t) {
      settle(batch, ERROR_RETRY_MS);
    } finally {
      if (conn != null) conn.disconnect();
    }
  }

  /** On failure keep whatever we knew before and try again later. */
  private static void settle(List<UUID> batch, long retryInMs) {
    final long retryAt = System.currentTimeMillis() + retryInMs;
    for (UUID id : batch) {
      final Entry entry = PLAYERS.get(id);
      if (entry == null) continue;
      entry.expiresAt = retryAt;
      entry.queued = false;
    }
  }

  private static String capeUrlOf(JsonElement player) {
    if (player == null || !player.isJsonObject()) return null;
    final JsonElement url = player.getAsJsonObject().get("url");
    if (url == null || !url.isJsonPrimitive()) return null;
    final String value = url.getAsString().trim();
    return isAllowedUrl(value) ? value : null;
  }

  // ---- cape images ----

  private static void requestTexture(String url) {
    if (!LOADING.add(url)) return;
    ensureWorker();
    worker.execute(() -> {
      NativeImage image = null;
      try {
        if (TEXTURES.size() < MAX_TEXTURES) image = download(url);
      } catch (Throwable ignored) {}
      final NativeImage decoded = image;
      if (decoded == null) {
        TEXTURES.put(url, new Failed());
        LOADING.remove(url);
        return;
      }
      final Minecraft mc = Minecraft.getInstance();
      if (mc == null) {
        decoded.close();
        LOADING.remove(url);
        return;
      }
      // Texture uploads have to happen on the render thread.
      mc.execute(() -> {
        try {
          final Object textureId = LauncherCapeRuntime.registerDynamicTexture(decoded, "shared_cape/" + sha1(url));
          TEXTURES.put(url, textureId != null ? textureId : new Failed());
        } finally {
          LOADING.remove(url);
        }
      });
    });
  }

  private static NativeImage download(String url) throws IOException {
    if (!isAllowedUrl(url)) return null;
    HttpURLConnection conn = null;
    try {
      conn = open(url);
      conn.setInstanceFollowRedirects(false);
      final int status = conn.getResponseCode();
      if (status < 200 || status >= 300) return null;
      final byte[] bytes;
      try (InputStream in = conn.getInputStream()) {
        bytes = readLimited(in, MAX_CAPE_BYTES);
      }
      return LauncherCapeRuntime.decodeImage(bytes);
    } finally {
      if (conn != null) conn.disconnect();
    }
  }

  // ---- helpers ----

  private static HttpURLConnection open(String url) throws IOException {
    final URL target = URI.create(url).toURL();
    final HttpURLConnection conn = (HttpURLConnection) target.openConnection();
    conn.setRequestMethod("GET");
    conn.setConnectTimeout(5000);
    conn.setReadTimeout(10000);
    conn.setRequestProperty("User-Agent", "FishbatteryCapeBridge/1.4");
    conn.setRequestProperty("Accept", "application/json, image/png");
    return conn;
  }

  private static byte[] readLimited(InputStream in, int limit) throws IOException {
    final ByteArrayOutputStream out = new ByteArrayOutputStream();
    final byte[] buffer = new byte[8192];
    int total = 0;
    int read;
    while ((read = in.read(buffer)) != -1) {
      total += read;
      if (total > limit) throw new IOException("Response too large");
      out.write(buffer, 0, read);
    }
    return out.toByteArray();
  }

  private static String undashed(UUID id) {
    return id.toString().replace("-", "");
  }

  private static String sha1(String value) {
    try {
      final byte[] digest = MessageDigest.getInstance("SHA-1").digest(value.getBytes(StandardCharsets.UTF_8));
      final StringBuilder hex = new StringBuilder(digest.length * 2);
      for (byte b : digest) hex.append(String.format(Locale.ROOT, "%02x", b));
      return hex.toString();
    } catch (Exception e) {
      return Integer.toHexString(value.hashCode());
    }
  }
}
