package app.organicmaps.routing;

import static app.organicmaps.sdk.util.Utils.dimen;

import android.annotation.SuppressLint;
import android.app.Activity;
import android.content.Context;
import android.content.res.Resources;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.text.Spannable;
import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.TextUtils;
import android.text.style.AbsoluteSizeSpan;
import android.text.style.ForegroundColorSpan;
import android.text.style.StyleSpan;
import android.text.style.TypefaceSpan;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Toast;
import androidx.annotation.IdRes;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.appcompat.content.res.AppCompatResources;
import androidx.core.content.ContextCompat;
import androidx.recyclerview.widget.RecyclerView;
import app.organicmaps.MwmApplication;
import app.organicmaps.R;
import app.organicmaps.routing.traffic.TomTomIncidentOverlay;
import app.organicmaps.routing.traffic.TomTomTrafficClient;
import app.organicmaps.routing.traffic.TomTomTrafficPrefs;
import app.organicmaps.sdk.Framework;
import app.organicmaps.sdk.bookmarks.data.DistanceAndAzimut;
import app.organicmaps.sdk.routing.AlternativeRouteInfo;
import app.organicmaps.sdk.routing.RouteMarkData;
import app.organicmaps.sdk.routing.RouteMarkType;
import app.organicmaps.sdk.routing.RoutingController;
import app.organicmaps.sdk.routing.RoutingInfo;
import app.organicmaps.sdk.routing.TransitRouteInfo;
import app.organicmaps.sdk.routing.TransitStepInfo;
import app.organicmaps.sdk.settings.UnitLocale;
import app.organicmaps.sdk.util.Distance;
import app.organicmaps.util.Graphics;
import app.organicmaps.util.ThemeUtils;
import app.organicmaps.util.UiUtils;
import app.organicmaps.util.Utils;
import app.organicmaps.widget.recycler.DotDividerItemDecoration;
import app.organicmaps.widget.recycler.MultilineLayoutManager;
import com.google.android.material.button.MaterialButton;
import com.google.android.material.imageview.ShapeableImageView;
import com.google.android.material.textview.MaterialTextView;
import java.util.LinkedList;
import java.util.List;
import java.util.Locale;

final class RoutingBottomMenuController implements View.OnClickListener
{
  private static final String STATE_ALTITUDE_CHART_SHOWN = "altitude_chart_shown";
  private static final String STATE_ERROR = "error";

  @NonNull
  private final Activity mContext;
  @NonNull
  private final View mTimeElevationLine;
  @NonNull
  private final View mAltitudeChartFrame;
  @NonNull
  private final View mTransitFrame;
  @NonNull
  private final MaterialTextView mError;
  @NonNull
  private final MaterialButton mStart;
  @NonNull
  private final ShapeableImageView mAltitudeChart;
  @NonNull
  private final MaterialTextView mTime;
  @NonNull
  private final MaterialTextView mAltitudeDifference;
  @NonNull
  private final MaterialTextView mTimeVehicle;
  @Nullable
  private final MaterialTextView mArrival;
  @NonNull
  private final View mActionFrame;
  @NonNull
  private final MaterialTextView mActionMessage;
  @NonNull
  private final View mActionButton;
  @NonNull
  private final ShapeableImageView mActionIcon;
  @NonNull
  private final DotDividerItemDecoration mTransitViewDecorator;

  @Nullable
  private final RoutingBottomMenuListener mListener;
  @Nullable
  private final View mTrafficStatusRow;
  @Nullable
  private final MaterialTextView mTrafficStatusChip;
  @Nullable
  private final MaterialTextView mTrafficIncidentSummary;
  @Nullable
  private final View mAltRoutesScroll;
  @Nullable
  private final LinearLayout mAltRoutesContainer;
  @Nullable
  private TomTomTrafficClient.TrafficResult mLastTrafficResult;
  private int mLastTrafficRoutesCount = -1;
  private int mTrafficRequestSeq = 0;

  @NonNull
  static RoutingBottomMenuController newInstance(@NonNull Activity activity, @NonNull View frame,
                                                 @NonNull RoutingBottomMenuListener listener)
  {
    View altitudeChartFrame = getViewById(activity, frame, R.id.altitude_chart_panel);
    View timeElevationLine = getViewById(activity, frame, R.id.time_elevation_line);
    View transitFrame = getViewById(activity, frame, R.id.transit_panel);
    MaterialTextView error = (MaterialTextView) getViewById(activity, frame, R.id.error);
    MaterialButton start = (MaterialButton) getViewById(activity, frame, R.id.start);
    ShapeableImageView altitudeChart = (ShapeableImageView) getViewById(activity, frame, R.id.altitude_chart);
    MaterialTextView time = (MaterialTextView) getViewById(activity, frame, R.id.time);
    MaterialTextView timeVehicle = (MaterialTextView) getViewById(activity, frame, R.id.time_vehicle);
    MaterialTextView altitudeDifference = (MaterialTextView) getViewById(activity, frame, R.id.altitude_difference);
    MaterialTextView arrival = (MaterialTextView) getViewById(activity, frame, R.id.arrival);
    View actionFrame = getViewById(activity, frame, R.id.routing_action_frame);

    return new RoutingBottomMenuController(activity, altitudeChartFrame, timeElevationLine, transitFrame, error, start,
                                           altitudeChart, time, altitudeDifference, timeVehicle, arrival, actionFrame,
                                           listener);
  }

