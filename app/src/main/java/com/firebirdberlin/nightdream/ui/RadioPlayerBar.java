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

package com.firebirdberlin.nightdream.ui;

import android.content.Context;
import android.graphics.Color;
import android.graphics.PorterDuff;
import android.graphics.PorterDuffColorFilter;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Handler;
import android.os.Looper;
import android.text.TextUtils;
import android.util.AttributeSet;
import android.util.Log;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.LayoutInflater;
import android.view.View;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import androidx.appcompat.app.AppCompatActivity;

import com.firebirdberlin.nightdream.R;
import com.firebirdberlin.nightdream.Settings;
import com.firebirdberlin.nightdream.Utility;
import com.firebirdberlin.nightdream.events.AppEventBus;
import com.firebirdberlin.nightdream.events.OnRadioStreamMetadataUpdated;
import com.firebirdberlin.nightdream.events.OnRadioStreamReadyForPlayback;
import com.firebirdberlin.nightdream.events.OnRadioStreamStarted;
import com.firebirdberlin.nightdream.events.OnRadioStreamStopped;
import com.firebirdberlin.nightdream.services.AlarmHandlerService;
import com.firebirdberlin.nightdream.services.RadioStreamService;
import com.firebirdberlin.radiostreamapi.models.FavoriteRadioStations;
import com.firebirdberlin.radiostreamapi.models.RadioStation;

/**
 * Persistent radio control strip shown below the clock on the main screen.
 * It uses the same presets and playback service as the legacy radio panel,
 * but is always reachable without opening the side panel.
 */
public class RadioPlayerBar extends LinearLayout {

    private static final String TAG = "RadioPlayerBar";

    private final Context context;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Settings settings;

    private TextView titleView;
    private ImageView prevButton;
    private ImageView playButton;
    private ImageView nextButton;
    private HorizontalScrollView stationScroll;
    private LinearLayout stationButtons;
    private LinearLayout addButtonContainer;
    private TextView addButton;

    private int accentColor = Color.WHITE;
    private int textColor = Color.WHITE;

    private Integer activeStationIndex = null;
    private boolean connecting = false;
    private String metaTitle = null;
    private boolean locked = false;
    private UserInteractionObserver userInteractionObserver;

    private final java.util.function.Consumer<Object> eventListener = event -> {
        if (event instanceof OnRadioStreamStarted) {
            OnRadioStreamStarted started = (OnRadioStreamStarted) event;
            if (started.radioStationIndex >= 0) {
                activeStationIndex = started.radioStationIndex;
            }
            connecting = true;
            metaTitle = null;
            updatePlayButton();
            updateTitle();
            rebuildStationButtons();
        } else if (event instanceof OnRadioStreamReadyForPlayback) {
            OnRadioStreamReadyForPlayback ready = (OnRadioStreamReadyForPlayback) event;
            if (ready.radioStationIndex >= 0) {
                activeStationIndex = ready.radioStationIndex;
            }
            connecting = false;
            updatePlayButton();
            updateTitle();
            rebuildStationButtons();
        } else if (event instanceof OnRadioStreamMetadataUpdated) {
            OnRadioStreamMetadataUpdated metadata = (OnRadioStreamMetadataUpdated) event;
            if (activeStationIndex == null || metadata.radioStationIndex == activeStationIndex) {
                metaTitle = metadata.title;
                updateTitle();
            }
        } else if (event instanceof OnRadioStreamStopped) {
            Log.d(TAG, "OnRadioStreamStopped");
            connecting = false;
            metaTitle = null;
            activeStationIndex = null;
            updatePlayButton();
            updateTitle();
            rebuildStationButtons();
        }
    };

    public RadioPlayerBar(Context context) {
        this(context, null);
    }

    public RadioPlayerBar(Context context, AttributeSet attrs) {
        super(context, attrs);
        this.context = context;
        this.settings = new Settings(context);
        init();
    }

