/*
 * SPDX-License-Identifier: AGPL-3.0-only
 * Copyright (C) 2026 AutoClose contributors
 * See the repository LICENSE file for the complete license text.
 */

package com.autoclose.timer.domain.schedule;

import org.junit.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

public final class SchedulePolicyTest {
    private static ScheduledTask task(String pkg, long deadline, String backend, int boot) {
        return new ScheduledTask(pkg, pkg, deadline, deadline, backend, boot);
    }

    @Test public void removesOnlyTasksFromEarlierBoots() {
        ScheduledTask current = task("com.example.current", 200L, "root", 3);
        List<ScheduledTask> tasks = new ArrayList<>(Arrays.asList(
                task("com.example.stale", 100L, "root", 2), current));

        assertTrue(SchedulePolicy.removeTasksFromOtherBoots(tasks, 3));
        assertEquals(1, tasks.size());
        assertSame(current, tasks.get(0));
        assertFalse(SchedulePolicy.removeTasksFromOtherBoots(tasks, 3));
    }

    @Test public void returnsEarliestDeadlineAndEmptySentinel() {
        List<ScheduledTask> tasks = Arrays.asList(
                task("com.example.later", 900L, "root", 1),
                task("com.example.earlier", 300L, "shizuku", 1));

        assertEquals(300L, SchedulePolicy.nextDeadline(tasks));
        assertEquals(Long.MAX_VALUE, SchedulePolicy.nextDeadline(Collections.emptyList()));
    }

    @Test public void countdownWakeTimeoutIsBoundedAndCoversTheNextDeadline() {
        long now = 120_000L;
        assertEquals(90_000L, SchedulePolicy.countdownWakeTimeout(now + 30_000L, now));
        assertEquals(60_000L, SchedulePolicy.countdownWakeTimeout(now - 1L, now));
        assertEquals(24L * 60 * 60 * 1000 + 60_000L,
                SchedulePolicy.countdownWakeTimeout(now + 48L * 60 * 60 * 1000, now));
    }

    @Test public void dueBatchKeepsStoredOrderAndDoesNotMixBackends() {
        ScheduledTask future = task("com.example.future", 101L, StopBackend.ROOT, 1);
        ScheduledTask first = task("com.example.first", 100L, StopBackend.SHIZUKU, 1);
        ScheduledTask other = task("com.example.other", 50L, StopBackend.ROOT, 1);
        ScheduledTask second = task("com.example.second", 90L, StopBackend.SHIZUKU, 1);
        List<ScheduledTask> tasks = Arrays.asList(future, first, other, second);

        assertEquals(Arrays.asList(first, second), SchedulePolicy.dueBatch(tasks, 100L));
        assertEquals(Collections.singletonList(other), SchedulePolicy.dueBatch(tasks, 75L));
        assertTrue(SchedulePolicy.dueBatch(tasks, 49L).isEmpty());
        assertTrue(SchedulePolicy.dueBatch(Collections.emptyList(), 100L).isEmpty());
    }

    @Test public void pauseFreezesEachRemainingTimeAndPreventsExecution() {
        ScheduledTask first = task("com.example.first", 5_000L, StopBackend.ROOT, 1).pauseAt(3_000L);
        ScheduledTask second = task("com.example.second", 9_000L, StopBackend.SHIZUKU, 1).pauseAt(3_000L);
        List<ScheduledTask> paused = Arrays.asList(first, second);

        assertTrue(first.isPaused());
        assertEquals(2_000L, first.remainingAt(60_000L));
        assertEquals(6_000L, second.remainingAt(60_000L));
        assertEquals(Long.MAX_VALUE, SchedulePolicy.nextDeadline(paused));
        assertTrue(SchedulePolicy.dueBatch(paused, 60_000L).isEmpty());
        assertSame(first, first.pauseAt(60_000L));
    }