  @NonNull
  private static View getViewById(@NonNull Activity activity, @NonNull View frame, @IdRes int resourceId)
  {
    View view = frame.findViewById(resourceId);
    return view == null ? activity.findViewById(resourceId) : view;
  }

  private RoutingBottomMenuController(@NonNull Activity context, @NonNull View altitudeChartFrame,
                                      @NonNull View timeElevationLine, @NonNull View transitFrame,
                                      @NonNull MaterialTextView error, @NonNull MaterialButton start,
                                      @NonNull ShapeableImageView altitudeChart, @NonNull MaterialTextView time,
                                      @NonNull MaterialTextView altitudeDifference,
                                      @NonNull MaterialTextView timeVehicle, @Nullable MaterialTextView arrival,
                                      @NonNull View actionFrame, @Nullable RoutingBottomMenuListener listener)
  {
    mContext = context;
    mAltitudeChartFrame = altitudeChartFrame;
    mTimeElevationLine = timeElevationLine;
    mTransitFrame = transitFrame;
    mError = error;
    mStart = start;
    mAltitudeChart = altitudeChart;
    mTime = time;
    mAltitudeDifference = altitudeDifference;
    mTimeVehicle = timeVehicle;
    mArrival = arrival;
    mActionFrame = actionFrame;
    mActionMessage = actionFrame.findViewById(R.id.tv__message);
    mActionButton = actionFrame.findViewById(R.id.btn__my_position_use);
    mActionButton.setOnClickListener(this);
    View actionSearchButton = actionFrame.findViewById(R.id.btn__search_point);
    actionSearchButton.setOnClickListener(this);
    mActionIcon = mActionButton.findViewById(R.id.iv__icon);
    UiUtils.hide(mAltitudeChartFrame, mActionFrame);
    mListener = listener;
    int dividerRes = ThemeUtils.getResource(mContext, R.attr.transitStepDivider);
    Drawable dividerDrawable = ContextCompat.getDrawable(mContext, dividerRes);
    Resources res = mContext.getResources();
    mTransitViewDecorator =
        new DotDividerItemDecoration(dividerDrawable, res.getDimensionPixelSize(R.dimen.margin_base),
                                     res.getDimensionPixelSize(R.dimen.margin_half));
    MaterialButton manageRouteButton = altitudeChartFrame.findViewById(R.id.btn__manage_route);
    manageRouteButton.setOnClickListener(this);

    MaterialButton directionsPreviewButton = altitudeChartFrame.findViewById(R.id.btn__directions_preview);
    directionsPreviewButton.setOnClickListener(this);

    MaterialButton saveButton = altitudeChartFrame.findViewById(R.id.btn__save);
    saveButton.setOnClickListener(this);

    mTrafficStatusRow = altitudeChartFrame.findViewById(R.id.traffic_status_row);
    mTrafficStatusChip = altitudeChartFrame.findViewById(R.id.traffic_status_chip);
    mTrafficIncidentSummary = altitudeChartFrame.findViewById(R.id.traffic_incident_summary);
    mAltRoutesScroll = altitudeChartFrame.findViewById(R.id.alt_routes_scroll);
    mAltRoutesContainer = altitudeChartFrame.findViewById(R.id.alt_routes_container);
    if (mTrafficStatusChip != null)
      mTrafficStatusChip.setOnClickListener(v -> onTrafficChipClick());
  }

  void showAltitudeChartAndRoutingDetails()
  {
    UiUtils.hide(mError, mActionFrame, mAltitudeChart, mTimeElevationLine, mTransitFrame);

    mLastTrafficResult = null;
    mLastTrafficRoutesCount = -1;

    if (!RoutingController.get().isVehicleRouterType() && !RoutingController.get().isRulerRouterType())
      showRouteAltitudeChart();
    showRoutingDetails();
    refreshAlternativeRoutesAndTraffic(true);
    UiUtils.show(mAltitudeChartFrame);
    MaterialButton saveButton = mAltitudeChartFrame.findViewById(R.id.btn__save);
    saveButton.setContentDescription(mContext.getString(R.string.save));
    saveButton.setIcon(AppCompatResources.getDrawable(mContext, R.drawable.ic_bookmark_add));
    saveButton.setEnabled(true);
  }

