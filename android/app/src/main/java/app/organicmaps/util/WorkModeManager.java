package app.organicmaps.util;

import android.app.AlertDialog;
import android.content.Context;
import android.content.SharedPreferences;
import androidx.annotation.DrawableRes;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.annotation.StringRes;
import app.organicmaps.R;
import app.organicmaps.sdk.Framework;
import app.organicmaps.sdk.Router;
import app.organicmaps.sdk.routing.RoutingOptions;
import app.organicmaps.sdk.settings.RoadType;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArraySet;

/**
 * Driving Profiles & per-profile Configure Screen manager for Truckn Map.
 *
 * Profiles:
 * - Personal Car: normal routing preferences, no speed governor.
 * - Semi Truck (Loaded >80k lb): avoids Interstates/motorways and caps speed/ETA at 60 mph.
 * - Semi Truck (Empty <80k lb): allows Interstates/motorways, still caps speed/ETA at 60 mph.
 *
 * Each profile stores its own routing avoidance flags (motorways, tolls, unpaved, ferries)
 * and its own screen widget visibility preferences (weather, GPS coords, Quick Home, etc.).
 */
public final class WorkModeManager
{
  public static final String PROFILE_CAR = "car";
  public static final String PROFILE_SEMI_LOADED = "semi_loaded";
  public static final String PROFILE_SEMI_EMPTY = "semi_empty";

  public static final double GOVERNED_SPEED_MPH = 60.0;

  private static final String PREFS_NAME = "comaps_custom_work_mode";
  private static final String KEY_ACTIVE_PROFILE = "active_profile";
  private static final String KEY_LEGACY_ENABLED = "work_mode_enabled";
  private static final String KEY_LEGACY_PREV_MOTORWAY = "prev_avoid_motorway";
  private static final String KEY_MIGRATED_PROFILES = "migrated_profiles_v1";

  private static final String SUFFIX_INITIALIZED = "_init";
  private static final String SUFFIX_MOTORWAY = "_avoid_motorway";
  private static final String SUFFIX_TOLL = "_avoid_toll";
  private static final String SUFFIX_DIRTY = "_avoid_dirty";
  private static final String SUFFIX_FERRY = "_avoid_ferry";

  public static final String WIDGET_WEATHER = "show_weather";
  public static final String WIDGET_COORDS = "show_coords";
  public static final String WIDGET_QUICK_HOME = "show_quick_home";
  public static final String WIDGET_PROFILE_BTN = "show_profile_btn";
  public static final String WIDGET_KEEP_SCREEN_ON = "keep_screen_on";

  private static final Set<StateListener> sListeners = new CopyOnWriteArraySet<>();

  public interface StateListener
  {
    void onWorkModeChanged(boolean enabled);
  }

  private WorkModeManager() {}

  private static SharedPreferences prefs(@NonNull Context context)
  {
    final SharedPreferences sp =
        context.getApplicationContext().getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
    ensureMigrated(sp);
    return sp;
  }

  private static void ensureMigrated(@NonNull SharedPreferences sp)
  {
    if (sp.getBoolean(KEY_MIGRATED_PROFILES, false))
      return;

    final boolean legacyEnabled = sp.getBoolean(KEY_LEGACY_ENABLED, false);
    final boolean legacyPrevMotorway = sp.getBoolean(KEY_LEGACY_PREV_MOTORWAY, false);
    final SharedPreferences.Editor ed = sp.edit();
    ed.putBoolean(KEY_MIGRATED_PROFILES, true);
    ed.putString(KEY_ACTIVE_PROFILE, legacyEnabled ? PROFILE_SEMI_LOADED : PROFILE_CAR);
    if (!sp.contains(PROFILE_CAR + SUFFIX_INITIALIZED))
    {
      ed.putBoolean(PROFILE_CAR + SUFFIX_INITIALIZED, true);
      ed.putBoolean(PROFILE_CAR + SUFFIX_MOTORWAY, legacyPrevMotorway);
    }
    ed.apply();
  }

  @NonNull
  public static String getActiveProfile(@NonNull Context context)
  {
    return normalizeProfile(prefs(context).getString(KEY_ACTIVE_PROFILE, PROFILE_CAR));
  }

  public static boolean isEnabled(@NonNull Context context)
  {
    return !PROFILE_CAR.equals(getActiveProfile(context));
  }

  public static boolean isSemiLoaded(@NonNull Context context)
  {
    return PROFILE_SEMI_LOADED.equals(getActiveProfile(context));
  }

  public static boolean isSemiEmpty(@NonNull Context context)
  {
    return PROFILE_SEMI_EMPTY.equals(getActiveProfile(context));
  }

