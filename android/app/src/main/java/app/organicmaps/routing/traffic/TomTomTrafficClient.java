package app.organicmaps.routing.traffic;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.text.TextUtils;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import app.organicmaps.sdk.routing.AlternativeRouteInfo;
import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import org.json.JSONArray;
import org.json.JSONObject;

/**
 * Privacy-first Mode 1 TomTom Traffic client:
 * - Off by default; makes zero network requests unless opted in with a user-provided API key.
 * - Rounds the bounding box outward to 0.05 degree grid cells with padding so exact start/end
 *   coordinates are never sent to TomTom.
 * - Matches returned incidents to each candidate route strictly on-device and keeps full
 *   incident details so Truckn Map can display tappable pins and an ordered incident list.
 */
public final class TomTomTrafficClient
{
  private static final double BBOX_GRID_DEG = 0.05;
  private static final double MAX_BBOX_SPAN_DEG = 2.5;
  private static final double MATCH_THRESHOLD_METERS = 120.0;
  private static final long CACHE_TTL_MS = 3L * 60L * 1000L;
  private static final int TIMEOUT_MS = 8000;

  private static final ExecutorService EXECUTOR = Executors.newSingleThreadExecutor();
  private static final Handler MAIN_HANDLER = new Handler(Looper.getMainLooper());
  private static final Map<String, CacheEntry> CACHE = new HashMap<>();

  public enum Status
  {
    DISABLED,
    NO_API_KEY,
    ROUTE_TOO_LONG,
    OK,
    INVALID_KEY,
    NETWORK_ERROR
  }

  public static final class IncidentDetail
  {
    public final double lat;
    public final double lon;
    public final int iconCategory;
    public final int magnitude;
    public final int delaySeconds;
    public final double lengthMeters;
    public final double distanceAlongRouteMeters;
    @NonNull
    public final List<String> roadNumbers;
    @Nullable
    public final String from;
    @Nullable
    public final String to;
    @Nullable
    public final String startTime;
    @Nullable
    public final String endTime;
    @NonNull
    public final List<String> eventDescriptions;
    @Nullable
    public final String summary;

    IncidentDetail(double lat, double lon, int iconCategory, int magnitude, int delaySeconds,
                   double lengthMeters, double distanceAlongRouteMeters, @NonNull List<String> roadNumbers,
                   @Nullable String from, @Nullable String to, @Nullable String startTime,
                   @Nullable String endTime, @NonNull List<String> eventDescriptions, @Nullable String summary)
    {
      this.lat = lat;
      this.lon = lon;
      this.iconCategory = iconCategory;
      this.magnitude = magnitude;
      this.delaySeconds = delaySeconds;
      this.lengthMeters = lengthMeters;
      this.distanceAlongRouteMeters = distanceAlongRouteMeters;
      this.roadNumbers = roadNumbers;
      this.from = from;
      this.to = to;
      this.startTime = startTime;
      this.endTime = endTime;
      this.eventDescriptions = eventDescriptions;
      this.summary = summary;
    }

    @NonNull
    public String getCategoryLabel()
    {
      switch (iconCategory)
      {
      case 1: return "Accident";
      case 2: return "Fog";
      case 3: return "Dangerous Conditions";
      case 4: return "Rain";
      case 5: return "Ice";
      case 6: return "Traffic Jam";
      case 7: return "Lane Closed";
      case 8: return "Road Closed";
      case 9: return "Road Works";
      case 10: return "High Wind";
      case 11: return "Flooding";
      case 14: return "Broken Down Vehicle";
      default: return "Traffic Incident";
      }
    }

    @NonNull
    public String getSeverityLabel()
    {
      switch (magnitude)
      {
      case 1: return "Minor";
      case 2: return "Moderate";
      case 3: return "Major";
      case 4: return "Closure / Indefinite";
      default: return "Unknown";
      }
    }

    /**
     * Returns an ApiMarkPoint style name mapped by CoMaps's GetSupportedStyle() to
     * BookmarkRed, BookmarkOrange, or BookmarkYellow.
     */
    @NonNull
    public String getPinStyle()
    {
      if (iconCategory == 1 || iconCategory == 8 || magnitude >= 3)
        return "placemark-red";
      if (iconCategory == 7 || iconCategory == 9 || magnitude == 2 || delaySeconds >= 300)
        return "placemark-orange";
      return "placemark-yellow";
    }

