/*
 * NightDream
 * Copyright (C) 2025 Stefan Fruhner
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 *
 * This program is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
 * GNU General Public License for more details.
 *
 * You should have received a copy of the GNU General Public License
 * along with this program.  If not, see <https://www.gnu.org/licenses/>.
 */

package com.firebirdberlin.nightdream;

import android.Manifest;
import android.annotation.SuppressLint;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.location.Location;
import android.location.LocationListener;
import android.location.LocationManager;
import android.net.Uri;
import android.os.Bundle;
import android.os.Looper;
import android.util.Log;
import android.view.View;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.content.ContextCompat;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.preference.ListPreference;
import androidx.preference.Preference;
import androidx.preference.PreferenceFragmentCompat;
import androidx.preference.SwitchPreferenceCompat;
import androidx.recyclerview.widget.RecyclerView;

import com.firebirdberlin.nightdream.services.DownloadWeatherService;
import com.firebirdberlin.nightdream.ui.WeatherPreviewPreference;
import com.firebirdberlin.openweathermapapi.WeatherLocationDialogFragment;
import com.firebirdberlin.openweathermapapi.models.City;
import com.firebirdberlin.openweathermapapi.models.WeatherEntry;


public class WeatherPreferenceFragment extends PreferenceFragmentCompat {
    public static final String PREFS_KEY = "NightDream preferences";
    public static final String TAG = "WeatherPreferenceFragment";

    private static final String PREF_WEATHER_LOCATION = "weatherLocation";
    private static final String PREF_WEATHER_AUTO_LOCATION = "weatherAutoLocation";
    private static final int REQUEST_LOCATION_PERMISSION = 4101;

    Settings settings = null;
    private Preference weatherLocationPref = null;
    private SwitchPreferenceCompat weatherAutoLocationPref = null;

    SharedPreferences.OnSharedPreferenceChangeListener prefChangedListener =
            (sharedPreferences, key) -> {
                if ("weatherProvider".equals(key)) {
                    setupWeatherProviderPreference();
                    updateOpenWeatherMapApiKeyVisibility(sharedPreferences);
                }
            };



    @Override
    public void onCreatePreferences(Bundle savedInstanceState, String rootKey) {
        getPreferenceManager().setSharedPreferencesName(PREFS_KEY);
        setPreferencesFromResource(R.xml.preferences_weather, rootKey);
    }

    @Override
    public void onResume() {
        super.onResume();
        init();
    }

    @Override
    public void onViewCreated(@NonNull View view, @Nullable Bundle savedInstanceState) {
        super.onViewCreated(view, savedInstanceState);
        final RecyclerView recyclerView = getListView();
        if (recyclerView != null) {
            ViewCompat.setOnApplyWindowInsetsListener(recyclerView, (v, insets) -> {
                int top = insets.getInsets(WindowInsetsCompat.Type.systemBars()).top;
                v.setPadding(v.getPaddingLeft(), top, v.getPaddingRight(), v.getPaddingBottom());
                return insets;
            });
        }
    }

    private void init() {
        Context context = getContext();
        if (context == null) return;
        settings = new Settings(context);
        setupWeatherProviderPreference();
        setupWeatherLocationPreferences();
        SharedPreferences prefs = getPreferenceManager().getSharedPreferences();
        if (prefs == null) {
            prefs = context.getSharedPreferences(PREFS_KEY, 0);
        }

        if (prefs != null) {
            prefs.registerOnSharedPreferenceChangeListener(prefChangedListener);
            updateOpenWeatherMapApiKeyVisibility(prefs);
        }
    }

