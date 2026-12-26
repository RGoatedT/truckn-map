package app.organicmaps.maplayer.satellite;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Color;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;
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
  private static final String TAG = "TrucknSatellite";

  static final String LAYER_ESRI_IMAGERY = "esri_img";
  static final String LAYER_ESRI_ROADS = "esri_roads";
  static final String LAYER_ESRI_LABELS = "esri_labels";
  static final String LAYER_ARKANSAS_9IN = "ar_9in";
  static final String LAYER_USGS = "usgs";

  static final int MAX_ZOOM_ESRI = 19;
  static final int MAX_ZOOM_ESRI_REF = 18;
  static final int MAX_ZOOM_ARKANSAS = 19;
  static final int MAX_ZOOM_USGS = 16;

  private static final int MIN_ZOOM_ARKANSAS = 10;

  // ArcGIS REST tile endpoints all use {z}/{y}/{x} (level/row/col) order.
  private static final String URL_ESRI_IMAGERY =
      "https://server.arcgisonline.com/ArcGIS/rest/services/World_Imagery/MapServer/tile/%d/%d/%d";
  private static final String URL_ESRI_ROADS =
      "https://server.arcgisonline.com/ArcGIS/rest/services/Reference/World_Transportation/MapServer/tile/%d/%d/%d";
  private static final String URL_ESRI_LABELS =
      "https://server.arcgisonline.com/ArcGIS/rest/services/Reference/World_Boundaries_and_Places/MapServer/tile/%d/%d/%d";
  private static final String URL_ARKANSAS_9IN =
      "https://gis.arkansas.gov/arcgis/rest/services/ImageServices/IMAGERY_9IN_2023/ImageServer/tile/%d/%d/%d";
  private static final String URL_USGS =
      "https://basemap.nationalmap.gov/arcgis/rest/services/USGSImageryOnly/MapServer/tile/%d/%d/%d";

  // Generous Arkansas state bounding box for routing requests to Arkansas GIS Office 9-inch imagery.
  private static final double AR_MIN_LAT = 32.95;
  private static final double AR_MAX_LAT = 36.55;
  private static final double AR_MIN_LON = -94.68;
  private static final double AR_MAX_LON = -89.60;

  private static final int MEM_CACHE_BYTES = 36 * 1024 * 1024;
  private static final int MAX_TILE_BYTES = 2 * 1024 * 1024;
  private static final int PLACEHOLDER_MAX_BYTES = 4096;
  private static final int CONNECT_TIMEOUT_MS = 8000;
  private static final int READ_TIMEOUT_MS = 8000;
  private static final long ERROR_COOLDOWN_MS = 8_000L;
  private static final long MISSING_COOLDOWN_MS = 60_000L;
  private static final String USER_AGENT = "TrucknMap/1.0";

  private enum FetchStatus
  {
    OK,
    NOT_FOUND,
    ERROR
  }

  private static final class FetchResult
  {
    final FetchStatus status;
    @Nullable
    final byte[] bytes;

    FetchResult(@NonNull FetchStatus status, @Nullable byte[] bytes)
    {
      this.status = status;
      this.bytes = bytes;
    }
  }

  @Nullable
  private static volatile UsgsTileProvider sInstance;

  @NonNull
  private final Context mAppContext;
  @NonNull
  private final UsgsTileCacheDb mDiskCache;
  @NonNull
  private final LruCache<String, Bitmap> mMemCache;
  @NonNull
  private final ExecutorService mExecutor = Executors.newFixedThreadPool(6);
  @NonNull
  private final Set<String> mInFlight = Collections.newSetFromMap(new ConcurrentHashMap<String, Boolean>());
  @NonNull
  private final ConcurrentHashMap<String, Long> mFailedAtMs = new ConcurrentHashMap<>();
  @NonNull
  private final ConcurrentHashMap<String, Long> mMissingAtMs = new ConcurrentHashMap<>();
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

  @NonNull
  static String baseLayerForProvider(@NonNull String provider)
  {
    if (SatelliteManager.PROVIDER_ARKANSAS_9IN.equals(provider))
      return LAYER_ARKANSAS_9IN;
    if (SatelliteManager.PROVIDER_USGS.equals(provider))
      return LAYER_USGS;
    return LAYER_ESRI_IMAGERY;
  }

  static int maxNativeZoomForLayer(@NonNull String layerId)
  {
    if (LAYER_USGS.equals(layerId))
      return MAX_ZOOM_USGS;
    if (LAYER_ESRI_ROADS.equals(layerId) || LAYER_ESRI_LABELS.equals(layerId))
      return MAX_ZOOM_ESRI_REF;
    if (LAYER_ARKANSAS_9IN.equals(layerId))
      return MAX_ZOOM_ARKANSAS;
    return MAX_ZOOM_ESRI;
  }

  @Nullable
  public Bitmap getCachedOrFetch(@NonNull String layerId, int z, int x, int y, @NonNull Runnable onLoaded)
  {
    if (!SatelliteManager.isEnabled(mAppContext))
      return null;

    final String key = tileKey(layerId, z, x, y);
    final Bitmap memHit = getFromMemoryCacheOnly(layerId, z, x, y);
    if (memHit != null)
      return memHit;

    final long now = System.currentTimeMillis();
    final Long missingAt = mMissingAtMs.get(key);
    if (missingAt != null)
    {
      if (now - missingAt < MISSING_COOLDOWN_MS)
        return null;
      mMissingAtMs.remove(key);
    }

    final Long failedAt = mFailedAtMs.get(key);
    if (failedAt != null)
    {
      if (now - failedAt < ERROR_COOLDOWN_MS)
        return null;
      mFailedAtMs.remove(key);
    }

    if (!mInFlight.add(key))
      return null;

    mExecutor.execute(() -> loadTile(key, layerId, z, x, y, onLoaded));
    return null;
  }

  @Nullable
  public Bitmap getFromMemoryCacheOnly(@NonNull String layerId, int z, int x, int y)
  {
    final Bitmap bmp = mMemCache.get(tileKey(layerId, z, x, y));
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
    mMissingAtMs.clear();
    mExecutor.execute(() -> {
      mDiskCache.clearCache();
      if (onDone != null)
        mMainHandler.post(onDone);
    });
  }

  private void loadTile(@NonNull String memKey, @NonNull String requestedLayer,
                        int z, int x, int y, @NonNull Runnable onLoaded)
  {
    try
    {
      if (!SatelliteManager.isEnabled(mAppContext))
        return;

      String targetLayer = requestedLayer;
      boolean fallbackToEsri = false;
      if (LAYER_ARKANSAS_9IN.equals(requestedLayer))
      {
        if (z < MIN_ZOOM_ARKANSAS || !tileOverlapsArkansas(z, x, y))
          targetLayer = LAYER_ESRI_IMAGERY;
        else
          fallbackToEsri = true;
      }

      Bitmap bitmap = fetchSingleLayer(targetLayer, z, x, y, memKey);
      if (bitmap == null && fallbackToEsri)
      {
        // Seamless Esri World Imagery fallback on Arkansas borders, missing 404 tiles, or transient AR errors.
        if (!SatelliteManager.isEnabled(mAppContext))
          return;
        bitmap = fetchSingleLayer(LAYER_ESRI_IMAGERY, z, x, y, memKey);
      }

      if (bitmap != null)
      {
        mMemCache.put(memKey, bitmap);
        mFailedAtMs.remove(memKey);
        mMissingAtMs.remove(memKey);
        mMainHandler.post(onLoaded);
      }
    }
    finally
    {
      mInFlight.remove(memKey);
    }
  }

  @Nullable
  private Bitmap fetchSingleLayer(@NonNull String layerId, int z, int x, int y, @NonNull String stateKey)
  {
    final String diskKey = tileKey(layerId, z, x, y);
    byte[] bytes = mDiskCache.getTile(layerId, z, x, y);
    boolean fromNetwork = false;
    if (bytes == null)
    {
      if (!SatelliteManager.isEnabled(mAppContext))
        return null;
      final String urlTemplate = urlTemplateForLayer(layerId);
      if (urlTemplate == null)
        return null;
      final FetchResult result = downloadTile(urlTemplate, layerId, z, x, y);
      if (result.status == FetchStatus.NOT_FOUND)
      {
        mMissingAtMs.put(stateKey, System.currentTimeMillis());
        mMissingAtMs.put(diskKey, System.currentTimeMillis());
        return null;
      }
      if (result.status != FetchStatus.OK || result.bytes == null || result.bytes.length == 0)
      {
        mFailedAtMs.put(stateKey, System.currentTimeMillis());
        return null;
      }
      bytes = result.bytes;
      fromNetwork = true;
    }

    final Bitmap bitmap = BitmapFactory.decodeByteArray(bytes, 0, bytes.length);
    if (bitmap == null)
    {
      mFailedAtMs.put(stateKey, System.currentTimeMillis());
      return null;
    }

    // Esri returns HTTP 200 with a small grey placeholder tile ("Map data not yet available") past max detail.
    if (LAYER_ESRI_IMAGERY.equals(layerId) && isEsriPlaceholderTile(bytes, bitmap))
    {
      bitmap.recycle();
      mMissingAtMs.put(stateKey, System.currentTimeMillis());
      mMissingAtMs.put(diskKey, System.currentTimeMillis());
      return null;
    }

    if (fromNetwork)
      mDiskCache.putTile(layerId, z, x, y, bytes);

    return bitmap;
  }

  @Nullable
  private static String urlTemplateForLayer(@NonNull String layerId)
  {
    if (LAYER_ESRI_IMAGERY.equals(layerId))
      return URL_ESRI_IMAGERY;
    if (LAYER_ESRI_ROADS.equals(layerId))
      return URL_ESRI_ROADS;
    if (LAYER_ESRI_LABELS.equals(layerId))
      return URL_ESRI_LABELS;
    if (LAYER_ARKANSAS_9IN.equals(layerId))
      return URL_ARKANSAS_9IN;
    if (LAYER_USGS.equals(layerId))
      return URL_USGS;
    return null;
  }

  @NonNull
  private FetchResult downloadTile(@NonNull String urlTemplate, @NonNull String layerId, int z, int x, int y)
  {
    HttpURLConnection conn = null;
    InputStream in = null;
    try
    {
      String urlStr = String.format(Locale.US, urlTemplate, z, y, x);
      conn = (HttpURLConnection) new URL(urlStr).openConnection();
      conn.setRequestMethod("GET");
      conn.setConnectTimeout(CONNECT_TIMEOUT_MS);
      conn.setReadTimeout(READ_TIMEOUT_MS);
      conn.setRequestProperty("User-Agent", USER_AGENT);
      conn.setDoInput(true);

      int status = conn.getResponseCode();
      if (status == HttpURLConnection.HTTP_NOT_FOUND)
        return new FetchResult(FetchStatus.NOT_FOUND, null);
      if (status != HttpURLConnection.HTTP_OK)
      {
        Log.w(TAG, "Tile HTTP " + status + " for " + layerId + " " + z + "/" + x + "/" + y);
        return new FetchResult(FetchStatus.ERROR, null);
      }

      in = conn.getInputStream();
      ByteArrayOutputStream out = new ByteArrayOutputStream(16 * 1024);
      byte[] buf = new byte[8192];
      int total = 0;
      int read;
      while ((read = in.read(buf)) != -1)
      {
        total += read;
        if (total > MAX_TILE_BYTES)
          return new FetchResult(FetchStatus.ERROR, null);
        out.write(buf, 0, read);
      }
      return new FetchResult(FetchStatus.OK, out.toByteArray());
    }
    catch (IOException e)
    {
      Log.w(TAG, "Tile fetch failed for " + layerId + " " + z + "/" + x + "/" + y + ": " + e.getMessage());
      return new FetchResult(FetchStatus.ERROR, null);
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

  private static boolean isEsriPlaceholderTile(@NonNull byte[] bytes, @NonNull Bitmap bmp)
  {
    if (bytes.length > PLACEHOLDER_MAX_BYTES)
      return false;
    final int w = bmp.getWidth();
    final int h = bmp.getHeight();
    if (w < 32 || h < 32)
      return false;

    final int[] sampleXs = { 8, w / 2, w - 9, 8, w / 2, w - 9 };
    final int[] sampleYs = { 8, 8, 8, h - 9, h - 9, h - 9 };
    for (int i = 0; i < sampleXs.length; i++)
    {
      final int c = bmp.getPixel(sampleXs[i], sampleYs[i]);
      final int r = Color.red(c);
      final int g = Color.green(c);
      final int b = Color.blue(c);
      if (r < 190 || r > 220 || Math.abs(r - g) > 4 || Math.abs(g - b) > 4)
        return false;
    }
    return true;
  }

  private static boolean tileOverlapsArkansas(int z, int x, int y)
  {
    final double n = 1 << z;
    final double lonWest = (x / n) * 360.0 - 180.0;
    final double lonEast = ((x + 1) / n) * 360.0 - 180.0;
    final double latNorth = tileYToLat(y, n);
    final double latSouth = tileYToLat(y + 1, n);
    return lonEast >= AR_MIN_LON && lonWest <= AR_MAX_LON && latNorth >= AR_MIN_LAT && latSouth <= AR_MAX_LAT;
  }

  private static double tileYToLat(double y, double n)
  {
    final double mercRad = Math.PI * (1.0 - (2.0 * y) / n);
    return Math.toDegrees(Math.atan(Math.sinh(mercRad)));
  }

  @NonNull
  private static String tileKey(@NonNull String layerId, int z, int x, int y)
  {
    return layerId + "/" + z + "/" + x + "/" + y;
  }
}