    @Test public void resumeRebuildsIndependentDeadlinesWithoutRestartingOnDuplicateTap() {
        ScheduledTask first = task("com.example.first", 5_000L, StopBackend.ROOT, 1)
                .pauseAt(3_000L).resumeAt(60_000L, 120_000L);
        ScheduledTask second = task("com.example.second", 9_000L, StopBackend.SHIZUKU, 1)
                .pauseAt(3_000L).resumeAt(60_000L, 120_000L);
        List<ScheduledTask> resumed = Arrays.asList(first, second);

        assertFalse(first.isPaused());
        assertEquals(62_000L, SchedulePolicy.nextDeadline(resumed));
        assertEquals(122_000L, first.endWall);
        assertEquals(66_000L, second.endElapsed);
        assertEquals(StopBackend.SHIZUKU, second.backend);
        assertTrue(SchedulePolicy.dueBatch(resumed, 61_999L).isEmpty());
        assertEquals(Collections.singletonList(first), SchedulePolicy.dueBatch(resumed, 62_000L));
        assertSame(first, first.resumeAt(62_000L, 122_000L));
    }

    @Test public void zeroRemainingStaysPausedUntilExplicitlyResumed() {
        ScheduledTask legacy = task("com.example.app", 1_000L, StopBackend.ROOT, 1);
        assertFalse(legacy.isPaused());
        assertEquals(0L, legacy.remainingAt(2_000L));
        ScheduledTask paused = legacy.pauseAt(2_000L);
        assertTrue(SchedulePolicy.dueBatch(Collections.singletonList(paused), 10_000L).isEmpty());
        ScheduledTask resumed = paused.resumeAt(10_000L, 20_000L);
        assertEquals(Collections.singletonList(resumed),
                SchedulePolicy.dueBatch(Collections.singletonList(resumed), 10_000L));
    }

    @Test public void pausingOneTaskLeavesTheOthersCountingDown() {
        ScheduledTask first = task("com.example.first", 5_000L, StopBackend.ROOT, 1);
        ScheduledTask second = task("com.example.second", 9_000L, StopBackend.SHIZUKU, 1);
        List<ScheduledTask> tasks = new ArrayList<>(Arrays.asList(first, second));

        assertTrue(SchedulePolicy.setPaused(tasks, first.packageName, true, 3_000L, 3_000L));
        assertEquals(1, SchedulePolicy.pausedCount(tasks));
        assertEquals(2_000L, tasks.get(0).remainingAt(10_000L));
        assertSame(second, tasks.get(1));
        assertEquals(9_000L, SchedulePolicy.nextDeadline(tasks));
        assertEquals(Collections.singletonList(second), SchedulePolicy.dueBatch(tasks, 9_000L));
        assertFalse(SchedulePolicy.setPaused(tasks, first.packageName, true, 10_000L, 10_000L));
        assertFalse(SchedulePolicy.setPaused(tasks, "com.example.missing", true, 10_000L, 10_000L));
    }

    @Test public void canResumeOneTaskAfterPausingAllAndThenResumeTheRest() {
        ScheduledTask first = task("com.example.first", 5_000L, StopBackend.ROOT, 1).pauseAt(1_000L);
        ScheduledTask second = task("com.example.second", 9_000L, StopBackend.SHIZUKU, 1);
        List<ScheduledTask> tasks = new ArrayList<>(Arrays.asList(first, second));

        assertTrue(SchedulePolicy.setPaused(tasks, null, true, 3_000L, 3_000L));
        assertSame(first, tasks.get(0));
        assertEquals(Long.MAX_VALUE, SchedulePolicy.nextDeadline(tasks));
        assertTrue(SchedulePolicy.setPaused(tasks, second.packageName, false, 20_000L, 30_000L));
        assertSame(first, tasks.get(0));
        ScheduledTask resumedSecond = tasks.get(1);
        assertEquals(26_000L, resumedSecond.endElapsed);
        assertTrue(SchedulePolicy.setPaused(tasks, null, false, 21_000L, 31_000L));
        assertEquals(25_000L, tasks.get(0).endElapsed);
        assertSame(resumedSecond, tasks.get(1));
        assertEquals(0, SchedulePolicy.pausedCount(tasks));
    }
}
