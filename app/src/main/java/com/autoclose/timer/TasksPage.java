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
import android.graphics.drawable.Drawable;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import com.autoclose.timer.data.schedule.TimerStateStore;
import com.autoclose.timer.domain.schedule.SchedulePolicy;
import com.autoclose.timer.domain.schedule.ScheduleRepository;
import com.autoclose.timer.domain.schedule.ScheduledTask;
import com.autoclose.timer.domain.schedule.StopBackend;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.LongConsumer;

/** Owns the timer form, live task rendering, and edit/remove dialogs. */
final class TasksPage extends PageViews {
    private EditText hoursInput;
    private EditText minutesInput;
    private EditText secondsInput;
    private TextView statusText;
    private TextView countdownText;
    private TextView resultText;
    private ScrollView taskScroll;
    private TextView scheduledTasksTitle;
    private boolean openTaskListRequested;
    private LinearLayout scheduledTasksList;
    private TextView scheduledTasksEmpty;
    private String renderedTaskSignature = "";
    private final Map<String, TextView> taskCountdownViews = new HashMap<>();
    private final Map<String, ImageView> taskIconViews = new HashMap<>();
    private Button startButton;
    private Button pauseResumeButton;
    private Button cancelButton;
    private TextView taskSummaryText;
    private TextView taskModeText;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final ScheduleRepository scheduleRepository;
    private final TimerStateStore stateStore;
    private final Runnable showApps;
    private final Runnable showSettings;
    private final LongConsumer onStart;
    private final ScheduledAppIcons appIcons;
    private boolean hasSelection;
    private String selectedPreview = "";
    private String modeSummary = "执行方式：Shizuku · 检查中　›";

    TasksPage(Activity activity, TimerStateStore stateStore, Runnable showApps,
              Runnable showSettings, LongConsumer onStart) {
        super(activity);
        this.stateStore = stateStore;
        this.scheduleRepository = stateStore.schedules();
        this.showApps = showApps;
        this.showSettings = showSettings;
        this.onStart = onStart;
        this.appIcons = new ScheduledAppIcons(activity, (packageName, drawable) -> {
            ImageView image = taskIconViews.get(packageName);
            if (image != null) image.setImageDrawable(drawable);
        });
    }

    void setSelection(List<AppEntry> selection) {
        hasSelection = !selection.isEmpty();
        selectedPreview = AppsPage.selectionPreview(selection);
        renderSelection();
    }

    private void renderSelection() {
        if (taskSummaryText == null || startButton == null) return;
        taskSummaryText.setText(hasSelection ? selectedPreview : "尚未选择应用 · 点此选择");
        taskSummaryText.setTextColor(hasSelection ? Color.rgb(195, 188, 255) : MUTED);
        startButton.setEnabled(hasSelection);
        startButton.setAlpha(hasSelection ? 1f : 0.55f);
        startButton.setText(hasSelection ? "添加所选应用的独立定时" : "先选择要停止的应用");
    }

    void setModeSummary(String summary) {
        modeSummary = summary;
        if (taskModeText != null) taskModeText.setText(summary);
    }

    void openTaskList() {
        openTaskListRequested = true;
        refresh();
        if (taskScroll != null) taskScroll.post(this::revealTaskListIfReady);
    }

    private void revealTaskListIfReady() {
        if (!openTaskListRequested || taskScroll == null || !taskScroll.isLaidOut()
                || taskScroll.isLayoutRequested() || !scheduledTasksTitle.isLaidOut()) return;
        openTaskListRequested = false;
        taskScroll.scrollTo(0, Math.max(0, scheduledTasksTitle.getTop() - dp(8)));
    }

    void close() {
        handler.removeCallbacksAndMessages(null);
        appIcons.close();
    }

