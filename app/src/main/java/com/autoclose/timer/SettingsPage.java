/*
 * SPDX-License-Identifier: AGPL-3.0-only
 * Copyright (C) 2026 AutoClose contributors
 * See the repository LICENSE file for the complete license text.
 */

package com.autoclose.timer;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.graphics.Color;
import android.graphics.Typeface;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;

import com.autoclose.timer.domain.schedule.StopBackend;
import com.autoclose.timer.update.ApkUpdateInstaller;
import com.autoclose.timer.update.GitHubReleaseClient;

import java.io.File;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Consumer;

import rikka.shizuku.Shizuku;

/** Owns backend cards and the GitHub update presentation/installation flow. */
final class SettingsPage extends PageViews {
    private final ExecutorService updateWorker = Executors.newSingleThreadExecutor();
    private Button updateCheckButton;
    private TextView updateStatusText;
    private File pendingUpdateApk;
    private boolean updateInProgress;
    private LinearLayout shizukuModeCard;
    private LinearLayout rootModeCard;
    private TextView shizukuStatusText;
    private TextView rootStatusText;
    private TextView selectedModeText;
    private TextView shizukuSelectionText;
    private TextView rootSelectionText;
    private String selectedBackend = StopBackend.SHIZUKU;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Consumer<String> onModeSummary;
    private final Consumer<String> onModeChanged;
    private final Consumer<String> checkPermission;
    private final Runnable onViewReady;

    SettingsPage(Activity activity, Consumer<String> onModeSummary, Consumer<String> onModeChanged,
                 Consumer<String> checkPermission, Runnable onViewReady) {
        super(activity);
        this.onModeSummary = onModeSummary;
        this.onModeChanged = onModeChanged;
        this.checkPermission = checkPermission;
        this.onViewReady = onViewReady;
    }

    String selectedBackend() { return selectedBackend; }

    void onResume() {
        if (pendingUpdateApk != null && ApkUpdateInstaller.canRequestInstallPermission(activity)) {
            File readyApk = pendingUpdateApk;
            pendingUpdateApk = null;
            installDownloadedUpdate(readyApk);
        }
    }

    void close() {
        updateWorker.shutdownNow();
        handler.removeCallbacksAndMessages(null);
    }

