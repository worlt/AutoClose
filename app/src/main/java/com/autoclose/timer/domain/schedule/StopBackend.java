/*
 * SPDX-License-Identifier: AGPL-3.0-only
 * Copyright (C) 2026 AutoClose contributors
 * See the repository LICENSE file for the complete license text.
 */

package com.autoclose.timer.domain.schedule;

/** Stable backend IDs used in intents and persisted schedules. */
public final class StopBackend {
    public static final String ROOT = "root";
    public static final String SHIZUKU = "shizuku";

    private StopBackend() { }

    public static boolean isSupported(String value) {
        return ROOT.equals(value) || SHIZUKU.equals(value);
    }
}