    public int getAccentColorInt()
    {
      String style = getPinStyle();
      if ("placemark-red".equals(style))
        return 0xFFC62828;
      if ("placemark-orange".equals(style))
        return 0xFFEF6C00;
      return 0xFFC79100;
    }

    @NonNull
    public String getPinTitle()
    {
      String cat = getCategoryLabel();
      if (!roadNumbers.isEmpty())
        return cat + " • " + roadNumbers.get(0);
      return cat;
    }
  }

  public static final class RouteTrafficSummary
  {
    public final int routeIndex;
    public final int delaySeconds;
    public final int incidentCount;
    public final int maxMagnitude;
    @Nullable
    public final String topIncidentSummary;
    @NonNull
    public final List<IncidentDetail> incidents;

    RouteTrafficSummary(int routeIndex, int delaySeconds, int incidentCount, int maxMagnitude,
                        @Nullable String topIncidentSummary, @NonNull List<IncidentDetail> incidents)
    {
      this.routeIndex = routeIndex;
      this.delaySeconds = delaySeconds;
      this.incidentCount = incidentCount;
      this.maxMagnitude = maxMagnitude;
      this.topIncidentSummary = topIncidentSummary;
      this.incidents = incidents;
    }
  }

  public static final class TrafficResult
  {
    @NonNull
    public final Status status;
    @NonNull
    public final Map<Integer, RouteTrafficSummary> byRouteIndex;

    TrafficResult(@NonNull Status status, @NonNull Map<Integer, RouteTrafficSummary> byRouteIndex)
    {
      this.status = status;
      this.byRouteIndex = byRouteIndex;
    }
  }

  public interface Callback
  {
    void onResult(@NonNull TrafficResult result);
  }

  private static final class CacheEntry
  {
    final long timestampMs;
    final List<Incident> incidents;

    CacheEntry(long timestampMs, List<Incident> incidents)
    {
      this.timestampMs = timestampMs;
      this.incidents = incidents;
    }
  }

  private static final class Incident
  {
    final double[] latLons;
    final double markerLat;
    final double markerLon;
    final int iconCategory;
    final int delaySeconds;
    final int magnitude;
    final double lengthMeters;
    @NonNull
    final List<String> roadNumbers;
    @Nullable
    final String from;
    @Nullable
    final String to;
    @Nullable
    final String startTime;
    @Nullable
    final String endTime;
    @NonNull
    final List<String> eventDescriptions;
    @Nullable
    final String summary;

    Incident(double[] latLons, double markerLat, double markerLon, int iconCategory, int delaySeconds,
             int magnitude, double lengthMeters, @NonNull List<String> roadNumbers, @Nullable String from,
             @Nullable String to, @Nullable String startTime, @Nullable String endTime,
             @NonNull List<String> eventDescriptions, @Nullable String summary)
    {
      this.latLons = latLons;
      this.markerLat = markerLat;
      this.markerLon = markerLon;
      this.iconCategory = iconCategory;
      this.delaySeconds = delaySeconds;
      this.magnitude = magnitude;
      this.lengthMeters = lengthMeters;
      this.roadNumbers = roadNumbers;
      this.from = from;
      this.to = to;
      this.startTime = startTime;
      this.endTime = endTime;
      this.eventDescriptions = eventDescriptions;
      this.summary = summary;
    }

    @NonNull
    IncidentDetail toDetail(double distanceAlongRouteMeters)
    {
      return new IncidentDetail(markerLat, markerLon, iconCategory, magnitude, delaySeconds, lengthMeters,
                                distanceAlongRouteMeters, roadNumbers, from, to, startTime, endTime,
                                eventDescriptions, summary);
    }
  }

  private TomTomTrafficClient() {}

