/*
 * SPDX-License-Identifier: AGPL-3.0-only
 * Copyright (C) 2026 AutoClose contributors
 * See the repository LICENSE file for the complete license text.
 */

package com.autoclose.timer.data.schedule;

import android.content.SharedPreferences;

import com.autoclose.timer.domain.schedule.ScheduleRepository;
import com.autoclose.timer.domain.schedule.ScheduledTask;
import com.autoclose.timer.domain.schedule.StopBackend;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;

/** SharedPreferences/JSON adapter for schedule persistence; keeps the existing on-device schema. */
final class SharedPreferencesScheduleRepository implements ScheduleRepository {
    private static final String PREF_KEY = "scheduled_tasks_v2";

    private final SharedPreferences preferences;

    SharedPreferencesScheduleRepository(SharedPreferences preferences) {
        this.preferences = preferences;
    }

    @Override public List<ScheduledTask> load() {
        List<ScheduledTask> tasks = new ArrayList<>();
        String raw = preferences.getString(PREF_KEY, "[]");
        try {
            JSONArray array = new JSONArray(raw);
            for (int i = 0; i < array.length(); i++) {
                JSONObject item = array.optJSONObject(i);
                if (item == null) continue;
                String packageName = item.optString("package", "");
                String label = item.optString("label", packageName);
                long endElapsed = item.optLong("endElapsed", 0L);
                long endWall = item.optLong("endWall", 0L);
                String backend = item.optString("backend", StopBackend.SHIZUKU);
                int boot = item.optInt("boot", -1);
                if (packageName.isEmpty() || endElapsed <= 0L) continue;
                long pausedRemainingMs = item.optLong("pausedRemainingMs", -1L);
                tasks.add(new ScheduledTask(packageName, label, endElapsed, endWall, backend, boot, pausedRemainingMs));
            }
        } catch (Exception ignored) { }
        return tasks;
    }

    @Override public void save(List<ScheduledTask> tasks) {
        JSONArray array = new JSONArray();
        for (ScheduledTask task : tasks) {
            JSONObject item = new JSONObject();
            try {
                item.put("package", task.packageName);
                item.put("label", task.label);
                item.put("endElapsed", task.endElapsed);
                item.put("endWall", task.endWall);
                item.put("backend", task.backend);
                item.put("boot", task.bootCount);
                if (task.isPaused()) item.put("pausedRemainingMs", task.pausedRemainingMs);
                array.put(item);
            } catch (Exception ignored) { }
        }
        preferences.edit().putString(PREF_KEY, array.toString()).apply();
    }
}