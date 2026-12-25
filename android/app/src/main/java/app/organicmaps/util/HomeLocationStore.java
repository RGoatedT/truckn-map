package app.organicmaps.util;

import android.app.AlertDialog;
import android.content.Context;
import android.content.SharedPreferences;
import android.location.Location;
import android.text.InputType;
import android.text.TextUtils;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.Toast;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import app.organicmaps.MwmApplication;
import app.organicmaps.R;
import app.organicmaps.sdk.Framework;
import app.organicmaps.sdk.bookmarks.data.FeatureId;
import app.organicmaps.sdk.bookmarks.data.MapObject;
import java.util.Locale;

/**
 * Stores the user's Home location strictly on-device in private SharedPreferences.
 */
public final class HomeLocationStore
{
  private static final String PREFS_NAME = "comaps_custom_home";
  private static final String KEY_SET = "home_is_set";
  private static final String KEY_LAT = "home_lat";
  private static final String KEY_LON = "home_lon";
  private static final String KEY_LABEL = "home_label";

  private HomeLocationStore() {}

  private static SharedPreferences prefs(@NonNull Context context)
  {
    return context.getApplicationContext().getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
  }

  public static boolean hasHome(@NonNull Context context)
  {
    return prefs(context).getBoolean(KEY_SET, false);
  }

  public static double getHomeLat(@NonNull Context context)
  {
    return Double.longBitsToDouble(prefs(context).getLong(KEY_LAT, Double.doubleToRawLongBits(0.0)));
  }

  public static double getHomeLon(@NonNull Context context)
  {
    return Double.longBitsToDouble(prefs(context).getLong(KEY_LON, Double.doubleToRawLongBits(0.0)));
  }

  @NonNull
  public static String getHomeLabel(@NonNull Context context)
  {
    String label = prefs(context).getString(KEY_LABEL, null);
    if (TextUtils.isEmpty(label))
      return context.getString(R.string.quick_home_title);
    return label;
  }

  public static void setHome(@NonNull Context context, double lat, double lon, @Nullable String label)
  {
    String safeLabel = TextUtils.isEmpty(label) ? context.getString(R.string.quick_home_title) : label.trim();
    prefs(context)
        .edit()
        .putBoolean(KEY_SET, true)
        .putLong(KEY_LAT, Double.doubleToRawLongBits(lat))
        .putLong(KEY_LON, Double.doubleToRawLongBits(lon))
        .putString(KEY_LABEL, safeLabel)
        .apply();
  }

  public static void clearHome(@NonNull Context context)
  {
    prefs(context).edit().clear().apply();
  }

  @Nullable
  public static MapObject toMapObject(@NonNull Context context)
  {
    if (!hasHome(context))
      return null;
    double lat = getHomeLat(context);
    double lon = getHomeLon(context);
    String label = getHomeLabel(context);
    return MapObject.createMapObject(FeatureId.EMPTY, MapObject.API_POINT, label, "", lat, lon);
  }

  @NonNull
  public static String getSummary(@NonNull Context context)
  {
    if (!hasHome(context))
      return context.getString(R.string.quick_home_not_set);
    return String.format(Locale.US, "%s (%.5f, %.5f)", getHomeLabel(context), getHomeLat(context),
                         getHomeLon(context));
  }

  public static void showSetupDialog(@NonNull Context context, @Nullable Runnable onChanged)
  {
    final boolean alreadySet = hasHome(context);
    final String[] items = alreadySet
                               ? new String[] {
                                   context.getString(R.string.quick_home_set_current),
                                   context.getString(R.string.quick_home_set_center),
                                   context.getString(R.string.quick_home_enter_coords),
                                   context.getString(R.string.quick_home_clear),
                               }
                               : new String[] {
                                   context.getString(R.string.quick_home_set_current),
                                   context.getString(R.string.quick_home_set_center),
                                   context.getString(R.string.quick_home_enter_coords),
                               };

    new AlertDialog.Builder(context)
        .setTitle(R.string.quick_home_dialog_title)
        .setItems(items, (dialog, which) -> {
          if (which == 0)
          {
            Location loc = MwmApplication.from(context).getLocationHelper().getSavedLocation();
            if (loc == null)
            {
              Toast.makeText(context, R.string.quick_home_no_gps, Toast.LENGTH_SHORT).show();
              return;
            }
            setHome(context, loc.getLatitude(), loc.getLongitude(), context.getString(R.string.quick_home_title));
            Toast.makeText(context, R.string.quick_home_saved, Toast.LENGTH_SHORT).show();
            if (onChanged != null)
              onChanged.run();
          }
          else if (which == 1)
          {
            double[] center = Framework.nativeGetScreenRectCenter();
            if (center == null || center.length < 2)
              return;
            setHome(context, center[0], center[1], context.getString(R.string.quick_home_title));
            Toast.makeText(context, R.string.quick_home_saved, Toast.LENGTH_SHORT).show();
            if (onChanged != null)
              onChanged.run();
          }
          else if (which == 2)
          {
            showCoordinatesDialog(context, onChanged);
          }
          else if (which == 3 && alreadySet)
          {
            clearHome(context);
            Toast.makeText(context, R.string.quick_home_cleared, Toast.LENGTH_SHORT).show();
            if (onChanged != null)
              onChanged.run();
          }
        })
        .setNegativeButton(R.string.cancel, null)
        .show();
  }

  private static void showCoordinatesDialog(@NonNull Context context, @Nullable Runnable onChanged)
  {
    LinearLayout layout = new LinearLayout(context);
    layout.setOrientation(LinearLayout.VERTICAL);
    int pad = (int) (16 * context.getResources().getDisplayMetrics().density);
    layout.setPadding(pad, pad / 2, pad, 0);

    EditText latInput = new EditText(context);
    latInput.setHint(R.string.quick_home_lat_hint);
    latInput.setInputType(InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_DECIMAL
                          | InputType.TYPE_NUMBER_FLAG_SIGNED);
    if (hasHome(context))
      latInput.setText(String.format(Locale.US, "%.6f", getHomeLat(context)));

    EditText lonInput = new EditText(context);
    lonInput.setHint(R.string.quick_home_lon_hint);
    lonInput.setInputType(InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_DECIMAL
                          | InputType.TYPE_NUMBER_FLAG_SIGNED);
    if (hasHome(context))
      lonInput.setText(String.format(Locale.US, "%.6f", getHomeLon(context)));

    EditText labelInput = new EditText(context);
    labelInput.setHint(R.string.quick_home_label_hint);
    if (hasHome(context))
      labelInput.setText(getHomeLabel(context));

    layout.addView(latInput);
    layout.addView(lonInput);
    layout.addView(labelInput);

    new AlertDialog.Builder(context)
        .setTitle(R.string.quick_home_enter_coords)
        .setView(layout)
        .setPositiveButton(R.string.save, (d, w) -> {
          try
          {
            double lat = Double.parseDouble(latInput.getText().toString().trim());
            double lon = Double.parseDouble(lonInput.getText().toString().trim());
            if (lat < -90.0 || lat > 90.0 || lon < -180.0 || lon > 180.0)
              throw new IllegalArgumentException("Out of range");
            setHome(context, lat, lon, labelInput.getText().toString());
            Toast.makeText(context, R.string.quick_home_saved, Toast.LENGTH_SHORT).show();
            if (onChanged != null)
              onChanged.run();
          }
          catch (Exception e)
          {
            Toast.makeText(context, R.string.quick_home_invalid_coords, Toast.LENGTH_SHORT).show();
          }
        })
        .setNegativeButton(R.string.cancel, null)
        .show();
  }
}
