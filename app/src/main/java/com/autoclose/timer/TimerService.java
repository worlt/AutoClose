/*
 * SPDX-License-Identifier: AGPL-3.0-only
 * Copyright (C) 2026 AutoClose contributors
 * See the repository LICENSE file for the complete license text.
 */

package com.autoclose.timer;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.graphics.drawable.Icon;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.PowerManager;
import android.os.SystemClock;

import com.autoclose.timer.data.schedule.TimerStateStore;
import com.autoclose.timer.domain.schedule.SchedulePolicy;
import com.autoclose.timer.domain.schedule.ScheduleRepository;
import com.autoclose.timer.domain.schedule.ScheduledTask;
import com.autoclose.timer.domain.schedule.StopBackend;
import com.autoclose.timer.execution.StopExecutor;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;


public final class TimerService extends Service {
    public static final String ACTION_START = "com.autoclose.timer.START";
    public static final String ACTION_CANCEL = "com.autoclose.timer.CANCEL";
    static final String ACTION_PAUSE = "com.autoclose.timer.PAUSE";
    static final String ACTION_RESUME = "com.autoclose.timer.RESUME";
    static final String ACTION_RESTORE = "com.autoclose.timer.RESTORE";
    public static final String ACTION_CANCEL_TASK = "com.autoclose.timer.CANCEL_TASK";
    public static final String EXTRA_PACKAGES = "packages";
    public static final String EXTRA_LABELS = "labels";
    public static final String EXTRA_DURATION_MS = "duration_ms";
    public static final String EXTRA_BACKEND = "backend";
    public static final String EXTRA_PACKAGE = "package";
    public static final int MAX_TARGET_APPS = 32;

    private static final String CHANNEL_ID = "timer_status";
    private static final int NOTIFICATION_ID = 4242;
    private static final int RESULT_NOTIFICATION_ID = 4244;
    private static final long EXECUTION_WAKE_TIMEOUT_MS = 15L * 60L * 1000L;

    private final Handler handler = new Handler(Looper.getMainLooper());
    private StopExecutor stopExecutor;
    private TimerStateStore stateStore;
    private ScheduleRepository scheduleRepository;
    private NotificationManager notificationManager;
    private PowerManager.WakeLock timerWakeLock;
    // The main thread replaces endElapsed whenever pending tasks change. Recheck the monotonic
    // clock regularly so a callback delayed by system sleep executes overdue work after wake-up.
    private final Runnable tickRunnable = new Runnable() {
        @Override public void run() {
            if (!countdownNotification) return;
            long remaining = endElapsed - SystemClock.elapsedRealtime();
            if (remaining <= 0L) executeStop();
            else handler.postDelayed(this, Math.min(1000L, remaining));
        }
    };
    private Runnable notificationTicker;
    private TaskNotificationPreview notificationPreview = TaskNotificationPreview.from(Collections.emptyList());
    private boolean executing;
    private boolean foreground;
    private boolean pausedNotification;
    private boolean countdownNotification;
    private boolean executionNotification;
    private long notificationStartWallTime;
    private String notificationStatusText = "";
    private long endElapsed;
    private final Set<String> executingPackages = new HashSet<>();

    @Override public void onCreate() {
        super.onCreate();
        stopExecutor = new StopExecutor(this);
        stateStore = new TimerStateStore(this);
        scheduleRepository = stateStore.schedules();
        notificationManager = getSystemService(NotificationManager.class);
        createNotificationChannel();
    }

    @Override public int onStartCommand(Intent intent, int flags, int startId) {
        String action = intent == null ? null : intent.getAction();
        if (ACTION_CANCEL.equals(action)) {
            if (executing) cancelPendingTasksDuringExecution();
            else cancelSchedule("已取消全部定时任务");
        } else if (ACTION_CANCEL_TASK.equals(action)) {
            cancelTask(intent.getStringExtra(EXTRA_PACKAGE));
        } else if (ACTION_PAUSE.equals(action) || ACTION_RESUME.equals(action)) {
            setSchedulePaused(intent.getStringExtra(EXTRA_PACKAGE), ACTION_PAUSE.equals(action));
        } else if (ACTION_START.equals(action)) {
            if (!foreground) promoteToForeground(buildResultNotification("正在添加定时", "请稍候…"));
            startSchedule(intent);
        } else if (ACTION_RESTORE.equals(action) && !foreground) {
            promoteToForeground(buildResultNotification("正在恢复定时", "请稍候…"));
            restoreSchedule();
        } else if (intent == null) {
            restoreSchedule();
        }
        return foreground ? START_STICKY : START_NOT_STICKY;
    }

