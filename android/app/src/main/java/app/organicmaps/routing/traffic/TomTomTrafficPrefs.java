package app.organicmaps.routing.traffic;

import android.app.AlertDialog;
import android.content.Context;
import android.content.SharedPreferences;
import android.text.InputType;
import android.text.TextUtils;
import android.widget.EditText;
import android.widget.LinearLayout;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import app.organicmaps.R;

/**
 * Stores opt-in TomTom live traffic settings privately on-device.
 * Live traffic is disabled by default so the app makes no traffic network calls unless enabled.
 */
public final class TomTomTrafficPrefs
{
  private static final String PREFS_NAME = "comaps_custom_traffic";
  private static final String KEY_ENABLED = "traffic_enabled";
  private static final String KEY_API_KEY = "tomtom_api_key";

  private TomTomTrafficPrefs() {}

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
  }

  @NonNull
  public static String getApiKey(@NonNull Context context)
  {
    String key = prefs(context).getString(KEY_API_KEY, "");
    return key == null ? "" : key.trim();
  }

  public static boolean hasApiKey(@NonNull Context context)
  {
    return !TextUtils.isEmpty(getApiKey(context));
  }

  public static void setApiKey(@NonNull Context context, @Nullable String apiKey)
  {
    String clean = apiKey == null ? "" : apiKey.trim();
    prefs(context).edit().putString(KEY_API_KEY, clean).apply();
  }

  public static void showApiKeyDialog(@NonNull Context context, @Nullable Runnable onChanged)
  {
    LinearLayout layout = new LinearLayout(context);
    layout.setOrientation(LinearLayout.VERTICAL);
    int pad = (int) (16 * context.getResources().getDisplayMetrics().density);
    layout.setPadding(pad, pad / 2, pad, 0);

    EditText input = new EditText(context);
    input.setHint(R.string.pref_tomtom_api_key_title);
    input.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
    String current = getApiKey(context);
    if (!current.isEmpty())
      input.setText(current);
    layout.addView(input);

    AlertDialog.Builder builder = new AlertDialog.Builder(context)
                                      .setTitle(R.string.pref_tomtom_api_key_title)
                                      .setMessage(R.string.pref_tomtom_traffic_enabled_summary)
                                      .setView(layout)
                                      .setPositiveButton(R.string.save, (d, w) -> {
                                        setApiKey(context, input.getText().toString());
                                        if (onChanged != null)
                                          onChanged.run();
                                      })
                                      .setNegativeButton(R.string.cancel, null);

    if (!current.isEmpty())
    {
      builder.setNeutralButton(R.string.delete, (d, w) -> {
        setApiKey(context, "");
        setEnabled(context, false);
        if (onChanged != null)
          onChanged.run();
      });
    }

    builder.show();
  }
}
