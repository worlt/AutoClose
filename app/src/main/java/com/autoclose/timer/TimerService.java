package com.autoclose.timer;

import android.app.AlarmManager;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.ComponentName;
import android.content.Intent;
import android.content.ServiceConnection;
import android.content.pm.ServiceInfo;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.PowerManager;
import android.os.SystemClock;
import android.provider.Settings;
import android.text.TextUtils;

import com.autoclose.timer.privileged.PrivilegedStopperService;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

import rikka.shizuku.Shizuku;
import rikka.shizuku.ShizukuRemoteProcess;
import rikka.shizuku.Shizuku.UserServiceArgs;

public final class TimerService extends Service {
    public static final String ACTION_START = "com.autoclose.timer.START";
    public static final String ACTION_CANCEL = "com.autoclose.timer.CANCEL";
    public static final String ACTION_ALARM = "com.autoclose.timer.ALARM";
    public static final String ACTION_CANCEL_TASK = "com.autoclose.timer.CANCEL_TASK";
    public static final String EXTRA_PACKAGES = "packages";
    public static final String EXTRA_LABELS = "labels";
    public static final String EXTRA_DURATION_MS = "duration_ms";
    public static final String EXTRA_BACKEND = "backend";
    public static final String EXTRA_PACKAGE = "package";
    public static final String BACKEND_SHIZUKU = "shizuku";
    public static final String BACKEND_ROOT = "root";
    public static final int MAX_TARGET_APPS = 32;

    private static final String PREFS = "autoclose_state";
    private static final String CHANNEL_ID = "timer_status";
    private static final int NOTIFICATION_ID = 4242;
    private static final int RESULT_NOTIFICATION_ID = 4244;
    private static final long MAX_DURATION_MS = 24L * 60L * 60L * 1000L;

    private final Handler handler = new Handler(Looper.getMainLooper());
    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private NotificationManager notificationManager;
    private PowerManager.WakeLock executionWakeLock;
    private Runnable tickRunnable;
    private Runnable notificationTicker;
    private boolean executing;
    private boolean countdownNotification;
    private boolean executionNotification;
    private long notificationEndWallTime;
    private long notificationStartWallTime;
    private String notificationStatusText = "";
    private long endElapsed;
    private String backend;
    private ArrayList<String> packages = new ArrayList<>();
    private ArrayList<String> labels = new ArrayList<>();
    private ArrayList<String> executingPackages = new ArrayList<>();

    @Override public void onCreate() {
        super.onCreate();
        notificationManager = getSystemService(NotificationManager.class);
        createNotificationChannel();
    }

    @Override public int onStartCommand(Intent intent, int flags, int startId) {
        String action = intent == null ? null : intent.getAction();
        if (ACTION_CANCEL.equals(action)) {
            if (executing) cancelPendingTasksDuringExecution();
            else {
                promoteToForeground(buildResultNotification("正在取消定时", "请稍候…"));
                cancelSchedule("已取消全部定时任务");
            }
            return executing ? START_STICKY : START_NOT_STICKY;
        }
        if (ACTION_CANCEL_TASK.equals(action)) {
            if (!executing) promoteToForeground(buildResultNotification("正在更新定时", "请稍候…"));
            cancelTask(intent.getStringExtra(EXTRA_PACKAGE));
            return START_STICKY;
        }
        if (ACTION_START.equals(action)) {
            if (!executing) promoteToForeground(buildResultNotification("正在添加定时", "请稍候…"));
            startSchedule(intent);
            return START_STICKY;
        }
        if (ACTION_ALARM.equals(action)) {
            if (!executing) restoreSchedule();
            return START_STICKY;
        }
        if (intent == null) {
            restoreSchedule();
            return START_STICKY;
        }
        return START_NOT_STICKY;
    }

