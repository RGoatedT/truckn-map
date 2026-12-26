package app.organicmaps.sdk.maplayer.satellite;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.Handler;
import android.os.Looper;
import androidx.annotation.NonNull;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArraySet;

public final class SatelliteManager
{
  public static final String PROVIDER_ESRI_HYBRID = "esri_hybrid";
  public static final String PROVIDER_ARKANSAS_9IN = "arkansas_9in";
  public static final String PROVIDER_USGS = "usgs";

  public static final int DEFAULT_OPACITY_PERCENT = 100;
  public static final int MIN_OPACITY_PERCENT = 30;
  public static final int MAX_OPACITY_PERCENT = 100;
  public static final boolean DEFAULT_LABELS_ENABLED = true;

  private static final String PREFS_NAME = "comaps_custom_satellite";
  private static final String KEY_ENABLED = "enabled";
  // v2 key so existing installs upgrade from the old washed-out 70% default to crisp 100%.
  private static final String KEY_OPACITY_PERCENT = "opacity_percent_v2";
  private static final String KEY_PROVIDER = "provider";
  private static final String KEY_LABELS_ENABLED = "labels_enabled";
  private static final String KEY_HAS_SAVED_3D = "has_saved_3d";
  private static final String KEY_SAVED_3D_ENABLED = "saved_3d_enabled";
  private static final String KEY_SAVED_3D_BUILDINGS = "saved_3d_buildings";

  private static final Set<StateListener> sListeners = new CopyOnWriteArraySet<>();
  private static final Handler sMainHandler = new Handler(Looper.getMainLooper());

  public interface StateListener
  {
    void onSatelliteStateChanged(boolean enabled, int opacityPercent);
  }

  private SatelliteManager() {}

  private static SharedPreferences prefs(@NonNull Context context)
  {
    return context.getApplicationContext().getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
  }

  public static boolean isEnabled(@NonNull Context context)
  {
    return prefs(context).getBoolean(KEY_ENABLED, false);
  }

  public static void setEnabled(@NonNull Context context, boolean enabled)
  {
    prefs(context).edit().putBoolean(KEY_ENABLED, enabled).apply();
    notifyListeners(enabled, getOpacityPercent(context));
  }

  public static int getOpacityPercent(@NonNull Context context)
  {
    int value = prefs(context).getInt(KEY_OPACITY_PERCENT, DEFAULT_OPACITY_PERCENT);
    return clampOpacity(value);
  }

  public static void setOpacityPercent(@NonNull Context context, int opacityPercent)
  {
    int clamped = clampOpacity(opacityPercent);
    prefs(context).edit().putInt(KEY_OPACITY_PERCENT, clamped).apply();
    notifyListeners(isEnabled(context), clamped);
  }

  @NonNull
  public static String getProvider(@NonNull Context context)
  {
    String raw = prefs(context).getString(KEY_PROVIDER, PROVIDER_ESRI_HYBRID);
    return normalizeProvider(raw);
  }

  public static void setProvider(@NonNull Context context, @NonNull String provider)
  {
    String normalized = normalizeProvider(provider);
    prefs(context).edit().putString(KEY_PROVIDER, normalized).apply();
    notifyListeners(isEnabled(context), getOpacityPercent(context));
  }

  public static boolean isLabelsEnabled(@NonNull Context context)
  {
    return prefs(context).getBoolean(KEY_LABELS_ENABLED, DEFAULT_LABELS_ENABLED);
  }

  public static void setLabelsEnabled(@NonNull Context context, boolean enabled)
  {
    prefs(context).edit().putBoolean(KEY_LABELS_ENABLED, enabled).apply();
    notifyListeners(isEnabled(context), getOpacityPercent(context));
  }

  public static boolean hasSaved3dMode(@NonNull Context context)
  {
    return prefs(context).getBoolean(KEY_HAS_SAVED_3D, false);
  }

  public static void save3dMode(@NonNull Context context, boolean enabled, boolean buildings)
  {
    prefs(context).edit()
        .putBoolean(KEY_HAS_SAVED_3D, true)
        .putBoolean(KEY_SAVED_3D_ENABLED, enabled)
        .putBoolean(KEY_SAVED_3D_BUILDINGS, buildings)
        .apply();
  }

  public static boolean getSaved3dEnabled(@NonNull Context context)
  {
    return prefs(context).getBoolean(KEY_SAVED_3D_ENABLED, false);
  }

  public static boolean getSaved3dBuildings(@NonNull Context context)
  {
    return prefs(context).getBoolean(KEY_SAVED_3D_BUILDINGS, false);
  }

  public static void clearSaved3dMode(@NonNull Context context)
  {
    prefs(context).edit()
        .remove(KEY_HAS_SAVED_3D)
        .remove(KEY_SAVED_3D_ENABLED)
        .remove(KEY_SAVED_3D_BUILDINGS)
        .apply();
  }

  public static void addListener(@NonNull StateListener listener)
  {
    sListeners.add(listener);
  }

  public static void removeListener(@NonNull StateListener listener)
  {
    sListeners.remove(listener);
  }

  @NonNull
  private static String normalizeProvider(String raw)
  {
    if (PROVIDER_ARKANSAS_9IN.equals(raw))
      return PROVIDER_ARKANSAS_9IN;
    if (PROVIDER_USGS.equals(raw))
      return PROVIDER_USGS;
    return PROVIDER_ESRI_HYBRID;
  }

  private static int clampOpacity(int percent)
  {
    return Math.max(MIN_OPACITY_PERCENT, Math.min(MAX_OPACITY_PERCENT, percent));
  }

  private static void notifyListeners(boolean enabled, int opacityPercent)
  {
    Runnable dispatch = () -> {
      for (StateListener listener : sListeners)
        listener.onSatelliteStateChanged(enabled, opacityPercent);
    };
    if (Looper.myLooper() == Looper.getMainLooper())
      dispatch.run();
    else
      sMainHandler.post(dispatch);
  }
}