  public static double getSpeedCapMph(@NonNull String profile)
  {
    if (PROFILE_SEMI_LOADED.equals(profile) || PROFILE_SEMI_EMPTY.equals(profile))
      return GOVERNED_SPEED_MPH;
    return 0.0;
  }

  @StringRes
  public static int getProfileTitleRes(@NonNull String profile)
  {
    if (PROFILE_SEMI_LOADED.equals(profile))
      return R.string.profile_semi_loaded_title;
    if (PROFILE_SEMI_EMPTY.equals(profile))
      return R.string.profile_semi_empty_title;
    return R.string.profile_car_title;
  }

  @StringRes
  public static int getProfileSummaryRes(@NonNull String profile)
  {
    if (PROFILE_SEMI_LOADED.equals(profile))
      return R.string.profile_semi_loaded_summary;
    if (PROFILE_SEMI_EMPTY.equals(profile))
      return R.string.profile_semi_empty_summary;
    return R.string.profile_car_summary;
  }

  @DrawableRes
  public static int getProfileIconRes(@NonNull String profile)
  {
    if (PROFILE_CAR.equals(profile))
      return R.drawable.ic_car_enabled;
    return R.drawable.ic_work_truck;
  }

  public static int getNotificationProfileMode(@NonNull String profile)
  {
    if (PROFILE_SEMI_LOADED.equals(profile))
      return 2;
    if (PROFILE_SEMI_EMPTY.equals(profile))
      return 1;
    return 0;
  }

  public static void applyCurrentState(@NonNull Context context)
  {
    final SharedPreferences sp = prefs(context);
    final String profile = normalizeProfile(sp.getString(KEY_ACTIVE_PROFILE, PROFILE_CAR));
    ensureProfileRoutingDefaults(sp, profile);
    applyRoutingForProfile(sp, profile);
    Framework.nativeSetMaxCarSpeedMph(getSpeedCapMph(profile));
    Framework.nativeSetTurnNotificationProfile(getNotificationProfileMode(profile));
  }

  public static void setProfile(@NonNull Context context, @NonNull String targetProfile)
  {
    final SharedPreferences sp = prefs(context);
    final String current = normalizeProfile(sp.getString(KEY_ACTIVE_PROFILE, PROFILE_CAR));
    final String next = normalizeProfile(targetProfile);

    if (current.equals(next))
    {
      applyCurrentState(context);
      return;
    }

    // Save the outgoing profile's current routing flags so each profile remembers its own settings.
    saveCurrentRoutingIntoProfile(sp, current);

    ensureProfileRoutingDefaults(sp, next);
    sp.edit().putString(KEY_ACTIVE_PROFILE, next).apply();
    applyRoutingForProfile(sp, next);
    Framework.nativeSetMaxCarSpeedMph(getSpeedCapMph(next));
    Framework.nativeSetTurnNotificationProfile(getNotificationProfileMode(next));

    notifyListeners(!PROFILE_CAR.equals(next));
  }

  public static void setEnabled(@NonNull Context context, boolean enabled)
  {
    setProfile(context, enabled ? PROFILE_SEMI_LOADED : PROFILE_CAR);
  }

  public static boolean toggle(@NonNull Context context)
  {
    final boolean nextSemi = !isEnabled(context);
    setProfile(context, nextSemi ? PROFILE_SEMI_LOADED : PROFILE_CAR);
    return nextSemi;
  }

  // --- Per-profile Configure Screen preferences ---

  public static boolean getWidgetEnabled(@NonNull Context context, @NonNull String widgetKey)
  {
    final SharedPreferences sp = prefs(context);
    final String profile = normalizeProfile(sp.getString(KEY_ACTIVE_PROFILE, PROFILE_CAR));
    final boolean defaultVal = getWidgetDefault(profile, widgetKey);
    return sp.getBoolean(profile + "_" + widgetKey, defaultVal);
  }

  public static void setWidgetEnabled(@NonNull Context context, @NonNull String widgetKey, boolean enabled)
  {
    final SharedPreferences sp = prefs(context);
    final String profile = normalizeProfile(sp.getString(KEY_ACTIVE_PROFILE, PROFILE_CAR));
    sp.edit().putBoolean(profile + "_" + widgetKey, enabled).apply();
    notifyListeners(!PROFILE_CAR.equals(profile));
  }

  private static boolean getWidgetDefault(@NonNull String profile, @NonNull String widgetKey)
  {
    if (WIDGET_QUICK_HOME.equals(widgetKey) || WIDGET_PROFILE_BTN.equals(widgetKey))
      return true;
    if (WIDGET_KEEP_SCREEN_ON.equals(widgetKey))
      return !PROFILE_CAR.equals(profile);
    // Weather and GPS coords start OFF by default (privacy-first, clean screen).
    return false;
  }