  void hideAltitudeChartAndRoutingDetails()
  {
    mTrafficRequestSeq++;
    mLastTrafficResult = null;
    mLastTrafficRoutesCount = -1;
    UiUtils.hide(mAltitudeChartFrame, mTransitFrame);
  }

  void refreshAlternativeRoutes()
  {
    showRoutingDetails();
    refreshAlternativeRoutesAndTraffic(false);
  }

  private void onTrafficChipClick()
  {
    if (TomTomTrafficPrefs.isEnabled(mContext))
    {
      TomTomTrafficPrefs.setEnabled(mContext, false);
      mTrafficRequestSeq++;
      mLastTrafficResult = null;
      refreshAlternativeRoutesAndTraffic(false);
      return;
    }

    if (!TomTomTrafficPrefs.hasApiKey(mContext))
    {
      Toast.makeText(mContext, R.string.traffic_key_needed, Toast.LENGTH_SHORT).show();
      TomTomTrafficPrefs.showApiKeyDialog(mContext, () -> {
        if (TomTomTrafficPrefs.hasApiKey(mContext))
        {
          TomTomTrafficPrefs.setEnabled(mContext, true);
          refreshAlternativeRoutesAndTraffic(true);
        }
      });
      return;
    }

    TomTomTrafficPrefs.setEnabled(mContext, true);
    refreshAlternativeRoutesAndTraffic(true);
  }

  private void refreshAlternativeRoutesAndTraffic(boolean forceFetch)
  {
    final AlternativeRouteInfo[] routes = RoutingController.get().getAlternativeRoutes();
    final boolean isVehicle = RoutingController.get().isVehicleRouterType();

    if (mTrafficStatusRow != null)
      UiUtils.showIf(isVehicle, mTrafficStatusRow);

    if (isVehicle && (forceFetch || (mLastTrafficRoutesCount != routes.length && TomTomTrafficPrefs.isEnabled(mContext))))
    {
      mLastTrafficRoutesCount = routes.length;
      if (TomTomTrafficPrefs.isEnabled(mContext) && TomTomTrafficPrefs.hasApiKey(mContext))
      {
        requestTrafficUpdate(routes);
      }
      else
      {
        mLastTrafficResult = null;
      }
    }

    updateTrafficStatusViews(routes);
    renderAlternativeRouteCards(routes);
  }

  private void requestTrafficUpdate(@NonNull AlternativeRouteInfo[] routes)
  {
    final int seq = ++mTrafficRequestSeq;
    if (mTrafficStatusChip != null)
    {
      mTrafficStatusChip.setText(R.string.traffic_checking);
      mTrafficStatusChip.setTextColor(ThemeUtils.getColor(mContext, android.R.attr.textColorSecondary));
    }
    if (mTrafficIncidentSummary != null)
      UiUtils.hide(mTrafficIncidentSummary);

    TomTomTrafficClient.checkTraffic(mContext, routes, result -> {
      if (seq != mTrafficRequestSeq)
        return;
      mLastTrafficResult = result;
      AlternativeRouteInfo[] latest = RoutingController.get().getAlternativeRoutes();
      updateTrafficStatusViews(latest);
      renderAlternativeRouteCards(latest);
    });
  }

