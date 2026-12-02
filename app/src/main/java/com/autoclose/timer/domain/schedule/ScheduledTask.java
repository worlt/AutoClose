/*
 * SPDX-License-Identifier: AGPL-3.0-only
 * Copyright (C) 2026 AutoClose contributors
 * See the repository LICENSE file for the complete license text.
 */

package com.autoclose.timer.domain.schedule;

/** Each app owns an independent deadline or a frozen remaining duration. */
public final class ScheduledTask {
    public final String packageName;
    public final String label;
    public final long endElapsed;
    public final long endWall;
    public final String backend;
    public final int bootCount;
    // Negative means running. Zero is valid: a due, not-yet-dispatched task can be paused.
    public final long pausedRemainingMs;

    public ScheduledTask(String packageName, String label, long endElapsed, long endWall,
                         String backend, int bootCount) {
        this(packageName, label, endElapsed, endWall, backend, bootCount, -1L);
    }

    public ScheduledTask(String packageName, String label, long endElapsed, long endWall,
                         String backend, int bootCount, long pausedRemainingMs) {
        this.packageName = packageName;
        this.label = label;
        this.endElapsed = endElapsed;
        this.endWall = endWall;
        this.backend = backend;
        this.bootCount = bootCount;
        this.pausedRemainingMs = pausedRemainingMs;
    }

    public boolean isPaused() { return pausedRemainingMs >= 0L; }

    public long remainingAt(long nowElapsed) {
        return isPaused() ? pausedRemainingMs : Math.max(0L, endElapsed - nowElapsed);
    }

    public ScheduledTask pauseAt(long nowElapsed) {
        return isPaused() ? this : new ScheduledTask(packageName, label, endElapsed, endWall,
                backend, bootCount, remainingAt(nowElapsed));
    }

    public ScheduledTask resumeAt(long nowElapsed, long nowWall) {
        return isPaused() ? new ScheduledTask(packageName, label, nowElapsed + pausedRemainingMs,
                nowWall + pausedRemainingMs, backend, bootCount) : this;
    }
}