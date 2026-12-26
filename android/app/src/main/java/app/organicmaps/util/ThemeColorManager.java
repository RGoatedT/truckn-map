package app.organicmaps.util;

import android.app.Activity;
import android.content.Context;
import android.content.SharedPreferences;
import androidx.annotation.NonNull;
import androidx.annotation.StyleRes;
import app.organicmaps.R;
import app.organicmaps.sdk.Framework;
import app.organicmaps.sdk.MapMode;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Manages user-selectable App Theme Colors (light & dark overlays) and CoMaps native Map Themes.
 */
public final class ThemeColorManager
{
  public static final String COLOR_NAVY = "navy";
  public static final String COLOR_CRIMSON = "crimson";
  public static final String COLOR_FOREST = "forest";
  public static final String COLOR_AMBER = "amber";
  public static final String COLOR_SLATE = "slate";
  public static final String COLOR_PURPLE = "purple";
  public static final String COLOR_TEAL = "teal";

  public static final String MAP_THEME_STANDARD = "standard";
  public static final String MAP_THEME_VEHICLE = "vehicle";
  public static final String MAP_THEME_DRIVING = "driving";
  public static final String MAP_THEME_OUTDOORS = "outdoors";
  public static final String MAP_THEME_CYCLING = "cycling";
  public static final String MAP_THEME_WALKING = "walking";
  public static final String MAP_THEME_TRANSIT = "transit";

  private static final String PREFS_NAME = "comaps_custom_appearance";
  private static final String KEY_COLOR = "app_theme_color";
  private static final String KEY_MAP_THEME = "map_theme_style";

  private static final AtomicInteger sThemeVersion = new AtomicInteger(0);

  private ThemeColorManager() {}

  private static SharedPreferences prefs(@NonNull Context context)
  {
    return context.getApplicationContext().getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
  }

  public static int getThemeVersion()
  {
    return sThemeVersion.get();
  }

  @NonNull
  public static String getThemeColor(@NonNull Context context)
  {
    return normalizeColor(prefs(context).getString(KEY_COLOR, COLOR_NAVY));
  }

  public static boolean setThemeColor(@NonNull Context context, @NonNull String color)
  {
    final String normalized = normalizeColor(color);
    final String current = getThemeColor(context);
    if (normalized.equals(current))
      return false;
    prefs(context).edit().putString(KEY_COLOR, normalized).apply();
    sThemeVersion.incrementAndGet();
    return true;
  }

  @StyleRes
  public static int getOverlayStyleRes(@NonNull String color)
  {
    switch (color)
    {
    case COLOR_CRIMSON: return R.style.ThemeOverlay_Truckn_Crimson;
    case COLOR_FOREST: return R.style.ThemeOverlay_Truckn_Forest;
    case COLOR_AMBER: return R.style.ThemeOverlay_Truckn_Amber;
    case COLOR_SLATE: return R.style.ThemeOverlay_Truckn_Slate;
    case COLOR_PURPLE: return R.style.ThemeOverlay_Truckn_Purple;
    case COLOR_TEAL: return R.style.ThemeOverlay_Truckn_Teal;
    case COLOR_NAVY:
    default: return R.style.ThemeOverlay_Truckn_Navy;
    }
  }

  public static void applyOverlay(@NonNull Activity activity)
  {
    final String color = getThemeColor(activity);
    if (!COLOR_NAVY.equals(color))
      activity.getTheme().applyStyle(getOverlayStyleRes(color), true);
  }

  public static int getSoftBgColor(@NonNull Context context)
  {
    switch (getThemeColor(context))
    {
    case COLOR_CRIMSON: return 0xFFFADAD9;
    case COLOR_FOREST: return 0xFFD4EDDA;
    case COLOR_AMBER: return 0xFFFFE8B3;
    case COLOR_SLATE: return 0xFFDCE3EA;
    case COLOR_PURPLE: return 0xFFEAD9F5;
    case COLOR_TEAL: return 0xFFCDEEF4;
    case COLOR_NAVY:
    default: return 0xFFD4E2F6;
    }
  }

  public static int getSoftFgColor(@NonNull Context context)
  {
    switch (getThemeColor(context))
    {
    case COLOR_CRIMSON: return 0xFF8B1E24;
    case COLOR_FOREST: return 0xFF1E5631;
    case COLOR_AMBER: return 0xFF8A4F00;
    case COLOR_SLATE: return 0xFF2E3A46;
    case COLOR_PURPLE: return 0xFF4A235A;
    case COLOR_TEAL: return 0xFF0F5C6E;
    case COLOR_NAVY:
    default: return 0xFF1B3B6F;
    }
  }

  @NonNull
  public static String getMapTheme(@NonNull Context context)
  {
    return normalizeMapTheme(prefs(context).getString(KEY_MAP_THEME, MAP_THEME_STANDARD));
  }

  public static void setMapTheme(@NonNull Context context, @NonNull String mapTheme)
  {
    final String normalized = normalizeMapTheme(mapTheme);
    prefs(context).edit().putString(KEY_MAP_THEME, normalized).apply();
  }

  public static void applyMapTheme(@NonNull Context context, boolean autoVehicleNav)
  {
    final String mapTheme = getMapTheme(context);
    final boolean outdoors = MAP_THEME_OUTDOORS.equals(mapTheme);
    final boolean useVehicleStyle = MAP_THEME_VEHICLE.equals(mapTheme)
                                    || (MAP_THEME_STANDARD.equals(mapTheme) && autoVehicleNav);
    final MapMode targetMode;
    switch (mapTheme)
    {
    case MAP_THEME_DRIVING: targetMode = MapMode.Driving; break;
    case MAP_THEME_CYCLING: targetMode = MapMode.Cycling; break;
    case MAP_THEME_WALKING: targetMode = MapMode.Walking; break;
    case MAP_THEME_TRANSIT: targetMode = MapMode.PublicTransport; break;
    case MAP_THEME_OUTDOORS:
    case MAP_THEME_VEHICLE:
    case MAP_THEME_STANDARD:
    default: targetMode = MapMode.Default; break;
    }

    Framework.nativeSetOutdoorsLayerEnabled(outdoors);
    MapMode.set(targetMode);
    Framework.nativeSwitchToUsingVehicleStyle(useVehicleStyle);
  }

  @NonNull
  private static String normalizeColor(String raw)
  {
    if (COLOR_CRIMSON.equals(raw) || COLOR_FOREST.equals(raw) || COLOR_AMBER.equals(raw)
        || COLOR_SLATE.equals(raw) || COLOR_PURPLE.equals(raw) || COLOR_TEAL.equals(raw))
      return raw;
    return COLOR_NAVY;
  }

  @NonNull
  private static String normalizeMapTheme(String raw)
  {
    if (MAP_THEME_VEHICLE.equals(raw) || MAP_THEME_DRIVING.equals(raw) || MAP_THEME_OUTDOORS.equals(raw)
        || MAP_THEME_CYCLING.equals(raw) || MAP_THEME_WALKING.equals(raw) || MAP_THEME_TRANSIT.equals(raw))
      return raw;
    return MAP_THEME_STANDARD;
  }
}
