/*
 * SPDX-License-Identifier: AGPL-3.0-only
 * Copyright (C) 2026 AutoClose contributors
 * See the repository LICENSE file for the complete license text.
 */

package com.autoclose.timer;

import android.app.Activity;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.text.InputType;
import android.view.Gravity;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.util.Locale;

/** Shared programmatic styling for the three pages and the navigation bar. */
class PageViews {
    static final int BG = Color.rgb(16, 17, 38);
    static final int CARD = Color.rgb(27, 29, 57);
    static final int TEXT = Color.rgb(245, 246, 255);
    static final int MUTED = Color.rgb(163, 167, 194);
    static final int ACCENT = Color.rgb(109, 94, 247);
    static final int GREEN = Color.rgb(92, 214, 164);

    final Activity activity;

    PageViews(Activity activity) {
        this.activity = activity;
    }

    final LinearLayout pageContent() {
        LinearLayout content = new LinearLayout(activity);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setPadding(dp(18), dp(14), dp(18), dp(24));
        return content;
    }

    final void addPageHeader(LinearLayout parent, String title, String subtitle) {
        TextView eyebrow = text("AUTOCLOSE  /  ANDROID", 10, MUTED);
        eyebrow.setLetterSpacing(0.12f);
        parent.addView(eyebrow);
        TextView heading = text(title, 25, TEXT);
        heading.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        LinearLayout.LayoutParams headingParams = new LinearLayout.LayoutParams(-1, -2);
        headingParams.topMargin = dp(5);
        parent.addView(heading, headingParams);
        TextView description = text(subtitle, 12, MUTED);
        description.setMaxLines(2);
        LinearLayout.LayoutParams descriptionParams = new LinearLayout.LayoutParams(-1, -2);
        descriptionParams.topMargin = dp(4);
        descriptionParams.bottomMargin = dp(9);
        parent.addView(description, descriptionParams);
    }

    final ScrollView scrollPage(LinearLayout content) {
        ScrollView scroll = new ScrollView(activity);
        scroll.setFillViewport(true);
        scroll.setBackgroundColor(BG);
        scroll.setClipToPadding(false);
        scroll.addView(content);
        return scroll;
    }

    final LinearLayout card() {
        LinearLayout box = new LinearLayout(activity);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(15), dp(14), dp(15), dp(14));
        box.setBackground(roundRect(CARD, dp(16)));
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(-1, -2);
        params.topMargin = dp(7);
        // Caller adds the card to its section; this gives cards a small, consistent gap.
        return box;
    }

    final TextView addSectionTitle(LinearLayout parent, String value) {
        TextView label = text(value, 15, TEXT);
        label.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(-1, -2);
        params.topMargin = dp(20);
        params.bottomMargin = dp(3);
        parent.addView(label, params);
        return label;
    }

    final LinearLayout timeField(EditText input, String label) {
        LinearLayout column = new LinearLayout(activity);
        column.setOrientation(LinearLayout.VERTICAL);
        input.setGravity(Gravity.CENTER);
        input.setTextColor(TEXT);
        input.setTextSize(24);
        input.setSingleLine(true);
        input.setPadding(dp(8), dp(9), dp(8), dp(9));
        input.setBackground(roundRect(Color.rgb(22, 24, 48), dp(12)));
        column.addView(input, new LinearLayout.LayoutParams(-1, dp(54)));
        TextView caption = text(label, 11, MUTED);
        caption.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams captionParams = new LinearLayout.LayoutParams(-1, -2);
        captionParams.topMargin = dp(5);
        column.addView(caption, captionParams);
        return column;
    }

    final EditText timeInput(String initial) {
        EditText input = new EditText(activity);
        input.setInputType(InputType.TYPE_CLASS_NUMBER);
        input.setText(initial);
        input.setSelectAllOnFocus(true);
        return input;
    }

    final void addColon(LinearLayout row) {
        TextView colon = text(":", 24, MUTED);
        colon.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(dp(20), dp(48));
        row.addView(colon, params);
    }

    final TextView text(String value, int size, int color) {
        TextView view = new TextView(activity);
        view.setText(value);
        view.setTextSize(size);
        view.setTextColor(color);
        view.setGravity(Gravity.CENTER_VERTICAL);
        return view;
    }

    final Button primaryButton(String value) {
        Button button = new Button(activity);
        button.setText(value);
        button.setTextColor(Color.WHITE);
        button.setTextSize(16);
        button.setAllCaps(false);
        button.setBackground(roundRect(ACCENT, dp(16)));
        return button;
    }

    final Button primaryOutlineButton(String value) {
        Button button = smallButton(value);
        button.setTextColor(Color.rgb(197, 190, 255));
        button.setBackground(roundStroke(Color.rgb(47, 45, 91), dp(12), ACCENT));
        return button;
    }

    final Button dangerButton(String value) {
        Button button = smallButton(value);
        button.setTextColor(Color.rgb(255, 170, 170));
        button.setBackground(roundStroke(Color.rgb(55, 31, 48), dp(14), Color.rgb(150, 69, 95)));
        return button;
    }

    final Button smallButton(String value) {
        Button button = new Button(activity);
        button.setText(value);
        button.setTextColor(TEXT);
        button.setTextSize(13);
        button.setAllCaps(false);
        button.setMinHeight(0);
        button.setMinimumHeight(0);
        button.setPadding(dp(12), 0, dp(12), 0);
        button.setBackground(roundRect(Color.rgb(42, 44, 76), dp(11)));
        return button;
    }

    final GradientDrawable roundRect(int color, int radius) {
        GradientDrawable drawable = new GradientDrawable();
        drawable.setColor(color);
        drawable.setCornerRadius(radius);
        return drawable;
    }

    final GradientDrawable roundStroke(int color, int radius, int stroke) {
        GradientDrawable drawable = roundRect(color, radius);
        drawable.setStroke(dp(1), stroke);
        return drawable;
    }

    final void toast(String value) { Toast.makeText(activity, value, Toast.LENGTH_LONG).show(); }
    final int dp(float value) { return (int) (value * activity.getResources().getDisplayMetrics().density + 0.5f); }

    final String formatDuration(long millis) {
        long seconds = Math.max(0L, millis / 1000L);
        return String.format(Locale.getDefault(), "%02d:%02d:%02d", seconds / 3600,
                (seconds % 3600) / 60, seconds % 60);
    }
}
