package app.organicmaps.settings;
import android.os.Build;
import android.os.Bundle;
import android.view.View;
import android.widget.Toast;
import androidx.annotation.Keep;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.preference.ListPreference;
import androidx.preference.Preference;
import androidx.preference.TwoStatePreference;
import app.organicmaps.R;
import app.organicmaps.maplayer.satellite.UsgsTileProvider;
import app.organicmaps.routing.traffic.TomTomTrafficPrefs;
import app.organicmaps.sdk.Framework;
import app.organicmaps.sdk.maplayer.satellite.SatelliteManager;
import app.organicmaps.sdk.routing.RoutingController;
import app.organicmaps.sdk.routing.RoutingOptions;
import app.organicmaps.sdk.settings.UnitLocale;
import app.organicmaps.sdk.util.Config;
import app.organicmaps.util.HomeLocationStore;
import app.organicmaps.util.Utils;
import app.organicmaps.util.WorkModeManager;

@Keep
public class NavigationSettingsFragment extends BaseXmlSettingsFragment
{
  @Override
  protected int getXmlResources()
  {
    return R.xml.prefs_navigation;
  }

  @Override
  public void onViewCreated(@NonNull View view, @Nullable Bundle savedInstanceState)
  {
    super.onViewCreated(view, savedInstanceState);

    initWorkModeCallback();
    initMeasureUnitsPrefsCallbacks();
    initPerspectivePrefsCallbacks();
    initAutoZoomPrefsCallbacks();
    initAndroidAutoSupportPrefsCallback();
    initAutoRerouteCallback();
    initTomTomTrafficCallbacks();
    initSatelliteCallbacks();
  }

  @Override
  public void onResume()
  {
    super.onResume();
    updateQuickHomePrefsSummary();
    updateWorkModePrefsState();
    updateVoiceInstructionsPrefsSummary();
    updateRoutingSettingsPrefsSummary();
    updateTomTomTrafficPrefsSummary();
    updateSatelliteCacheSummary();
  }

  @Override
  public boolean onPreferenceTreeClick(Preference preference)
  {
    final String key = preference.getKey();
    if (key == null)
      return super.onPreferenceTreeClick(preference);

    if (key.equals(getString(R.string.pref_quick_home)))
    {
      HomeLocationStore.showSetupDialog(requireContext(), this::updateQuickHomePrefsSummary);
    }
    else if (key.equals(getString(R.string.pref_tomtom_api_key)))
    {
      TomTomTrafficPrefs.showApiKeyDialog(requireContext(), this::updateTomTomTrafficPrefsSummary);
    }
    else if (key.equals(getString(R.string.pref_satellite_clear_cache)))
    {
      UsgsTileProvider.getInstance(requireContext()).clearAllCachesAsync(() -> {
        if (!isAdded())
          return;
        Toast.makeText(requireContext(), R.string.pref_satellite_cache_cleared, Toast.LENGTH_SHORT).show();
        updateSatelliteCacheSummary();
      });
    }
    else if (key.equals(getString(R.string.pref_tts_screen)))
    {
      getSettingsActivity().stackFragment(VoiceInstructionsSettingsFragment.class,
                                          getString(R.string.pref_tts_enable_title), null);
    }
    else if (key.equals(getString(R.string.pref_android_auto_support)))
    {
      if (!Utils.isAndroidAutoSupported(requireContext()))
        Utils.openUrl(requireContext(), "https://www.comaps.app/support/how-to-use-android-auto/");
    }
    return super.onPreferenceTreeClick(preference);
  }

  private void updateQuickHomePrefsSummary()
  {
    final Preference pref = getPreference(getString(R.string.pref_quick_home));
    pref.setSummary(HomeLocationStore.getSummary(requireContext()));
  }

  private void initWorkModeCallback()
  {
    final TwoStatePreference pref = getPreference(getString(R.string.pref_work_mode));
    pref.setChecked(WorkModeManager.isEnabled(requireContext()));
    pref.setOnPreferenceChangeListener((preference, newValue) -> {
      boolean enable = Boolean.TRUE.equals(newValue);
      WorkModeManager.setEnabled(requireContext(), enable);
      Toast.makeText(requireContext(), enable ? R.string.work_mode_on_toast : R.string.work_mode_off_toast,
                     Toast.LENGTH_SHORT)
          .show();
      updateRoutingSettingsPrefsSummary();
      return true;
    });
  }

  private void updateWorkModePrefsState()
  {
    final TwoStatePreference pref = getPreference(getString(R.string.pref_work_mode));
    pref.setChecked(WorkModeManager.isEnabled(requireContext()));
  }

  private void initTomTomTrafficCallbacks()
  {
    final TwoStatePreference enabledPref = getPreference(getString(R.string.pref_tomtom_traffic_enabled));
    enabledPref.setChecked(TomTomTrafficPrefs.isEnabled(requireContext()));
    enabledPref.setOnPreferenceChangeListener((preference, newValue) -> {
      boolean enable = Boolean.TRUE.equals(newValue);
      if (enable && !TomTomTrafficPrefs.hasApiKey(requireContext()))
      {
        Toast.makeText(requireContext(), R.string.traffic_key_needed, Toast.LENGTH_SHORT).show();
        TomTomTrafficPrefs.showApiKeyDialog(requireContext(), () -> {
          if (TomTomTrafficPrefs.hasApiKey(requireContext()))
            TomTomTrafficPrefs.setEnabled(requireContext(), true);
          updateTomTomTrafficPrefsSummary();
        });
        return false;
      }
      TomTomTrafficPrefs.setEnabled(requireContext(), enable);
      return true;
    });
  }