    View createView() {
        LinearLayout content = pageContent();
        addPageHeader(content, "设置", "配置停止方式，并确认后台运行权限。");

        addSectionTitle(content, "执行方式");
        LinearLayout permissionCard = card();
        TextView permissionIntro = text("选择一种已可用的方式；点按卡片可切换。", 12, MUTED);
        permissionCard.addView(permissionIntro);
        shizukuModeCard = createBackendCard("Shizuku", "适用于未 Root 的手机", false);
        LinearLayout.LayoutParams modeParams = new LinearLayout.LayoutParams(-1, -2);
        modeParams.topMargin = dp(10);
        permissionCard.addView(shizukuModeCard, modeParams);
        rootModeCard = createBackendCard("Root", "需要设备已获取 Root", true);
        LinearLayout.LayoutParams rootParams = new LinearLayout.LayoutParams(-1, -2);
        rootParams.topMargin = dp(8);
        permissionCard.addView(rootModeCard, rootParams);
        selectedModeText = text("当前执行方式：Shizuku", 12, MUTED);
        LinearLayout.LayoutParams selectedModeParams = new LinearLayout.LayoutParams(-1, -2);
        selectedModeParams.topMargin = dp(10);
        permissionCard.addView(selectedModeText, selectedModeParams);
        Button checkButton = primaryOutlineButton("检查 / 授权当前方式");
        LinearLayout.LayoutParams checkParams = new LinearLayout.LayoutParams(-1, dp(44));
        checkParams.topMargin = dp(10);
        permissionCard.addView(checkButton, checkParams);
        checkButton.setOnClickListener(v -> checkPermission.accept(selectedBackend));
        TextView rootHint = text("Root 授权时建议选择“永久允许”；Shizuku 需要保持服务运行。", 11, MUTED);
        LinearLayout.LayoutParams rootHintParams = new LinearLayout.LayoutParams(-1, -2);
        rootHintParams.topMargin = dp(8);
        permissionCard.addView(rootHint, rootHintParams);
        content.addView(permissionCard);

        addSectionTitle(content, "后台运行");
        LinearLayout backgroundCard = card();
        TextView backgroundHint = text(activity.getString(R.string.background_settings_hint), 12, MUTED);
        backgroundCard.addView(backgroundHint);
        Button appSettingsButton = smallButton("打开本应用的系统设置");
        appSettingsButton.setTextColor(Color.rgb(205, 199, 255));
        appSettingsButton.setBackground(roundStroke(Color.rgb(47, 45, 91), dp(12), ACCENT));
        LinearLayout.LayoutParams appSettingsParams = new LinearLayout.LayoutParams(-1, dp(44));
        appSettingsParams.topMargin = dp(11);
        backgroundCard.addView(appSettingsButton, appSettingsParams);
        appSettingsButton.setOnClickListener(v -> BackgroundRunGuide.openAppSettings(activity));
        content.addView(backgroundCard);

        addSectionTitle(content, "应用更新");
        LinearLayout updateCard = card();
        updateStatusText = text("当前版本 v" + BuildConfig.VERSION_NAME
                + "。可检查 GitHub Releases 中的正式版更新。", 12, MUTED);
        updateCard.addView(updateStatusText);
        updateCheckButton = primaryOutlineButton("检查 GitHub 更新");
        LinearLayout.LayoutParams updateButtonParams = new LinearLayout.LayoutParams(-1, dp(44));
        updateButtonParams.topMargin = dp(11);
        updateCard.addView(updateCheckButton, updateButtonParams);
        updateCheckButton.setOnClickListener(v -> checkGitHubUpdate());
        TextView updateHint = text("下载后会校验应用包名、版本号和签名，并由 Android 系统确认安装。", 11, MUTED);
        LinearLayout.LayoutParams updateHintParams = new LinearLayout.LayoutParams(-1, -2);
        updateHintParams.topMargin = dp(8);
        updateCard.addView(updateHint, updateHintParams);
        content.addView(updateCard);

        addSectionTitle(content, "说明");
        LinearLayout helpCard = card();
        helpCard.addView(text("强制停止会结束应用进程，但不会限制以后重新打开。请不要把系统关键应用加入停止列表。", 12, MUTED));
        Button help = smallButton("权限与排错说明");
        LinearLayout.LayoutParams helpParams = new LinearLayout.LayoutParams(-1, dp(42));
        helpParams.topMargin = dp(10);
        helpCard.addView(help, helpParams);
        help.setOnClickListener(v -> showHelp());
        content.addView(helpCard);
        updateBackendCards();
        updateTaskModeSummary();
        onViewReady.run();
        return scrollPage(content);
    }

    private void checkGitHubUpdate() {
        if (updateInProgress) return;
        String owner = BuildConfig.GITHUB_OWNER;
        String repository = BuildConfig.GITHUB_REPOSITORY;
        if (owner == null || owner.trim().isEmpty() || repository == null || repository.trim().isEmpty()) {
            updateStatusText.setText("此版本尚未配置 GitHub 仓库，暂时无法检查更新。请先设置发布仓库后重新打包。\n\n当前版本 v" + BuildConfig.VERSION_NAME);
            return;
        }
        setUpdateBusy(true, "正在连接 GitHub 检查更新…");
        updateWorker.execute(() -> {
            try {
                GitHubReleaseClient.Release release = GitHubReleaseClient.fetchLatestStableRelease(owner, repository);
                handler.post(() -> {
                    if (activity.isFinishing() || activity.isDestroyed()) return;
                    setUpdateBusy(false, "");
                    if (!GitHubReleaseClient.isNewerVersion(release.tagName, BuildConfig.VERSION_NAME)) {
                        String state = GitHubReleaseClient.isNewerVersion(BuildConfig.VERSION_NAME, release.tagName)
                                ? "当前版本高于 GitHub 已发布版本" : "已是最新版";
                        updateStatusText.setText(state + "：v" + BuildConfig.VERSION_NAME
                                + "（GitHub 最新正式版：" + release.tagName + "）");
                    } else {
                        updateStatusText.setText("发现新版本 " + release.tagName + "，点击查看更新说明并下载。");
                        showAvailableUpdate(release);
                    }
                });
            } catch (Exception e) {
                String reason = e.getMessage() == null ? "网络连接失败，请稍后重试。" : e.getMessage();
                handler.post(() -> {
                    if (activity.isFinishing() || activity.isDestroyed()) return;
                    setUpdateBusy(false, "检查失败：" + reason);
                });
            }
        });
    }