  public static void checkTraffic(@NonNull Context context, @NonNull AlternativeRouteInfo[] routes,
                                  @NonNull Callback callback)
  {
    final Context appContext = context.getApplicationContext();
    if (!TomTomTrafficPrefs.isEnabled(appContext))
    {
      MAIN_HANDLER.post(() -> callback.onResult(new TrafficResult(Status.DISABLED, Collections.emptyMap())));
      return;
    }

    final String apiKey = TomTomTrafficPrefs.getApiKey(appContext);
    if (TextUtils.isEmpty(apiKey))
    {
      MAIN_HANDLER.post(() -> callback.onResult(new TrafficResult(Status.NO_API_KEY, Collections.emptyMap())));
      return;
    }

    if (routes.length == 0)
    {
      MAIN_HANDLER.post(() -> callback.onResult(new TrafficResult(Status.OK, Collections.emptyMap())));
      return;
    }

    double minLat = 90.0;
    double maxLat = -90.0;
    double minLon = 180.0;
    double maxLon = -180.0;
    boolean hasPoint = false;

    for (AlternativeRouteInfo route : routes)
    {
      double[] pts = route.latLons;
      for (int i = 0; i + 1 < pts.length; i += 2)
      {
        double lat = pts[i];
        double lon = pts[i + 1];
        if (lat < minLat)
          minLat = lat;
        if (lat > maxLat)
          maxLat = lat;
        if (lon < minLon)
          minLon = lon;
        if (lon > maxLon)
          maxLon = lon;
        hasPoint = true;
      }
    }

    if (!hasPoint)
    {
      MAIN_HANDLER.post(() -> callback.onResult(new TrafficResult(Status.OK, Collections.emptyMap())));
      return;
    }

    // Round outward to coarse 0.05-degree grid with padding to hide exact endpoints.
    final double rMinLat = Math.max(-85.0, Math.floor(minLat / BBOX_GRID_DEG) * BBOX_GRID_DEG - BBOX_GRID_DEG);
    final double rMaxLat = Math.min(85.0, Math.ceil(maxLat / BBOX_GRID_DEG) * BBOX_GRID_DEG + BBOX_GRID_DEG);
    final double rMinLon = Math.max(-180.0, Math.floor(minLon / BBOX_GRID_DEG) * BBOX_GRID_DEG - BBOX_GRID_DEG);
    final double rMaxLon = Math.min(180.0, Math.ceil(maxLon / BBOX_GRID_DEG) * BBOX_GRID_DEG + BBOX_GRID_DEG);

    if ((rMaxLat - rMinLat) > MAX_BBOX_SPAN_DEG || (rMaxLon - rMinLon) > MAX_BBOX_SPAN_DEG)
    {
      MAIN_HANDLER.post(() -> callback.onResult(new TrafficResult(Status.ROUTE_TOO_LONG, Collections.emptyMap())));
      return;
    }

    final String bboxKey = String.format(Locale.US, "%.2f,%.2f,%.2f,%.2f", rMinLon, rMinLat, rMaxLon, rMaxLat);
    EXECUTOR.execute(() -> {
      List<Incident> incidents;
      synchronized (CACHE)
      {
        CacheEntry cached = CACHE.get(bboxKey);
        if (cached != null && (System.currentTimeMillis() - cached.timestampMs) < CACHE_TTL_MS)
          incidents = cached.incidents;
        else
          incidents = null;
      }

      if (incidents == null)
      {
        FetchOutcome outcome = fetchIncidents(apiKey, bboxKey);
        if (outcome.status != Status.OK)
        {
          MAIN_HANDLER.post(() -> callback.onResult(new TrafficResult(outcome.status, Collections.emptyMap())));
          return;
        }
        incidents = outcome.incidents;
        synchronized (CACHE)
        {
          CACHE.put(bboxKey, new CacheEntry(System.currentTimeMillis(), incidents));
        }
      }

      final Map<Integer, RouteTrafficSummary> summaries = matchIncidentsToRoutes(routes, incidents);
      MAIN_HANDLER.post(() -> callback.onResult(new TrafficResult(Status.OK, summaries)));
    });
  }

  private static final class FetchOutcome
  {
    final Status status;
    final List<Incident> incidents;

    FetchOutcome(Status status, List<Incident> incidents)
    {
      this.status = status;
      this.incidents = incidents;
    }
  }

