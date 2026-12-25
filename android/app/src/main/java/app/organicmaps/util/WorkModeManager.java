package app.organicmaps.util;

import android.app.AlertDialog;
import android.content.Context;
import android.content.SharedPreferences;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import app.organicmaps.R;
import app.organicmaps.sdk.Framework;
import app.organicmaps.sdk.Router;
import app.organicmaps.sdk.routing.RoutingOptions;
import app.organicmaps.sdk.settings.RoadType;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArraySet;

/**
 * Semi Truck / Work Mode for heavy vehicles (>80,000 lb) governed at 60 mph:
 * - Automatically enables RoadType.Motorway avoidance so Interstates/motorways are off-limits
 *   and routing prioritizes US routes, state highways, and secondary roads.
 * - Caps the C++ routing engine speed & ETA calculation at 60 mph (96.6 km/h).
 * - Restores the user's previous personal Motorway preference when turned off.
 */
public final class WorkModeManager
{
  public static final double GOVERNED_SPEED_MPH = 60.0;

  private static final String PREFS_NAME = "comaps_custom_work_mode";
  private static final String KEY_ENABLED = "work_mode_enabled";
  private static final String KEY_PREV_AVOID_MOTORWAY = "prev_avoid_motorway";

  private static final Set<StateListener> sListeners = new CopyOnWriteArraySet<>();

  public interface StateListener
  {
    void onWorkModeChanged(boolean enabled);
  }

  private WorkModeManager() {}

  private static SharedPreferences prefs(@NonNull Context context)
  {
    return context.getApplicationContext().getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
  }

  public static boolean isEnabled(@NonNull Context context)
  {
    return prefs(context).getBoolean(KEY_ENABLED, false);
  }

  public static void applyCurrentState(@NonNull Context context)
  {
    if (isEnabled(context))
    {
      RoutingOptions.addOption(RoadType.Motorway, Router.Vehicle);
      Framework.nativeSetMaxCarSpeedMph(GOVERNED_SPEED_MPH);
    }
    else
    {
      Framework.nativeSetMaxCarSpeedMph(0.0);
    }
  }

  public static void setEnabled(@NonNull Context context, boolean enabled)
  {
    SharedPreferences sp = prefs(context);
    boolean currentlyEnabled = sp.getBoolean(KEY_ENABLED, false);
    if (enabled == currentlyEnabled)
    {
      applyCurrentState(context);
      return;
    }

    if (enabled)
    {
      boolean prevAvoid = RoutingOptions.hasOption(RoadType.Motorway, Router.Vehicle);
      sp.edit().putBoolean(KEY_PREV_AVOID_MOTORWAY, prevAvoid).putBoolean(KEY_ENABLED, true).apply();
      RoutingOptions.addOption(RoadType.Motorway, Router.Vehicle);
      Framework.nativeSetMaxCarSpeedMph(GOVERNED_SPEED_MPH);
    }
    else
    {
      boolean prevAvoid = sp.getBoolean(KEY_PREV_AVOID_MOTORWAY, false);
      sp.edit().putBoolean(KEY_ENABLED, false).apply();
      if (!prevAvoid)
        RoutingOptions.removeOption(RoadType.Motorway, Router.Vehicle);
      Framework.nativeSetMaxCarSpeedMph(0.0);
    }

    for (StateListener listener : sListeners)
      listener.onWorkModeChanged(enabled);
  }

  public static boolean toggle(@NonNull Context context)
  {
    boolean next = !isEnabled(context);
    setEnabled(context, next);
    return next;
  }

  public static void addListener(@NonNull StateListener listener)
  {
    sListeners.add(listener);
  }

  public static void removeListener(@NonNull StateListener listener)
  {
    sListeners.remove(listener);
  }

  public static void showInfoDialog(@NonNull Context context, @Nullable Runnable onChanged)
  {
    final boolean enabled = isEnabled(context);
    new AlertDialog.Builder(context)
        .setTitle(R.string.work_mode_title)
        .setMessage(R.string.work_mode_dialog_message)
        .setPositiveButton(enabled ? R.string.work_mode_turn_off : R.string.work_mode_turn_on, (d, w) -> {
          setEnabled(context, !enabled);
          if (onChanged != null)
            onChanged.run();
        })
        .setNegativeButton(R.string.cancel, null)
        .show();
  }
}