    private boolean hasLocationPermission() {
        Context context = getContext();
        return context != null
                && ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_COARSE_LOCATION)
                == PackageManager.PERMISSION_GRANTED;
    }

    private void setupWeatherLocationPreferences() {
        if (!isAdded()) return;

        weatherLocationPref = findPreference(PREF_WEATHER_LOCATION);
        weatherAutoLocationPref = findPreference(PREF_WEATHER_AUTO_LOCATION);

        if (weatherLocationPref != null) {
            weatherLocationPref.setOnPreferenceClickListener(preference -> {
                showWeatherLocationDialog();
                return true;
            });
        }

        if (weatherAutoLocationPref != null) {
            weatherAutoLocationPref.setOnPreferenceChangeListener((preference, newValue) -> {
                boolean enable = (Boolean) newValue;
                if (enable) {
                    requestLocationPermissionOrEnable();
                } else {
                    Settings currentSettings = new Settings(requireContext());
                    currentSettings.setWeatherAutoLocationEnabled(false);
                    if (currentSettings.getCityForWeather() != null) {
                        DownloadWeatherService.start(requireContext(), currentSettings);
                    }
                    updateWeatherLocationSummaries();
                }
                // The switch state is updated explicitly once the permission is granted.
                return false;
            });
        }

        updateWeatherLocationSummaries();
    }

    private void showWeatherLocationDialog() {
        WeatherLocationDialogFragment dialog = new WeatherLocationDialogFragment();
        dialog.show(getParentFragmentManager(), "weather_location_selection_dialog");
    }

    private void requestLocationPermissionOrEnable() {
        if (!isAdded()) return;
        if (hasLocationPermission()) {
            enableAutoLocation();
        } else {
            requestPermissions(
                    new String[]{Manifest.permission.ACCESS_COARSE_LOCATION},
                    REQUEST_LOCATION_PERMISSION
            );
        }
    }

    private void enableAutoLocation() {
        Context context = getContext();
        if (context == null) return;
        Settings currentSettings = new Settings(context);
        currentSettings.setWeatherAutoLocationEnabled(true);
        currentSettings.setWeatherLocation(null);
        // Invalidate old weather data for the previous city so it is refreshed immediately.
        currentSettings.setWeatherEntry(new WeatherEntry());
        settings = currentSettings;
        updateWeatherLocationSummaries();
        acquireLocation();
    }

    @SuppressLint("MissingPermission")
    private void acquireLocation() {
        final Context context = getContext();
        if (context == null || !hasLocationPermission()) return;

        final Settings currentSettings = new Settings(context);
        final LocationManager locationManager =
                (LocationManager) context.getSystemService(Context.LOCATION_SERVICE);

        if (locationManager == null) {
            DownloadWeatherService.start(context, currentSettings);
            return;
        }

        Location bestLocation = null;
        try {
            for (String provider : locationManager.getProviders(true)) {
                Location candidate = locationManager.getLastKnownLocation(provider);
                if (candidate != null
                        && (bestLocation == null || candidate.getTime() > bestLocation.getTime())) {
                    bestLocation = candidate;
                }
            }
        } catch (SecurityException e) {
            Log.w(TAG, "Cannot read last known location", e);
        }

        if (bestLocation != null) {
            currentSettings.setLocation(bestLocation);
            DownloadWeatherService.start(context, currentSettings);
        }

        final LocationListener locationListener = new LocationListener() {
            @Override
            public void onLocationChanged(Location location) {
                if (location == null) return;
                locationManager.removeUpdates(this);
                Settings updatedSettings = new Settings(context);
                updatedSettings.setLocation(location);
                DownloadWeatherService.start(context, updatedSettings);
                if (isAdded()) {
                    updateWeatherLocationSummaries();
                    WeatherPreviewPreference preview = findPreference("weatherPreview");
                    if (preview != null) preview.refresh();
                }
            }

            @Override
            public void onStatusChanged(String provider, int status, Bundle extras) {
            }

            @Override
            public void onProviderEnabled(String provider) {
            }

            @Override
            public void onProviderDisabled(String provider) {
            }
        };

        boolean requested = false;
        try {
            if (locationManager.isProviderEnabled(LocationManager.NETWORK_PROVIDER)) {
                locationManager.requestSingleUpdate(
                        LocationManager.NETWORK_PROVIDER,
                        locationListener,
                        Looper.getMainLooper()
                );
                requested = true;
            }
        } catch (RuntimeException e) {
            Log.w(TAG, "Network location request failed", e);
        }

        if (!requested) {
            try {
                if (locationManager.isProviderEnabled(LocationManager.GPS_PROVIDER)) {
                    locationManager.requestSingleUpdate(
                            LocationManager.GPS_PROVIDER,
                            locationListener,
                            Looper.getMainLooper()
                    );
                    requested = true;
                }
            } catch (RuntimeException e) {
                Log.w(TAG, "GPS location request failed", e);
            }
        }

        if (!requested && bestLocation == null) {
            DownloadWeatherService.start(context, currentSettings);
        }
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, @NonNull String[] permissions,
                                           @NonNull int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode != REQUEST_LOCATION_PERMISSION) return;

        if (grantResults.length > 0 && grantResults[0] == PackageManager.PERMISSION_GRANTED) {
            enableAutoLocation();
        } else {
            if (weatherAutoLocationPref != null) {
                weatherAutoLocationPref.setChecked(false);
            }
            if (isAdded()) {
                Toast.makeText(requireContext(),
                        R.string.weather_location_permission_denied,
                        Toast.LENGTH_LONG).show();
            }
            updateWeatherLocationSummaries();
        }
    }

    void refreshWeatherLocationState() {
        Context context = getContext();
        if (context == null) return;
        settings = new Settings(context);
        updateWeatherLocationSummaries();
        WeatherPreviewPreference preview = findPreference("weatherPreview");
        if (preview != null) preview.refresh();
    }

    private void updateWeatherLocationSummaries() {
        if (!isAdded()) return;
        if (settings == null) {
            settings = new Settings(requireContext());
        }

        boolean autoLocation = settings.getWeatherAutoLocationEnabled();
        City city = settings.getCityForWeather();

        if (weatherLocationPref != null) {
            if (autoLocation) {
                weatherLocationPref.setSummary(R.string.weather_location_summary_auto);
            } else if (city != null && !city.name.isEmpty()) {
                weatherLocationPref.setSummary(
                        getString(R.string.weather_location_summary_manual, city.name)
                );
            } else {
                weatherLocationPref.setSummary(R.string.weather_location_summary_not_set);
            }
        }

        if (weatherAutoLocationPref != null) {
            weatherAutoLocationPref.setChecked(autoLocation);
        }
    }

    private void setupWeatherProviderPreference() {
        Preference pref = findPreference("weatherProvider");
        if (!isAdded() || pref == null) {
            return;
        }
        Preference prefAttribution = findPreference("weatherProviderAttribution");

        switch (settings.getWeatherProviderString()) {
            case "0": {
                Intent intent = new Intent(Intent.ACTION_VIEW, Uri.parse("https://openweathermap.org"));
                prefAttribution.setIntent(intent);
                prefAttribution.setTitle("Powered by OpenWeatherMap");
                prefAttribution.setSummary("https://openweathermap.org");
                break;
            }
            case "1": // DarkSky reaches end of service at March 31st
            case "2": {
                Intent intent = new Intent(Intent.ACTION_VIEW, Uri.parse("https://brightsky.dev/"));
                prefAttribution.setIntent(intent);
                prefAttribution.setTitle("Powered by Bright Sky");
                prefAttribution.setSummary("https://brightsky.dev/");
                break;
            }
            case "3": {
                Intent intent = new Intent(Intent.ACTION_VIEW, Uri.parse("https://met.no/"));
                prefAttribution.setIntent(intent);
                prefAttribution.setTitle("Powered by Met.no");
                prefAttribution.setSummary("https://met.no/");
                break;
            }
        }
    }

    private void updateOpenWeatherMapApiKeyVisibility(SharedPreferences sharedPreferences) {
        if (!isAdded()) {
            return;
        }

        Preference openWeatherMapApiKeyPref = findPreference("openWeatherMapApiKey");
        ListPreference weatherProviderPref = findPreference("weatherProvider");

        if (openWeatherMapApiKeyPref == null || weatherProviderPref == null) {
            return;
        }

        String currentProvider = sharedPreferences.getString("weatherProvider", "0"); // "0" is default value from XML
        boolean showApiKeyInput = "0".equals(currentProvider) && "noGms".equals(BuildConfig.FLAVOR);

        showPreference("openWeatherMapApiKey", showApiKeyInput);
    }

    private void showPreference(String key, boolean visible) {
        Preference preference = findPreference(key);
        if (preference != null) {
            preference.setVisible(visible);
            Log.i(TAG, "Preference " + key + " visibility set to " + visible + ". Current isVisible: " + preference.isVisible());
        } else {
            Log.w(TAG, "WARNING: preference " + key + " not found.");
        }
    }
}