  @NonNull
  private static FetchOutcome fetchIncidents(@NonNull String apiKey, @NonNull String bbox)
  {
    HttpURLConnection conn = null;
    try
    {
      String fields = "{incidents{type,geometry{type,coordinates},"
                      + "properties{iconCategory,magnitudeOfDelay,delay,length,startTime,endTime,"
                      + "roadNumbers,from,to,events{description,code}}}}";
      String urlStr = "https://api.tomtom.com/traffic/services/5/incidentDetails"
                      + "?key=" + URLEncoder.encode(apiKey, "UTF-8")
                      + "&bbox=" + URLEncoder.encode(bbox, "UTF-8")
                      + "&fields=" + URLEncoder.encode(fields, "UTF-8")
                      + "&language=en-US"
                      + "&categoryFilter=0,1,2,3,4,5,6,7,8,9,10,11,14"
                      + "&timeValidityFilter=present";

      conn = (HttpURLConnection) new URL(urlStr).openConnection();
      conn.setRequestMethod("GET");
      conn.setConnectTimeout(TIMEOUT_MS);
      conn.setReadTimeout(TIMEOUT_MS);

      int code = conn.getResponseCode();
      if (code == HttpURLConnection.HTTP_UNAUTHORIZED || code == HttpURLConnection.HTTP_FORBIDDEN)
        return new FetchOutcome(Status.INVALID_KEY, Collections.emptyList());
      if (code < 200 || code >= 300)
        return new FetchOutcome(Status.NETWORK_ERROR, Collections.emptyList());

      String json = readAll(conn.getInputStream());
      return new FetchOutcome(Status.OK, parseIncidents(json));
    }
    catch (Exception e)
    {
      return new FetchOutcome(Status.NETWORK_ERROR, Collections.emptyList());
    }
    finally
    {
      if (conn != null)
        conn.disconnect();
    }
  }

  @NonNull
  private static String readAll(@NonNull InputStream is) throws Exception
  {
    StringBuilder sb = new StringBuilder();
    try (BufferedReader br = new BufferedReader(new InputStreamReader(is, "UTF-8")))
    {
      String line;
      while ((line = br.readLine()) != null)
        sb.append(line);
    }
    return sb.toString();
  }

  @NonNull
  private static List<Incident> parseIncidents(@NonNull String jsonText) throws Exception
  {
    List<Incident> out = new ArrayList<>();
    JSONObject root = new JSONObject(jsonText);
    JSONArray incidents = root.optJSONArray("incidents");
    if (incidents == null)
      return out;

    for (int i = 0; i < incidents.length(); i++)
    {
      JSONObject obj = incidents.optJSONObject(i);
      if (obj == null)
        continue;
      JSONObject geom = obj.optJSONObject("geometry");
      JSONObject props = obj.optJSONObject("properties");
      if (geom == null || props == null)
        continue;

      double[] latLons = extractCoords(geom);
      if (latLons.length < 2)
        continue;

      int pointCount = latLons.length / 2;
      int midIdx = (pointCount / 2) * 2;
      double markerLat = latLons[midIdx];
      double markerLon = latLons[midIdx + 1];

      int iconCategory = props.optInt("iconCategory", 0);
      int delay = Math.max(0, props.optInt("delay", 0));
      int magnitude = props.optInt("magnitudeOfDelay", 0);
      double lengthMeters = Math.max(0.0, props.optDouble("length", 0.0));
      if (Double.isNaN(lengthMeters) || Double.isInfinite(lengthMeters))
        lengthMeters = 0.0;

      List<String> roadNumbers = extractRoadNumbers(props);
      String from = nonEmptyOrNull(props.optString("from", ""));
      String to = nonEmptyOrNull(props.optString("to", ""));
      String startTime = nonEmptyOrNull(props.optString("startTime", ""));
      String endTime = nonEmptyOrNull(props.optString("endTime", ""));
      List<String> eventDescriptions = extractEventDescriptions(props);
      String summary = buildSummary(roadNumbers, eventDescriptions, from);

      out.add(new Incident(latLons, markerLat, markerLon, iconCategory, delay, magnitude, lengthMeters,
                           roadNumbers, from, to, startTime, endTime, eventDescriptions, summary));
    }
    return out;
  }

  @Nullable
  private static String nonEmptyOrNull(@Nullable String s)
  {
    if (s == null)
      return null;
    String trimmed = s.trim();
    return (trimmed.isEmpty() || "null".equalsIgnoreCase(trimmed)) ? null : trimmed;
  }