    private void init() {
        setOrientation(VERTICAL);
        setGravity(Gravity.CENTER_HORIZONTAL);
        setBackgroundResource(R.drawable.radio_player_background);
        setPadding(dp(12), dp(6), dp(12), dp(8));
        setClickable(true);
        setOnClickListener(v -> notifyUserInteraction());

        LayoutInflater.from(context).inflate(R.layout.radio_player_bar, this, true);

        titleView = findViewById(R.id.radio_player_title);
        prevButton = findViewById(R.id.radio_player_prev);
        playButton = findViewById(R.id.radio_player_play);
        nextButton = findViewById(R.id.radio_player_next);
        stationScroll = findViewById(R.id.radio_player_scroll);
        stationButtons = findViewById(R.id.radio_player_stations);
        addButtonContainer = findViewById(R.id.radio_player_add_container);

        // The add button is pinned to the right edge, outside the scrollable
        // station list, so it stays visible no matter how many stations exist.
        addButton = createStationButton("+", false, true);
        LayoutParams addLp = new LayoutParams(LayoutParams.WRAP_CONTENT, dp(40));
        addButton.setLayoutParams(addLp);
        addButton.setContentDescription(context.getString(R.string.radio_player_add_station));
        addButton.setOnClickListener(v -> onAddButtonClicked());
        addButtonContainer.addView(addButton);

        prevButton.setOnClickListener(v -> {
            notifyUserInteraction();
            playNeighbour(-1);
        });
        playButton.setOnClickListener(v -> {
            notifyUserInteraction();
            onPlayButtonClicked();
        });
        nextButton.setOnClickListener(v -> {
            notifyUserInteraction();
            playNeighbour(1);
        });

        updatePlayButton();
        updateTitle();
        rebuildStationButtons();
    }