  private void updateTomTomTrafficPrefsSummary()
  {
    final TwoStatePreference enabledPref = getPreference(getString(R.string.pref_tomtom_traffic_enabled));
    enabledPref.setChecked(TomTomTrafficPrefs.isEnabled(requireContext()));
    final Preference keyPref = getPreference(getString(R.string.pref_tomtom_api_key));
    keyPref.setSummary(TomTomTrafficPrefs.hasApiKey(requireContext()) ? R.string.pref_tomtom_api_key_configured
                                                                      : R.string.pref_tomtom_api_key_not_set);
  }

  private void initSatelliteCallbacks()
  {
    final ListPreference providerPref = getPreference(getString(R.string.pref_satellite_provider));
    providerPref.setValue(SatelliteManager.getProvider(requireContext()));
    providerPref.setOnPreferenceChangeListener((preference, newValue) -> {
      SatelliteManager.setProvider(requireContext(), (String) newValue);
      updateSatelliteCacheSummary();
      return true;
    });

    final TwoStatePreference labelsPref = getPreference(getString(R.string.pref_satellite_labels));
    labelsPref.setChecked(SatelliteManager.isLabelsEnabled(requireContext()));
    labelsPref.setOnPreferenceChangeListener((preference, newValue) -> {
      SatelliteManager.setLabelsEnabled(requireContext(), Boolean.TRUE.equals(newValue));
      return true;
    });

    final ListPreference opacityPref = getPreference(getString(R.string.pref_satellite_opacity));
    opacityPref.setValue(String.valueOf(SatelliteManager.getOpacityPercent(requireContext())));
    opacityPref.setOnPreferenceChangeListener((preference, newValue) -> {
      int percent = Integer.parseInt((String) newValue);
      SatelliteManager.setOpacityPercent(requireContext(), percent);
      return true;
    });
  }

  private void updateSatelliteCacheSummary()
  {
    final Preference clearPref = getPreference(getString(R.string.pref_satellite_clear_cache));
    final double sizeMb = UsgsTileProvider.getInstance(requireContext()).getCacheSizeBytes() / (1024.0 * 1024.0);
    final String provider = SatelliteManager.getProvider(requireContext());
    final String credit;
    if (SatelliteManager.PROVIDER_ARKANSAS_9IN.equals(provider))
      credit = getString(R.string.pref_satellite_credit_arkansas);
    else if (SatelliteManager.PROVIDER_USGS.equals(provider))
      credit = getString(R.string.pref_satellite_credit_usgs);
    else
      credit = getString(R.string.pref_satellite_credit_esri);
    clearPref.setSummary(getString(R.string.pref_satellite_cache_size, sizeMb, credit));
  }

  private void updateVoiceInstructionsPrefsSummary()
  {
    final Preference pref = getPreference(getString(R.string.pref_tts_screen));
    pref.setSummary(Config.TTS.isEnabled() ? R.string.on : R.string.off);
  }

  private void initAutoRerouteCallback()
  {
    TwoStatePreference autoReroutePref =
        getPreference(getString(app.organicmaps.sdk.R.string.pref_enable_auto_reroute));
    Framework.nativeSetAutoReroute(autoReroutePref.isChecked());

    autoReroutePref.setOnPreferenceChangeListener((preference, value) -> {
      Framework.nativeSetAutoReroute((boolean) value);
      return true;
    });
  }

  private void updateRoutingSettingsPrefsSummary()
  {
    final Preference pref = getPreference(getString(R.string.prefs_routing));
    pref.setSummary(RoutingOptions.hasAnyOptions(RoutingController.get().getLastRouterType()) ? R.string.on
                                                                                              : R.string.off);
  }

  private void initMeasureUnitsPrefsCallbacks()
  {
    final Preference pref = getPreference(getString(R.string.pref_munits));
    ((ListPreference) pref).setValue(String.valueOf(UnitLocale.getUnits()));
    pref.setOnPreferenceChangeListener((preference, newValue) -> {
      UnitLocale.setUnits(Integer.parseInt((String) newValue));
      return true;
    });
  }

  private void initPerspectivePrefsCallbacks()
  {
    final TwoStatePreference pref = getPreference(getString(R.string.pref_3d));
    final Framework.Params3dMode _3d = new Framework.Params3dMode();
    Framework.nativeGet3dMode(_3d);
    pref.setChecked(_3d.enabled);
    pref.setOnPreferenceChangeListener((preference, newValue) -> {
      Framework.Params3dMode current = new Framework.Params3dMode();
      Framework.nativeGet3dMode(current);
      Framework.nativeSet3dMode((Boolean) newValue, current.buildings);
      return true;
    });
  }

  private void initAutoZoomPrefsCallbacks()
  {
    final TwoStatePreference pref = getPreference(getString(R.string.pref_auto_zoom));
    boolean autozoomEnabled = Framework.nativeGetAutoZoomEnabled();
    pref.setChecked(autozoomEnabled);
    pref.setOnPreferenceChangeListener((preference, newValue) -> {
      Framework.nativeSetAutoZoomEnabled((boolean) newValue);
      return true;
    });
  }

  private void initAndroidAutoSupportPrefsCallback()
  {
    Preference aASupportPref = getPreference(getString(R.string.pref_android_auto_support));
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O)
    {
      boolean androidAutoState = Utils.isAndroidAutoSupported(requireContext());
      aASupportPref.setSummary(androidAutoState ? R.string.pref_aa_support_summary_yes : R.string.pref_aa_support_summary_no);
      aASupportPref.setIcon(androidAutoState ? R.drawable.ic_car_enabled : R.drawable.ic_car_disabled);
    }
    else
    {
      aASupportPref.setVisible(false);
    }
  }
}
