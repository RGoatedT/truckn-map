package app.organicmaps.util;

import android.app.AlertDialog;
import android.content.Context;
import android.content.SharedPreferences;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import app.organicmaps.R;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

/**
 * Privacy-friendly, no-key weather client powered by Open-Meteo (https://open-meteo.com).
 * - Coordinates are rounded to 0.1° (~7 miles) before sending.
 * - Cached in memory only for 15 minutes (no disk storage, no accounts, no tracking).
 * - Defaults to US units (Fahrenheit, mph, inches); optional Metric (°C, km/h, mm) in Settings.
 */
public final class OpenMeteoWeatherClient
{
  private static final String TAG = "TrucknWeather";
  private static final String USER_AGENT = "TrucknMap/1.0";
  private static final String PREFS_NAME = "comaps_custom_weather";
  private static final String KEY_UNITS = "weather_units";
  public static final String UNITS_IMPERIAL = "imperial";
  public static final String UNITS_METRIC = "metric";

  private static final long CACHE_TTL_MS = 15L * 60L * 1000L;
  private static final int CONNECT_TIMEOUT_MS = 8000;
  private static final int READ_TIMEOUT_MS = 8000;

  private static final ExecutorService sExecutor = Executors.newSingleThreadExecutor();
  private static final Handler sMainHandler = new Handler(Looper.getMainLooper());

  @Nullable
  private static volatile WeatherData sCachedData;
  private static volatile boolean sInFlight;

  public interface Callback
  {
    void onWeatherResult(@Nullable WeatherData data);
  }

  public static final class HourlyPoint
  {
    @NonNull
    public final String timeLabel;
    public final double temp;
    public final int precipProb;
    public final int weatherCode;
    public final double windSpeed;

    HourlyPoint(@NonNull String timeLabel, double temp, int precipProb, int weatherCode, double windSpeed)
    {
      this.timeLabel = timeLabel;
      this.temp = temp;
      this.precipProb = precipProb;
      this.weatherCode = weatherCode;
      this.windSpeed = windSpeed;
    }
  }

  public static final class WeatherData
  {
    public final double roundedLat;
    public final double roundedLon;
    public final boolean imperial;
    public final double temp;
    public final double feelsLike;
    public final int humidity;
    public final int weatherCode;
    public final double windSpeed;
    public final double windGusts;
    public final double precipitation;
    public final long fetchedAtMs;
    @NonNull
    public final List<HourlyPoint> hourly;

    WeatherData(double roundedLat, double roundedLon, boolean imperial, double temp, double feelsLike, int humidity,
                int weatherCode, double windSpeed, double windGusts, double precipitation, long fetchedAtMs,
                @NonNull List<HourlyPoint> hourly)
    {
      this.roundedLat = roundedLat;
      this.roundedLon = roundedLon;
      this.imperial = imperial;
      this.temp = temp;
      this.feelsLike = feelsLike;
      this.humidity = humidity;
      this.weatherCode = weatherCode;
      this.windSpeed = windSpeed;
      this.windGusts = windGusts;
      this.precipitation = precipitation;
      this.fetchedAtMs = fetchedAtMs;
      this.hourly = hourly;
    }

    @NonNull
    public String tempUnit()
    {
      return imperial ? "°F" : "°C";
    }

    @NonNull
    public String windUnit()
    {
      return imperial ? "mph" : "km/h";
    }

    @NonNull
    public String formatChip()
    {
      return String.format(Locale.US, "%.0f%s · %.0f %s", temp, tempUnit(), windSpeed, windUnit());
    }
  }

  private OpenMeteoWeatherClient() {}

  private static SharedPreferences prefs(@NonNull Context context)
  {
    return context.getApplicationContext().getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
  }

  @NonNull
  public static String getUnits(@NonNull Context context)
  {
    final String raw = prefs(context).getString(KEY_UNITS, UNITS_IMPERIAL);
    return UNITS_METRIC.equals(raw) ? UNITS_METRIC : UNITS_IMPERIAL;
  }

  public static boolean isImperial(@NonNull Context context)
  {
    return UNITS_IMPERIAL.equals(getUnits(context));
  }

  public static void setUnits(@NonNull Context context, @NonNull String units)
  {
    final String normalized = UNITS_METRIC.equals(units) ? UNITS_METRIC : UNITS_IMPERIAL;
    prefs(context).edit().putString(KEY_UNITS, normalized).apply();
    sCachedData = null;
  }

  @Nullable
  public static WeatherData getCached(@NonNull Context context)
  {
    final WeatherData cached = sCachedData;
    if (cached != null && cached.imperial != isImperial(context))
      return null;
    return cached;
  }