    private void showAvailableUpdate(GitHubReleaseClient.Release release) {
        String notes = release.notes == null || release.notes.trim().isEmpty()
                ? "此版本没有提供更新说明。" : release.notes.trim();
        if (notes.length() > 2400) notes = notes.substring(0, 2400) + "…";
        String size = String.format(Locale.ROOT, "%.1f MB", release.apkSize / (1024f * 1024f));
        new AlertDialog.Builder(activity)
                .setTitle("发现新版本 " + release.tagName)
                .setMessage((release.title == null ? "" : release.title + "\n\n")
                        + "安装包：" + release.apkName + "（" + size + "）\n\n" + notes
                        + "\n\n安装时 Android 会再次显示系统确认。")
                .setNegativeButton("稍后", (dialog, which) -> { })
                .setPositiveButton("下载并安装", (dialog, which) -> downloadAndInstallUpdate(release))
                .show();
    }

    private void downloadAndInstallUpdate(GitHubReleaseClient.Release release) {
        if (updateInProgress) return;
        setUpdateBusy(true, "正在准备下载…");
        updateWorker.execute(() -> {
            try {
                File directory = activity.getExternalFilesDir(android.os.Environment.DIRECTORY_DOWNLOADS);
                if (directory == null) directory = activity.getFilesDir();
                File apk = new File(directory, "autoclose-update.apk");
                File downloaded = GitHubReleaseClient.downloadApk(release, apk, (done, total) -> {
                    int percent = total <= 0 ? 0 : (int) Math.min(100, done * 100L / total);
                    handler.post(() -> {
                        if (!activity.isFinishing() && !activity.isDestroyed()) {
                            updateStatusText.setText("正在下载更新… " + percent + "%");
                        }
                    });
                });
                ApkUpdateInstaller.validateUpdate(activity, downloaded, BuildConfig.VERSION_CODE, release.tagName);
                handler.post(() -> {
                    if (activity.isFinishing() || activity.isDestroyed()) return;
                    setUpdateBusy(false, "下载完成，安装包校验通过。");
                    if (!ApkUpdateInstaller.canRequestInstallPermission(activity)) {
                        pendingUpdateApk = downloaded;
                        promptUnknownSourcesPermission();
                    } else {
                        installDownloadedUpdate(downloaded);
                    }
                });
            } catch (Exception e) {
                String reason = e.getMessage() == null ? "下载或校验失败。" : e.getMessage();
                handler.post(() -> {
                    if (!activity.isFinishing() && !activity.isDestroyed()) setUpdateBusy(false, "更新失败：" + reason);
                });
            }
        });
    }

