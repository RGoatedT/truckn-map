package app.organicmaps.routing.traffic;

import android.app.Activity;
import android.content.Context;
import android.text.SpannableString;
import android.text.Spanned;
import android.text.TextUtils;
import android.text.style.ForegroundColorSpan;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import app.organicmaps.R;
import app.organicmaps.sdk.Framework;
import app.organicmaps.sdk.bookmarks.data.MapObject;
import app.organicmaps.sdk.settings.UnitLocale;
import app.organicmaps.sdk.util.concurrency.UiThread;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import java.text.DateFormat;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.TimeZone;

/**
 * Manages color-coded TomTom incident pins along the selected route using CoMaps's built-in
 * tappable ApiMarkPoint markers, plus the details dialog and ordered incident list dialog.
 */
public final class TomTomIncidentOverlay
{
  private static final double MATCH_PIN_METERS = 35.0;
  private static final int JUMP_ZOOM_LEVEL = 13;

  @NonNull
  private static List<TomTomTrafficClient.IncidentDetail> sActiveIncidents = Collections.emptyList();

  private TomTomIncidentOverlay() {}

  public static void showIncidents(@Nullable List<TomTomTrafficClient.IncidentDetail> incidents)
  {
    if (incidents == null || incidents.isEmpty())
    {
      clear();
      return;
    }

    sActiveIncidents = new ArrayList<>(incidents);
    int n = sActiveIncidents.size();
    double[] latLons = new double[n * 2];
    String[] titles = new String[n];
    String[] styles = new String[n];

    for (int i = 0; i < n; i++)
    {
      TomTomTrafficClient.IncidentDetail inc = sActiveIncidents.get(i);
      latLons[i * 2] = inc.lat;
      latLons[i * 2 + 1] = inc.lon;
      titles[i] = inc.getPinTitle();
      styles[i] = inc.getPinStyle();
    }

    Framework.nativeSetTrafficIncidentPoints(latLons, titles, styles);
  }

  public static void clear()
  {
    if (sActiveIncidents.isEmpty())
      return;
    sActiveIncidents = Collections.emptyList();
    Framework.nativeClearApiPoints();
  }

  @NonNull
  public static List<TomTomTrafficClient.IncidentDetail> getActiveIncidents()
  {
    return sActiveIncidents;
  }

  @Nullable
  public static TomTomTrafficClient.IncidentDetail findIncidentAt(@NonNull MapObject mapObject)
  {
    if (mapObject.getMapObjectType() != MapObject.API_POINT || sActiveIncidents.isEmpty())
      return null;

    double lat = mapObject.getLat();
    double lon = mapObject.getLon();
    String tappedTitle = mapObject.getTitle();

    TomTomTrafficClient.IncidentDetail best = null;
    double bestDist = MATCH_PIN_METERS;
    for (TomTomTrafficClient.IncidentDetail inc : sActiveIncidents)
    {
      double d = TomTomTrafficClient.approxMeters(lat, lon, inc.lat, inc.lon);
      if (d <= MATCH_PIN_METERS)
      {
        boolean exactTitle = !TextUtils.isEmpty(tappedTitle) && tappedTitle.equals(inc.getPinTitle());
        if (exactTitle || best == null || d < bestDist)
        {
          best = inc;
          bestDist = d;
          if (exactTitle && d < 5.0)
            return inc;
        }
      }
    }
    return best;
  }

  public static void showIncidentListDialog(@NonNull Activity activity,
                                            @NonNull List<TomTomTrafficClient.IncidentDetail> incidents)
  {
    if (incidents.isEmpty() || activity.isFinishing())
      return;

    CharSequence[] items = new CharSequence[incidents.size()];
    for (int i = 0; i < incidents.size(); i++)
    {
      items[i] = formatListRow(activity, incidents.get(i));
    }

    new MaterialAlertDialogBuilder(activity)
        .setTitle(activity.getString(R.string.traffic_incidents_list_title, incidents.size()))
        .setItems(items, (dialog, which) -> {
          TomTomTrafficClient.IncidentDetail selected = incidents.get(which);
          Framework.nativeSetViewportCenter(selected.lat, selected.lon, JUMP_ZOOM_LEVEL);
          UiThread.runLater(() -> showIncidentDetailsDialog(activity, selected, () -> {
            showIncidentListDialog(activity, incidents);
          }), 120);
        })
        .setNegativeButton(R.string.close, null)
        .show();
  }