  public static void fetchIfNeeded(@NonNull Context context, double lat, double lon, boolean forceRefresh,
                                   @NonNull Callback callback)
  {
    final double rLat = roundCoarse(lat);
    final double rLon = roundCoarse(lon);
    final boolean imperial = isImperial(context);
    final WeatherData cached = sCachedData;
    final long now = System.currentTimeMillis();

    if (!forceRefresh && cached != null && cached.imperial == imperial
        && Math.abs(cached.roundedLat - rLat) < 0.05 && Math.abs(cached.roundedLon - rLon) < 0.05
        && (now - cached.fetchedAtMs) < CACHE_TTL_MS)
    {
      callback.onWeatherResult(cached);
      return;
    }

    if (sInFlight)
      return;
    sInFlight = true;

    sExecutor.execute(() -> {
      WeatherData result = null;
      try
      {
        result = requestWeather(rLat, rLon, imperial);
        if (result != null)
          sCachedData = result;
      }
      finally
      {
        sInFlight = false;
      }
      final WeatherData finalResult = result;
      sMainHandler.post(() -> callback.onWeatherResult(finalResult));
    });
  }

  public static void showForecastDialog(@NonNull Context context, double lat, double lon, @Nullable Callback onRefresh)
  {
    final WeatherData data = getCached(context);
    final String message = data != null ? buildForecastMessage(context, data)
                                        : context.getString(R.string.weather_loading_message);
    new AlertDialog.Builder(context)
        .setTitle(R.string.weather_dialog_title)
        .setMessage(message)
        .setPositiveButton(R.string.weather_refresh, (dialog, which) -> fetchIfNeeded(context, lat, lon, true, refreshed -> {
          if (onRefresh != null)
            onRefresh.onWeatherResult(refreshed);
        }))
        .setNegativeButton(R.string.close, null)
        .show();
  }

  @NonNull
  private static String buildForecastMessage(@NonNull Context context, @NonNull WeatherData data)
  {
    final StringBuilder sb = new StringBuilder();
    sb.append(describeWmoCode(data.weatherCode)).append('\n');
    sb.append(String.format(Locale.US, "Temp: %.0f%s (Feels %.0f%s)\n",
                            data.temp, data.tempUnit(), data.feelsLike, data.tempUnit()));
    sb.append(String.format(Locale.US, "Wind: %.0f %s (Gusts %.0f %s)\n",
                            data.windSpeed, data.windUnit(), data.windGusts, data.windUnit()));
    sb.append(String.format(Locale.US, "Humidity: %d%% · Precip: %.2f %s\n",
                            data.humidity, data.precipitation, data.imperial ? "in" : "mm"));

    if (!data.hourly.isEmpty())
    {
      sb.append('\n').append(context.getString(R.string.weather_next_hours)).append('\n');
      for (HourlyPoint p : data.hourly)
      {
        sb.append(String.format(Locale.US, "%s  %.0f%s  %d%% rain  %.0f %s  (%s)\n",
                                p.timeLabel, p.temp, data.tempUnit(), p.precipProb,
                                p.windSpeed, data.windUnit(), describeWmoCodeShort(p.weatherCode)));
      }
    }

    sb.append('\n').append(context.getString(R.string.weather_privacy_note));
    return sb.toString().trim();
  }

  @Nullable
  private static WeatherData requestWeather(double rLat, double rLon, boolean imperial)
  {
    HttpURLConnection conn = null;
    InputStream in = null;
    try
    {
      final String tempUnit = imperial ? "fahrenheit" : "celsius";
      final String windUnit = imperial ? "mph" : "kmh";
      final String precipUnit = imperial ? "inch" : "mm";
      final String urlStr = String.format(
          Locale.US,
          "https://api.open-meteo.com/v1/forecast?latitude=%.1f&longitude=%.1f"
              + "&current=temperature_2m,apparent_temperature,relative_humidity_2m,"
              + "weather_code,wind_speed_10m,wind_gusts_10m,precipitation"
              + "&hourly=temperature_2m,precipitation_probability,weather_code,wind_speed_10m"
              + "&forecast_hours=12&temperature_unit=%s&wind_speed_unit=%s&precipitation_unit=%s&timezone=auto",
          rLat, rLon, tempUnit, windUnit, precipUnit);

      conn = (HttpURLConnection) new URL(urlStr).openConnection();
      conn.setRequestMethod("GET");
      conn.setConnectTimeout(CONNECT_TIMEOUT_MS);
      conn.setReadTimeout(READ_TIMEOUT_MS);
      conn.setRequestProperty("User-Agent", USER_AGENT);
      conn.setDoInput(true);

      final int status = conn.getResponseCode();
      if (status != HttpURLConnection.HTTP_OK)
      {
        Log.w(TAG, "Open-Meteo HTTP " + status);
        return null;
      }

      in = conn.getInputStream();
      final ByteArrayOutputStream out = new ByteArrayOutputStream(4096);
      final byte[] buf = new byte[4096];
      int read;
      while ((read = in.read(buf)) != -1)
        out.write(buf, 0, read);

      final String jsonStr = new String(out.toByteArray(), StandardCharsets.UTF_8);
      return parseResponse(jsonStr, rLat, rLon, imperial);
    }
    catch (IOException | JSONException e)
    {
      Log.w(TAG, "Open-Meteo fetch failed: " + e.getMessage());
      return null;
    }
    finally
    {
      if (in != null)
      {
        try
        {
          in.close();
        }
        catch (IOException ignored)
        {
          // Ignore close error.
        }
      }
      if (conn != null)
        conn.disconnect();
    }
  }

