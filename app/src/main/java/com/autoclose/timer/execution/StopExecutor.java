/*
 * SPDX-License-Identifier: AGPL-3.0-only
 * Copyright (C) 2026 AutoClose contributors
 * See the repository LICENSE file for the complete license text.
 */

package com.autoclose.timer.execution;

import android.content.ComponentName;
import android.content.Context;
import android.content.ServiceConnection;
import android.content.pm.PackageManager;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;

import com.autoclose.timer.IPrivilegedStopper;
import com.autoclose.timer.StopCommands;
import com.autoclose.timer.domain.schedule.ScheduledTask;
import com.autoclose.timer.domain.schedule.StopBackend;
import com.autoclose.timer.privileged.PrivilegedStopperService;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import rikka.shizuku.Shizuku;
import rikka.shizuku.Shizuku.UserServiceArgs;
import rikka.shizuku.ShizukuRemoteProcess;

/** Executes one due batch at a time. Public lifecycle methods and listener calls run on the main thread. */
public final class StopExecutor implements AutoCloseable {
    public interface Listener {
        void onProgress(String phase, int progress, String label, String notificationText);
        void onFinished(String title, String details);
    }

    private final Context context;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private Session active;

    public StopExecutor(Context context) {
        this.context = context.getApplicationContext();
    }

    public void execute(List<ScheduledTask> tasks, Listener listener) {
        if (active != null || tasks.isEmpty()) throw new IllegalStateException("Expected one non-empty batch");
        Session session = new Session(tasks, listener);
        active = session;
        if (StopBackend.ROOT.equals(tasks.get(0).backend)) {
            session.runBatch("Root", "executing", "", RootAccess::forceStop);
        } else {
            session.connectShizuku();
        }
    }

    @Override public void close() {
        Session session = active;
        active = null;
        if (session != null) session.disconnect();
        main.removeCallbacksAndMessages(null);
        worker.shutdownNow();
    }

    private final class Session implements ServiceConnection {
        private final List<ScheduledTask> tasks;
        private final Listener listener;
        private UserServiceArgs args;
        // Accessed only on the main thread, except cancelled which is also read between worker commands.
        private boolean connected;
        private volatile boolean cancelled;
        private final Runnable connectionTimeout = () -> {
            if (active == this && !connected) fallback("用户服务连接超时");
        };

        Session(List<ScheduledTask> tasks, Listener listener) {
            this.tasks = Collections.unmodifiableList(new ArrayList<>(tasks));
            this.listener = listener;
        }

        void connectShizuku() {
            try {
                if (!Shizuku.pingBinder()) {
                    postFinish("Shizuku 未运行", "倒计时已到，但 Shizuku 服务未启动；请重新启动 Shizuku 后再设定定时。");
                    return;
                }
                if (Shizuku.checkSelfPermission() != PackageManager.PERMISSION_GRANTED) {
                    postFinish("Shizuku 未授权", "倒计时已到，但本应用没有 Shizuku 权限；请重新授权后再设定定时。");
                    return;
                }
            } catch (Throwable e) {
                postFinish("Shizuku 检查失败", String.valueOf(e.getMessage()));
                return;
            }
            args = new UserServiceArgs(new ComponentName(context.getPackageName(), PrivilegedStopperService.class.getName()))
                    .daemon(false)
                    .processNameSuffix("autoclose_stopper")
                    .tag("autoclose-timer")
                    .version(2);
            try {
                Shizuku.bindUserService(args, this);
                main.postDelayed(connectionTimeout, 10000L);
            } catch (Throwable e) {
                fallback("用户服务启动失败：" + conciseError(e));
            }
        }

        @Override public void onServiceConnected(ComponentName name, IBinder binder) {
            main.post(() -> {
                if (active != this || args == null || connected) return;
                connected = true;
                main.removeCallbacks(connectionTimeout);
                IPrivilegedStopper remote = IPrivilegedStopper.Stub.asInterface(binder);
                if (remote == null) {
                    finish("Shizuku 执行失败", "用户服务未返回有效的 Binder。");
                    return;
                }
                listener.onProgress("executing", 0, "", null);
                runBatch("Shizuku", "executing", "", remote::forceStop);
            });
        }

        @Override public void onServiceDisconnected(ComponentName name) {
            main.post(() -> {
                if (active == this && args != null && connected) {
                    finish("Shizuku 服务断开", "倒计时已到，但 Shizuku 服务在执行期间断开。");
                }
            });
        }

        private void fallback(String reason) {
            unbind();
            listener.onProgress("fallback", 0, "", "Shizuku 执行服务未连接，正在切换备用方式…");
            runBatch("Shizuku 备用", "fallback", reason + "\n", StopExecutor::runShizukuCommand);
        }

        void runBatch(String name, String phase, String detailPrefix, StopBatchRunner.Command command) {
            worker.execute(() -> {
                try {
                    StopBatchRunner.Outcome outcome = StopBatchRunner.run(tasks,
                            () -> cancelled || Thread.currentThread().isInterrupted(),
                            (progress, task) -> postProgress(phase, progress, task.label), command);
                    if (outcome != null) {
                        postFinish(name + " 执行结束 · " + outcome.succeeded + "/" + tasks.size() + " 成功",
                                detailPrefix + outcome.details);
                    }
                } catch (Throwable e) {
                    postFinish(name + " 执行失败", String.valueOf(e.getMessage()));
                }
            });
        }

        private void postProgress(String phase, int progress, String label) {
            String count = progress + "/" + tasks.size();
            String status = "fallback".equals(phase)
                    ? "备用执行：第 " + count + " 个 · " + label
                    : "正在停止第 " + count + " 个：" + label;
            main.post(() -> {
                if (active == this) listener.onProgress(phase, progress, label, status);
            });
        }

        private void postFinish(String title, String details) {
            main.post(() -> finish(title, details));
        }

        private void finish(String title, String details) {
            if (active != this) return;
            active = null;
            disconnect();
            listener.onFinished(title, details);
        }

        void disconnect() {
            cancelled = true;
            unbind();
        }

        private void unbind() {
            main.removeCallbacks(connectionTimeout);
            UserServiceArgs request = args;
            args = null;
            if (request != null) {
                try { Shizuku.unbindUserService(request, this, true); } catch (Throwable ignored) { }
            }
        }
    }

    private static String runShizukuCommand(String packageName) {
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
            String output = ExecutionIo.readAll(process.getInputStream()).trim();
            String error = ExecutionIo.readAll(process.getErrorStream()).trim();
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
}
