/*
 * SPDX-License-Identifier: AGPL-3.0-only
 * Copyright (C) 2026 AutoClose contributors
 * See the repository LICENSE file for the complete license text.
 */

package com.autoclose.timer.domain.schedule;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;

/** Pure schedule decisions shared by the UI and Android service. */
public final class SchedulePolicy {
    public static final long MAX_DURATION_MS = 24L * 60L * 60L * 1000L;
    public static final Comparator<ScheduledTask> DISPLAY_ORDER = Comparator
            .comparing(ScheduledTask::isPaused)
            .thenComparingLong(task -> task.isPaused() ? task.pausedRemainingMs : task.endElapsed);
    private static final long COUNTDOWN_WAKE_GRACE_MS = 60_000L;

    private SchedulePolicy() { }

    /** Removes schedules created during a previous device boot. */
    public static boolean removeTasksFromOtherBoots(List<ScheduledTask> tasks, int currentBoot) {
        return tasks.removeIf(task -> task.bootCount != currentBoot);
    }

    public static int pausedCount(List<ScheduledTask> tasks) {
        int count = 0;
        for (ScheduledTask task : tasks) if (task.isPaused()) count++;
        return count;
    }

    /** Changes one package, or all tasks if packageName is null, in the same schedule snapshot. */
    public static boolean setPaused(List<ScheduledTask> tasks, String packageName, boolean paused,
                                    long nowElapsed, long nowWall) {
        boolean changed = false;
        for (int i = 0; i < tasks.size(); i++) {
            ScheduledTask task = tasks.get(i);
            if (packageName != null && !packageName.equals(task.packageName)) continue;
            ScheduledTask updated = paused ? task.pauseAt(nowElapsed) : task.resumeAt(nowElapsed, nowWall);
            if (updated != task) {
                tasks.set(i, updated);
                changed = true;
            }
        }
        return changed;
    }

    /** Earliest running deadline; paused tasks have no active deadline. */
    public static long nextDeadline(List<ScheduledTask> tasks) {
        long next = Long.MAX_VALUE;
        for (ScheduledTask task : tasks) {
            if (!task.isPaused()) next = Math.min(next, task.endElapsed);
        }
        return next;
    }

    /** Safety timeout for the wake lock; normal completion or cancellation releases it earlier. */
    public static long countdownWakeTimeout(long deadline, long nowElapsed) {
        long remaining = deadline <= nowElapsed ? 0L : deadline - nowElapsed;
        return Math.min(MAX_DURATION_MS, remaining) + COUNTDOWN_WAKE_GRACE_MS;
    }

    /** Uses the first due task's backend and keeps persistence order within its batch. */
    public static List<ScheduledTask> dueBatch(List<ScheduledTask> tasks, long nowElapsed) {
        List<ScheduledTask> due = new ArrayList<>();
        for (ScheduledTask task : tasks) {
            if (!task.isPaused() && task.endElapsed <= nowElapsed
                    && (due.isEmpty() || due.get(0).backend.equals(task.backend))) {
                due.add(task);
            }
        }
        return due.isEmpty() ? Collections.emptyList() : due;
    }
}
