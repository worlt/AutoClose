/*
 * SPDX-License-Identifier: AGPL-3.0-only
 * Copyright (C) 2026 AutoClose contributors
 * See the repository LICENSE file for the complete license text.
 */

package com.autoclose.timer.data.schedule;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.SystemClock;
import android.provider.Settings;

import com.autoclose.timer.domain.schedule.ScheduleRepository;
import com.autoclose.timer.domain.schedule.StopBackend;

import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.Set;

/** Persists timer progress and legacy restore metadata, separate from individual schedules. */
public final class TimerStateStore {
    private final Context context;
    private final SharedPreferences prefs;

    public TimerStateStore(Context context) {
        this.context = context.getApplicationContext();
        prefs = this.context.getSharedPreferences("autoclose_state", Context.MODE_PRIVATE);
    }

    public ScheduleRepository schedules() { return new SharedPreferencesScheduleRepository(prefs); }

    public int currentBootCount() {
        try { return Settings.Global.getInt(context.getContentResolver(), Settings.Global.BOOT_COUNT, -1); }
        catch (Exception e) { return -1; }
    }

    public boolean isRunning() { return prefs.getBoolean("running", false); }

    public Status readStatus() {
        return new Status(isRunning(), prefs.getString("phase", ""), prefs.getInt("progress", 0),
                prefs.getString("current_label", ""), prefs.getString("last_result", ""), readLegacyPackages(),
                new LinkedHashSet<>(prefs.getStringSet("executing_packages", Collections.emptySet())));
    }

    public LegacySchedule readLegacySchedule(int currentBoot) {
        if (!isRunning() || prefs.getInt("boot_count", -1) != currentBoot) return null;
        long endElapsed = prefs.getLong("end_elapsed", 0L);
        long endWall = System.currentTimeMillis() + (endElapsed - SystemClock.elapsedRealtime());
        return new LegacySchedule(endElapsed, endWall, prefs.getString("backend", StopBackend.SHIZUKU),
                readLegacyPackages());
    }

    private Set<String> readLegacyPackages() {
        return new LinkedHashSet<>(prefs.getStringSet("packages", Collections.emptySet()));
    }

    public void markScheduled(int bootCount) {
        prefs.edit().putBoolean("running", true).putInt("boot_count", bootCount)
                .putString("last_result", "").apply();
    }

    public void setRunning(boolean running) { prefs.edit().putBoolean("running", running).apply(); }

    public void setResult(boolean running, String result) {
        prefs.edit().putBoolean("running", running).putString("last_result", result).apply();
    }

    public void startExecution(String phase, Set<String> packages) {
        prefs.edit().putStringSet("executing_packages", new LinkedHashSet<>(packages))
                .putString("phase", phase).putInt("progress", 0).remove("current_label").apply();
    }

    public void clearExecutionProgress() {
        prefs.edit().remove("executing_packages").remove("phase").remove("progress").remove("current_label").apply();
    }

    public void setExecutionProgress(String phase, int progress, String label) {
        prefs.edit().putString("phase", phase).putInt("progress", progress)
                .putString("current_label", label).apply();
    }

    public void clear(String result) {
        prefs.edit().putBoolean("running", false).putString("last_result", result)
                .putInt("boot_count", currentBootCount())
                .remove("end_elapsed").remove("backend").remove("packages").remove("labels").apply();
    }

    public static final class Status {
        public final boolean running;
        public final String phase;
        public final int progress;
        public final String currentLabel;
        public final String lastResult;
        public final Set<String> legacyPackages;
        public final Set<String> executingPackages;

        Status(boolean running, String phase, int progress, String currentLabel, String lastResult,
               Set<String> legacyPackages, Set<String> executingPackages) {
            this.running = running;
            this.phase = phase;
            this.progress = progress;
            this.currentLabel = currentLabel;
            this.lastResult = lastResult;
            this.legacyPackages = Collections.unmodifiableSet(legacyPackages);
            this.executingPackages = Collections.unmodifiableSet(executingPackages);
        }
    }

    public static final class LegacySchedule {
        public final long endElapsed;
        public final long endWall;
        public final String backend;
        public final Set<String> packages;

        LegacySchedule(long endElapsed, long endWall, String backend, Set<String> packages) {
            this.endElapsed = endElapsed;
            this.endWall = endWall;
            this.backend = backend;
            this.packages = Collections.unmodifiableSet(packages);
        }
    }
}
