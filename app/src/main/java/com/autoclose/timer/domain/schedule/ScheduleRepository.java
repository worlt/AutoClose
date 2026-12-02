/*
 * SPDX-License-Identifier: AGPL-3.0-only
 * Copyright (C) 2026 AutoClose contributors
 * See the repository LICENSE file for the complete license text.
 */

package com.autoclose.timer.domain.schedule;

import java.util.List;

/** Persistence boundary for user-created stop schedules. */
public interface ScheduleRepository {
    List<ScheduledTask> load();
    void save(List<ScheduledTask> tasks);
}