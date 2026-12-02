/*
 * SPDX-License-Identifier: AGPL-3.0-only
 * Copyright (C) 2026 AutoClose contributors
 * See the repository LICENSE file for the complete license text.
 */

package com.autoclose.timer;

import java.util.ArrayList;
import java.util.List;

/** A snapshot of a new timer request while Android permission dialogs are open. */
final class PendingSchedule {
    final ArrayList<String> packages;
    final ArrayList<String> labels;
    final long durationMs;
    final String backend;

    PendingSchedule(List<AppEntry> apps, long durationMs, String backend) {
        packages = new ArrayList<>();
        labels = new ArrayList<>();
        for (AppEntry app : apps) {
            packages.add(app.packageName);
            labels.add(app.label);
        }
        this.durationMs = durationMs;
        this.backend = backend;
    }
}
