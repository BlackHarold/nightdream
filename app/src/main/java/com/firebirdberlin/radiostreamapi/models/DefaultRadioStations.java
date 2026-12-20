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

package com.firebirdberlin.radiostreamapi.models;

/**
 * Preloaded, non-stop music stations (no talk shows or commercial blocks)
 * for the wall-clock radio player. All streams were verified and are kept
 * in the highest available bitrate that plays reliably on Android 6.
 */
public final class DefaultRadioStations {

    private DefaultRadioStations() {
    }

    private static RadioStation station(int index, String name, String stream, long bitrate) {
        RadioStation station = new RadioStation();
        station.uuid = "nightdream-default-" + index;
        station.name = name;
        station.countryCode = "RU";
        station.stream = stream;
        station.favIcon = "";
        station.bitrate = bitrate;
        station.isOnline = true;
        station.isUserDefinedStreamUrl = false;
        station.muteDelayInMillis = 0L;
        return station;
    }

    public static FavoriteRadioStations create() {
        FavoriteRadioStations stations = new FavoriteRadioStations();
        // Radio Record digital channels: 96 kbit/s HE-AAC (AAC+), music only.
        stations.set(0, station(0, "Радио Рекорд", "https://radiorecord.hostingradio.ru/rr_main96.aacp", 96));
        stations.set(1, station(1, "Record Deep", "https://radiorecord.hostingradio.ru/deep96.aacp", 96));
        stations.set(2, station(2, "Trancemission", "https://radiorecord.hostingradio.ru/tm96.aacp", 96));
        stations.set(3, station(3, "Russian Mix", "https://radiorecord.hostingradio.ru/rus96.aacp", 96));
        stations.set(4, station(4, "Eurodance", "https://radiorecord.hostingradio.ru/eurodance96.aacp", 96));
        stations.set(5, station(5, "Chill-Out", "https://radiorecord.hostingradio.ru/chil96.aacp", 96));
        stations.set(6, station(6, "Classix", "https://radiorecord.hostingradio.ru/classix96.aacp", 96));
        // 128 kbit/s MP3, explicitly the non-stop children's music stream.
        stations.set(7, station(7, "Детское радио", "http://a5.radioheart.ru:8012/nonstop", 128));
        return stations;
    }
}