  @NonNull
  private static List<String> extractRoadNumbers(@NonNull JSONObject props)
  {
    List<String> out = new ArrayList<>();
    JSONArray roads = props.optJSONArray("roadNumbers");
    if (roads == null)
      return out;
    for (int i = 0; i < roads.length(); i++)
    {
      String r = nonEmptyOrNull(roads.optString(i, ""));
      if (r != null && !out.contains(r))
        out.add(r);
    }
    return out;
  }

  @NonNull
  private static List<String> extractEventDescriptions(@NonNull JSONObject props)
  {
    Set<String> unique = new LinkedHashSet<>();
    JSONArray events = props.optJSONArray("events");
    if (events != null)
    {
      for (int i = 0; i < events.length(); i++)
      {
        JSONObject ev = events.optJSONObject(i);
        if (ev == null)
          continue;
        String desc = nonEmptyOrNull(ev.optString("description", ""));
        if (desc != null)
          unique.add(desc);
      }
    }
    return new ArrayList<>(unique);
  }

  @NonNull
  private static double[] extractCoords(@NonNull JSONObject geom)
  {
    String type = geom.optString("type", "");
    JSONArray coords = geom.optJSONArray("coordinates");
    if (coords == null || coords.length() == 0)
      return new double[0];

    if ("Point".equals(type) && coords.length() >= 2)
    {
      return new double[] {coords.optDouble(1), coords.optDouble(0)};
    }
    if ("LineString".equals(type))
    {
      int count = coords.length();
      // Sample up to 12 vertices per incident line for fast local matching.
      int step = Math.max(1, count / 12);
      List<Double> pts = new ArrayList<>();
      for (int i = 0; i < count; i += step)
      {
        JSONArray p = coords.optJSONArray(i);
        if (p != null && p.length() >= 2)
        {
          pts.add(p.optDouble(1));
          pts.add(p.optDouble(0));
        }
      }
      if (count > 1)
      {
        JSONArray last = coords.optJSONArray(count - 1);
        if (last != null && last.length() >= 2)
        {
          pts.add(last.optDouble(1));
          pts.add(last.optDouble(0));
        }
      }
      double[] arr = new double[pts.size()];
      for (int i = 0; i < pts.size(); i++)
        arr[i] = pts.get(i);
      return arr;
    }
    return new double[0];
  }

  @Nullable
  private static String buildSummary(@NonNull List<String> roadNumbers, @NonNull List<String> eventDescriptions,
                                     @Nullable String from)
  {
    StringBuilder sb = new StringBuilder();
    if (!roadNumbers.isEmpty())
      sb.append(roadNumbers.get(0)).append(": ");
    if (!eventDescriptions.isEmpty())
      sb.append(eventDescriptions.get(0));
    if (from != null)
    {
      if (sb.length() > 0)
        sb.append(" near ");
      sb.append(from);
    }
    return sb.length() > 0 ? sb.toString() : null;
  }

  @NonNull
  private static Map<Integer, RouteTrafficSummary> matchIncidentsToRoutes(@NonNull AlternativeRouteInfo[] routes,
                                                                          @NonNull List<Incident> incidents)
  {
    Map<Integer, RouteTrafficSummary> map = new HashMap<>();
    for (AlternativeRouteInfo route : routes)
    {
      double[] cumulativeMeters = computeCumulativeDistances(route.latLons);
      int totalDelay = 0;
      int count = 0;
      int maxMag = 0;
      int bestIncidentScore = -1;
      String topSummary = null;
      List<IncidentDetail> matched = new ArrayList<>();

      for (Incident inc : incidents)
      {
        double distAlong = findDistanceAlongRouteMeters(inc.latLons, route.latLons, cumulativeMeters);
        if (distAlong < 0.0)
          continue;
        count++;
        totalDelay += inc.delaySeconds;
        if (inc.magnitude > maxMag)
          maxMag = inc.magnitude;
        int score = inc.delaySeconds + inc.magnitude * 60;
        if (inc.summary != null && score > bestIncidentScore)
        {
          bestIncidentScore = score;
          topSummary = inc.summary;
        }
        matched.add(inc.toDetail(distAlong));
      }

      Collections.sort(matched, Comparator.comparingDouble(a -> a.distanceAlongRouteMeters));
      map.put(route.index, new RouteTrafficSummary(route.index, totalDelay, count, maxMag, topSummary, matched));
    }
    return map;
  }