  private void updateTrafficStatusViews(@NonNull AlternativeRouteInfo[] routes)
  {
    if (mTrafficStatusChip == null)
      return;

    final int accent = ThemeUtils.getColor(mContext, com.google.android.material.R.attr.colorSecondary);
    final int secondaryText = ThemeUtils.getColor(mContext, android.R.attr.textColorSecondary);

    if (!TomTomTrafficPrefs.isEnabled(mContext))
    {
      mTrafficStatusChip.setText(R.string.traffic_off_private);
      mTrafficStatusChip.setTextColor(secondaryText);
      stylePill(mTrafficStatusChip, Color.TRANSPARENT, secondaryText, 1);
      if (mTrafficIncidentSummary != null)
      {
        mTrafficIncidentSummary.setOnClickListener(null);
        UiUtils.hide(mTrafficIncidentSummary);
      }
      TomTomIncidentOverlay.clear();
      return;
    }

    if (mLastTrafficResult == null)
    {
      mTrafficStatusChip.setText(R.string.traffic_checking);
      mTrafficStatusChip.setTextColor(secondaryText);
      stylePill(mTrafficStatusChip, Color.TRANSPARENT, secondaryText, 1);
      if (mTrafficIncidentSummary != null)
      {
        mTrafficIncidentSummary.setOnClickListener(null);
        UiUtils.hide(mTrafficIncidentSummary);
      }
      return;
    }

    switch (mLastTrafficResult.status)
    {
    case OK ->
    {
      int selectedIndex = 0;
      for (AlternativeRouteInfo r : routes)
      {
        if (r.isSelected)
        {
          selectedIndex = r.index;
          break;
        }
      }
      TomTomTrafficClient.RouteTrafficSummary summary = mLastTrafficResult.byRouteIndex.get(selectedIndex);
      if (summary == null || summary.incidentCount == 0)
      {
        int green = Color.parseColor("#2E7D32");
        mTrafficStatusChip.setText(R.string.traffic_clear);
        mTrafficStatusChip.setTextColor(green);
        stylePill(mTrafficStatusChip, Color.TRANSPARENT, green, 1);
        if (mTrafficIncidentSummary != null)
        {
          mTrafficIncidentSummary.setOnClickListener(null);
          UiUtils.hide(mTrafficIncidentSummary);
        }
        TomTomIncidentOverlay.clear();
      }
      else
      {
        int delayMin = Math.round(summary.delaySeconds / 60.0f);
        int badgeColor = (summary.maxMagnitude >= 3 || delayMin >= 10) ? Color.parseColor("#C62828")
                                                                       : Color.parseColor("#EF6C00");
        String label = delayMin > 0 ? mContext.getString(R.string.traffic_delay_min, delayMin)
                                    : mContext.getString(R.string.traffic_incidents_count, summary.incidentCount);
        mTrafficStatusChip.setText(label);
        mTrafficStatusChip.setTextColor(badgeColor);
        stylePill(mTrafficStatusChip, Color.TRANSPARENT, badgeColor, 1);
        TomTomIncidentOverlay.showIncidents(summary.incidents);
        if (mTrafficIncidentSummary != null)
        {
          String baseSummary = !TextUtils.isEmpty(summary.topIncidentSummary)
                                   ? summary.topIncidentSummary
                                   : mContext.getString(R.string.traffic_incidents_count, summary.incidentCount);
          mTrafficIncidentSummary.setText(
              mContext.getString(R.string.traffic_tap_for_list, baseSummary, summary.incidents.size()));
          mTrafficIncidentSummary.setOnClickListener(
              v -> TomTomIncidentOverlay.showIncidentListDialog(mContext, summary.incidents));
          UiUtils.show(mTrafficIncidentSummary);
        }
      }
    }
    case INVALID_KEY ->
    {
      int red = Color.parseColor("#C62828");
      mTrafficStatusChip.setText(R.string.traffic_invalid_key);
      mTrafficStatusChip.setTextColor(red);
      stylePill(mTrafficStatusChip, Color.TRANSPARENT, red, 1);
      if (mTrafficIncidentSummary != null)
      {
        mTrafficIncidentSummary.setOnClickListener(null);
        UiUtils.hide(mTrafficIncidentSummary);
      }
      TomTomIncidentOverlay.clear();
    }
    case NO_API_KEY ->
    {
      mTrafficStatusChip.setText(R.string.traffic_key_needed);
      mTrafficStatusChip.setTextColor(accent);
      stylePill(mTrafficStatusChip, Color.TRANSPARENT, accent, 1);
      if (mTrafficIncidentSummary != null)
      {
        mTrafficIncidentSummary.setOnClickListener(null);
        UiUtils.hide(mTrafficIncidentSummary);
      }
      TomTomIncidentOverlay.clear();
    }
    case ROUTE_TOO_LONG ->
    {
      mTrafficStatusChip.setText(R.string.traffic_route_too_long);
      mTrafficStatusChip.setTextColor(secondaryText);
      stylePill(mTrafficStatusChip, Color.TRANSPARENT, secondaryText, 1);
      if (mTrafficIncidentSummary != null)
      {
        mTrafficIncidentSummary.setOnClickListener(null);
        UiUtils.hide(mTrafficIncidentSummary);
      }
      TomTomIncidentOverlay.clear();
    }
    default ->
    {
      mTrafficStatusChip.setText(R.string.traffic_error_offline);
      mTrafficStatusChip.setTextColor(secondaryText);
      stylePill(mTrafficStatusChip, Color.TRANSPARENT, secondaryText, 1);
      if (mTrafficIncidentSummary != null)
      {
        mTrafficIncidentSummary.setOnClickListener(null);
        UiUtils.hide(mTrafficIncidentSummary);
      }
      TomTomIncidentOverlay.clear();
    }
    }
  }