    private void startSchedule(Intent intent) {
        ArrayList<String> requested = intent.getStringArrayListExtra(EXTRA_PACKAGES);
        ArrayList<String> requestedLabels = intent.getStringArrayListExtra(EXTRA_LABELS);
        long duration = intent.getLongExtra(EXTRA_DURATION_MS, 0L);
        String requestedBackend = intent.getStringExtra(EXTRA_BACKEND);
        if (requested == null || requested.isEmpty() || requested.size() > MAX_TARGET_APPS
                || duration < 1000L || duration > MAX_DURATION_MS
                || !(BACKEND_ROOT.equals(requestedBackend) || BACKEND_SHIZUKU.equals(requestedBackend))) {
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
        List<ScheduledTask> previousTasks = new ArrayList<>(tasks);
        long nowElapsed = SystemClock.elapsedRealtime();
        long nowWall = System.currentTimeMillis();
        int boot = currentBootCount();
        for (int i = 0; i < requested.size(); i++) {
            String packageName = requested.get(i);
            if (isPackageExecuting(packageName)) {
                showResult("应用正在停止", "“" + packageName + "”的停止操作已经开始，请稍后再设置新的定时。");
                return;
            }
            String label = i < (requestedLabels == null ? 0 : requestedLabels.size())
                    ? requestedLabels.get(i) : packageName;
            for (int j = tasks.size() - 1; j >= 0; j--) {
                if (packageName.equals(tasks.get(j).packageName)) tasks.remove(j);
            }
            tasks.add(new ScheduledTask(packageName, label, nowElapsed + duration,
                    nowWall + duration, requestedBackend, boot));
        }
        if (tasks.size() > MAX_TARGET_APPS) {
            showResult("任务数量已达上限", "最多同时安排 " + MAX_TARGET_APPS + " 个应用；已有任务没有改变。");
            return;
        }
        ScheduledTask.save(getPrefs(), tasks);
        getPrefs().edit().putBoolean("running", true).putInt("boot_count", boot)
                .putString("last_result", "").apply();
        if (!executing) {
            countdownNotification = true;
            executionNotification = false;
            updateUpcomingCountdown();
            startTicking();
            startNotificationTicker();
            try {
                scheduleStopAlarm();
                promoteToForeground(buildNotification(notificationStatusText + " · 下一项剩余 "
                        + formatDuration(Math.max(0L, endElapsed - SystemClock.elapsedRealtime()))));
            } catch (Exception e) {
                ScheduledTask.save(getPrefs(), previousTasks);
                getPrefs().edit().putBoolean("running", !previousTasks.isEmpty()).apply();
                if (previousTasks.isEmpty()) {
                    cancelStopAlarm();
                    countdownNotification = false;
                    stopNotificationTicker();
                } else {
                    updateUpcomingCountdown();
                    try { scheduleStopAlarm(); } catch (Exception ignored) { }
                }
                showResult("无法安排准时停止", conciseError(e) + "。请检查“闹钟和提醒”权限；本次添加未生效。");
            }
        } else {
            scheduleNextAlarmWhileExecuting();
        }
    }

    private void restoreSchedule() {
        List<ScheduledTask> tasks = loadTasks();
        if (tasks.isEmpty() && getPrefs().getBoolean("running", false)) {
            // Migrate a countdown created by an older app version.
            int boot = getPrefs().getInt("boot_count", -1);
            if (boot == currentBootCount()) {
                long oldEnd = getPrefs().getLong("end_elapsed", 0L);
                long remaining = oldEnd - SystemClock.elapsedRealtime();
                String oldBackend = getPrefs().getString("backend", BACKEND_SHIZUKU);
                Set<String> oldPackages = getPrefs().getStringSet("packages", new HashSet<>());
                ArrayList<String> oldLabels = getStringList("labels");
                for (String packageName : oldPackages) {
                    if (oldEnd <= 0L || !StopCommands.isSafePackageName(packageName)) continue;
                    String label = packageName;
                    try {
                        android.content.pm.ApplicationInfo info = getPackageManager().getApplicationInfo(packageName, 0);
                        CharSequence appLabel = info.loadLabel(getPackageManager());
                        if (appLabel != null && appLabel.length() > 0) label = appLabel.toString();
                    } catch (Exception ignored) { }
                    tasks.add(new ScheduledTask(packageName, label, oldEnd,
                            System.currentTimeMillis() + remaining, oldBackend, boot));
                }
                ScheduledTask.save(getPrefs(), tasks);
            }
        }
        int boot = currentBootCount();
        boolean stale = false;
        for (ScheduledTask task : tasks) if (task.bootCount != boot) stale = true;
        if (stale) {
            tasks.clear();
            ScheduledTask.save(getPrefs(), tasks);
            getPrefs().edit().putBoolean("running", false)
                    .putString("last_result", "手机重启，原定时已取消。请重新设置。").apply();
        }
        if (tasks.isEmpty()) {
            if (!executing) cancelSchedule("没有待执行的定时任务");
            return;
        }
        if (!executing) {
            countdownNotification = true;
            executionNotification = false;
            updateUpcomingCountdown();
            promoteToForeground(buildNotification(notificationStatusText + " · 正在恢复任务"));
            try {
                scheduleStopAlarm();
            } catch (Exception e) {
                cancelSchedule("无法恢复准时停止：" + conciseError(e));
                return;
            }
            notificationManager.notify(NOTIFICATION_ID, buildNotification(notificationStatusText + " · 下一项剩余 "
                    + formatDuration(Math.max(0L, endElapsed - SystemClock.elapsedRealtime()))));
            startNotificationTicker();
            startTicking();
        }
    }

    private void startTicking() {
        if (tickRunnable != null) handler.removeCallbacks(tickRunnable);
        tickRunnable = new Runnable() {
            @Override public void run() {
                if (executing) return;
                List<ScheduledTask> tasks = loadTasks();
                if (tasks.isEmpty()) return;
                long next = nextDeadline(tasks);
                long remaining = next - SystemClock.elapsedRealtime();
                if (remaining <= 0L) {
                    executeStop();
                    return;
                }
                endElapsed = next;
                handler.postDelayed(this, Math.min(1000L, remaining));
            }
        };
        handler.post(tickRunnable);
    }

    private void executeStop() {
        if (executing) return;
        List<ScheduledTask> tasks = loadTasks();
        long now = SystemClock.elapsedRealtime();
        ScheduledTask first = null;
        for (ScheduledTask task : tasks) {
            if (task.endElapsed <= now && !isPackageExecuting(task.packageName)) { first = task; break; }
        }
        if (first == null) {
            refreshAfterTaskChange();
            return;
        }
        packages = new ArrayList<>();
        labels = new ArrayList<>();
        backend = first.backend;
        executingPackages = new ArrayList<>();
        for (ScheduledTask task : tasks) {
            if (task.endElapsed <= now && task.backend.equals(backend)) {
                packages.add(task.packageName);
                labels.add(task.label);
                executingPackages.add(task.packageName);
            }
        }
        executing = true;
        countdownNotification = false;
        executionNotification = true;
        notificationStartWallTime = System.currentTimeMillis();
        notificationStatusText = "正在停止 " + packages.size() + " 个到时应用";
        acquireExecutionWakeLock();
        cancelStopAlarm();
        if (tickRunnable != null) handler.removeCallbacks(tickRunnable);
        boolean root = BACKEND_ROOT.equals(backend);
        persistExecutionState(root ? "executing" : "connecting", 0, "");
        scheduleNextAlarmWhileExecuting();
        startNotificationTicker();
        notificationManager.notify(NOTIFICATION_ID, buildNotification(notificationStatusText));
        if (root) worker.execute(this::stopWithRoot);
        else worker.execute(this::stopWithShizuku);
    }

    private boolean isPackageExecuting(String packageName) {
        return executing && executingPackages.contains(packageName);
    }

    private void updateUpcomingCountdown() {
        List<ScheduledTask> tasks = loadTasks();
        if (tasks.isEmpty()) return;
        endElapsed = nextDeadline(tasks);
        packages = new ArrayList<>();
        labels = new ArrayList<>();
        String nextBackend = BACKEND_SHIZUKU;
        long endWall = System.currentTimeMillis();
        for (ScheduledTask task : tasks) {
            if (task.endElapsed == endElapsed) {
                nextBackend = task.backend;
                endWall = task.endWall;
            }
            packages.add(task.packageName);
            labels.add(task.label);
        }
        backend = nextBackend;
        notificationEndWallTime = endWall;
        notificationStatusText = tasks.size() == 1 ? "定时停止 · " + tasks.get(0).label
                : "独立定时 · " + tasks.size() + " 个应用";
    }

    private long nextDeadline(List<ScheduledTask> tasks) {
        long next = Long.MAX_VALUE;
        for (ScheduledTask task : tasks) next = Math.min(next, task.endElapsed);
        return next;
    }

    private List<ScheduledTask> loadTasks() {
        List<ScheduledTask> tasks = ScheduledTask.load(getPrefs());
        int boot = currentBootCount();
        for (int i = tasks.size() - 1; i >= 0; i--) {
            if (tasks.get(i).bootCount != boot) tasks.remove(i);
        }
        return tasks;
    }

    private void cancelPendingTasksDuringExecution() {
        List<ScheduledTask> tasks = loadTasks();
        tasks.removeIf(task -> !executingPackages.contains(task.packageName));
        ScheduledTask.save(getPrefs(), tasks);
        getPrefs().edit().putBoolean("running", true)
                .putString("last_result", "已移除尚未到时的任务；正在停止的应用无法撤回。").apply();
        cancelStopAlarm();
        notificationStatusText = "正在完成当前停止操作";
        notificationManager.notify(NOTIFICATION_ID, buildNotification(notificationStatusText));
        notificationManager.notify(RESULT_NOTIFICATION_ID, buildResultNotification(
                "已取消其余定时", "当前应用的停止操作已经开始，无法中断；其他待执行定时已移除。"));
    }

    private void cancelTask(String packageName) {
        if (packageName == null || packageName.isEmpty()) return;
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
        ScheduledTask.save(getPrefs(), tasks);
        getPrefs().edit().putBoolean("running", !tasks.isEmpty() || executing).apply();
        refreshAfterTaskChange();
    }

    private void refreshAfterTaskChange() {
        List<ScheduledTask> tasks = loadTasks();
        if (tasks.isEmpty() && !executing) {
            cancelStopAlarm();
            if (tickRunnable != null) handler.removeCallbacks(tickRunnable);
            stopNotificationTicker();
            countdownNotification = false;
            executionNotification = false;
            getPrefs().edit().putBoolean("running", false).apply();
            notificationManager.cancel(NOTIFICATION_ID);
            detachForeground();
            stopSelf();
            return;
        }
        if (executing) {
            scheduleNextAlarmWhileExecuting();
            return;
        }
        countdownNotification = true;
        executionNotification = false;
        updateUpcomingCountdown();
        try { scheduleStopAlarm(); } catch (Exception ignored) { }
        startNotificationTicker();
        startTicking();
        notificationManager.notify(NOTIFICATION_ID, buildNotification(notificationStatusText + " · 下一项剩余 "
                + formatDuration(Math.max(0L, endElapsed - SystemClock.elapsedRealtime()))));
    }

    private void stopWithRoot() {
        List<String> results = new ArrayList<>();
        for (int i = 0; i < packages.size(); i++) {
            String packageName = packages.get(i);
            String label = i < labels.size() ? labels.get(i) : packageName;
            final int progress = i + 1;
            persistExecutionState("executing", progress, label);
            handler.post(() -> updateNotificationStatus(
                    "正在停止第 " + progress + "/" + packages.size() + " 个：" + label));
            results.add(label + "：" + runRootCommand(packageName));
        }
        String summary = String.join("\n", results);
        int succeeded = successfulCount(results);
        handler.post(() -> finishSchedule("Root 执行结束 · " + succeeded + "/" + packages.size() + " 成功", summary));
    }

    private String runRootCommand(String packageName) {
        try {
            Process process = new ProcessBuilder("su", "-c", StopCommands.rootCommand(packageName))
                    .redirectErrorStream(true).start();
            if (!process.waitFor(12, TimeUnit.SECONDS)) {
                process.destroyForcibly();
                return "执行超时";
            }
            String output = readAll(process.getInputStream()).trim();
            if (StopCommands.isForceStopSuccessful(process.exitValue(), output)) {
                return "成功：系统已接受强停请求";
            }
            if (process.exitValue() == 0) return "失败：系统返回错误信息 " + output;
            return "失败：退出码 " + process.exitValue() + " " + output;
        } catch (Exception e) {
            return "失败：" + e.getClass().getSimpleName() + " " + String.valueOf(e.getMessage());
        }
    }

    private void stopWithShizuku() {
        try {
            if (!Shizuku.pingBinder()) {
                finishSchedule("Shizuku 未运行", "倒计时已到，但 Shizuku 服务未启动；请重新启动 Shizuku 后再设定定时。");
                return;
            }
            if (Shizuku.checkSelfPermission() != android.content.pm.PackageManager.PERMISSION_GRANTED) {
                finishSchedule("Shizuku 未授权", "倒计时已到，但本应用没有 Shizuku 权限；请重新授权后再设定定时。");
                return;
            }
        } catch (Throwable e) {
            finishSchedule("Shizuku 检查失败", String.valueOf(e.getMessage()));
            return;
        }

        UserServiceArgs args = new UserServiceArgs(
                new ComponentName(getPackageName(), PrivilegedStopperService.class.getName()))
                .daemon(false)
                .processNameSuffix("autoclose_stopper")
                .tag("autoclose-timer")
                .version(2);
        persistExecutionState("connecting", 0, "");
        AtomicBoolean completed = new AtomicBoolean(false);
        AtomicBoolean connected = new AtomicBoolean(false);
        ServiceConnection connection = new ServiceConnection() {
            @Override public void onServiceConnected(ComponentName name, IBinder binder) {
                if (completed.get() || !connected.compareAndSet(false, true)) return;
                IPrivilegedStopper remote = IPrivilegedStopper.Stub.asInterface(binder);
                worker.execute(() -> {
                    List<String> results = new ArrayList<>();
                    persistExecutionState("executing", 0, "");
                    try {
                        for (int i = 0; i < packages.size(); i++) {
                            String packageName = packages.get(i);
                            String label = i < labels.size() ? labels.get(i) : packageName;
                            final int progress = i + 1;
                            persistExecutionState("executing", progress, label);
                            handler.post(() -> updateNotificationStatus(
                                    "正在停止第 " + progress + "/" + packages.size() + " 个：" + label));
                            results.add(label + "：" + remote.forceStop(packageName));
                        }
                        if (completed.compareAndSet(false, true)) {
                            handler.post(() -> {
                                try { Shizuku.unbindUserService(args, this, true); } catch (Throwable ignored) { }
                                int succeeded = successfulCount(results);
                                finishSchedule("Shizuku 执行结束 · " + succeeded + "/" + packages.size() + " 成功", String.join("\n", results));
                            });
                        }
                    } catch (Throwable e) {
                        if (completed.compareAndSet(false, true)) {
                            handler.post(() -> {
                                try { Shizuku.unbindUserService(args, this, true); } catch (Throwable ignored) { }
                                finishSchedule("Shizuku 执行失败", String.valueOf(e.getMessage()));
                            });
                        }
                    }
                });
            }

            @Override public void onServiceDisconnected(ComponentName name) {
                if (connected.get() && completed.compareAndSet(false, true)) {
                    handler.post(() -> finishSchedule("Shizuku 服务断开", "倒计时已到，但 Shizuku 服务在执行期间断开。"));
                }
            }
        };
        try {
            Shizuku.bindUserService(args, connection);
            handler.postDelayed(() -> {
                if (!connected.get() && completed.compareAndSet(false, true)) {
                    runShizukuFallback(args, connection, "用户服务连接超时");
                }
            }, 10000L);
        } catch (Throwable e) {
            if (completed.compareAndSet(false, true)) {
                runShizukuFallback(args, connection, "用户服务启动失败：" + conciseError(e));
            }
        }
    }

    private void runShizukuFallback(UserServiceArgs args, ServiceConnection connection, String reason) {
        try { Shizuku.unbindUserService(args, connection, true); } catch (Throwable ignored) { }
        persistExecutionState("fallback", 0, "");
        handler.post(() -> updateNotificationStatus("Shizuku 执行服务未连接，正在切换备用方式…"));
        worker.execute(() -> {
            List<String> results = new ArrayList<>();
            for (int i = 0; i < packages.size(); i++) {
                String packageName = packages.get(i);
                String label = i < labels.size() ? labels.get(i) : packageName;
                int progress = i + 1;
                persistExecutionState("fallback", progress, label);
                handler.post(() -> updateNotificationStatus(
                        "备用执行：第 " + progress + "/" + packages.size() + " 个 · " + label));
                results.add(label + "：" + runShizukuCommand(packageName));
            }
            int succeeded = successfulCount(results);
            handler.post(() -> finishSchedule("Shizuku 备用执行结束 · " + succeeded + "/" + packages.size() + " 成功",
                    reason + "\n" + String.join("\n", results)));
        });
    }

    private String runShizukuCommand(String packageName) {
        ShizukuRemoteProcess process = null;
        try {
            Method newProcess = Shizuku.class.getDeclaredMethod("newProcess", String[].class, String[].class, String.class);
            newProcess.setAccessible(true);
            process = (ShizukuRemoteProcess) newProcess.invoke(null, StopCommands.forceStopArgs(packageName), null, null);
            if (process == null) return "失败：Shizuku 未返回命令进程";
            // ShizukuRemoteProcess has its own Binder-backed timeout API. Process.waitFor(timeout)
            // falls back to polling exitValue(), which throws while the remote process is still running.
            if (!process.waitForTimeout(12, TimeUnit.SECONDS)) {
                process.destroy();
                return "失败：命令执行超时";
            }
            String output = readAll(process.getInputStream()).trim();
            String error = readAll(process.getErrorStream()).trim();
            if (!error.isEmpty()) output = output.isEmpty() ? error : output + "\n" + error;
            if (StopCommands.isForceStopSuccessful(process.exitValue(), output)) return "成功：系统已接受强停请求";
            if (process.exitValue() == 0) return "失败：系统返回错误信息 " + output;
            return "失败：退出码 " + process.exitValue() + " " + output;
        } catch (Throwable e) {
            if (process != null) {
                try { process.destroy(); } catch (Throwable ignored) { }
            }
            return "失败：" + conciseError(e);
        }
    }

    private static String conciseError(Throwable error) {
        Throwable cause = error instanceof InvocationTargetException && error.getCause() != null
                ? error.getCause() : error;
        String message = cause.getMessage();
        return cause.getClass().getSimpleName() + (message == null || message.isEmpty() ? "" : "：" + message);
    }

    private static int successfulCount(List<String> results) {
        int count = 0;
        for (String result : results) {
            if (result.contains("：成功：")) count++;
        }
        return count;
    }

    private void showResult(String title, String details) {
        notificationManager.notify(RESULT_NOTIFICATION_ID, buildResultNotification(title, details));
        if (!executing && loadTasks().isEmpty()) {
            getPrefs().edit().putBoolean("running", false).apply();
            notificationManager.cancel(NOTIFICATION_ID);
            detachForeground();
            stopSelf();
        } else if (!executing) {
            refreshAfterTaskChange();
        }
    }

    private void finishSchedule(String title, String details) {
        List<ScheduledTask> remaining = loadTasks();
        remaining.removeIf(task -> executingPackages.contains(task.packageName));
        ScheduledTask.save(getPrefs(), remaining);
        executingPackages.clear();
        executing = false;
        persistExecutionState("", 0, "");
        releaseExecutionWakeLock();
        getPrefs().edit().putBoolean("running", !remaining.isEmpty())
                .putString("last_result", title + "\n" + details).apply();
        notificationManager.notify(RESULT_NOTIFICATION_ID, buildResultNotification(title, details));
        if (remaining.isEmpty()) {
            cancelStopAlarm();
            stopNotificationTicker();
            countdownNotification = false;
            executionNotification = false;
            notificationManager.cancel(NOTIFICATION_ID);
            detachForeground();
            stopSelf();
            return;
        }
        countdownNotification = true;
        executionNotification = false;
        updateUpcomingCountdown();
        try { scheduleStopAlarm(); } catch (Exception e) {
            cancelSchedule("无法安排下一项定时：" + conciseError(e));
            return;
        }
        startNotificationTicker();
        notificationManager.notify(NOTIFICATION_ID, buildNotification(notificationStatusText + " · 下一项剩余 "
                + formatDuration(Math.max(0L, endElapsed - SystemClock.elapsedRealtime()))));
        startTicking();
    }

    private void cancelSchedule(String message) {
        if (tickRunnable != null) handler.removeCallbacks(tickRunnable);
        stopNotificationTicker();
        countdownNotification = false;
        executionNotification = false;
        executing = false;
        persistExecutionState("", 0, "");
        cancelStopAlarm();
        releaseExecutionWakeLock();
        ScheduledTask.save(getPrefs(), new ArrayList<>());
        saveSchedule(false, message);
        notificationManager.cancel(NOTIFICATION_ID);
        detachForeground();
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

    private void scheduleStopAlarm() {
        AlarmManager alarmManager = getSystemService(AlarmManager.class);
        if (alarmManager == null) throw new IllegalStateException("系统闹钟服务不可用");
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && !alarmManager.canScheduleExactAlarms()) {
            throw new SecurityException("请在系统设置中允许“闹钟和提醒”权限");
        }
        Intent alarmIntent = new Intent(this, TimerService.class).setAction(ACTION_ALARM);
        PendingIntent pendingIntent = PendingIntent.getForegroundService(this, 4243, alarmIntent,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        alarmManager.setExactAndAllowWhileIdle(AlarmManager.ELAPSED_REALTIME_WAKEUP, endElapsed, pendingIntent);
    }

    private void scheduleNextAlarmWhileExecuting() {
        List<ScheduledTask> tasks = loadTasks();
        long next = Long.MAX_VALUE;
        for (ScheduledTask task : tasks) {
            if (!executingPackages.contains(task.packageName)) next = Math.min(next, task.endElapsed);
        }
        if (next == Long.MAX_VALUE) {
            cancelStopAlarm();
            return;
        }
        endElapsed = next;
        try { scheduleStopAlarm(); } catch (Exception ignored) { }
    }

    private void cancelStopAlarm() {
        AlarmManager alarmManager = getSystemService(AlarmManager.class);
        if (alarmManager == null) return;
        Intent alarmIntent = new Intent(this, TimerService.class).setAction(ACTION_ALARM);
        PendingIntent pendingIntent = PendingIntent.getForegroundService(this, 4243, alarmIntent,
                PendingIntent.FLAG_NO_CREATE | PendingIntent.FLAG_IMMUTABLE);
        if (pendingIntent != null) {
            alarmManager.cancel(pendingIntent);
            pendingIntent.cancel();
        }
    }

    private void acquireExecutionWakeLock() {
        PowerManager powerManager = getSystemService(PowerManager.class);
        if (powerManager == null) return;
        if (executionWakeLock == null) {
            executionWakeLock = powerManager.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK,
                    getPackageName() + ":stop-apps");
            executionWakeLock.setReferenceCounted(false);
        }
        if (!executionWakeLock.isHeld()) executionWakeLock.acquire(15L * 60L * 1000L);
    }

    private void releaseExecutionWakeLock() {
        if (executionWakeLock != null && executionWakeLock.isHeld()) executionWakeLock.release();
    }

    private void persistExecutionState(String phase, int progress, String currentLabel) {
        getPrefs().edit()
                .putString("phase", phase)
                .putInt("progress", progress)
                .putString("current_label", currentLabel)
                .apply();
    }

    private void saveSchedule(boolean running, String result) {
        android.content.SharedPreferences.Editor editor = getPrefs().edit()
                .putBoolean("running", running)
                .putString("last_result", result)
                .putInt("boot_count", currentBootCount());
        if (running) {
            editor.putLong("end_elapsed", endElapsed)
                    .putString("backend", backend)
                    .putStringSet("packages", new HashSet<>(packages))
                    .putString("labels", TextUtils.join("\n", labels));
        } else {
            editor.remove("end_elapsed").remove("backend").remove("packages").remove("labels");
        }
        editor.apply();
    }

    private ArrayList<String> getStringList(String key) {
        String saved = getPrefs().getString(key, "");
        ArrayList<String> result = new ArrayList<>();
        if (!TextUtils.isEmpty(saved)) {
            for (String value : saved.split("\n")) if (!value.isEmpty()) result.add(value);
        }
        return result;
    }

    private android.content.SharedPreferences getPrefs() {
        return getSharedPreferences(PREFS, MODE_PRIVATE);
    }

    private int currentBootCount() {
        try { return Settings.Global.getInt(getContentResolver(), Settings.Global.BOOT_COUNT, -1); }
        catch (Exception e) { return -1; }
    }

    private void promoteToForeground(Notification notification) {
        if (Build.VERSION.SDK_INT >= 34) {
            startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE);
        } else {
            startForeground(NOTIFICATION_ID, notification);
        }
    }