  @NonNull
  private static double[] computeCumulativeDistances(@NonNull double[] routeLatLons)
  {
    int count = routeLatLons.length / 2;
    double[] cum = new double[count];
    for (int i = 1; i < count; i++)
    {
      cum[i] = cum[i - 1] + approxMeters(routeLatLons[(i - 1) * 2], routeLatLons[(i - 1) * 2 + 1],
                                         routeLatLons[i * 2], routeLatLons[i * 2 + 1]);
    }
    return cum;
  }

  /**
   * Returns approximate distance along route in meters if the incident lies within
   * {@link #MATCH_THRESHOLD_METERS}, or -1.0 otherwise.
   */
  private static double findDistanceAlongRouteMeters(@NonNull double[] incLatLons, @NonNull double[] routeLatLons,
                                                     @NonNull double[] cumulativeMeters)
  {
    if (routeLatLons.length < 4)
      return -1.0;

    double bestDistAlong = -1.0;
    double bestPerp = Double.MAX_VALUE;

    for (int i = 0; i + 1 < incLatLons.length; i += 2)
    {
      double pLat = incLatLons[i];
      double pLon = incLatLons[i + 1];
      for (int j = 0; j + 3 < routeLatLons.length; j += 2)
      {
        int segIdx = j / 2;
        double aLat = routeLatLons[j];
        double aLon = routeLatLons[j + 1];
        double bLat = routeLatLons[j + 2];
        double bLon = routeLatLons[j + 3];
        double t = projectParameter(pLat, pLon, aLat, aLon, bLat, bLon);
        double perp = pointToSegmentMetersAtT(pLat, pLon, aLat, aLon, bLat, bLon, t);
        if (perp <= MATCH_THRESHOLD_METERS && perp < bestPerp)
        {
          bestPerp = perp;
          double segLen = (segIdx + 1 < cumulativeMeters.length)
                              ? (cumulativeMeters[segIdx + 1] - cumulativeMeters[segIdx])
                              : 0.0;
          bestDistAlong = cumulativeMeters[segIdx] + t * segLen;
        }
      }
    }
    return bestDistAlong;
  }

  private static double projectParameter(double pLat, double pLon, double aLat, double aLon, double bLat, double bLon)
  {
    double refLatRad = Math.toRadians((aLat + bLat) * 0.5);
    double mPerDegLat = 111320.0;
    double mPerDegLon = 111320.0 * Math.cos(refLatRad);

    double ax = (aLon - pLon) * mPerDegLon;
    double ay = (aLat - pLat) * mPerDegLat;
    double bx = (bLon - pLon) * mPerDegLon;
    double by = (bLat - pLat) * mPerDegLat;

    double dx = bx - ax;
    double dy = by - ay;
    double lenSq = dx * dx + dy * dy;
    if (lenSq <= 1e-6)
      return 0.0;
    double t = -(ax * dx + ay * dy) / lenSq;
    if (t < 0.0)
      return 0.0;
    if (t > 1.0)
      return 1.0;
    return t;
  }

  private static double pointToSegmentMetersAtT(double pLat, double pLon, double aLat, double aLon, double bLat,
                                                double bLon, double t)
  {
    double refLatRad = Math.toRadians((aLat + bLat) * 0.5);
    double mPerDegLat = 111320.0;
    double mPerDegLon = 111320.0 * Math.cos(refLatRad);

    double ax = (aLon - pLon) * mPerDegLon;
    double ay = (aLat - pLat) * mPerDegLat;
    double bx = (bLon - pLon) * mPerDegLon;
    double by = (bLat - pLat) * mPerDegLat;

    double cx = ax + t * (bx - ax);
    double cy = ay + t * (by - ay);
    return Math.sqrt(cx * cx + cy * cy);
  }

  static double approxMeters(double aLat, double aLon, double bLat, double bLon)
  {
    double refLatRad = Math.toRadians((aLat + bLat) * 0.5);
    double dLat = (bLat - aLat) * 111320.0;
    double dLon = (bLon - aLon) * 111320.0 * Math.cos(refLatRad);
    return Math.sqrt(dLat * dLat + dLon * dLon);
  }
}