  @SuppressLint("SetTextI18n")
  private void renderAlternativeRouteCards(@NonNull AlternativeRouteInfo[] routes)
  {
    if (mAltRoutesScroll == null || mAltRoutesContainer == null)
      return;

    mAltRoutesContainer.removeAllViews();
    if (routes.length <= 1)
    {
      UiUtils.hide(mAltRoutesScroll);
      return;
    }

    UiUtils.show(mAltRoutesScroll);
    final float density = mContext.getResources().getDisplayMetrics().density;
    final int accent = ThemeUtils.getColor(mContext, com.google.android.material.R.attr.colorSecondary);
    final int primaryText = ThemeUtils.getColor(mContext, android.R.attr.textColorPrimary);
    final int secondaryText = ThemeUtils.getColor(mContext, android.R.attr.textColorSecondary);

    for (AlternativeRouteInfo route : routes)
    {
      LinearLayout card = new LinearLayout(mContext);
      card.setOrientation(LinearLayout.VERTICAL);
      card.setGravity(Gravity.CENTER_VERTICAL);
      int padH = (int) (12 * density);
      int padV = (int) (6 * density);
      card.setPadding(padH, padV, padH, padV);

      GradientDrawable bg = new GradientDrawable();
      bg.setCornerRadius(10 * density);
      if (route.isSelected)
      {
        int fill = Color.argb(28, Color.red(accent), Color.green(accent), Color.blue(accent));
        bg.setColor(fill);
        bg.setStroke((int) (2 * density), accent);
      }
      else
      {
        bg.setColor(Color.TRANSPARENT);
        bg.setStroke((int) (1 * density), Color.argb(90, Color.red(secondaryText), Color.green(secondaryText),
                                                     Color.blue(secondaryText)));
      }
      card.setBackground(bg);

      MaterialTextView titleView = new MaterialTextView(mContext);
      String title = (route.index == 0) ? mContext.getString(R.string.alt_route_fastest)
                                        : mContext.getString(R.string.alt_route_number, route.index + 1);
      titleView.setText(title);
      titleView.setTextSize(12f);
      titleView.setTypeface(titleView.getTypeface(), Typeface.BOLD);
      titleView.setTextColor(route.isSelected ? accent : secondaryText);

      MaterialTextView statsView = new MaterialTextView(mContext);
      CharSequence eta = Utils.formatRoutingTime(mContext, route.timeSeconds, R.dimen.text_size_body_3);
      String dist = formatDistanceShort(route.distanceMeters);
      statsView.setText(eta + " • " + dist);
      statsView.setTextSize(13f);
      statsView.setTextColor(primaryText);

      card.addView(titleView);
      card.addView(statsView);

      if (mLastTrafficResult != null && mLastTrafficResult.status == TomTomTrafficClient.Status.OK)
      {
        TomTomTrafficClient.RouteTrafficSummary ts = mLastTrafficResult.byRouteIndex.get(route.index);
        MaterialTextView badge = new MaterialTextView(mContext);
        badge.setTextSize(11f);
        badge.setTypeface(badge.getTypeface(), Typeface.BOLD);
        if (ts == null || ts.incidentCount == 0)
        {
          badge.setText(R.string.traffic_clear);
          badge.setTextColor(Color.parseColor("#2E7D32"));
        }
        else
        {
          int delayMin = Math.round(ts.delaySeconds / 60.0f);
          badge.setText(delayMin > 0 ? mContext.getString(R.string.traffic_delay_min, delayMin)
                                     : mContext.getString(R.string.traffic_incidents_count, ts.incidentCount));
          badge.setTextColor((ts.maxMagnitude >= 3 || delayMin >= 10) ? Color.parseColor("#C62828")
                                                                    : Color.parseColor("#EF6C00"));
        }
        card.addView(badge);
      }

      LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT,
                                                                   ViewGroup.LayoutParams.WRAP_CONTENT);
      lp.setMarginEnd((int) (8 * density));
      card.setLayoutParams(lp);
      final int routeIndex = route.index;
      card.setOnClickListener(v -> {
        if (!route.isSelected)
          RoutingController.get().selectAlternativeRoute(routeIndex);
      });
      mAltRoutesContainer.addView(card);
    }
  }

  private void stylePill(@NonNull View view, int fillColor, int strokeColor, int strokeDp)
  {
    float density = mContext.getResources().getDisplayMetrics().density;
    GradientDrawable gd = new GradientDrawable();
    gd.setCornerRadius(14 * density);
    gd.setColor(fillColor);
    gd.setStroke((int) (strokeDp * density), Color.argb(150, Color.red(strokeColor), Color.green(strokeColor),
                                                        Color.blue(strokeColor)));
    view.setBackground(gd);
  }

  @NonNull
  private static String formatDistanceShort(double meters)
  {
    if (UnitLocale.getUnits() == UnitLocale.UNITS_FOOT)
    {
      double miles = meters / 1609.344;
      if (miles < 0.2)
        return String.format(Locale.US, "%d ft", Math.round(meters * 3.28084));
      return String.format(Locale.US, miles >= 10.0 ? "%.0f mi" : "%.1f mi", miles);
    }
    if (meters < 1000.0)
      return String.format(Locale.US, "%d m", Math.round(meters));
    double km = meters / 1000.0;
    return String.format(Locale.US, km >= 10.0 ? "%.0f km" : "%.1f km", km);
  }

  @SuppressLint("SetTextI18n")
  void showTransitInfo(@NonNull TransitRouteInfo info)
  {
    UiUtils.hide(mError, mAltitudeChartFrame, mActionFrame);
    showStartButton(false);
    UiUtils.show(mTransitFrame);
    RecyclerView rv = mTransitFrame.findViewById(R.id.transit_recycler_view);
    TransitStepAdapter adapter = new TransitStepAdapter();
    rv.setLayoutManager(new MultilineLayoutManager(mTransitFrame.getLayoutDirection()));
    rv.setNestedScrollingEnabled(false);
    rv.removeItemDecoration(mTransitViewDecorator);
    rv.addItemDecoration(mTransitViewDecorator);
    rv.setAdapter(adapter);
    adapter.setItems(info.getTransitSteps());

    scrollToBottom(rv);

    MaterialTextView totalTimeView = mTransitFrame.findViewById(R.id.total_time);
    totalTimeView.setText(Utils.formatRoutingTime(mContext, info.getTotalTime(), R.dimen.text_size_routing_number));
    View dotView = mTransitFrame.findViewById(R.id.dot);
    View pedestrianIcon = mTransitFrame.findViewById(R.id.pedestrian_icon);
    MaterialTextView distanceView = mTransitFrame.findViewById(R.id.total_distance);
    UiUtils.showIf(info.getTotalPedestrianTimeInSec() > 0, dotView, pedestrianIcon, distanceView);
    distanceView.setText(info.getTotalPedestrianDistance() + " " + info.getTotalPedestrianDistanceUnits());
  }

  @SuppressLint("SetTextI18n")
  void showRulerInfo(@NonNull RouteMarkData[] points, Distance totalLength)
  {
    UiUtils.hide(mError, mAltitudeChartFrame, mActionFrame, mAltitudeChartFrame);
    showStartButton(false);
    UiUtils.show(mTransitFrame);
    final RecyclerView rv = mTransitFrame.findViewById(R.id.transit_recycler_view);
    if (points.length > 2)
    {
      UiUtils.show(rv);
      final TransitStepAdapter adapter = new TransitStepAdapter();
      rv.setLayoutManager(new MultilineLayoutManager(mTransitFrame.getLayoutDirection()));
      rv.setNestedScrollingEnabled(false);
      rv.removeItemDecoration(mTransitViewDecorator);
      rv.addItemDecoration(mTransitViewDecorator);
      rv.setAdapter(adapter);
      adapter.setItems(pointsToRulerSteps(points));

      scrollToBottom(rv);
    }
    else
      UiUtils.hide(rv); // Show only distance between start and finish

    MaterialTextView totalTimeView = mTransitFrame.findViewById(R.id.total_time);
    totalTimeView.setText(mContext.getString(R.string.placepage_distance) + ": " + totalLength.mDistanceStr + " "
                          + totalLength.getUnitsStr(mContext));

    UiUtils.hide(mTransitFrame, R.id.dot);
    UiUtils.hide(mTransitFrame, R.id.pedestrian_icon);
    UiUtils.hide(mTransitFrame, R.id.total_distance);
  }

  // Create steps info to use in TransitStepAdapter.
  private List<TransitStepInfo> pointsToRulerSteps(RouteMarkData[] points)
  {
    List<TransitStepInfo> transitSteps = new LinkedList<>();
    for (int i = 1; i < points.length; i++)
    {
      RouteMarkData segmentStart = points[i - 1];
      RouteMarkData segmentEnd = points[i];
      DistanceAndAzimut dist = Framework.nativeGetDistanceAndAzimuthFromLatLon(segmentStart.mLat, segmentStart.mLon,
                                                                               segmentEnd.mLat, segmentEnd.mLon, 0);
      if (i > 1)
        transitSteps.add(TransitStepInfo.intermediatePoint(i - 2));
      transitSteps.add(
          TransitStepInfo.ruler(dist.getDistance().mDistanceStr, dist.getDistance().getUnitsStr(mContext)));
    }

    return transitSteps;
  }

  void showAddStartFrame()
  {
    UiUtils.hide(mError, mTransitFrame);
    UiUtils.show(mActionFrame);
    mActionMessage.setText(R.string.routing_add_start_point);
    mActionMessage.setTag(RouteMarkType.Start);
    if (MwmApplication.from(mContext).getLocationHelper().getMyPosition() != null)
    {
      UiUtils.show(mActionButton);
      Drawable icon = ContextCompat.getDrawable(mContext, R.drawable.ic_location_crosshair);
      int colorSecondary = ContextCompat.getColor(
          mContext, UiUtils.getStyledResourceId(mContext, com.google.android.material.R.attr.colorSecondary));
      mActionIcon.setImageDrawable(Graphics.tint(icon, colorSecondary));
    }
    else
    {
      UiUtils.hide(mActionButton);
    }
  }

  void showAddFinishFrame()
  {
    UiUtils.hide(mError, mTransitFrame);
    UiUtils.show(mActionFrame);
    mActionMessage.setText(R.string.routing_add_finish_point);
    mActionMessage.setTag(RouteMarkType.Finish);
    UiUtils.hide(mActionButton);
  }

  void hideActionFrame()
  {
    UiUtils.hide(mActionFrame);
  }

  void setStartButton(boolean show)
  {
    if (show)
    {
      mStart.setText(mContext.getText(R.string.p2p_start));
      mStart.setOnClickListener(v -> {
        // Ignore the event if the back and start buttons are pressed at the same time.
        // See {@link #RoutingPlanController.onUpClick()}.
        // https://github.com/organicmaps/organicmaps/issues/6628
        if (mListener != null && RoutingController.get().isPlanning())
          mListener.onRoutingStart();
      });
    }

    showStartButton(show);
  }

  private void showError(@NonNull String message)
  {
    UiUtils.hide(mAltitudeChartFrame, mActionFrame, mTransitFrame);
    mError.setText(message);
    mError.setVisibility(View.VISIBLE);
    showStartButton(false);
  }

  void showStartButton(boolean show)
  {
    boolean result = show && RoutingController.get().isBuilt();
    UiUtils.showIf(result, mStart);
  }

  void saveRoutingPanelState(@NonNull Bundle outState)
  {
    outState.putBoolean(STATE_ALTITUDE_CHART_SHOWN, UiUtils.isVisible(mAltitudeChartFrame));
    if (UiUtils.isVisible(mError))
      outState.putString(STATE_ERROR, mError.getText().toString());
  }

  void restoreRoutingPanelState(@NonNull Bundle state)
  {
    if (state.getBoolean(STATE_ALTITUDE_CHART_SHOWN))
      showAltitudeChartAndRoutingDetails();

    String error = state.getString(STATE_ERROR);
    if (!TextUtils.isEmpty(error))
      showError(error);
  }

  private void showRouteAltitudeChart()
  {
    if (RoutingController.get().isVehicleRouterType())
    {
      UiUtils.hide(mTimeElevationLine, mAltitudeChart);
      return;
    }

    UiUtils.hide(mTimeVehicle);

    int chartWidth = dimen(mContext, R.dimen.altitude_chart_image_width);
    int chartHeight = dimen(mContext, R.dimen.altitude_chart_image_height);
    Framework.RouteAltitudeLimits limits = new Framework.RouteAltitudeLimits();
    Bitmap bm = Framework.generateRouteAltitudeChart(chartWidth, chartHeight, limits);
    if (bm != null)
    {
      mAltitudeChart.setImageBitmap(bm);
      UiUtils.show(mAltitudeChart);
      final String unit = limits.isMetricUnits
                            ? mAltitudeDifference.getResources().getString(app.organicmaps.sdk.R.string.m)
                            : mAltitudeDifference.getResources().getString(app.organicmaps.sdk.R.string.ft);
      mAltitudeDifference.setText("↗ " + limits.totalAscentString + " " + unit + " ↘ " + limits.totalDescentString + " "
                                  + unit);
      UiUtils.show(mAltitudeDifference);
    }
  }

  private void showRoutingDetails()
  {
    final RoutingInfo rinfo = RoutingController.get().getCachedRoutingInfo();
    if (rinfo == null)
    {
      UiUtils.hide(mTimeElevationLine, mTimeVehicle);
      return;
    }

    Spanned spanned = makeSpannedRoutingDetails(mContext, rinfo);
    if (RoutingController.get().isVehicleRouterType())
    {
      UiUtils.show(mTimeVehicle);
      mTimeVehicle.setText(spanned);
    }
    else
    {
      UiUtils.show(mTimeElevationLine);
      mTime.setText(spanned);
    }

    if (mArrival != null)
    {
      String arrivalTime = Utils.formatArrivalTime(rinfo.totalTimeInSeconds);
      mArrival.setText(arrivalTime);
    }
  }

  // Scroll RecyclerView to bottom using parent ScrollView.
  private static void scrollToBottom(RecyclerView rv)
  {
    final ScrollView parentScroll = (ScrollView) rv.getParent();
    if (parentScroll != null)
      parentScroll.postDelayed(() -> parentScroll.fullScroll(ScrollView.FOCUS_DOWN), 100);
  }

  @NonNull
  private static Spanned makeSpannedRoutingDetails(@NonNull Context context, @NonNull RoutingInfo routingInfo)

  {
    CharSequence time =
        Utils.formatRoutingTime(context, routingInfo.totalTimeInSeconds, R.dimen.text_size_routing_number);

    SpannableStringBuilder builder = new SpannableStringBuilder();
    initTimeBuilderSequence(context, time, builder);

    String dot = "\u00A0• ";
    initDotBuilderSequence(context, dot, builder);

    initDistanceBuilderSequence(context, routingInfo.distToTarget.toString(context), builder);

    return builder;
  }

  private static void initTimeBuilderSequence(@NonNull Context context, @NonNull CharSequence time,
                                              @NonNull SpannableStringBuilder builder)
  {
    builder.append(time);

    builder.setSpan(new TypefaceSpan(context.getResources().getString(R.string.robotoMedium)), 0, builder.length(),
                    Spannable.SPAN_EXCLUSIVE_EXCLUSIVE);
    builder.setSpan(
        new AbsoluteSizeSpan(context.getResources().getDimensionPixelSize(R.dimen.text_size_routing_number)), 0,
        builder.length(), Spannable.SPAN_EXCLUSIVE_EXCLUSIVE);
    builder.setSpan(new StyleSpan(Typeface.BOLD), 0, builder.length(), Spannable.SPAN_EXCLUSIVE_EXCLUSIVE);
    builder.setSpan(new ForegroundColorSpan(ThemeUtils.getColor(context, android.R.attr.textColorPrimary)), 0,
                    builder.length(), Spannable.SPAN_EXCLUSIVE_EXCLUSIVE);
  }

  private static void initDotBuilderSequence(@NonNull Context context, @NonNull String dot,
                                             @NonNull SpannableStringBuilder builder)
  {
    builder.append(dot);
    builder.setSpan(new TypefaceSpan(context.getResources().getString(R.string.robotoMedium)),
                    builder.length() - dot.length(), builder.length(), Spannable.SPAN_EXCLUSIVE_EXCLUSIVE);
    builder.setSpan(
        new AbsoluteSizeSpan(context.getResources().getDimensionPixelSize(R.dimen.text_size_routing_number)),
        builder.length() - dot.length(), builder.length(), Spannable.SPAN_EXCLUSIVE_EXCLUSIVE);
    builder.setSpan(new ForegroundColorSpan(ThemeUtils.getColor(context, R.attr.secondary)),
                    builder.length() - dot.length(), builder.length(), Spannable.SPAN_EXCLUSIVE_EXCLUSIVE);
  }

  private static void initDistanceBuilderSequence(@NonNull Context context, @NonNull String arrivalTime,
                                                  @NonNull SpannableStringBuilder builder)
  {
    builder.append(arrivalTime);
    builder.setSpan(new TypefaceSpan(context.getResources().getString(R.string.robotoMedium)),
                    builder.length() - arrivalTime.length(), builder.length(), Spannable.SPAN_EXCLUSIVE_EXCLUSIVE);
    builder.setSpan(
        new AbsoluteSizeSpan(context.getResources().getDimensionPixelSize(R.dimen.text_size_routing_number)),
        builder.length() - arrivalTime.length(), builder.length(), Spannable.SPAN_EXCLUSIVE_EXCLUSIVE);
    builder.setSpan(new StyleSpan(Typeface.NORMAL), builder.length() - arrivalTime.length(), builder.length(),
                    Spannable.SPAN_EXCLUSIVE_EXCLUSIVE);
    builder.setSpan(new ForegroundColorSpan(ThemeUtils.getColor(context, android.R.attr.textColorPrimary)),
                    builder.length() - arrivalTime.length(), builder.length(), Spannable.SPAN_EXCLUSIVE_EXCLUSIVE);
  }

  @Override
  public void onClick(View v)
  {
    final int id = v.getId();
    if (id == R.id.btn__my_position_use)
      mListener.onUseMyPositionAsStart();
    else if (id == R.id.btn__search_point)
    {
      final RouteMarkType pointType = (RouteMarkType) mActionMessage.getTag();
      mListener.onSearchRoutePoint(pointType);
    }
    else if (id == R.id.btn__manage_route)
      mListener.onManageRouteOpen();
    else if (id == R.id.btn__directions_preview)
      mListener.onDirectionsPreviewOpen();
    else if (id == R.id.btn__save)
    {
      Framework.nativeSaveRoute();
      MaterialButton saveButton = (MaterialButton) v;
      saveButton.setEnabled(false);
      saveButton.setIcon(AppCompatResources.getDrawable(mContext, R.drawable.ic_bookmark_checked));
      saveButton.setContentDescription(mContext.getString(R.string.saved));
    }
  }
}