  public static void addListener(@NonNull StateListener listener)
  {
    sListeners.add(listener);
  }

  public static void removeListener(@NonNull StateListener listener)
  {
    sListeners.remove(listener);
  }

  public static void notifyUiChanged(@NonNull Context context)
  {
    notifyListeners(isEnabled(context));
  }

  public static void showProfilePickerDialog(@NonNull Context context, @Nullable Runnable onChanged)
  {
    // Keep the main map screen picker focused on Car and Semi Loaded.
    // Semi Empty (<80k lb) remains available in Settings -> Navigation.
    final String[] profiles = { PROFILE_CAR, PROFILE_SEMI_LOADED };
    final CharSequence[] labels = new CharSequence[profiles.length];
    final String active = getActiveProfile(context);
    int checked = -1;
    for (int i = 0; i < profiles.length; i++)
    {
      labels[i] = context.getString(getProfileTitleRes(profiles[i])) + "\n"
                  + context.getString(getProfileSummaryRes(profiles[i]));
      if (profiles[i].equals(active))
        checked = i;
    }

    final int[] selected = { checked };
    new AlertDialog.Builder(context)
        .setTitle(R.string.driving_profile_title)
        .setSingleChoiceItems(labels, checked, (dialog, which) -> selected[0] = which)
        .setPositiveButton(R.string.ok, (dialog, which) -> {
          if (selected[0] < 0)
            return;
          setProfile(context, profiles[selected[0]]);
          if (onChanged != null)
            onChanged.run();
        })
        .setNegativeButton(R.string.cancel, null)
        .show();
  }

  private static void ensureProfileRoutingDefaults(@NonNull SharedPreferences sp, @NonNull String profile)
  {
    if (sp.getBoolean(profile + SUFFIX_INITIALIZED, false))
      return;
    final boolean defaultAvoidMotorway = PROFILE_SEMI_LOADED.equals(profile);
    sp.edit()
        .putBoolean(profile + SUFFIX_INITIALIZED, true)
        .putBoolean(profile + SUFFIX_MOTORWAY, defaultAvoidMotorway)
        .putBoolean(profile + SUFFIX_TOLL, false)
        .putBoolean(profile + SUFFIX_DIRTY, false)
        .putBoolean(profile + SUFFIX_FERRY, false)
        .apply();
  }

  private static void saveCurrentRoutingIntoProfile(@NonNull SharedPreferences sp, @NonNull String profile)
  {
    sp.edit()
        .putBoolean(profile + SUFFIX_INITIALIZED, true)
        .putBoolean(profile + SUFFIX_MOTORWAY, RoutingOptions.hasOption(RoadType.Motorway, Router.Vehicle))
        .putBoolean(profile + SUFFIX_TOLL, RoutingOptions.hasOption(RoadType.Toll, Router.Vehicle))
        .putBoolean(profile + SUFFIX_DIRTY, RoutingOptions.hasOption(RoadType.Dirty, Router.Vehicle))
        .putBoolean(profile + SUFFIX_FERRY, RoutingOptions.hasOption(RoadType.Ferry, Router.Vehicle))
        .apply();
  }

  private static void applyRoutingForProfile(@NonNull SharedPreferences sp, @NonNull String profile)
  {
    setRoadOption(RoadType.Motorway, sp.getBoolean(profile + SUFFIX_MOTORWAY, PROFILE_SEMI_LOADED.equals(profile)));
    setRoadOption(RoadType.Toll, sp.getBoolean(profile + SUFFIX_TOLL, false));
    setRoadOption(RoadType.Dirty, sp.getBoolean(profile + SUFFIX_DIRTY, PROFILE_SEMI_LOADED.equals(profile)));
    setRoadOption(RoadType.Ferry, sp.getBoolean(profile + SUFFIX_FERRY, false));
  }

  private static void setRoadOption(@NonNull RoadType type, boolean avoid)
  {
    if (avoid)
      RoutingOptions.addOption(type, Router.Vehicle);
    else
      RoutingOptions.removeOption(type, Router.Vehicle);
  }

  @NonNull
  private static String normalizeProfile(@Nullable String raw)
  {
    if (PROFILE_SEMI_LOADED.equals(raw))
      return PROFILE_SEMI_LOADED;
    if (PROFILE_SEMI_EMPTY.equals(raw))
      return PROFILE_SEMI_EMPTY;
    return PROFILE_CAR;
  }

  private static void notifyListeners(boolean enabled)
  {
    for (StateListener listener : sListeners)
      listener.onWorkModeChanged(enabled);
  }
}
