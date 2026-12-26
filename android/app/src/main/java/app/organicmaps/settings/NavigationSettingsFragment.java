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
import app.organicmaps.routing.traffic.TomTomTrafficPrefs;
import app.organicmaps.sdk.Framework;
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

    initDrivingProfileCallback();
    initConfigureScreenCallbacks();
    initMeasureUnitsPrefsCallbacks();
    initPerspectivePrefsCallbacks();
    initAutoZoomPrefsCallbacks();
    initAndroidAutoSupportPrefsCallback();
    initAutoRerouteCallback();
    initTomTomTrafficCallbacks();
  }

  @Override
  public void onResume()
  {
    super.onResume();
    updateQuickHomePrefsSummary();
    updateDrivingProfileState();
    updateConfigureScreenState();
    updateVoiceInstructionsPrefsSummary();
    updateRoutingSettingsPrefsSummary();
    updateTomTomTrafficPrefsSummary();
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

  private void initDrivingProfileCallback()
  {
    final ListPreference pref = getPreference(getString(R.string.pref_driving_profile));
    pref.setValue(WorkModeManager.getActiveProfile(requireContext()));
    pref.setOnPreferenceChangeListener((preference, newValue) -> {
      final String profile = (String) newValue;
      WorkModeManager.setProfile(requireContext(), profile);
      Toast.makeText(requireContext(),
                     getString(R.string.profile_switched_toast,
                               getString(WorkModeManager.getProfileTitleRes(profile))),
                     Toast.LENGTH_SHORT)
          .show();
      updateConfigureScreenState();
      updateRoutingSettingsPrefsSummary();
      return true;
    });
  }

  private void updateDrivingProfileState()
  {
    final ListPreference pref = getPreference(getString(R.string.pref_driving_profile));
    pref.setValue(WorkModeManager.getActiveProfile(requireContext()));
  }

  private void initConfigureScreenCallbacks()
  {
    bindWidgetSwitch(R.string.pref_screen_weather, WorkModeManager.WIDGET_WEATHER);
    final ListPreference weatherUnitsPref = getPreference(getString(R.string.pref_weather_units));
    weatherUnitsPref.setValue(app.organicmaps.util.OpenMeteoWeatherClient.getUnits(requireContext()));
    weatherUnitsPref.setOnPreferenceChangeListener((preference, newValue) -> {
      app.organicmaps.util.OpenMeteoWeatherClient.setUnits(requireContext(), (String) newValue);
      return true;
    });
    bindWidgetSwitch(R.string.pref_screen_coords, WorkModeManager.WIDGET_COORDS);
    bindWidgetSwitch(R.string.pref_screen_quick_home, WorkModeManager.WIDGET_QUICK_HOME);
    bindWidgetSwitch(R.string.pref_screen_profile_btn, WorkModeManager.WIDGET_PROFILE_BTN);
    bindWidgetSwitch(R.string.pref_screen_keep_on, WorkModeManager.WIDGET_KEEP_SCREEN_ON);
  }

  private void bindWidgetSwitch(int keyResId, @NonNull String widgetKey)
  {
    final TwoStatePreference pref = getPreference(getString(keyResId));
    pref.setChecked(WorkModeManager.getWidgetEnabled(requireContext(), widgetKey));
    pref.setOnPreferenceChangeListener((preference, newValue) -> {
      WorkModeManager.setWidgetEnabled(requireContext(), widgetKey, Boolean.TRUE.equals(newValue));
      return true;
    });
  }

  private void updateConfigureScreenState()
  {
    ((TwoStatePreference) getPreference(getString(R.string.pref_screen_weather)))
        .setChecked(WorkModeManager.getWidgetEnabled(requireContext(), WorkModeManager.WIDGET_WEATHER));
    ((ListPreference) getPreference(getString(R.string.pref_weather_units)))
        .setValue(app.organicmaps.util.OpenMeteoWeatherClient.getUnits(requireContext()));
    ((TwoStatePreference) getPreference(getString(R.string.pref_screen_coords)))
        .setChecked(WorkModeManager.getWidgetEnabled(requireContext(), WorkModeManager.WIDGET_COORDS));
    ((TwoStatePreference) getPreference(getString(R.string.pref_screen_quick_home)))
        .setChecked(WorkModeManager.getWidgetEnabled(requireContext(), WorkModeManager.WIDGET_QUICK_HOME));
    ((TwoStatePreference) getPreference(getString(R.string.pref_screen_profile_btn)))
        .setChecked(WorkModeManager.getWidgetEnabled(requireContext(), WorkModeManager.WIDGET_PROFILE_BTN));
    ((TwoStatePreference) getPreference(getString(R.string.pref_screen_keep_on)))
        .setChecked(WorkModeManager.getWidgetEnabled(requireContext(), WorkModeManager.WIDGET_KEEP_SCREEN_ON));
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
