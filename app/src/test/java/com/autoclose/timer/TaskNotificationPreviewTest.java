/*
 * SPDX-License-Identifier: AGPL-3.0-only
 * Copyright (C) 2026 AutoClose contributors
 * See the repository LICENSE file for the complete license text.
 */

package com.autoclose.timer;

import com.autoclose.timer.domain.schedule.ScheduledTask;
import com.autoclose.timer.domain.schedule.StopBackend;

import org.junit.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

public final class TaskNotificationPreviewTest {
    @Test public void keepsEarliestFourAndCountsRemainingWithoutChangingScheduleOrder() {
        ScheduledTask later = task("longer", 60_000L);
        ScheduledTask soon = task("soon", 1_000L);
        ScheduledTask alsoSoon = task("alsoSoon", 1_000L);
        ScheduledTask second = task("medium", 10_000L);
        ScheduledTask third = task("more", 20_000L);
        List<ScheduledTask> input = new ArrayList<>(List.of(later, second, soon, alsoSoon, third));

        TaskNotificationPreview preview = TaskNotificationPreview.from(input);
        assertEquals(5, preview.totalCount);
        assertEquals(List.of(soon, alsoSoon, second, third), preview.rows);
        assertEquals(1, preview.hiddenCount());
        assertEquals(later, input.get(0));
        input.clear();
        assertEquals(4, preview.rows.size());
    }

    @Test public void formatsIndependentRemainingTimesAndExecutionStatus() {
        ScheduledTask first = task("first", 1_050L);
        ScheduledTask second = task("second", 3_801_000L);
        assertEquals("00:00:01 · first", TaskNotificationPreview.line(first, 1_000L, false));
        assertEquals("01:03:20 · second", TaskNotificationPreview.line(second, 1_000L, false));
        assertEquals("等待执行 · first", TaskNotificationPreview.line(first, 1_050L, false));
        assertEquals("停止处理中 · first", TaskNotificationPreview.line(first, 1_050L, true));
    }

    @Test public void pausedRowsUseFrozenTimeEvenAfterTheOldDeadline() {
        ScheduledTask paused = task("first", 5_000L).pauseAt(3_000L);
        ScheduledTask zero = task("second", 1_000L).pauseAt(3_000L);
        assertEquals("已暂停 · 00:00:02 · first", TaskNotificationPreview.line(paused, 600_000L, false));
        assertEquals("已暂停 · 00:00:00 · second", TaskNotificationPreview.line(zero, 600_000L, false));
    }

    @Test public void fallsBackToPackageNameAndKeepsLabelsOnOneLine() {
        ScheduledTask nameless = new ScheduledTask("com.example.nameless", null, 2_000L, 2_000L, StopBackend.ROOT, 1);
        assertEquals("00:00:01 · com.example.nameless", TaskNotificationPreview.line(nameless, 1_000L, false));
        assertEquals("00:00:01 · first second", TaskNotificationPreview.line(task("first\nsecond", 2_000L), 1_000L, false));
    }

    @Test public void hasNoRowsAndNoHiddenTasksForEmptySchedule() {
        TaskNotificationPreview preview = TaskNotificationPreview.from(List.of());
        assertTrue(preview.rows.isEmpty());
        assertEquals(0, preview.hiddenCount());
    }

    private static ScheduledTask task(String label, long deadline) {
        return new ScheduledTask("com.example." + label, label, deadline, deadline, StopBackend.ROOT, 1);
    }
}