    private void detachForeground() {
        if (Build.VERSION.SDK_INT >= 24) stopForeground(STOP_FOREGROUND_DETACH);
        else stopForeground(false);
    }

    private void createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= 26) {
            NotificationChannel channel = new NotificationChannel(CHANNEL_ID, "定时任务", NotificationManager.IMPORTANCE_LOW);
            channel.setDescription("显示应用强停倒计时与执行结果");
            notificationManager.createNotificationChannel(channel);
        }
    }

    private Notification buildNotification(String text) {
        Intent openIntent = new Intent(this, MainActivity.class);
        PendingIntent openPending = PendingIntent.getActivity(this, 1, openIntent,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        Intent cancelIntent = new Intent(this, TimerService.class).setAction(ACTION_CANCEL);
        PendingIntent cancelPending = PendingIntent.getService(this, 2, cancelIntent,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        Notification.Builder builder = Build.VERSION.SDK_INT >= 26
                ? new Notification.Builder(this, CHANNEL_ID) : new Notification.Builder(this);
        builder.setSmallIcon(com.autoclose.timer.R.drawable.ic_stat_timer)
                .setContentTitle("定时停止正在运行")
                .setContentText(text)
                .setStyle(new Notification.BigTextStyle().bigText(text))
                .setContentIntent(openPending)
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .addAction(new Notification.Action.Builder(null, "取消", cancelPending).build());
        if (countdownNotification) {
            builder.setWhen(notificationEndWallTime)
                    .setUsesChronometer(true)
                    .setChronometerCountDown(true);
        } else if (executionNotification) {
            builder.setWhen(notificationStartWallTime)
                    .setUsesChronometer(true)
                    .setChronometerCountDown(false);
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

    private static String readAll(InputStream input) throws Exception {
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        byte[] buffer = new byte[1024];
        int count;
        while ((count = input.read(buffer)) >= 0) output.write(buffer, 0, count);
        return new String(output.toByteArray(), StandardCharsets.UTF_8);
    }

    @Override public IBinder onBind(Intent intent) { return null; }

    @Override public void onDestroy() {
        if (tickRunnable != null) handler.removeCallbacks(tickRunnable);
        stopNotificationTicker();
        worker.shutdownNow();
        releaseExecutionWakeLock();
        super.onDestroy();
    }
}