    private void startSchedule(Intent intent) {
        ArrayList<String> requested = intent.getStringArrayListExtra(EXTRA_PACKAGES);
        ArrayList<String> requestedLabels = intent.getStringArrayListExtra(EXTRA_LABELS);
        long duration = intent.getLongExtra(EXTRA_DURATION_MS, 0L);
        String requestedBackend = intent.getStringExtra(EXTRA_BACKEND);
        if (requested == null || requested.isEmpty() || requested.size() > MAX_TARGET_APPS
                || duration < 1000L || duration > SchedulePolicy.MAX_DURATION_MS
                || !StopBackend.isSupported(requestedBackend)) {
            showResult("定时设置无效", "请重新选择应用和时间；已有任务不会被更改。");
            return;
        }
        for (String packageName : requested) {
            if (!StopCommands.isSafePackageName(packageName)) {
                showResult("应用包名无效", "未更改现有定时任务。");
                return;
            }
        }

        List<ScheduledTask> tasks = loadTasks();
        long nowElapsed = SystemClock.elapsedRealtime();
        long nowWall = System.currentTimeMillis();
        int boot = stateStore.currentBootCount();
        for (int i = 0; i < requested.size(); i++) {
            String packageName = requested.get(i);
            if (isPackageExecuting(packageName)) {
                showResult("应用正在停止", "“" + packageName + "”的停止操作已经开始，请稍后再设置新的定时。");
                return;
            }
            String label = i < (requestedLabels == null ? 0 : requestedLabels.size())
                    ? requestedLabels.get(i) : packageName;
            boolean wasPaused = false;
            for (int j = tasks.size() - 1; j >= 0; j--) {
                if (packageName.equals(tasks.get(j).packageName)) wasPaused |= tasks.remove(j).isPaused();
            }
            ScheduledTask task = new ScheduledTask(packageName, label, nowElapsed + duration,
                    nowWall + duration, requestedBackend, boot);
            tasks.add(wasPaused ? task.pauseAt(nowElapsed) : task);
        }
        if (tasks.size() > MAX_TARGET_APPS) {
            showResult("任务数量已达上限", "最多同时安排 " + MAX_TARGET_APPS + " 个应用；已有任务没有改变。");
            return;
        }
        scheduleRepository.save(tasks);
        stateStore.markScheduled(boot);
        if (executing) notificationPreview = TaskNotificationPreview.from(tasks);
        else showPendingSchedule(tasks);
    }

    private void restoreSchedule() {
        int boot = stateStore.currentBootCount();
        List<ScheduledTask> tasks = loadTasks(boot);
        if (tasks.isEmpty()) {
            // Migrate a countdown created before independent per-app tasks were introduced.
            TimerStateStore.LegacySchedule legacy = stateStore.readLegacySchedule(boot);
            if (legacy != null) {
                for (String packageName : legacy.packages) {
                    if (legacy.endElapsed <= 0L || !StopCommands.isSafePackageName(packageName)) continue;
                    String label = packageName;
                    try {
                        android.content.pm.ApplicationInfo info = getPackageManager().getApplicationInfo(packageName, 0);
                        CharSequence appLabel = info.loadLabel(getPackageManager());
                        if (appLabel != null && appLabel.length() > 0) label = appLabel.toString();
                    } catch (Exception ignored) { }
                    tasks.add(new ScheduledTask(packageName, label, legacy.endElapsed,
                            legacy.endWall, legacy.backend, boot));
                }
                scheduleRepository.save(tasks);
            }
        }
        if (tasks.isEmpty()) {
            if (!executing) cancelSchedule("没有待执行的定时任务");
            return;
        }
        if (!executing) {
            stateStore.clearExecutionProgress();
            showPendingSchedule(tasks);
        }
    }

    private void setSchedulePaused(String packageName, boolean paused) {
        if (packageName != null && !StopCommands.isSafePackageName(packageName)) return;
        // While a batch stops apps, only unrelated tasks can change their countdown.
        if (executing && (packageName == null || isPackageExecuting(packageName))) return;
        List<ScheduledTask> tasks = loadTasks();
        if (tasks.isEmpty()) {
            stateStore.setRunning(false);
            stopIdleTimer();
            return;
        }
        boolean changed = SchedulePolicy.setPaused(tasks, packageName, paused,
                SystemClock.elapsedRealtime(), System.currentTimeMillis());
        if (changed) scheduleRepository.save(tasks);
        if (executing) {
            if (changed) {
                notificationPreview = TaskNotificationPreview.from(tasks);
                updateNotificationStatus(notificationStatusText);
            }
        } else if (changed || !foreground) {
            stateStore.clearExecutionProgress();
            showPendingSchedule(tasks);
        }
    }

