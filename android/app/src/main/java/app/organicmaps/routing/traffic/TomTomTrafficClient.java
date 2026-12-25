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
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import org.json.JSONArray;
import org.json.JSONObject;

/**
 * Privacy-first Mode 1 TomTom Traffic client:
 * - Off by default; makes zero network requests unless opted in with a user-provided API key.
 * - Rounds the bounding box outward to 0.05 degree grid cells with padding so exact start/end
 *   coordinates are never sent to TomTom.
 * - Matches returned incidents to each candidate route strictly on-device.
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

  public static final class RouteTrafficSummary
  {
    public final int routeIndex;
    public final int delaySeconds;
    public final int incidentCount;
    public final int maxMagnitude;
    @Nullable
    public final String topIncidentSummary;

    RouteTrafficSummary(int routeIndex, int delaySeconds, int incidentCount, int maxMagnitude,
                        @Nullable String topIncidentSummary)
    {
      this.routeIndex = routeIndex;
      this.delaySeconds = delaySeconds;
      this.incidentCount = incidentCount;
      this.maxMagnitude = maxMagnitude;
      this.topIncidentSummary = topIncidentSummary;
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
    final int delaySeconds;
    final int magnitude;
    @Nullable
    final String summary;

    Incident(double[] latLons, int delaySeconds, int magnitude, @Nullable String summary)
    {
      this.latLons = latLons;
      this.delaySeconds = delaySeconds;
      this.magnitude = magnitude;
      this.summary = summary;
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
                      + "properties{iconCategory,magnitudeOfDelay,delay,roadNumbers,from,to,events{description}}}}";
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

      int delay = Math.max(0, props.optInt("delay", 0));
      int magnitude = props.optInt("magnitudeOfDelay", 0);
      String summary = buildSummary(props);
      out.add(new Incident(latLons, delay, magnitude, summary));
    }
    return out;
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
  private static String buildSummary(@NonNull JSONObject props)
  {
    StringBuilder sb = new StringBuilder();
    JSONArray roads = props.optJSONArray("roadNumbers");
    if (roads != null && roads.length() > 0)
    {
      String r = roads.optString(0, "");
      if (!TextUtils.isEmpty(r))
        sb.append(r).append(": ");
    }
    JSONArray events = props.optJSONArray("events");
    if (events != null && events.length() > 0)
    {
      JSONObject ev = events.optJSONObject(0);
      if (ev != null)
      {
        String desc = ev.optString("description", "");
        if (!TextUtils.isEmpty(desc))
          sb.append(desc);
      }
    }
    String from = props.optString("from", "");
    if (!TextUtils.isEmpty(from))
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
      int totalDelay = 0;
      int count = 0;
      int maxMag = 0;
      int bestIncidentScore = -1;
      String topSummary = null;

      for (Incident inc : incidents)
      {
        if (!incidentNearRoute(inc.latLons, route.latLons))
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
      }

      map.put(route.index, new RouteTrafficSummary(route.index, totalDelay, count, maxMag, topSummary));
    }
    return map;
  }

  private static boolean incidentNearRoute(@NonNull double[] incLatLons, @NonNull double[] routeLatLons)
  {
    if (routeLatLons.length < 4)
      return false;
    for (int i = 0; i + 1 < incLatLons.length; i += 2)
    {
      double pLat = incLatLons[i];
      double pLon = incLatLons[i + 1];
      for (int j = 0; j + 3 < routeLatLons.length; j += 2)
      {
        if (pointToSegmentMeters(pLat, pLon, routeLatLons[j], routeLatLons[j + 1], routeLatLons[j + 2],
                                 routeLatLons[j + 3])
            <= MATCH_THRESHOLD_METERS)
          return true;
      }
    }
    return false;
  }

  private static double pointToSegmentMeters(double pLat, double pLon, double aLat, double aLon, double bLat,
                                             double bLon)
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
    double t = 0.0;
    if (lenSq > 1e-6)
    {
      t = -(ax * dx + ay * dy) / lenSq;
      if (t < 0.0)
        t = 0.0;
      else if (t > 1.0)
        t = 1.0;
    }
    double cx = ax + t * dx;
    double cy = ay + t * dy;
    return Math.sqrt(cx * cx + cy * cy);
  }
}