  public static void showIncidentDetailsDialog(@NonNull Context context,
                                               @NonNull TomTomTrafficClient.IncidentDetail inc,
                                               @Nullable Runnable onBackToList)
  {
    StringBuilder msg = new StringBuilder();

    int delayMin = Math.round(inc.delaySeconds / 60.0f);
    msg.append("Severity: ").append(inc.getSeverityLabel());
    if (delayMin > 0)
      msg.append("  •  +").append(delayMin).append(" min delay");
    msg.append('\n');

    if (inc.distanceAlongRouteMeters >= 100.0)
      msg.append("Along route: ").append(formatDistance(inc.distanceAlongRouteMeters)).append('\n');

    if (inc.lengthMeters >= 50.0)
      msg.append("Affected length: ").append(formatDistance(inc.lengthMeters)).append('\n');

    if (!inc.roadNumbers.isEmpty())
      msg.append("Road: ").append(TextUtils.join(", ", inc.roadNumbers)).append('\n');

    if (inc.from != null || inc.to != null)
    {
      msg.append("Stretch: ");
      if (inc.from != null && inc.to != null)
        msg.append(inc.from).append(" → ").append(inc.to);
      else
        msg.append(inc.from != null ? inc.from : inc.to);
      msg.append('\n');
    }

    if (!inc.eventDescriptions.isEmpty())
    {
      msg.append("\nDetails:\n");
      for (String desc : inc.eventDescriptions)
        msg.append("• ").append(desc).append('\n');
    }

    String startFmt = formatIsoTime(inc.startTime);
    String endFmt = formatIsoTime(inc.endTime);
    if (startFmt != null || endFmt != null)
    {
      msg.append('\n');
      if (startFmt != null)
        msg.append("Reported: ").append(startFmt).append('\n');
      if (endFmt != null)
        msg.append("Expected end: ").append(endFmt).append('\n');
    }

    MaterialAlertDialogBuilder builder = new MaterialAlertDialogBuilder(context)
        .setTitle(inc.getPinTitle())
        .setMessage(msg.toString().trim())
        .setPositiveButton(R.string.close, null);

    if (onBackToList != null)
      builder.setNeutralButton(R.string.traffic_all_incidents, (d, w) -> onBackToList.run());

    builder.show();
  }

  @NonNull
  private static CharSequence formatListRow(@NonNull Context context,
                                            @NonNull TomTomTrafficClient.IncidentDetail inc)
  {
    StringBuilder line1 = new StringBuilder();
    line1.append("● ").append(inc.getPinTitle());
    int delayMin = Math.round(inc.delaySeconds / 60.0f);
    if (delayMin > 0)
      line1.append(" (+").append(delayMin).append(" min)");

    StringBuilder line2 = new StringBuilder();
    if (inc.distanceAlongRouteMeters >= 100.0)
      line2.append(formatDistance(inc.distanceAlongRouteMeters)).append(" along route");
    if (!inc.eventDescriptions.isEmpty())
    {
      if (line2.length() > 0)
        line2.append(" • ");
      line2.append(inc.eventDescriptions.get(0));
    }
    else if (inc.from != null)
    {
      if (line2.length() > 0)
        line2.append(" • ");
      line2.append(inc.from);
    }

    String text = (line2.length() > 0) ? line1.append('\n').append(line2).toString() : line1.toString();
    SpannableString spannable = new SpannableString(text);
    spannable.setSpan(new ForegroundColorSpan(inc.getAccentColorInt()), 0, 1, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
    return spannable;
  }

  @NonNull
  private static String formatDistance(double meters)
  {
    if (UnitLocale.getUnits() == UnitLocale.UNITS_FOOT)
    {
      double miles = meters / 1609.344;
      if (miles < 0.2)
        return String.format(Locale.US, "%d ft", Math.round(meters * 3.28084));
      return String.format(Locale.US, miles >= 10.0 ? "%.0f mi" : "%.1f mi", miles);
    }
    double km = meters / 1000.0;
    if (km < 1.0)
      return String.format(Locale.US, "%d m", Math.round(meters));
    return String.format(Locale.US, km >= 10.0 ? "%.0f km" : "%.1f km", km);
  }

  @Nullable
  private static String formatIsoTime(@Nullable String iso)
  {
    if (TextUtils.isEmpty(iso))
      return null;

    String[] patterns = {"yyyy-MM-dd'T'HH:mm:ss'Z'", "yyyy-MM-dd'T'HH:mm:ss.SSS'Z'",
                         "yyyy-MM-dd'T'HH:mm'Z'"};
    for (String pattern : patterns)
    {
      try
      {
        SimpleDateFormat parser = new SimpleDateFormat(pattern, Locale.US);
        parser.setTimeZone(TimeZone.getTimeZone("UTC"));
        Date date = parser.parse(iso);
        if (date != null)
          return DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT).format(date);
      }
      catch (Exception ignored)
      {
        // Try next ISO pattern.
      }
    }
    return iso;
  }
}
