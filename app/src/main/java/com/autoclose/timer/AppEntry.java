/*
 * SPDX-License-Identifier: AGPL-3.0-only
 * Copyright (C) 2026 AutoClose contributors
 * See the repository LICENSE file for the complete license text.
 */

package com.autoclose.timer;

import android.graphics.drawable.Drawable;

final class AppEntry {
    final String label;
    final String packageName;
    final Drawable icon;

    AppEntry(String label, String packageName, Drawable icon) {
        this.label = label;
        this.packageName = packageName;
        this.icon = icon;
    }

    @Override public String toString() {
        return label + "  ·  " + packageName;
    }
}
