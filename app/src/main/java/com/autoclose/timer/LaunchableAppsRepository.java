/*
 * SPDX-License-Identifier: AGPL-3.0-only
 * Copyright (C) 2026 AutoClose contributors
 * See the repository LICENSE file for the complete license text.
 */

package com.autoclose.timer;

import android.content.Context;
import android.content.Intent;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.graphics.drawable.Drawable;
import android.os.Build;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** Queries desktop-launchable apps without coupling package discovery to the Activity UI. */
final class LaunchableAppsRepository {
    private static final String SHIZUKU_MANAGER = "moe.shizuku.privileged.api";

    private final Context appContext;
    private final PackageManager packageManager;

    LaunchableAppsRepository(Context context) {
        appContext = context.getApplicationContext();
        packageManager = appContext.getPackageManager();
    }

    List<AppEntry> loadLaunchableApps() {
        Intent launcherIntent = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER);
        List<ResolveInfo> launchableActivities = packageManager.queryIntentActivities(launcherIntent, 0);
        Set<String> excludedPackages = new HashSet<>();
        excludedPackages.add(appContext.getPackageName());
        excludedPackages.add(SHIZUKU_MANAGER);
        excludedPackages.add("com.android.settings");
        excludedPackages.add("com.android.systemui");
        excludedPackages.add("com.android.phone");
        excludedPackages.add("com.android.shell");
        excludedPackages.add("com.android.packageinstaller");
        excludedPackages.add("com.google.android.permissioncontroller");
        excludedPackages.add("com.android.permissioncontroller");
        excludedPackages.add("com.google.android.packageinstaller");
        excludeDefaultHomeApp(excludedPackages);

        Set<String> seenPackages = new HashSet<>();
        List<AppEntry> apps = new ArrayList<>();
        for (ResolveInfo info : launchableActivities) {
            if (info.activityInfo == null) continue;
            String packageName = info.activityInfo.packageName;
            if (excludedPackages.contains(packageName) || !seenPackages.add(packageName)) continue;
            try {
                CharSequence label = info.loadLabel(packageManager);
                Drawable icon = null;
                try {
                    icon = info.loadIcon(packageManager);
                } catch (Exception ignored) {
                    // The adapter can display the standard fallback icon.
                }
                apps.add(new AppEntry(label == null ? packageName : label.toString(), packageName, icon));
            } catch (Exception ignored) {
                // One malformed app entry should not hide the rest of the launchable apps.
            }
        }
        Collections.sort(apps, (left, right) -> String.CASE_INSENSITIVE_ORDER.compare(left.label, right.label));
        return apps;
    }

    /** Queries only this app, using the same launcher icon as the application list when available. */
    Drawable loadIcon(String packageName) {
        Intent launcher = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
                .setPackage(packageName);
        try {
            for (ResolveInfo info : packageManager.queryIntentActivities(launcher, 0)) {
                if (info.getIconResource() == 0) continue;
                Drawable icon = info.loadIcon(packageManager);
                if (isCustomIcon(icon)) return icon;
            }
        } catch (RuntimeException ignored) { }
        try {
            ApplicationInfo app = packageManager.getApplicationInfo(packageName, 0);
            if (app.icon == 0) return null;
            Drawable icon = packageManager.getApplicationIcon(app);
            return isCustomIcon(icon) ? icon : null;
        } catch (PackageManager.NameNotFoundException | RuntimeException ignored) {
            return null;
        }
    }

    private boolean isCustomIcon(Drawable icon) {
        return icon != null && (Build.VERSION.SDK_INT < 30 || !packageManager.isDefaultApplicationIcon(icon));
    }

    private void excludeDefaultHomeApp(Set<String> excludedPackages) {
        try {
            Intent homeIntent = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME);
            ResolveInfo homeInfo = packageManager.resolveActivity(homeIntent, PackageManager.MATCH_DEFAULT_ONLY);
            if (homeInfo != null && homeInfo.activityInfo != null) {
                excludedPackages.add(homeInfo.activityInfo.packageName);
            }
        } catch (Exception ignored) {
            // Home app detection is best-effort; other system packages remain excluded above.
        }
    }
}
