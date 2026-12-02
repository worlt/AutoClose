/*
 * SPDX-License-Identifier: AGPL-3.0-only
 * Copyright (C) 2026 AutoClose contributors
 * See the repository LICENSE file for the complete license text.
 */

package com.autoclose.timer;

import com.autoclose.timer.domain.schedule.SchedulePolicy;
import com.autoclose.timer.domain.schedule.ScheduledTask;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

/** Compact read-only notification preview. The full task list remains in the app. */
final class TaskNotificationPreview {
    private static final int MAX_ROWS = 4;
    final List<ScheduledTask> rows;
    final int totalCount;

    private TaskNotificationPreview(List<ScheduledTask> rows, int totalCount) {
        this.rows = Collections.unmodifiableList(rows);
        this.totalCount = totalCount;
    }

    static TaskNotificationPreview from(List<ScheduledTask> tasks) {
        List<ScheduledTask> ordered = new ArrayList<>(tasks);
        ordered.sort(SchedulePolicy.DISPLAY_ORDER);
        return new TaskNotificationPreview(new ArrayList<>(ordered.subList(0, Math.min(ordered.size(), MAX_ROWS))),
                tasks.size());
    }

    int hiddenCount() { return totalCount - rows.size(); }

    static String line(ScheduledTask task, long now, boolean executing) {
        String label = task.label == null || task.label.trim().isEmpty() ? task.packageName : task.label;
        label = label.replace('\n', ' ').replace('\r', ' ');
        if (executing) return "停止处理中 · " + label;
        long remaining = task.remainingAt(now);
        if (!task.isPaused() && remaining == 0L) return "等待执行 · " + label;
        long seconds = remaining == 0L ? 0L : (remaining - 1L) / 1000L + 1L;
        String preview = String.format(Locale.ROOT, "%02d:%02d:%02d · %s", seconds / 3600L,
                seconds / 60L % 60L, seconds % 60L, label);
        return task.isPaused() ? "已暂停 · " + preview : preview;
    }
}