    View createView() {
        LinearLayout page = new LinearLayout(activity);
        page.setOrientation(LinearLayout.VERTICAL);
        page.setBackgroundColor(BG);
        LinearLayout content = pageContent();
        addPageHeader(content, "定时任务", "设定时间，到点后结束所选应用运行。\n停止后仍可以手动重新打开应用。");

        LinearLayout stateCard = card();
        stateCard.addView(text("当前任务", 12, MUTED));
        countdownText = text("还没有进行中的定时", 23, TEXT);
        countdownText.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        LinearLayout.LayoutParams countdownParams = new LinearLayout.LayoutParams(-1, -2);
        countdownParams.topMargin = dp(8);
        stateCard.addView(countdownText, countdownParams);
        statusText = text("先选择应用，再设置时间。", 13, MUTED);
        LinearLayout.LayoutParams statusParams = new LinearLayout.LayoutParams(-1, -2);
        statusParams.topMargin = dp(7);
        stateCard.addView(statusText, statusParams);
        resultText = text("", 12, MUTED);
        LinearLayout.LayoutParams resultParams = new LinearLayout.LayoutParams(-1, -2);
        resultParams.topMargin = dp(7);
        stateCard.addView(resultText, resultParams);
        LinearLayout controls = new LinearLayout(activity);
        LinearLayout.LayoutParams controlParams = new LinearLayout.LayoutParams(-1, -2);
        controlParams.topMargin = dp(12);
        stateCard.addView(controls, controlParams);
        pauseResumeButton = primaryOutlineButton("暂停全部");
        controls.addView(pauseResumeButton, new LinearLayout.LayoutParams(0, dp(48), 1f));
        cancelButton = dangerButton("取消全部");
        LinearLayout.LayoutParams cancelParams = new LinearLayout.LayoutParams(0, dp(48), 1f);
        cancelParams.leftMargin = dp(8);
        controls.addView(cancelButton, cancelParams);
        cancelButton.setOnClickListener(v -> confirmCancel());
        content.addView(stateCard);
        taskModeText = text("", 12, MUTED);
        LinearLayout.LayoutParams taskModeParams = new LinearLayout.LayoutParams(-1, -2);
        taskModeParams.topMargin = dp(8);
        taskModeParams.leftMargin = dp(4);
        content.addView(taskModeText, taskModeParams);
        taskModeText.setOnClickListener(v -> showSettings.run());

        scheduledTasksTitle = addSectionTitle(content, "应用独立定时");
        TextView taskListHint = text("计时中的任务排在前面。每个应用都可以单独暂停、继续、修改或删除。", 11, MUTED);
        LinearLayout.LayoutParams taskListHintParams = new LinearLayout.LayoutParams(-1, -2);
        taskListHintParams.bottomMargin = dp(8);
        content.addView(taskListHint, taskListHintParams);
        scheduledTasksList = new LinearLayout(activity);
        scheduledTasksList.setOrientation(LinearLayout.VERTICAL);
        content.addView(scheduledTasksList, new LinearLayout.LayoutParams(-1, -2));
        scheduledTasksEmpty = text("还没有应用定时。先选择应用并添加。", 12, MUTED);
        scheduledTasksEmpty.setPadding(dp(4), dp(5), dp(4), dp(5));
        content.addView(scheduledTasksEmpty, new LinearLayout.LayoutParams(-1, -2));

        addSectionTitle(content, "新建定时");
        LinearLayout setupCard = card();
        LinearLayout appRow = new LinearLayout(activity);
        appRow.setGravity(Gravity.CENTER_VERTICAL);
        TextView appTitle = text("停止哪些应用", 15, TEXT);
        appTitle.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        appRow.addView(appTitle, new LinearLayout.LayoutParams(0, -2, 1f));
        Button chooseApps = smallButton("去选择  ›");
        chooseApps.setTextColor(Color.rgb(205, 199, 255));
        chooseApps.setBackground(roundRect(Color.rgb(48, 44, 83), dp(12)));
        appRow.addView(chooseApps, new LinearLayout.LayoutParams(-2, dp(38)));
        chooseApps.setOnClickListener(v -> showApps.run());
        setupCard.addView(appRow);
        taskSummaryText = text("尚未选择应用", 12, MUTED);
        LinearLayout.LayoutParams taskSummaryParams = new LinearLayout.LayoutParams(-1, -2);
        taskSummaryParams.topMargin = dp(7);
        setupCard.addView(taskSummaryText, taskSummaryParams);
        taskSummaryText.setOnClickListener(v -> showApps.run());

        TextView durationTitle = text("停止时间", 15, TEXT);
        durationTitle.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        LinearLayout.LayoutParams durationTitleParams = new LinearLayout.LayoutParams(-1, -2);
        durationTitleParams.topMargin = dp(18);
        setupCard.addView(durationTitle, durationTitleParams);
        TextView durationHint = text("倒计时最长 24 小时", 11, MUTED);
        LinearLayout.LayoutParams durationHintParams = new LinearLayout.LayoutParams(-1, -2);
        durationHintParams.topMargin = dp(4);
        setupCard.addView(durationHint, durationHintParams);

        LinearLayout timeRow = new LinearLayout(activity);
        timeRow.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams timeParams = new LinearLayout.LayoutParams(-1, -2);
        timeParams.topMargin = dp(10);
        hoursInput = timeInput("00");
        minutesInput = timeInput("30");
        secondsInput = timeInput("00");
        timeRow.addView(timeField(hoursInput, "小时"), new LinearLayout.LayoutParams(0, -2, 1f));
        addColon(timeRow);
        timeRow.addView(timeField(minutesInput, "分钟"), new LinearLayout.LayoutParams(0, -2, 1f));
        addColon(timeRow);
        timeRow.addView(timeField(secondsInput, "秒"), new LinearLayout.LayoutParams(0, -2, 1f));
        setupCard.addView(timeRow, timeParams);

        LinearLayout presets = new LinearLayout(activity);
        presets.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams presetsParams = new LinearLayout.LayoutParams(-1, -2);
        presetsParams.topMargin = dp(12);
        setupCard.addView(presets, presetsParams);
        addPreset(presets, "10 分钟", 10);
        addPreset(presets, "30 分钟", 30);
        addPreset(presets, "1 小时", 60);
        content.addView(setupCard);

        TextView warning = text("强制停止会立即结束应用进程，未保存内容可能丢失。", 12, Color.rgb(244, 190, 130));
        LinearLayout.LayoutParams warningParams = new LinearLayout.LayoutParams(-1, -2);
        warningParams.topMargin = dp(13);
        warningParams.leftMargin = dp(3);
        warningParams.rightMargin = dp(3);
        content.addView(warning, warningParams);

        taskScroll = scrollPage(content);
        taskScroll.addOnLayoutChangeListener((view, left, top, right, bottom, oldLeft, oldTop, oldRight, oldBottom) -> {
            if (openTaskListRequested) view.post(this::revealTaskListIfReady);
        });
        page.addView(taskScroll, new LinearLayout.LayoutParams(-1, 0, 1f));
        startButton = primaryButton("确认并开始定时");
        LinearLayout.LayoutParams startParams = new LinearLayout.LayoutParams(-1, dp(52));
        startParams.leftMargin = dp(18);
        startParams.rightMargin = dp(18);
        startParams.topMargin = dp(7);
        startParams.bottomMargin = dp(7);
        page.addView(startButton, startParams);
        startButton.setOnClickListener(v -> onStart.accept(readDuration()));
        renderedTaskSignature = "";
        renderSelection();
        taskModeText.setText(modeSummary);
        refresh();
        return page;
    }

