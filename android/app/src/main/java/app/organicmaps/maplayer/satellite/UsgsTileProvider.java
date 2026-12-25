package app.organicmaps.maplayer.satellite;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.os.Handler;
import android.os.Looper;
import android.util.LruCache;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import app.organicmaps.sdk.maplayer.satellite.SatelliteManager;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.Collections;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public final class UsgsTileProvider
{
  // ArcGIS REST tile endpoint uses {z}/{y}/{x} order.
  private static final String TILE_URL_TEMPLATE =
      "https://basemap.nationalmap.gov/arcgis/rest/services/USGSImageryOnly/MapServer/tile/%d/%d/%d";
  private static final int MEM_CACHE_BYTES = 20 * 1024 * 1024;
  private static final int MAX_TILE_BYTES = 2 * 1024 * 1024;
  private static final int CONNECT_TIMEOUT_MS = 8000;
  private static final int READ_TIMEOUT_MS = 8000;
  private static final long FAILURE_COOLDOWN_MS = 30_000L;
  private static final String USER_AGENT = "TrucknMap/1.0";

  @Nullable
  private static volatile UsgsTileProvider sInstance;

  @NonNull
  private final Context mAppContext;
  @NonNull
  private final UsgsTileCacheDb mDiskCache;
  @NonNull
  private final LruCache<String, Bitmap> mMemCache;
  @NonNull
  private final ExecutorService mExecutor = Executors.newFixedThreadPool(4);
  @NonNull
  private final Set<String> mInFlight = Collections.newSetFromMap(new ConcurrentHashMap<String, Boolean>());
  @NonNull
  private final ConcurrentHashMap<String, Long> mFailedAtMs = new ConcurrentHashMap<>();
  @NonNull
  private final Handler mMainHandler = new Handler(Looper.getMainLooper());

  private UsgsTileProvider(@NonNull Context context)
  {
    mAppContext = context.getApplicationContext();
    mDiskCache = new UsgsTileCacheDb(mAppContext);
    mMemCache = new LruCache<String, Bitmap>(MEM_CACHE_BYTES) {
      @Override
      protected int sizeOf(@NonNull String key, @NonNull Bitmap value)
      {
        return value.getAllocationByteCount();
      }
    };
  }

  @NonNull
  public static UsgsTileProvider getInstance(@NonNull Context context)
  {
    UsgsTileProvider instance = sInstance;
    if (instance == null)
    {
      synchronized (UsgsTileProvider.class)
      {
        instance = sInstance;
        if (instance == null)
        {
          instance = new UsgsTileProvider(context);
          sInstance = instance;
        }
      }
    }
    return instance;
  }

  @Nullable
  public Bitmap getCachedOrFetch(int z, int x, int y, @NonNull Runnable onLoaded)
  {
    if (!SatelliteManager.isEnabled(mAppContext))
      return null;

    final String key = tileKey(z, x, y);
    final Bitmap memHit = getFromMemoryCacheOnly(z, x, y);
    if (memHit != null)
      return memHit;

    final Long failedAt = mFailedAtMs.get(key);
    if (failedAt != null)
    {
      if (System.currentTimeMillis() - failedAt < FAILURE_COOLDOWN_MS)
        return null;
      mFailedAtMs.remove(key);
    }

    if (!mInFlight.add(key))
      return null;

    mExecutor.execute(() -> loadTile(key, z, x, y, onLoaded));
    return null;
  }

  @Nullable
  public Bitmap getFromMemoryCacheOnly(int z, int x, int y)
  {
    final Bitmap bmp = mMemCache.get(tileKey(z, x, y));
    return (bmp != null && !bmp.isRecycled()) ? bmp : null;
  }

  public long getCacheSizeBytes()
  {
    return mDiskCache.getCacheSizeBytes();
  }

  public void clearAllCachesAsync(@Nullable Runnable onDone)
  {
    mMemCache.evictAll();
    mFailedAtMs.clear();
    mExecutor.execute(() -> {
      mDiskCache.clearCache();
      if (onDone != null)
        mMainHandler.post(onDone);
    });
  }

  private void loadTile(@NonNull String key, int z, int x, int y, @NonNull Runnable onLoaded)
  {
    try
    {
      if (!SatelliteManager.isEnabled(mAppContext))
        return;

      byte[] bytes = mDiskCache.getTile(z, x, y);
      boolean fromNetwork = false;
      if (bytes == null)
      {
        if (!SatelliteManager.isEnabled(mAppContext))
          return;
        bytes = downloadTile(z, x, y);
        fromNetwork = true;
      }

      if (bytes == null || bytes.length == 0)
      {
        mFailedAtMs.put(key, System.currentTimeMillis());
        return;
      }

      final Bitmap bitmap = BitmapFactory.decodeByteArray(bytes, 0, bytes.length);
      if (bitmap == null)
      {
        mFailedAtMs.put(key, System.currentTimeMillis());
        return;
      }

      if (fromNetwork)
        mDiskCache.putTile(z, x, y, bytes);

      mMemCache.put(key, bitmap);
      mFailedAtMs.remove(key);
      mMainHandler.post(onLoaded);
    }
    finally
    {
      mInFlight.remove(key);
    }
  }

  @Nullable
  private byte[] downloadTile(int z, int x, int y)
  {
    HttpURLConnection conn = null;
    InputStream in = null;
    try
    {
      String urlStr = String.format(Locale.US, TILE_URL_TEMPLATE, z, y, x);
      conn = (HttpURLConnection) new URL(urlStr).openConnection();
      conn.setRequestMethod("GET");
      conn.setConnectTimeout(CONNECT_TIMEOUT_MS);
      conn.setReadTimeout(READ_TIMEOUT_MS);
      conn.setRequestProperty("User-Agent", USER_AGENT);
      conn.setDoInput(true);

      int status = conn.getResponseCode();
      if (status != HttpURLConnection.HTTP_OK)
        return null;

      in = conn.getInputStream();
      ByteArrayOutputStream out = new ByteArrayOutputStream(16 * 1024);
      byte[] buf = new byte[8192];
      int total = 0;
      int read;
      while ((read = in.read(buf)) != -1)
      {
        total += read;
        if (total > MAX_TILE_BYTES)
          return null;
        out.write(buf, 0, read);
      }
      return out.toByteArray();
    }
    catch (IOException ignored)
    {
      return null;
    }
    finally
    {
      if (in != null)
      {
        try
        {
          in.close();
        }
        catch (IOException ignored)
        {
          // Ignore close error.
        }
      }
      if (conn != null)
        conn.disconnect();
    }
  }

  @NonNull
  private static String tileKey(int z, int x, int y)
  {
    return z + "/" + x + "/" + y;
  }
}
