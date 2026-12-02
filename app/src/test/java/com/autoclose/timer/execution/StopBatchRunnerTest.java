/*
 * SPDX-License-Identifier: AGPL-3.0-only
 * Copyright (C) 2026 AutoClose contributors
 * See the repository LICENSE file for the complete license text.
 */

package com.autoclose.timer.execution;

import com.autoclose.timer.domain.schedule.ScheduledTask;
import com.autoclose.timer.domain.schedule.StopBackend;

import org.junit.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;

public final class StopBatchRunnerTest {
    private static final ScheduledTask FIRST = task("com.example.one", "应用一");
    private static final ScheduledTask SECOND = task("com.example.two", "提示：成功：");

    @Test public void preservesTargetOrderAndCountsOnlySuccessfulCommands() throws Exception {
        List<String> events = new ArrayList<>();
        StopBatchRunner.Outcome result = StopBatchRunner.run(List.of(FIRST, SECOND), () -> false,
                (progress, task) -> events.add(progress + ":" + task.packageName), packageName -> {
                    events.add(packageName);
                    return FIRST.packageName.equals(packageName) ? "成功：系统已接受" : "失败：未授权";
                });

        assertEquals(List.of("1:com.example.one", "com.example.one", "2:com.example.two", "com.example.two"), events);
        assertEquals(1, result.succeeded);
        assertEquals("应用一：成功：系统已接受\n提示：成功：：失败：未授权", result.details);
    }

    @Test public void doesNotRunAnotherCommandAfterSessionEnds() throws Exception {
        List<String> commands = new ArrayList<>();
        StopBatchRunner.Outcome result = StopBatchRunner.run(List.of(FIRST, SECOND), () -> !commands.isEmpty(),
                (progress, task) -> { }, packageName -> {
                    commands.add(packageName);
                    return "成功：系统已接受";
                });

        assertNull(result);
        assertEquals(List.of(FIRST.packageName), commands);
    }

    private static ScheduledTask task(String pkg, String label) {
        return new ScheduledTask(pkg, label, 100L, 100L, StopBackend.ROOT, 1);
    }
}