    private void addPreset(LinearLayout parent, String label, int minutes) {
        Button preset = smallButton(label);
        preset.setTextSize(12);
        preset.setBackground(roundStroke(Color.rgb(34, 36, 61), dp(10), Color.rgb(60, 62, 92)));
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(0, dp(36), 1f);
        if (parent.getChildCount() > 0) params.leftMargin = dp(7);
        parent.addView(preset, params);
        preset.setOnClickListener(v -> {
            hoursInput.setText(minutes >= 60 ? Integer.toString(minutes / 60) : "00");
            minutesInput.setText(minutes % 60 == 0 ? "00" : Integer.toString(minutes % 60));
            secondsInput.setText("00");
        });
    }

    private void confirmCancel() {
        new AlertDialog.Builder(activity)
                .setTitle("取消全部定时？")
                .setMessage("这会删除所有尚未执行的定时。已经开始的停止操作不会中断。")
                .setNegativeButton("保留任务", null)
                .setPositiveButton("取消全部", (dialog, which) ->
                        dispatchTaskChange(TimerService.ACTION_CANCEL, null, null, 0L, null)).show();
    }

    void refresh() {
        if (scheduledTasksList == null) return;
        TimerStateStore.Status status = stateStore.readStatus();
        List<ScheduledTask> tasks = scheduleRepository.load();
        SchedulePolicy.removeTasksFromOtherBoots(tasks, stateStore.currentBootCount());
        tasks.sort(SchedulePolicy.DISPLAY_ORDER);
        int pausedCount = SchedulePolicy.pausedCount(tasks);
        boolean allPaused = !tasks.isEmpty() && pausedCount == tasks.size();
        scheduledTasksEmpty.setVisibility(tasks.isEmpty() ? View.VISIBLE : View.GONE);
        long now = android.os.SystemClock.elapsedRealtime();
        boolean running = status.running;
        Set<String> executingPackages = running ? status.executingPackages : java.util.Collections.emptySet();
        StringBuilder signatureBuilder = new StringBuilder();
        for (ScheduledTask task : tasks) {
            signatureBuilder.append('|').append(task.packageName).append(':').append(task.label)
                    .append(':').append(task.endElapsed).append(':').append(task.backend)
                    .append(':').append(task.pausedRemainingMs)
                    .append(':').append(executingPackages.contains(task.packageName));
        }
        String signature = signatureBuilder.toString();
        if (!signature.equals(renderedTaskSignature)) {
            scheduledTasksList.removeAllViews();
            taskCountdownViews.clear();
            taskIconViews.clear();
            for (ScheduledTask task : tasks) {
                scheduledTasksList.addView(buildScheduledTaskCard(task, now, executingPackages.contains(task.packageName)));
            }
            renderedTaskSignature = signature;
        }
        for (ScheduledTask task : tasks) {
            TextView countdown = taskCountdownViews.get(task.packageName);
            if (countdown != null) countdown.setText(taskCountdownText(task, now, executingPackages.contains(task.packageName)));
        }
        Set<String> legacyTargets = status.legacyPackages;
        boolean legacyRunning = running && tasks.isEmpty() && !legacyTargets.isEmpty();
        if (legacyRunning) {
            countdownText.setText("正在迁移旧版定时…");
            setStatus("旧版任务仍在执行，完成后可使用独立任务。", GREEN);
            resultText.setText(joinSetPreview(legacyTargets, 5));
        } else if (!tasks.isEmpty()) {
            if (!executingPackages.isEmpty()) {
                countdownText.setText("正在停止应用…");
                setStatus("可单独调整其他任务；批量操作需等本批完成。", MUTED);
            } else if (allPaused) {
                countdownText.setText("全部定时已暂停");
                setStatus("可继续某一项，也可以点「继续全部」。", MUTED);
            } else {
                long remain = Math.max(0L, SchedulePolicy.nextDeadline(tasks) - now);
                countdownText.setText(pausedCount > 0
                        ? (tasks.size() - pausedCount) + " 项计时 · " + pausedCount + " 项暂停"
                        : tasks.size() + " 项定时");
                setStatus(remain > 0 ? "最近一项将在 " + formatDuration(remain) + " 后执行。"
                        : "到时任务正在等待执行。", GREEN);
            }
            StringBuilder names = new StringBuilder();
            for (ScheduledTask task : tasks) {
                if (names.length() > 0) names.append("、");
                names.append(task.label);
                if (names.length() > 120) { names.append("…"); break; }
            }
            resultText.setText("已安排：" + names);
        } else {
            countdownText.setText("还没有进行中的定时");
            String last = status.lastResult;
            resultText.setText(last == null ? "" : last);
            if (last != null && !last.isEmpty()) setStatus("最近任务已结束，查看下方执行结果。", MUTED);
            else setStatus("先选择应用、设置时间，再添加独立定时。", MUTED);
        }
        boolean canPauseOrResume = !tasks.isEmpty() && executingPackages.isEmpty();
        pauseResumeButton.setText(allPaused ? "继续全部" : "暂停全部");
        pauseResumeButton.setEnabled(canPauseOrResume);
        pauseResumeButton.setAlpha(canPauseOrResume ? 1f : 0.55f);
        pauseResumeButton.setOnClickListener(v -> dispatchTaskChange(
                allPaused ? TimerService.ACTION_RESUME : TimerService.ACTION_PAUSE, null, null, 0L, null));
        boolean canCancel = !tasks.isEmpty() || legacyRunning;
        cancelButton.setEnabled(canCancel);
        cancelButton.setAlpha(canCancel ? 1f : 0.55f);
    }

