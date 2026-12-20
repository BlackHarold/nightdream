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

import android.content.Context;
import android.content.Intent;
import android.os.Bundle;
import android.widget.Toast;

import androidx.annotation.Nullable;
import androidx.appcompat.app.ActionBar;
import androidx.appcompat.app.AppCompatActivity;

import com.firebirdberlin.nightdream.services.DownloadWeatherService;
import com.firebirdberlin.openweathermapapi.WeatherLocationDialogFragment;
import com.firebirdberlin.openweathermapapi.models.City;
import com.firebirdberlin.openweathermapapi.models.WeatherEntry;

public class WeatherPreferenceActivity extends AppCompatActivity
        implements WeatherLocationDialogFragment.WeatherLocationDialogListener {

    public static void start(Context context) {
        Intent intent = new Intent(context, WeatherPreferenceActivity.class);
        context.startActivity(intent);
    }

    @Override
    protected void onCreate(@Nullable Bundle savedInstanceState) {
        setTheme(R.style.PreferencesTheme);
        super.onCreate(savedInstanceState);
        actionBarSetup();
        getSupportFragmentManager()
                .beginTransaction()
                .replace(android.R.id.content, new WeatherPreferenceFragment())
                .commit();
    }

    @Override
    public void onWeatherLocationSelected(City city) {
        if (city == null) return;

        Settings settings = new Settings(this);
        settings.setWeatherLocation(city);
        settings.setWeatherAutoLocationEnabled(false);
        // Invalidate old weather data for the previous city to force an immediate refresh.
        settings.setWeatherEntry(new WeatherEntry());
        DownloadWeatherService.start(this, settings);

        WeatherPreferenceFragment fragment = (WeatherPreferenceFragment)
                getSupportFragmentManager().findFragmentById(android.R.id.content);
        if (fragment != null) {
            fragment.refreshWeatherLocationState();
        }

        if (city.name != null && !city.name.isEmpty()) {
            Toast.makeText(this,
                    getString(R.string.weather_location_selected, city.name),
                    Toast.LENGTH_SHORT).show();
        }
    }

    private void actionBarSetup() {
        ActionBar ab = getSupportActionBar();
        if (ab != null) {
            ab.setTitle(R.string.preferences);
        }
    }
}
