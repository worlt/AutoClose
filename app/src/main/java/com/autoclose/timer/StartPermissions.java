/*
 * SPDX-License-Identifier: AGPL-3.0-only
 * Copyright (C) 2026 AutoClose contributors
 * See the repository LICENSE file for the complete license text.
 */

package com.autoclose.timer;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.net.Uri;
import android.os.Build;
import android.widget.Toast;

import com.autoclose.timer.domain.schedule.StopBackend;
import com.autoclose.timer.execution.RootAccess;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import rikka.shizuku.Shizuku;

/** Coordinates Android and stop-backend permissions independently of page views. */
final class StartPermissions {
    interface Listener {
        void onBackendStatus(String backend, String message, int color);
        void onStatus(String message, int color);
        void onBackendReady(PendingSchedule schedule);
    }

    private static final int REQUEST_SHIZUKU = 701;
    private static final int REQUEST_NOTIFICATIONS = 702;
    private static final String SHIZUKU_MANAGER = "moe.shizuku.privileged.api";
    private final Activity activity;
    private final Listener listener;
    private final Shizuku.OnRequestPermissionResultListener permissionListener = this::onShizukuPermissionResult;
    private boolean closed;
    private final ExecutorService checker = Executors.newSingleThreadExecutor();
    private PendingSchedule pendingSchedule;
    private boolean rootCheckInProgress;

    StartPermissions(Activity activity, Listener listener) {
        this.activity = activity;
        this.listener = listener;
        Shizuku.addRequestPermissionResultListener(permissionListener);
    }

    void close() {
        closed = true;
        pendingSchedule = null;
        Shizuku.removeRequestPermissionResultListener(permissionListener);
        checker.shutdownNow();
    }

    private boolean isActive() { return !closed && !activity.isDestroyed() && !activity.isFinishing(); }

    private boolean isPendingFor(String backend) {
        return pendingSchedule != null && backend.equals(pendingSchedule.backend);
    }

    private void reportReady() {
        PendingSchedule schedule = pendingSchedule;
        pendingSchedule = null;
        listener.onBackendReady(schedule);
    }