    private View buildScheduledTaskCard(ScheduledTask task, long now, boolean isExecuting) {
        LinearLayout card = card();
        card.setPadding(dp(13), dp(11), dp(13), dp(11));
        LinearLayout top = new LinearLayout(activity);
        top.setGravity(Gravity.CENTER_VERTICAL);
        ImageView icon = new ImageView(activity);
        icon.setScaleType(ImageView.ScaleType.FIT_CENTER);
        taskIconViews.put(task.packageName, icon);
        Drawable drawable = appIcons.getOrRequest(task.packageName);
        if (drawable == null) icon.setImageResource(R.drawable.ic_task_app_placeholder);
        else icon.setImageDrawable(drawable);
        top.addView(icon, new LinearLayout.LayoutParams(dp(36), dp(36)));
        LinearLayout labels = new LinearLayout(activity);
        labels.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams labelsParams = new LinearLayout.LayoutParams(0, -2, 1f);
        labelsParams.leftMargin = dp(10);
        top.addView(labels, labelsParams);
        TextView title = text(task.label, 14, TEXT);
        title.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        labels.addView(title);
        String mode = StopBackend.ROOT.equals(task.backend) ? "Root" : "Shizuku";
        TextView detail = text(mode + "  ·  " + task.packageName, 10, MUTED);
        detail.setMaxLines(1);
        detail.setEllipsize(android.text.TextUtils.TruncateAt.MIDDLE);
        labels.addView(detail);
        card.addView(top);

        TextView remain = text(taskCountdownText(task, now, isExecuting), 18,
                isExecuting || task.isPaused() ? Color.rgb(255, 196, 123) : Color.rgb(204, 198, 255));
        remain.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        taskCountdownViews.put(task.packageName, remain);
        LinearLayout.LayoutParams remainParams = new LinearLayout.LayoutParams(-1, -2);
        remainParams.topMargin = dp(8);
        card.addView(remain, remainParams);

        LinearLayout actions = new LinearLayout(activity);
        actions.setGravity(Gravity.END | Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams actionParams = new LinearLayout.LayoutParams(-1, -2);
        actionParams.topMargin = dp(7);
        Button pauseResume = primaryOutlineButton(task.isPaused() ? "继续计时" : "暂停计时");
        pauseResume.setContentDescription((task.isPaused() ? "继续" : "暂停") + task.label + "的计时");
        Button edit = smallButton("修改时间");
        Button remove = smallButton("删除定时");
        remove.setTextColor(Color.rgb(255, 158, 166));
        addTaskAction(actions, pauseResume, !isExecuting);
        addTaskAction(actions, edit, !isExecuting);
        addTaskAction(actions, remove, !isExecuting);
        card.addView(actions, actionParams);
        pauseResume.setOnClickListener(v -> dispatchTaskChange(
                task.isPaused() ? TimerService.ACTION_RESUME : TimerService.ACTION_PAUSE,
                task.packageName, null, 0L, null));
        edit.setOnClickListener(v -> editScheduledTask(task));
        remove.setOnClickListener(v -> confirmRemoveScheduledTask(task));
        LinearLayout.LayoutParams outer = new LinearLayout.LayoutParams(-1, -2);
        outer.bottomMargin = dp(8);
        card.setLayoutParams(outer);
        return card;
    }

    private void addTaskAction(LinearLayout row, Button button, boolean enabled) {
        button.setEnabled(enabled);
        button.setAlpha(enabled ? 1f : 0.55f);
        button.setMinimumHeight(dp(48));
        button.setPadding(dp(6), dp(6), dp(6), dp(6));
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(0, -2, 1f);
        if (row.getChildCount() > 0) params.setMarginStart(dp(6));
        row.addView(button, params);
    }

    private String taskCountdownText(ScheduledTask task, long now, boolean isExecuting) {
        if (isExecuting) return "正在停止…";
        if (task.isPaused()) return "已暂停 · 剩余 " + formatDuration(task.remainingAt(now));
        if (task.endElapsed <= now) return "已到时间，等待执行";
        return "剩余  " + formatDuration(task.remainingAt(now));
    }

    private void editScheduledTask(ScheduledTask task) {
        LinearLayout fields = new LinearLayout(activity);
        fields.setGravity(Gravity.CENTER_VERTICAL);
        fields.setPadding(dp(24), dp(12), dp(24), dp(8));
        EditText hours = timeInput("00");
        EditText minutes = timeInput("00");
        EditText seconds = timeInput("00");
        fields.addView(timeField(hours, "小时"), new LinearLayout.LayoutParams(0, -2, 1f));
        addColon(fields);
        fields.addView(timeField(minutes, "分钟"), new LinearLayout.LayoutParams(0, -2, 1f));
        addColon(fields);
        fields.addView(timeField(seconds, "秒"), new LinearLayout.LayoutParams(0, -2, 1f));
        new AlertDialog.Builder(activity).setTitle("调整 · " + task.label)
                .setMessage(task.isPaused() ? "修改剩余时间（最长 24 小时），继续后才会倒计时。"
                        : "从现在开始重新倒计时（最长 24 小时）。")
                .setView(fields)
                .setNegativeButton("返回", null)
                .setPositiveButton("保存时间", (dialog, which) -> {
                    try {
                        int h = parseField(hours), m = parseField(minutes), sec = parseField(seconds);
                        if (h < 0 || h > 24 || m < 0 || m > 59 || sec < 0 || sec > 59
                                || (h == 0 && m == 0 && sec == 0)
                                || (h == 24 && (m != 0 || sec != 0))) {
                            toast("请输入 1 秒到 24 小时之间的时间");
                            return;
                        }
                        long duration = (h * 3600L + m * 60L + sec) * 1000L;
                        dispatchTaskChange(TimerService.ACTION_START, task.packageName, task.label, duration, task.backend);
                    } catch (NumberFormatException e) { toast("时间格式不正确"); }
                }).show();
    }

    private void confirmRemoveScheduledTask(ScheduledTask task) {
        new AlertDialog.Builder(activity).setTitle("删除这个定时？")
                .setMessage("只移除“" + task.label + "”的计划，不会停止它，也不影响其他应用任务。")
                .setNegativeButton("保留", null)
                .setPositiveButton("删除定时", (dialog, which) ->
                        dispatchTaskChange(TimerService.ACTION_CANCEL_TASK, task.packageName, null, 0L, null))
                .show();
    }

    private void dispatchTaskChange(String action, String packageName, String label, long duration, String backend) {
        Intent intent = new Intent(activity, TimerService.class).setAction(action);
        if (TimerService.ACTION_START.equals(action)) {
            ArrayList<String> packageNames = new ArrayList<>(); packageNames.add(packageName);
            ArrayList<String> appLabels = new ArrayList<>(); appLabels.add(label);
            intent.putStringArrayListExtra(TimerService.EXTRA_PACKAGES, packageNames)
                    .putStringArrayListExtra(TimerService.EXTRA_LABELS, appLabels)
                    .putExtra(TimerService.EXTRA_DURATION_MS, duration)
                    .putExtra(TimerService.EXTRA_BACKEND, backend);
        } else if (packageName != null) {
            intent.putExtra(TimerService.EXTRA_PACKAGE, packageName);
        }
        try {
            // Controls are sent from the visible page; cancelling must not require a new foreground notification.
            if (TimerService.ACTION_START.equals(action)) activity.startForegroundService(intent);
            else activity.startService(intent);
            handler.postDelayed(this::refresh, 250L);
        } catch (Exception e) { toast("操作失败：" + String.valueOf(e.getMessage())); }
    }

    private long readDuration() {
        try {
            int hours = parseField(hoursInput);
            int minutes = parseField(minutesInput);
            int seconds = parseField(secondsInput);
            if (hours < 0 || hours > 24 || minutes < 0 || minutes > 59 || seconds < 0 || seconds > 59
                    || (hours == 24 && (minutes != 0 || seconds != 0))) return -1L;
            return ((hours * 3600L) + (minutes * 60L) + seconds) * 1000L;
        } catch (NumberFormatException e) {
            return -1L;
        }
    }

    private int parseField(EditText field) {
        String value = field.getText().toString().trim();
        return value.isEmpty() ? 0 : Integer.parseInt(value);
    }

    void setStatus(String value, int color) {
        if (statusText != null) {
            statusText.setText(value);
            statusText.setTextColor(color);
        }
    }

    private String joinSetPreview(Set<String> values, int limit) {
        if (values == null || values.size() <= limit) return joinSet(values);
        StringBuilder builder = new StringBuilder();
        int count = 0;
        for (String value : values) {
            if (count >= limit) break;
            if (count++ > 0) builder.append("、");
            builder.append(value);
        }
        builder.append(" 等 ").append(values.size()).append(" 个");
        return builder.toString();
    }

    private String joinSet(Set<String> values) {
        if (values == null || values.isEmpty()) return "";
        StringBuilder builder = new StringBuilder();
        int count = 0;
        for (String value : values) {
            if (count++ > 0) builder.append("、");
            builder.append(value);
        }
        return builder.toString();
    }
}