  @NonNull
  private static WeatherData parseResponse(@NonNull String jsonStr, double rLat, double rLon, boolean imperial)
      throws JSONException
  {
    final JSONObject root = new JSONObject(jsonStr);
    final JSONObject cur = root.getJSONObject("current");
    final double temp = cur.optDouble("temperature_2m", 0.0);
    final double feelsLike = cur.optDouble("apparent_temperature", temp);
    final int humidity = cur.optInt("relative_humidity_2m", 0);
    final int weatherCode = cur.optInt("weather_code", 0);
    final double windSpeed = cur.optDouble("wind_speed_10m", 0.0);
    final double windGusts = cur.optDouble("wind_gusts_10m", windSpeed);
    final double precip = cur.optDouble("precipitation", 0.0);

    final List<HourlyPoint> hourlyPoints = new ArrayList<>();
    final JSONObject hourly = root.optJSONObject("hourly");
    if (hourly != null)
    {
      final JSONArray times = hourly.optJSONArray("time");
      final JSONArray temps = hourly.optJSONArray("temperature_2m");
      final JSONArray probs = hourly.optJSONArray("precipitation_probability");
      final JSONArray codes = hourly.optJSONArray("weather_code");
      final JSONArray winds = hourly.optJSONArray("wind_speed_10m");
      if (times != null && temps != null)
      {
        final int count = Math.min(12, Math.min(times.length(), temps.length()));
        for (int i = 0; i < count; i++)
        {
          final String iso = times.optString(i, "");
          final String timeLabel = iso.length() >= 16 ? iso.substring(11, 16) : iso;
          hourlyPoints.add(new HourlyPoint(timeLabel, temps.optDouble(i, 0.0),
                                           probs != null ? probs.optInt(i, 0) : 0,
                                           codes != null ? codes.optInt(i, 0) : 0,
                                           winds != null ? winds.optDouble(i, 0.0) : 0.0));
        }
      }
    }

    return new WeatherData(rLat, rLon, imperial, temp, feelsLike, humidity, weatherCode, windSpeed, windGusts,
                           precip, System.currentTimeMillis(), hourlyPoints);
  }

  private static double roundCoarse(double value)
  {
    return Math.round(value * 10.0) / 10.0;
  }

  @NonNull
  public static String describeWmoCode(int code)
  {
    if (code == 0)
      return "Clear sky";
    if (code <= 3)
      return "Partly cloudy / overcast";
    if (code == 45 || code == 48)
      return "Fog";
    if (code >= 51 && code <= 57)
      return "Drizzle";
    if (code >= 61 && code <= 67)
      return "Rain";
    if (code >= 71 && code <= 77)
      return "Snow";
    if (code >= 80 && code <= 82)
      return "Rain showers";
    if (code >= 85 && code <= 86)
      return "Snow showers";
    if (code >= 95)
      return "Thunderstorm";
    return "Cloudy";
  }

  @NonNull
  private static String describeWmoCodeShort(int code)
  {
    if (code == 0)
      return "Clear";
    if (code <= 3)
      return "Cloudy";
    if (code == 45 || code == 48)
      return "Fog";
    if (code >= 51 && code <= 57)
      return "Drizzle";
    if (code >= 61 && code <= 67)
      return "Rain";
    if (code >= 71 && code <= 77)
      return "Snow";
    if (code >= 80 && code <= 82)
      return "Showers";
    if (code >= 85 && code <= 86)
      return "Snow";
    if (code >= 95)
      return "Storm";
    return "Cloudy";
  }
}