    private void showPendingSchedule(List<ScheduledTask> tasks) {
        notificationPreview = TaskNotificationPreview.from(tasks);
        endElapsed = SchedulePolicy.nextDeadline(tasks);
        pausedNotification = endElapsed == Long.MAX_VALUE;
        countdownNotification = !pausedNotification;
        executionNotification = false;
        handler.removeCallbacks(tickRunnable);
        if (pausedNotification) {
            stopNotificationTicker();
            releaseWakeLock();
            publishTimerNotification(buildNotification(tasks.size() + " 个应用 · 继续后才会执行"));
            return;
        }
        int pausedCount = SchedulePolicy.pausedCount(tasks);
        if (pausedCount > 0) {
            notificationStatusText = (tasks.size() - pausedCount) + " 项计时 · " + pausedCount + " 项暂停";
        } else {
            notificationStatusText = tasks.size() == 1 ? "定时停止 · " + tasks.get(0).label
                    : "独立定时 · " + tasks.size() + " 个应用";
        }
        long now = SystemClock.elapsedRealtime();
        holdWakeLock(SchedulePolicy.countdownWakeTimeout(endElapsed, now));
        Notification notification = buildNotification(notificationStatusText + " · 下一项剩余 "
                + formatDuration(endElapsed - now));
        publishTimerNotification(notification);
        startNotificationTicker();
        handler.post(tickRunnable);
    }

    private void executeStop() {
        if (executing) return;
        List<ScheduledTask> tasks = loadTasks();
        long now = SystemClock.elapsedRealtime();
        List<ScheduledTask> batch = SchedulePolicy.dueBatch(tasks, now);
        if (batch.isEmpty()) {
            refreshAfterTaskChange();
            return;
        }
        notificationPreview = TaskNotificationPreview.from(tasks);
        for (ScheduledTask task : batch) executingPackages.add(task.packageName);
        executing = true;
        countdownNotification = false;
        executionNotification = true;
        notificationStartWallTime = System.currentTimeMillis();
        notificationStatusText = "正在停止 " + batch.size() + " 个到时应用";
        holdWakeLock(EXECUTION_WAKE_TIMEOUT_MS);
        handler.removeCallbacks(tickRunnable);
        boolean root = StopBackend.ROOT.equals(batch.get(0).backend);
        stateStore.startExecution(root ? "executing" : "connecting", executingPackages);
        startNotificationTicker();
        notificationManager.notify(NOTIFICATION_ID, buildNotification(notificationStatusText));
        stopExecutor.execute(batch, new StopExecutor.Listener() {
            @Override public void onProgress(String phase, int progress, String label, String status) {
                stateStore.setExecutionProgress(phase, progress, label);
                if (status != null) updateNotificationStatus(status);
            }

            @Override public void onFinished(String title, String details) {
                finishSchedule(title, details);
            }
        });
    }

    private boolean isPackageExecuting(String packageName) {
        return executing && executingPackages.contains(packageName);
    }

    private List<ScheduledTask> loadTasks() {
        return loadTasks(stateStore.currentBootCount());
    }

    private List<ScheduledTask> loadTasks(int boot) {
        List<ScheduledTask> tasks = scheduleRepository.load();
        SchedulePolicy.removeTasksFromOtherBoots(tasks, boot);
        return tasks;
    }

    private void cancelPendingTasksDuringExecution() {
        List<ScheduledTask> tasks = loadTasks();
        tasks.removeIf(task -> !executingPackages.contains(task.packageName));
        scheduleRepository.save(tasks);
        stateStore.setResult(true, "已移除尚未到时的任务；正在停止的应用无法撤回。");
        notificationPreview = TaskNotificationPreview.from(tasks);
        notificationStatusText = "正在完成当前停止操作";
        notificationManager.notify(NOTIFICATION_ID, buildNotification(notificationStatusText));
        notificationManager.notify(RESULT_NOTIFICATION_ID, buildResultNotification(
                "已取消其余定时", "当前应用的停止操作已经开始，无法中断；其他待执行定时已移除。"));
    }