    @Override
    protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        AppEventBus.addListener(eventListener);
        syncStateFromService();
    }

    @Override
    protected void onDetachedFromWindow() {
        super.onDetachedFromWindow();
        AppEventBus.removeListener(eventListener);
    }

    private void syncStateFromService() {
        boolean radioMode = RadioStreamService.isRunning
                && RadioStreamService.streamingMode == RadioStreamService.StreamingMode.RADIO;
        if (radioMode) {
            int index = RadioStreamService.getCurrentRadioStationIndex();
            if (index >= 0) {
                activeStationIndex = index;
            }
        } else if (!RadioStreamService.isRunning) {
            activeStationIndex = null;
            connecting = false;
            metaTitle = null;
        }
        updatePlayButton();
        updateTitle();
        rebuildStationButtons();
    }

    public void setCustomColor(int accentColor, int textColor) {
        this.accentColor = accentColor;
        this.textColor = textColor;
        updatePlayButton();
        updateTitle();
        if (addButton != null) {
            applyStationButtonStyle(addButton, false, true);
        }
        rebuildStationButtons();
    }

    private void onAddButtonClicked() {
        notifyUserInteraction();
        FavoriteRadioStations stations = settings.getFavoriteRadioStations();
        for (int i = 0; i < FavoriteRadioStations.getMaxNumEntries(); i++) {
            if (stations.get(i) == null) {
                showStationDialog(i);
                return;
            }
        }
        showReplaceSlotDialog();
    }

    public void setUserInteractionObserver(UserInteractionObserver observer) {
        this.userInteractionObserver = observer;
    }

    private void notifyUserInteraction() {
        if (userInteractionObserver != null) {
            userInteractionObserver.notifyAction();
        }
    }

    /**
     * The UI child lock protects the clock from accidental exits; radio controls are
     * intentionally still available, but the bar can be disabled if needed.
     */
    @Override
    public void setClickable(boolean clickable) {
        super.setClickable(clickable);
        if (stationButtons == null) return;
        View[] controls = new View[]{prevButton, playButton, nextButton};
        for (View v : controls) {
            if (v != null) v.setClickable(clickable);
        }
        for (int i = 0; i < stationButtons.getChildCount(); i++) {
            stationButtons.getChildAt(i).setClickable(clickable);
        }
    }

    private boolean isRadioActive() {
        return connecting || (RadioStreamService.isRunning
                && RadioStreamService.streamingMode == RadioStreamService.StreamingMode.RADIO);
    }

    private int firstAvailableStation(FavoriteRadioStations stations, boolean fromEnd) {
        if (stations == null) return -1;
        int count = FavoriteRadioStations.getMaxNumEntries();
        for (int n = 0; n < count; n++) {
            int i = fromEnd ? count - 1 - n : n;
            if (stations.get(i) != null) {
                return i;
            }
        }
        return -1;
    }

    private void onPlayButtonClicked() {
        if (isRadioActive()) {
            stopRadio();
            return;
        }
        FavoriteRadioStations stations = settings.getFavoriteRadioStations();
        int index = Settings.getLastActiveRadioStation(context);
        if (stations.get(index) == null) {
            index = firstAvailableStation(stations, false);
        }
        if (index >= 0) {
            startStation(index);
        } else {
            showStationDialog(0);
        }
    }

    private void playNeighbour(int direction) {
        FavoriteRadioStations stations = settings.getFavoriteRadioStations();
        if (stations.numAvailableStations() == 0) {
            showStationDialog(0);
            return;
        }
        int current;
        if (activeStationIndex != null && stations.get(activeStationIndex) != null) {
            current = activeStationIndex;
        } else {
            int last = Settings.getLastActiveRadioStation(context);
            if (stations.get(last) != null) {
                current = last;
            } else {
                current = firstAvailableStation(stations, direction < 0);
            }
        }
        if (current < 0) {
            return;
        }
        int target = (direction < 0)
                ? stations.previousAvailableIndex(current)
                : stations.nextAvailableIndex(current);
        if (target < 0) {
            return;
        }
        if (target == current && isRadioActive()) {
            return;
        }
        startStation(target);
    }

    private void startStation(final int index) {
        FavoriteRadioStations stations = settings.getFavoriteRadioStations();
        RadioStation station = stations.get(index);
        if (station == null || TextUtils.isEmpty(station.stream)) {
            showStationDialog(index);
            return;
        }
        if (!Utility.hasNetworkConnection(context)) {
            Toast.makeText(context, R.string.message_no_data_connection, Toast.LENGTH_LONG).show();
            return;
        }
        if (AlarmHandlerService.alarmIsRunning()) {
            AlarmHandlerService.stop(context);
        }
        Settings.setLastActiveRadioStation(context, index);
        activeStationIndex = index;
        connecting = true;
        metaTitle = null;
        updatePlayButton();
        updateTitle();
        rebuildStationButtons();
        RadioStreamService.startStream(context, index);
        notifyUserInteraction();
    }

    private void stopRadio() {
        if (RadioStreamService.isRunning) {
            RadioStreamService.stop(context);
        }
        connecting = false;
        metaTitle = null;
        activeStationIndex = null;
        updatePlayButton();
        updateTitle();
        rebuildStationButtons();
        notifyUserInteraction();
    }

    private void updatePlayButton() {
        if (playButton == null) return;
        boolean active = isRadioActive();
        playButton.setImageResource(active ? R.drawable.ic_radio_pause : R.drawable.ic_radio_play);
        playButton.setContentDescription(context.getString(
                active ? R.string.radio_pause : R.string.radio_play));
        int color = active ? accentColor : textColor;
        playButton.setColorFilter(new PorterDuffColorFilter(color, PorterDuff.Mode.SRC_ATOP));
        if (prevButton != null) {
            prevButton.setColorFilter(new PorterDuffColorFilter(textColor, PorterDuff.Mode.SRC_ATOP));
        }
        if (nextButton != null) {
            nextButton.setColorFilter(new PorterDuffColorFilter(textColor, PorterDuff.Mode.SRC_ATOP));
        }
    }

    private void updateTitle() {
        if (titleView == null) return;
        String stationName = null;
        int index = activeStationIndex != null ? activeStationIndex : -1;
        if (index < 0) {
            index = RadioStreamService.getCurrentRadioStationIndex();
        }
        if (index >= 0) {
            RadioStation station = settings.getFavoriteRadioStations().get(index);
            if (station != null) {
                stationName = station.name;
            }
        }
        if (!isRadioActive() || stationName == null) {
            titleView.setText(R.string.radio);
            titleView.setTextColor(textColor);
            return;
        }
        if (connecting) {
            titleView.setText(stationName + " · " + context.getString(R.string.radio_connecting));
        } else if (!TextUtils.isEmpty(metaTitle)) {
            titleView.setText(stationName + " — " + metaTitle);
        } else {
            titleView.setText(stationName);
        }
        titleView.setTextColor(accentColor);
    }

    private void rebuildStationButtons() {
        if (stationButtons == null) return;
        stationButtons.removeAllViews();
        FavoriteRadioStations stations = settings.getFavoriteRadioStations();
        View activeView = null;
        for (int i = 0; i < FavoriteRadioStations.getMaxNumEntries(); i++) {
            RadioStation station = stations.get(i);
            if (station == null) {
                continue;
            }
            final int stationIndex = i;
            boolean active = activeStationIndex != null && activeStationIndex == stationIndex;
            TextView button = createStationButton(station.name, active, false);
            button.setOnClickListener(v -> {
                notifyUserInteraction();
                if (activeStationIndex != null && activeStationIndex == stationIndex
                        && isRadioActive()) {
                    stopRadio();
                } else {
                    startStation(stationIndex);
                }
            });
            button.setOnLongClickListener(v -> {
                notifyUserInteraction();
                showStationDialog(stationIndex);
                return true;
            });
            stationButtons.addView(button);
            if (active) {
                activeView = button;
            }
        }
        final View scrollTarget = activeView;
        stationScroll.post(() -> {
            if (scrollTarget != null) {
                int targetX = Math.max(0, scrollTarget.getLeft() - dp(16));
                stationScroll.smoothScrollTo(targetX, 0);
            }
        });
    }

    private void showReplaceSlotDialog() {
        FavoriteRadioStations stations = settings.getFavoriteRadioStations();
        final java.util.List<String> names = new java.util.ArrayList<>();
        final java.util.List<Integer> indices = new java.util.ArrayList<>();
        for (int i = 0; i < FavoriteRadioStations.getMaxNumEntries(); i++) {
            RadioStation station = stations.get(i);
            if (station != null) {
                names.add(station.name);
                indices.add(i);
            }
        }
        if (names.isEmpty()) {
            showStationDialog(0);
            return;
        }
        new androidx.appcompat.app.AlertDialog.Builder(getContext(), R.style.DialogTheme)
                .setTitle(R.string.radio_player_replace_station)
                .setItems(names.toArray(new CharSequence[0]), (dialog, which) ->
                        showStationDialog(indices.get(which)))
                .setNegativeButton(android.R.string.cancel, null)
                .show();
    }

    private TextView createStationButton(String label, boolean active, boolean addButton) {
        TextView button = new TextView(context);
        LayoutParams lp = new LayoutParams(LayoutParams.WRAP_CONTENT, dp(40));
        lp.setMarginEnd(dp(6));
        button.setLayoutParams(lp);
        button.setMinWidth(dp(44));
        button.setPadding(dp(11), 0, dp(11), 0);
        button.setGravity(Gravity.CENTER);
        button.setSingleLine(true);
        button.setText(label);
        button.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f);
        button.setClickable(true);
        button.setFocusable(true);
        applyStationButtonStyle(button, active, addButton);
        return button;
    }

    private void applyStationButtonStyle(TextView button, boolean active, boolean addButton) {
        button.setTypeface(Typeface.DEFAULT, active && !addButton ? Typeface.BOLD : Typeface.NORMAL);
        int fill;
        int stroke;
        int text;
        if (active) {
            fill = withAlpha(accentColor, 0x3D);
            stroke = accentColor;
            text = accentColor;
        } else if (addButton) {
            fill = withAlpha(textColor, 0x14);
            stroke = withAlpha(textColor, 0x55);
            text = withAlpha(textColor, 0xAA);
        } else {
            fill = withAlpha(textColor, 0x20);
            stroke = withAlpha(textColor, 0x66);
            text = textColor;
        }
        GradientDrawable bg = new GradientDrawable();
        bg.setShape(GradientDrawable.RECTANGLE);
        bg.setCornerRadius(dp(10));
        bg.setColor(fill);
        bg.setStroke(dp(active ? 2 : 1), stroke);
        button.setBackground(bg);
        button.setTextColor(text);
    }

    private void showStationDialog(final int stationIndex) {
        FavoriteRadioStations stations = settings.getFavoriteRadioStations();
        RadioStation station = stations.get(stationIndex);
        String preferredCountry = (station != null && !TextUtils.isEmpty(station.countryCode))
                ? station.countryCode
                : "RU";

        RadioStreamDialogListener listener = new RadioStreamDialogListener() {
            @Override
            public void onRadioStreamSelected(RadioStation selected) {
                settings.persistFavoriteRadioStation(selected, stationIndex);
                hideSystemUI();
                startStation(stationIndex);
            }

            @Override
            public void onCancel() {
                hideSystemUI();
            }

            @Override
            public void onDelete(int index) {
                boolean wasPlaying = (activeStationIndex != null && activeStationIndex == index
                        && isRadioActive());
                if (wasPlaying) {
                    stopRadio();
                }
                settings.deleteFavoriteRadioStation(index);
                rebuildStationButtons();
                hideSystemUI();
            }
        };

        if (!(getContext() instanceof AppCompatActivity)) {
            return;
        }
        RadioStreamDialogFragment.showDialog(
                (AppCompatActivity) getContext(),
                stationIndex,
                station,
                preferredCountry,
                listener
        );
    }

    private void hideSystemUI() {
        Utility.hideSystemUI(getContext());
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }

    private static int withAlpha(int color, int alpha) {
        return Color.argb(alpha, Color.red(color), Color.green(color), Color.blue(color));
    }
}
