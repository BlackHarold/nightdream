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
import android.graphics.Paint;
import android.graphics.Rect;
import android.util.AttributeSet;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewTreeObserver;
import android.widget.FrameLayout;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.firebirdberlin.nightdream.R;


public class ClockLayoutContainer extends FrameLayout {
    private ClockLayout clockLayout;

    private final ViewTreeObserver.OnPreDrawListener preDrawListener = () -> {
        centerClockAboveRadioBar();
        return true;
    };

    public ClockLayoutContainer(@NonNull Context context) {
        super(context);
    }

    public ClockLayoutContainer(@NonNull Context context, @Nullable AttributeSet attrs) {
        super(context, attrs);
    }

    public ClockLayoutContainer(@NonNull Context context, @Nullable AttributeSet attrs, int defStyleAttr) {
        super(context, attrs, defStyleAttr);
    }

    public void setClockLayout(ClockLayout clockLayout) {
        this.clockLayout = clockLayout;
        centerClockAboveRadioBar();
    }

    @Override
    protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        getViewTreeObserver().addOnPreDrawListener(preDrawListener);
    }

    @Override
    protected void onDetachedFromWindow() {
        ViewTreeObserver observer = getViewTreeObserver();
        if (observer.isAlive()) {
            observer.removeOnPreDrawListener(preDrawListener);
        }
        super.onDetachedFromWindow();
    }

    @Override
    protected void onLayout(boolean changed, int left, int top, int right, int bottom) {
        super.onLayout(changed, left, top, right, bottom);
        centerClockAboveRadioBar();
    }

    /**
     * Centers the visible clock block (digits, date and weather) between the
     * top edge of the screen and the top edge of the radio player bar. The
     * clock layout itself has asymmetric font padding, so the visible glyph
     * bounds are measured instead of centering the raw view box.
     */
    public void centerClockAboveRadioBar() {
        if (clockLayout == null) {
            return;
        }
        if (clockLayout.getWidth() <= 0 || clockLayout.getHeight() <= 0) {
            return;
        }
        View radioBar = findViewById(R.id.radioPlayerBar);
        if (radioBar == null) {
            return;
        }

        float[] bounds = measureVisibleClockContent();
        float contentTop = bounds[0];
        float contentBottom = bounds[1];
        int height = clockLayout.getHeight();
        if (contentBottom <= contentTop) {
            contentTop = 0;
            contentBottom = height;
        }

        float scaleY = Math.abs(clockLayout.getScaleY());
        if (scaleY < 0.01f) {
            scaleY = 1f;
        }
        float boxCenter = clockLayout.getTop() + height * 0.5f;
        float visibleCenter = boxCenter
                + ((contentTop + contentBottom) * 0.5f - height * 0.5f) * scaleY;

        int[] location = new int[2];
        getLocationInWindow(location);
        int radioTopInWindow = location[1] + radioBar.getTop();
        float targetLocal = radioTopInWindow * 0.5f - location[1];
        float translationY = targetLocal - visibleCenter;
        if (Math.abs(clockLayout.getTranslationY() - translationY) > 0.5f) {
            clockLayout.setTranslationY(translationY);
        }
    }

    /**
     * Returns {top, bottom} of the actually visible clock content in the
     * unscaled coordinate system of the ClockLayout.
     */
    private float[] measureVisibleClockContent() {
        float top = Float.MAX_VALUE;
        float bottom = -Float.MAX_VALUE;
        Rect rect = new Rect();

        View clock = clockLayout.findViewById(R.id.clock);
        if (clock != null && clock.getVisibility() == View.VISIBLE && clock.getWidth() > 0) {
            clock.getDrawingRect(rect);
            clockLayout.offsetDescendantRectToMyCoords(clock, rect);
            float clockTop;
            float clockBottom;
            if (clock instanceof TextView) {
                TextView textView = (TextView) clock;
                Paint paint = textView.getPaint();
                String sample = "0123456789";
                Rect textBounds = new Rect();
                paint.getTextBounds(sample, 0, sample.length(), textBounds);
                int baseline = textView.getBaseline();
                if (baseline < 0) {
                    baseline = textView.getHeight() - textView.getPaddingBottom();
                }
                clockTop = rect.top + baseline + textBounds.top;
                clockBottom = rect.top + baseline + textBounds.bottom;
            } else {
                clockTop = rect.top;
                clockBottom = rect.bottom;
            }
            top = Math.min(top, clockTop);
            bottom = Math.max(bottom, clockBottom);
        }

        int[] extraIds = {R.id.date, R.id.weatherLayout, R.id.weatherLayout2, R.id.weatherLayout3};
        for (int id : extraIds) {
            View view = clockLayout.findViewById(id);
            if (view == null || view.getVisibility() != View.VISIBLE
                    || view.getWidth() == 0 || view.getHeight() == 0) {
                continue;
            }
            view.getDrawingRect(rect);
            clockLayout.offsetDescendantRectToMyCoords(view, rect);
            top = Math.min(top, rect.top);
            bottom = Math.max(bottom, rect.bottom);
        }

        if (top == Float.MAX_VALUE) {
            View timeLayout = clockLayout.findViewById(R.id.time_layout);
            if (timeLayout != null && timeLayout.getWidth() > 0 && timeLayout.getHeight() > 0) {
                clockLayout.offsetDescendantRectToMyCoords(timeLayout, rect);
                return new float[]{rect.top, rect.bottom};
            }
            return new float[]{0f, 0f};
        }
        return new float[]{top, bottom};
    }


    @Override
    public boolean onInterceptTouchEvent(MotionEvent ev) {
        return super.onInterceptTouchEvent(ev);
    }

    public void applyScaleFactor(float factor) {
        int width = getWidth();
        int height = getHeight();
        factor *= clockLayout.getAbsScaleFactor();
        int new_width = (int) (clockLayout.getWidth() * factor);
        int new_height = (int) (clockLayout.getHeight() * factor);
        if (factor > 0.5f && new_width < width && new_height < height) {
            clockLayout.setScaleFactor(factor);
            keepClockWithinContainer(new_width, new_height, width, height);
        }
    }

    /**
     * make sure the clock does not run over clockLayoutContainer edges after scaling
     */
    private void keepClockWithinContainer(int newClockWidth, int newClockHeight, int containerWidth, int containerHeight) {

        final float distanceX = containerWidth - newClockWidth - Math.abs(clockLayout.getTranslationX()) * 2f;
        final float distanceY = containerHeight - newClockHeight - Math.abs(clockLayout.getTranslationY()) * 2f;

        if (distanceX < 0 || distanceY < 0) {

            // stop animation, otherwise it gets out of screen while animation is in progress
            clockLayout.animate().cancel();

            if (distanceX < 0) {
                // move clock to left or right screen edge
                final float correctionX = (newClockWidth - containerWidth) * 0.5f * (clockLayout.getTranslationX() < 0 ? 1f : -1f);
                clockLayout.setTranslationX(correctionX);
            }

            if (distanceY < 0) {
                // move clock to top or bottom screen edge
                final float correctionY = (newClockHeight - containerHeight) * 0.5f * (clockLayout.getTranslationY() < 0 ? 1f : -1f);
                clockLayout.setTranslationY(correctionY);
            }
        }
    }
}