    private void cancelTask(String packageName) {
        if (packageName == null || packageName.isEmpty()) {
            refreshAfterTaskChange();
            return;
        }
        if (isPackageExecuting(packageName)) {
            showResult("应用正在停止", "本次停止已经开始，无法撤回。");
            return;
        }
        List<ScheduledTask> tasks = loadTasks();
        boolean changed = tasks.removeIf(task -> packageName.equals(task.packageName));
        if (!changed) {
            refreshAfterTaskChange();
            return;
        }
        scheduleRepository.save(tasks);
        stateStore.setRunning(!tasks.isEmpty() || executing);
        if (executing) notificationPreview = TaskNotificationPreview.from(tasks);
        else refreshAfterTaskChange();
    }

    private void refreshAfterTaskChange() {
        if (executing) return;
        List<ScheduledTask> tasks = loadTasks();
        if (tasks.isEmpty()) {
            stateStore.setRunning(false);
            stopIdleTimer();
        } else {
            showPendingSchedule(tasks);
        }
    }

    private void showResult(String title, String details) {
        notificationManager.notify(RESULT_NOTIFICATION_ID, buildResultNotification(title, details));
        refreshAfterTaskChange();
    }

    private void finishSchedule(String title, String details) {
        List<ScheduledTask> remaining = loadTasks();
        remaining.removeIf(task -> executingPackages.contains(task.packageName));
        scheduleRepository.save(remaining);
        executingPackages.clear();
        executing = false;
        stateStore.clearExecutionProgress();
        stateStore.setResult(!remaining.isEmpty(), title + "\n" + details);
        notificationManager.notify(RESULT_NOTIFICATION_ID, buildResultNotification(title, details));
        if (remaining.isEmpty()) stopIdleTimer();
        else showPendingSchedule(remaining);
    }

    private void cancelSchedule(String message) {
        executing = false;
        stateStore.clearExecutionProgress();
        scheduleRepository.save(new ArrayList<>());
        stateStore.clear(message);
        stopIdleTimer();
    }

    private void stopIdleTimer() {
        handler.removeCallbacks(tickRunnable);
        stopNotificationTicker();
        countdownNotification = false;
        executionNotification = false;
        pausedNotification = false;
        notificationPreview = TaskNotificationPreview.from(Collections.emptyList());
        releaseWakeLock();
        // Remove the service-owned notification before cancelling any detached copy from older builds.
        stopForeground(STOP_FOREGROUND_REMOVE);
        foreground = false;
        notificationManager.cancel(NOTIFICATION_ID);
        stopSelf();
    }

    private void startNotificationTicker() {
        stopNotificationTicker();
        notificationTicker = new Runnable() {
            @Override public void run() {
                if (!countdownNotification && !executionNotification) return;
                String text;
                if (countdownNotification) {
                    long remaining = Math.max(0L, endElapsed - SystemClock.elapsedRealtime());
                    text = notificationStatusText + " · 剩余 " + formatDuration(remaining);
                } else {
                    long elapsed = Math.max(0L, System.currentTimeMillis() - notificationStartWallTime);
                    text = notificationStatusText + " · 已运行 " + formatDuration(elapsed);
                }
                notificationManager.notify(NOTIFICATION_ID, buildNotification(text));
                handler.postDelayed(this, 1000L);
            }
        };
        handler.post(notificationTicker);
    }

    private void stopNotificationTicker() {
        if (notificationTicker != null) {
            handler.removeCallbacks(notificationTicker);
            notificationTicker = null;
        }
    }

    private void updateNotificationStatus(String status) {
        notificationStatusText = status;
        if (executionNotification) {
            long elapsed = Math.max(0L, System.currentTimeMillis() - notificationStartWallTime);
            status += " · 已运行 " + formatDuration(elapsed);
        }
        notificationManager.notify(NOTIFICATION_ID, buildNotification(status));
    }

