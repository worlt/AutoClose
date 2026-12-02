/*
 * SPDX-License-Identifier: AGPL-3.0-only
 * Copyright (C) 2026 AutoClose contributors
 * See the repository LICENSE file for the complete license text.
 */

package com.autoclose.timer.execution;

import com.autoclose.timer.domain.schedule.ScheduledTask;

import java.util.ArrayList;
import java.util.List;
import java.util.function.BiConsumer;
import java.util.function.BooleanSupplier;

/** Shared worker-side iteration for Root, Shizuku Binder and Shizuku fallback. */
final class StopBatchRunner {
    interface Command {
        String run(String packageName) throws Exception;
    }

    static final class Outcome {
        final int succeeded;
        final String details;

        Outcome(int succeeded, String details) {
            this.succeeded = succeeded;
            this.details = details;
        }
    }

    private StopBatchRunner() { }

    /** Returns null if the execution session ends before the batch completes. */
    static Outcome run(List<ScheduledTask> tasks, BooleanSupplier cancelled,
                       BiConsumer<Integer, ScheduledTask> onProgress, Command command) throws Exception {
        List<String> results = new ArrayList<>();
        int succeeded = 0;
        for (int i = 0; i < tasks.size(); i++) {
            if (cancelled.getAsBoolean()) return null;
            ScheduledTask task = tasks.get(i);
            onProgress.accept(i + 1, task);
            String result = command.run(task.packageName);
            if (result.startsWith("成功：")) succeeded++;
            results.add(task.label + "：" + result);
        }
        return cancelled.getAsBoolean() ? null : new Outcome(succeeded, String.join("\n", results));
    }
}
