/*
 * SPDX-License-Identifier: AGPL-3.0-only
 * Copyright (C) 2026 AutoClose contributors
 * See the repository LICENSE file for the complete license text.
 */

package com.autoclose.timer;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.content.SharedPreferences;
import android.net.Uri;
import android.provider.Settings;
import android.widget.Toast;

/** One-time advice, not a permission gate. Settings stays available after dismissal. */
final class BackgroundRunGuide {
    private static final String PREFERENCES = "onboarding";
    private static final String GUIDE_SEEN = "background_run_guide_seen";

    private BackgroundRunGuide() { }

    static void showOnce(Activity activity) {
        SharedPreferences preferences = activity.getSharedPreferences(PREFERENCES, Activity.MODE_PRIVATE);
        if (preferences.getBoolean(GUIDE_SEEN, false)) return;
        new AlertDialog.Builder(activity)
                .setTitle(R.string.background_guide_title)
                .setMessage(R.string.background_guide_message)
                .setNegativeButton(R.string.background_guide_later, (dialog, which) ->
                        preferences.edit().putBoolean(GUIDE_SEEN, true).apply())
                .setPositiveButton(R.string.background_guide_open, (dialog, which) -> {
                    preferences.edit().putBoolean(GUIDE_SEEN, true).apply();
                    openAppSettings(activity);
                })
                .setCancelable(false)
                .show();
    }

    static void openAppSettings(Activity activity) {
        Intent intent = new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                Uri.fromParts("package", activity.getPackageName(), null));
        try {
            activity.startActivity(intent);
        } catch (ActivityNotFoundException | SecurityException e) {
            Toast.makeText(activity, R.string.background_settings_unavailable, Toast.LENGTH_LONG).show();
        }
    }
}