    void requestStart(PendingSchedule schedule) {
        pendingSchedule = schedule;
        if (Build.VERSION.SDK_INT >= 33 && activity.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)
                != PackageManager.PERMISSION_GRANTED) {
            activity.requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, REQUEST_NOTIFICATIONS);
            return;
        }
        checkBackend(schedule.backend, false);
    }

    private void onShizukuPermissionResult(int requestCode, int grantResult) {
        if (requestCode != REQUEST_SHIZUKU) return;
        activity.runOnUiThread(() -> {
            if (!isActive()) return;
            refreshShizukuStatus();
            if (grantResult == PackageManager.PERMISSION_GRANTED) {
                listener.onStatus("Shizuku 已授权，可以开始定时。", PageViews.GREEN);
                if (isPendingFor(StopBackend.SHIZUKU)) {
                    reportReady();
                }
            } else {
                if (isPendingFor(StopBackend.SHIZUKU)) pendingSchedule = null;
                listener.onStatus("未获得 Shizuku 权限。", Color.rgb(255, 166, 130));
                toast("需要授予 Shizuku 权限后才能执行强停");
            }
        });
    }

    void checkBackend(String backend, boolean showFeedback) {
        boolean rootMode = StopBackend.ROOT.equals(backend);
        if (rootMode) {
            if (rootCheckInProgress) return;
            rootCheckInProgress = true;
            listener.onBackendStatus(StopBackend.ROOT, "● 正在检查授权…", Color.rgb(255, 204, 116));
            listener.onStatus("正在向 Root 管理器请求授权…", PageViews.MUTED);
            checker.execute(() -> {
                String result = RootAccess.checkPermission();
                activity.runOnUiThread(() -> {
                    rootCheckInProgress = false;
                    if (!isActive()) return;
                    if (result == null) {
                        listener.onBackendStatus(StopBackend.ROOT, "● 已验证 · UID 0", PageViews.GREEN);
                        listener.onStatus("Root 权限已验证（UID 0），可以执行强停。", PageViews.GREEN);
                        if (isPendingFor(StopBackend.ROOT)) {
                            reportReady();
                        }
                    } else {
                        listener.onBackendStatus(StopBackend.ROOT, "● 不可用 · " + result, Color.rgb(255, 150, 150));
                        listener.onStatus("Root 未就绪：" + result, Color.rgb(255, 166, 130));
                        if (showFeedback) showRootHelp(result);
                        if (isPendingFor(StopBackend.ROOT)) pendingSchedule = null;
                    }
                });
            });
            return;
        }
        checkShizuku(showFeedback);
    }

    private void checkShizuku(boolean showFeedback) {
        boolean available;
        try { available = Shizuku.pingBinder(); }
        catch (Throwable e) { available = false; }
        refreshShizukuStatus();
        if (!available) {
            listener.onStatus("Shizuku 服务未启动。", Color.rgb(255, 190, 130));
            if (isPendingFor(StopBackend.SHIZUKU)) {
                PendingSchedule pending = pendingSchedule;
                pendingSchedule = null;
                showShizukuNotReady(pending);
            } else if (showFeedback) {
                showShizukuNotReady(null);
            }
            return;
        }
        try {
            if (Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED) {
                listener.onStatus("Shizuku 已连接并授权。", PageViews.GREEN);
                if (isPendingFor(StopBackend.SHIZUKU)) {
                    reportReady();
                }
            } else {
                listener.onStatus("Shizuku 已连接，正在等待本应用授权。", PageViews.MUTED);
                if (!isPendingFor(StopBackend.SHIZUKU) && !showFeedback) return;
                Shizuku.requestPermission(REQUEST_SHIZUKU);
            }
        } catch (Throwable e) {
            refreshShizukuStatus();
            listener.onStatus("Shizuku 检查失败：" + String.valueOf(e.getMessage()), Color.rgb(255, 166, 130));
            if (isPendingFor(StopBackend.SHIZUKU)) pendingSchedule = null;
        }
    }

    void refreshShizukuStatus() {
        try {
            if (!Shizuku.pingBinder()) {
                listener.onBackendStatus(StopBackend.SHIZUKU, "● 未运行", Color.rgb(255, 178, 123));
                return;
            }
            if (Shizuku.checkSelfPermission() != PackageManager.PERMISSION_GRANTED) {
                listener.onBackendStatus(StopBackend.SHIZUKU, "● 已连接 · 待授权", Color.rgb(255, 204, 116));
                return;
            }
            int uid = Shizuku.getUid();
            String identity = uid == 0 ? "Root" : uid == 2000 ? "ADB Shell" : "UID " + uid;
            listener.onBackendStatus(StopBackend.SHIZUKU, "● 已授权 · " + identity, PageViews.GREEN);
        } catch (Throwable e) {
            listener.onBackendStatus(StopBackend.SHIZUKU, "● 状态读取失败", Color.rgb(255, 150, 150));
        }
    }

    private void showShizukuNotReady(PendingSchedule pending) {
        String message = "Shizuku 模式需要先安装 Shizuku 并启动服务。Android 11 及以上通常可以在手机设置中开启无线调试后，用 Shizuku 的配对/启动流程授权。\n\n启动后回到本应用，重新点“检查 / 授权当前模式”。";
        new AlertDialog.Builder(activity)
                .setTitle("先启动 Shizuku")
                .setMessage(message)
                .setNegativeButton("稍后", (dialog, which) -> pendingSchedule = null)
                .setPositiveButton("打开 Shizuku", (dialog, which) -> {
                    pendingSchedule = pending;
                    Intent launch = activity.getPackageManager().getLaunchIntentForPackage(SHIZUKU_MANAGER);
                    if (launch != null) activity.startActivity(launch);
                    else {
                        try { activity.startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse("https://shizuku.rikka.app/"))); }
                        catch (Exception ignored) { toast("请先安装 Shizuku"); }
                    }
                }).show();
    }

    private void showRootHelp(String error) {
        new AlertDialog.Builder(activity)
                .setTitle("Root 模式暂不可用")
                .setMessage(error + "\n\n设备必须已经 Root，并安装了 Magisk、KernelSU 等 Root 管理器。未 Root 的手机请选择 Shizuku。")
                .setPositiveButton("知道了", null)
                .show();
    }

    void onNotificationResult(int requestCode, int[] grantResults) {
        if (requestCode == REQUEST_NOTIFICATIONS) {
            if (grantResults.length > 0 && grantResults[0] == PackageManager.PERMISSION_GRANTED) {
                if (pendingSchedule != null) checkBackend(pendingSchedule.backend, false);
            } else {
                pendingSchedule = null;
                toast("需要通知权限才能显示可靠的倒计时状态");
            }
        }
    }

    private void toast(String message) { Toast.makeText(activity, message, Toast.LENGTH_LONG).show(); }
}
