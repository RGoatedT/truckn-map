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
  public static final int DEFAULT_OPACITY_PERCENT = 70;
  public static final int MIN_OPACITY_PERCENT = 30;
  public static final int MAX_OPACITY_PERCENT = 100;

  private static final String PREFS_NAME = "comaps_custom_satellite";
  private static final String KEY_ENABLED = "enabled";
  private static final String KEY_OPACITY_PERCENT = "opacity_percent";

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

  public static void addListener(@NonNull StateListener listener)
  {
    sListeners.add(listener);
  }

  public static void removeListener(@NonNull StateListener listener)
  {
    sListeners.remove(listener);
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
