package com.autoclose.timer;

import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;

/** Persisted countdowns; each selected app owns an independent deadline. */
final class ScheduledTask {
    static final String PREF_KEY = "scheduled_tasks_v2";

    final String packageName;
    final String label;
    final long endElapsed;
    final long endWall;
    final String backend;
    final int bootCount;

    ScheduledTask(String packageName, String label, long endElapsed, long endWall,
                  String backend, int bootCount) {
        this.packageName = packageName;
        this.label = label;
        this.endElapsed = endElapsed;
        this.endWall = endWall;
        this.backend = backend;
        this.bootCount = bootCount;
    }

    static List<ScheduledTask> load(SharedPreferences prefs) {
        List<ScheduledTask> tasks = new ArrayList<>();
        String raw = prefs.getString(PREF_KEY, "[]");
        try {
            JSONArray array = new JSONArray(raw);
            for (int i = 0; i < array.length(); i++) {
                JSONObject item = array.optJSONObject(i);
                if (item == null) continue;
                String packageName = item.optString("package", "");
                String label = item.optString("label", packageName);
                long endElapsed = item.optLong("endElapsed", 0L);
                long endWall = item.optLong("endWall", 0L);
                String backend = item.optString("backend", TimerService.BACKEND_SHIZUKU);
                int boot = item.optInt("boot", -1);
                if (packageName.isEmpty() || endElapsed <= 0L) continue;
                tasks.add(new ScheduledTask(packageName, label, endElapsed, endWall, backend, boot));
            }
        } catch (Exception ignored) { }
        return tasks;
    }

    static void save(SharedPreferences prefs, List<ScheduledTask> tasks) {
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
                array.put(item);
            } catch (Exception ignored) { }
        }
        prefs.edit().putString(PREF_KEY, array.toString()).apply();
    }
}