    private void holdWakeLock(long timeoutMs) {
        if (timerWakeLock == null) {
            PowerManager powerManager = getSystemService(PowerManager.class);
            if (powerManager == null) return;
            timerWakeLock = powerManager.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK,
                    getPackageName() + ":timer-work");
            timerWakeLock.setReferenceCounted(false);
        }
        // Non-reference-counted: acquiring again replaces the safety timeout as work changes.
        timerWakeLock.acquire(timeoutMs);
    }

    private void releaseWakeLock() {
        if (timerWakeLock != null && timerWakeLock.isHeld()) timerWakeLock.release();
    }

    private void promoteToForeground(Notification notification) {
        if (Build.VERSION.SDK_INT >= 34) {
            startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE);
        } else {
            startForeground(NOTIFICATION_ID, notification);
        }
        foreground = true;
    }

    private void publishTimerNotification(Notification notification) {
        if (foreground) notificationManager.notify(NOTIFICATION_ID, notification);
        else promoteToForeground(notification);
    }

    private void createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= 26) {
            NotificationChannel channel = new NotificationChannel(CHANNEL_ID, "定时任务", NotificationManager.IMPORTANCE_LOW);
            channel.setDescription("显示应用强停倒计时与执行结果");
            notificationManager.createNotificationChannel(channel);
        }
    }

    private Notification buildNotification(String text) {
        Intent openIntent = new Intent(this, MainActivity.class).setAction(MainActivity.ACTION_SHOW_TASKS)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        PendingIntent openPending = PendingIntent.getActivity(this, 1, openIntent,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        Intent cancelIntent = new Intent(this, TimerService.class).setAction(ACTION_CANCEL);
        PendingIntent cancelPending = PendingIntent.getService(this, 2, cancelIntent,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        Notification.Builder builder = Build.VERSION.SDK_INT >= 26
                ? new Notification.Builder(this, CHANNEL_ID) : new Notification.Builder(this);
        builder.setSmallIcon(com.autoclose.timer.R.drawable.ic_stat_timer)
                .setContentTitle(pausedNotification ? "定时已暂停" : "定时停止正在运行")
                .setContentText(text)
                .setContentIntent(openPending)
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .addAction(new Notification.Action.Builder(Icon.createWithResource(this, R.drawable.ic_stat_timer),
                        "查看全部", openPending).build());
        if (countdownNotification || pausedNotification) {
            Intent pauseResumeIntent = new Intent(this, TimerService.class)
                    .setAction(pausedNotification ? ACTION_RESUME : ACTION_PAUSE);
            PendingIntent pauseResumePending = PendingIntent.getService(this, 3, pauseResumeIntent,
                    PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
            builder.addAction(new Notification.Action.Builder(null,
                    pausedNotification ? "继续全部" : "暂停全部", pauseResumePending).build());
        }
        builder.addAction(new Notification.Action.Builder(null, "取消全部", cancelPending).build());
        long now = SystemClock.elapsedRealtime();
        if (notificationPreview.rows.isEmpty()) {
            builder.setStyle(new Notification.BigTextStyle().bigText(text));
        } else {
            int hidden = notificationPreview.hiddenCount();
            Notification.InboxStyle preview = new Notification.InboxStyle()
                    .setBigContentTitle((pausedNotification ? "定时已暂停 · " : "独立定时 · ")
                            + notificationPreview.totalCount + " 个应用")
                    .setSummaryText(hidden == 0 ? "点「查看全部」管理单项定时"
                            : "另有 " + hidden + " 项 · 点「查看全部」");
            for (ScheduledTask task : notificationPreview.rows) {
                preview.addLine(TaskNotificationPreview.line(task, now, executingPackages.contains(task.packageName)));
            }
            builder.setStyle(preview);
        }
        if (countdownNotification) {
            builder.setWhen(System.currentTimeMillis() + endElapsed - now)
                    .setUsesChronometer(true)
                    .setChronometerCountDown(true);
        } else if (executionNotification) {
            builder.setWhen(notificationStartWallTime)
                    .setUsesChronometer(true)
                    .setChronometerCountDown(false);
        } else if (pausedNotification) {
            builder.setShowWhen(false);
        }
        return builder.build();
    }

    private Notification buildResultNotification(String title, String details) {
        Intent openIntent = new Intent(this, MainActivity.class);
        PendingIntent openPending = PendingIntent.getActivity(this, 4245, openIntent,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        Notification.Builder builder = Build.VERSION.SDK_INT >= 26
                ? new Notification.Builder(this, CHANNEL_ID) : new Notification.Builder(this);
        return builder.setSmallIcon(com.autoclose.timer.R.drawable.ic_stat_timer)
                .setContentTitle(title)
                .setContentText(details.replace('\n', ' '))
                .setStyle(new Notification.BigTextStyle().bigText(details))
                .setContentIntent(openPending)
                .setAutoCancel(true)
                .build();
    }

    private static String formatDuration(long millis) {
        long totalSeconds = Math.max(0L, millis / 1000L);
        long hours = totalSeconds / 3600L;
        long minutes = (totalSeconds % 3600L) / 60L;
        long seconds = totalSeconds % 60L;
        return String.format(Locale.getDefault(), "%02d:%02d:%02d", hours, minutes, seconds);
    }

    @Override public IBinder onBind(Intent intent) { return null; }

    @Override public void onDestroy() {
        handler.removeCallbacks(tickRunnable);
        stopNotificationTicker();
        stopExecutor.close();
        releaseWakeLock();
        super.onDestroy();
    }
}