    private void promptUnknownSourcesPermission() {
        new AlertDialog.Builder(activity)
                .setTitle("允许安装应用更新")
                .setMessage("Android 需要你允许“定时停止”安装自己下载的更新。只需在系统设置中开启本应用的允许安装未知应用，然后返回这里即可继续。")
                .setNegativeButton("稍后", (dialog, which) -> updateStatusText.setText("更新已下载。开启安装权限后返回本应用即可继续安装。"))
                .setPositiveButton("前往系统设置", (dialog, which) -> {
                    try {
                        Intent intent = new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                                Uri.parse("package:" + activity.getPackageName()));
                        activity.startActivity(intent);
                    } catch (Exception e) {
                        pendingUpdateApk = null;
                        updateStatusText.setText("无法打开安装权限设置，请在系统设置中允许本应用安装未知应用后重试。");
                    }
                })
                .show();
    }

    private void installDownloadedUpdate(File apk) {
        if (apk == null || updateInProgress) return;
        if (!ApkUpdateInstaller.canRequestInstallPermission(activity)) {
            pendingUpdateApk = apk;
            promptUnknownSourcesPermission();
            return;
        }
        setUpdateBusy(true, "正在交给 Android 安装程序…");
        updateWorker.execute(() -> {
            try {
                ApkUpdateInstaller.validateUpdate(activity, apk, BuildConfig.VERSION_CODE);
                ApkUpdateInstaller.install(activity, apk);
                handler.post(() -> {
                    if (!activity.isFinishing() && !activity.isDestroyed()) setUpdateBusy(false, "已打开 Android 系统安装确认页面。");
                });
            } catch (Exception e) {
                String reason = e.getMessage() == null ? "无法启动安装程序。" : e.getMessage();
                handler.post(() -> {
                    if (!activity.isFinishing() && !activity.isDestroyed()) setUpdateBusy(false, "安装失败：" + reason);
                });
            }
        });
    }

    private void setUpdateBusy(boolean busy, String message) {
        updateInProgress = busy;
        if (updateCheckButton != null) {
            updateCheckButton.setEnabled(!busy);
            updateCheckButton.setText(busy ? "请稍候…" : "检查 GitHub 更新");
            updateCheckButton.setAlpha(busy ? 0.65f : 1f);
        }
        if (updateStatusText != null && message != null && !message.isEmpty()) updateStatusText.setText(message);
    }

    private void updateTaskModeSummary() {
        boolean useRoot = StopBackend.ROOT.equals(selectedBackend);
        String mode = useRoot ? "Root" : "Shizuku";
        String permissionStatus = useRoot
                ? (rootStatusText == null ? "未检查" : rootStatusText.getText().toString().replace("● ", ""))
                : (shizukuStatusText == null ? "检查中" : shizukuStatusText.getText().toString().replace("● ", ""));
        if (selectedModeText != null) selectedModeText.setText("当前执行方式：" + mode + " · 已选中");
        onModeSummary.accept("执行方式：" + mode + " · " + permissionStatus + "　›");
    }

    private LinearLayout createBackendCard(String title, String subtitle, boolean root) {
        LinearLayout box = new LinearLayout(activity);
        box.setOrientation(LinearLayout.HORIZONTAL);
        box.setGravity(Gravity.CENTER_VERTICAL);
        box.setPadding(dp(12), dp(11), dp(12), dp(11));
        box.setBackground(roundStroke(CARD, dp(14), Color.rgb(57, 59, 91)));

        TextView glyph = text(root ? "R" : "S", 15, root ? Color.rgb(255, 198, 117) : Color.rgb(180, 169, 255));
        glyph.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        glyph.setGravity(Gravity.CENTER);
        glyph.setBackground(roundRect(root ? Color.rgb(67, 48, 45) : Color.rgb(49, 45, 88), dp(12)));
        box.addView(glyph, new LinearLayout.LayoutParams(dp(40), dp(40)));

        LinearLayout labels = new LinearLayout(activity);
        labels.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams labelsParams = new LinearLayout.LayoutParams(0, -2, 1f);
        labelsParams.leftMargin = dp(11);
        labelsParams.rightMargin = dp(7);
        box.addView(labels, labelsParams);
        TextView name = text(title, 15, TEXT);
        name.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        labels.addView(name);
        TextView detail = text(subtitle, 11, MUTED);
        LinearLayout.LayoutParams detailParams = new LinearLayout.LayoutParams(-1, -2);
        detailParams.topMargin = dp(4);
        labels.addView(detail, detailParams);

        LinearLayout state = new LinearLayout(activity);
        state.setOrientation(LinearLayout.VERTICAL);
        state.setGravity(Gravity.CENTER);
        box.addView(state, new LinearLayout.LayoutParams(dp(128), -2));
        TextView status = text(root ? "● 未检查" : "● 检查中", 10, root ? Color.rgb(244, 190, 130) : MUTED);
        status.setGravity(Gravity.CENTER);
        status.setMaxWidth(dp(128));
        state.addView(status);
        TextView selection = text("点按选择", 10, MUTED);
        selection.setGravity(Gravity.CENTER);
        selection.setPadding(dp(7), dp(3), dp(7), dp(3));
        selection.setBackground(roundRect(Color.rgb(42, 44, 67), dp(9)));
        LinearLayout.LayoutParams selectionParams = new LinearLayout.LayoutParams(-2, -2);
        selectionParams.topMargin = dp(6);
        state.addView(selection, selectionParams);
        if (root) {
            rootStatusText = status;
            rootSelectionText = selection;
        } else {
            shizukuStatusText = status;
            shizukuSelectionText = selection;
        }
        box.setContentDescription(title + "，" + subtitle + "，点按切换执行方式");
        box.setOnClickListener(v -> selectBackend(root ? StopBackend.ROOT : StopBackend.SHIZUKU));
        return box;
    }

    private void selectBackend(String backend) {
        selectedBackend = backend;
        updateBackendCards();
        String name = StopBackend.ROOT.equals(backend) ? "Root" : "Shizuku";
        updateTaskModeSummary();
        onModeChanged.accept(name);
    }

    private void updateBackendCards() {
        if (shizukuModeCard == null || rootModeCard == null) return;
        boolean useRoot = StopBackend.ROOT.equals(selectedBackend);
        shizukuModeCard.setBackground(roundStroke(useRoot ? CARD : Color.rgb(42, 39, 76), dp(14), useRoot ? Color.rgb(57, 59, 91) : ACCENT));
        rootModeCard.setBackground(roundStroke(useRoot ? Color.rgb(58, 42, 38) : CARD, dp(14), useRoot ? Color.rgb(255, 174, 107) : Color.rgb(57, 59, 91)));
        if (shizukuSelectionText != null) {
            shizukuSelectionText.setText(useRoot ? "点按选择" : "✓ 当前使用");
            shizukuSelectionText.setTextColor(useRoot ? MUTED : Color.rgb(216, 210, 255));
            shizukuSelectionText.setBackground(roundRect(useRoot ? Color.rgb(42, 44, 67) : Color.rgb(65, 57, 117), dp(9)));
            shizukuModeCard.setContentDescription("Shizuku，" + shizukuStatusText.getText() + "，" + (useRoot ? "点按选择" : "当前已选") + "；点击切换");
        }
        if (rootSelectionText != null) {
            rootSelectionText.setText(useRoot ? "✓ 当前使用" : "点按选择");
            rootSelectionText.setTextColor(useRoot ? Color.rgb(255, 218, 183) : MUTED);
            rootSelectionText.setBackground(roundRect(useRoot ? Color.rgb(103, 65, 49) : Color.rgb(42, 44, 67), dp(9)));
            rootModeCard.setContentDescription("Root，" + rootStatusText.getText() + "，" + (useRoot ? "当前已选" : "点按选择") + "；点击切换");
        }
    }

    void setBackendStatus(String backend, String value, int color) {
        TextView view = StopBackend.ROOT.equals(backend) ? rootStatusText : shizukuStatusText;
        if (view == null) return;
        view.setText(value);
        view.setTextColor(color);
        boolean useRoot = StopBackend.ROOT.equals(selectedBackend);
        if (view == rootStatusText && rootModeCard != null) {
            rootModeCard.setContentDescription("Root，" + value + "，" + (useRoot ? "当前已选" : "点按选择") + "；点击切换");
        } else if (view == shizukuStatusText && shizukuModeCard != null) {
            shizukuModeCard.setContentDescription("Shizuku，" + value + "，" + (useRoot ? "点按选择" : "当前已选") + "；点击切换");
        }
        updateTaskModeSummary();
    }

    private void showHelp() {
        new AlertDialog.Builder(activity)
                .setTitle("准备权限")
                .setMessage("Shizuku（未 Root 手机推荐）：\n1. 安装并启动 Shizuku；按页面提示完成无线调试配对和启动。\n2. 回到这里，看 Shizuku 一栏是否显示“已授权”，并确认身份是 ADB Shell 或 Root。\n3. 手机重启后，通常要重新启动 Shizuku。\n\nRoot：\n1. 手机必须已经 Root，并安装 Magisk、KernelSU 等 Root 管理器。\n2. 选择 Root，点“检查 / 授权所选方式”，在 Root 管理器中允许本应用；到点自动执行需要选择记住/永久允许。\n\n选好应用与时间后，点“确认并开始定时”。任务运行中会显示倒计时；完成后可以在此处查看每个应用的执行结果。强停可能导致未保存内容丢失，但不会阻止你以后手动打开应用。")
                .setPositiveButton("知道了", null)
                .show();
    }
}
