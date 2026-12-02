/*
 * SPDX-License-Identifier: AGPL-3.0-only
 * Copyright (C) 2026 AutoClose contributors
 * See the repository LICENSE file for the complete license text.
 */

package com.autoclose.timer;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.Typeface;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.View;
import android.view.WindowInsets;
import android.view.inputmethod.InputMethodManager;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.viewpager2.widget.ViewPager2;

import com.autoclose.timer.data.schedule.TimerStateStore;
import com.autoclose.timer.domain.schedule.SchedulePolicy;

import java.util.ArrayList;
import java.util.List;

/** Composition root: creates pages and routes their actions through Android lifecycle callbacks. */
public final class MainActivity extends Activity {
    static final String ACTION_SHOW_TASKS = "com.autoclose.timer.SHOW_TASKS";
    private static final int TAB_TASKS = 0;
    private static final int TAB_APPS = 1;
    private static final int TAB_SETTINGS = 2;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private ViewPager2 pagePager;
    private int selectedTab = TAB_TASKS;
    private final List<LinearLayout> tabItems = new ArrayList<>();
    private final List<ImageView> tabIcons = new ArrayList<>();
    private final List<TextView> tabLabels = new ArrayList<>();
    private PageViews views;
    private TasksPage tasksPage;
    private AppsPage appsPage;
    private SettingsPage settingsPage;
    private StartPermissions permissions;
    private TimerStateStore stateStore;
    private boolean checkedSavedSchedule;

    private final Runnable refreshRunnable = new Runnable() {
        @Override public void run() {
            tasksPage.refresh();
            permissions.refreshShizukuStatus();
            handler.postDelayed(this, 1500L);
        }
    };

    @Override protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        views = new PageViews(this);
        stateStore = new TimerStateStore(this);
        appsPage = new AppsPage(this, () -> showTab(TAB_TASKS), selection -> tasksPage.setSelection(selection));
        tasksPage = new TasksPage(this, stateStore, () -> showTab(TAB_APPS),
                () -> showTab(TAB_SETTINGS), this::requestStart);
        settingsPage = new SettingsPage(this, tasksPage::setModeSummary,
                name -> tasksPage.setStatus("已选择 " + name + "，请检查连接状态。", PageViews.MUTED),
                backend -> permissions.checkBackend(backend, true), () -> permissions.refreshShizukuStatus());
        permissions = new StartPermissions(this, new StartPermissions.Listener() {
            @Override public void onBackendStatus(String backend, String message, int color) {
                settingsPage.setBackendStatus(backend, message, color);
            }

            @Override public void onStatus(String message, int color) { tasksPage.setStatus(message, color); }
            @Override public void onBackendReady(PendingSchedule schedule) { confirmAndStart(schedule); }
        });
        getWindow().setStatusBarColor(PageViews.BG);
        getWindow().setNavigationBarColor(PageViews.BG);
        getWindow().getDecorView().setSystemUiVisibility(0);
        buildUi();
        BackgroundRunGuide.showOnce(this);
    }

    @Override protected void onResume() {
        super.onResume();
        settingsPage.onResume();
        restoreSavedScheduleOnce();
        openTasksFromNotification();
        handler.removeCallbacks(refreshRunnable);
        handler.post(refreshRunnable);
    }

    @Override protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
    }

    private void openTasksFromNotification() {
        Intent intent = getIntent();
        if (intent == null || !ACTION_SHOW_TASKS.equals(intent.getAction())) return;
        intent.setAction(null);
        pagePager.setCurrentItem(TAB_TASKS, false);
        showTab(TAB_TASKS);
        tasksPage.openTaskList();
    }

    private void restoreSavedScheduleOnce() {
        if (checkedSavedSchedule) return;
        checkedSavedSchedule = true;
        if (!stateStore.isRunning()) return;
        try {
            startForegroundService(new Intent(this, TimerService.class).setAction(TimerService.ACTION_RESTORE));
        } catch (IllegalStateException | SecurityException e) {
            views.toast("无法恢复后台定时，请打开本应用的系统设置并检查后台运行限制。");
        }
    }

    @Override protected void onPause() {
        handler.removeCallbacks(refreshRunnable);
        super.onPause();
    }

    @Override protected void onDestroy() {
        handler.removeCallbacksAndMessages(null);
        permissions.close();
        tasksPage.close();
        appsPage.close();
        settingsPage.close();
        super.onDestroy();
    }

    @Override public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        this.permissions.onNotificationResult(requestCode, grantResults);
    }

    private void requestStart(long duration) {
        List<AppEntry> selected = appsPage.selectedApps();
        if (selected.isEmpty()) {
            views.toast("请先至少选择一个应用");
            return;
        }
        if (duration < 1000L) {
            views.toast("请输入大于 0 秒的时间");
            return;
        }
        if (duration > SchedulePolicy.MAX_DURATION_MS) {
            views.toast("最长只能设置 24 小时");
            return;
        }
        permissions.requestStart(new PendingSchedule(selected, duration, settingsPage.selectedBackend()));
    }

    private void buildUi() {
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(PageViews.BG);
        root.setOnApplyWindowInsetsListener((view, insets) -> {
            int top;
            int bottom;
            if (Build.VERSION.SDK_INT >= 30) {
                android.graphics.Insets bars = insets.getInsets(
                        WindowInsets.Type.statusBars() | WindowInsets.Type.navigationBars()
                                | WindowInsets.Type.displayCutout());
                top = bars.top;
                bottom = bars.bottom;
            } else {
                top = insets.getSystemWindowInsetTop();
                bottom = insets.getSystemWindowInsetBottom();
            }
            view.setPadding(0, top, 0, bottom);
            return insets;
        });

        pagePager = new ViewPager2(this);
        pagePager.setOrientation(ViewPager2.ORIENTATION_HORIZONTAL);
        List<StaticPageAdapter.PageFactory> pages = new ArrayList<>();
        pages.add(tasksPage::createView);
        pages.add(appsPage::createView);
        pages.add(settingsPage::createView);
        pagePager.setAdapter(new StaticPageAdapter(pages));
        pagePager.setOffscreenPageLimit(pages.size() - 1);
        pagePager.registerOnPageChangeCallback(new ViewPager2.OnPageChangeCallback() {
            @Override public void onPageSelected(int position) {
                showTab(position);
            }
        });
        LinearLayout.LayoutParams pageParams = new LinearLayout.LayoutParams(-1, 0, 1f);
        root.addView(pagePager, pageParams);

        root.addView(buildBottomNavigation(), new LinearLayout.LayoutParams(-1, views.dp(76)));
        setContentView(root);
        root.requestApplyInsets();
        showTab(TAB_TASKS);
    }

    private LinearLayout buildBottomNavigation() {
        LinearLayout navigation = new LinearLayout(this);
        navigation.setGravity(Gravity.CENTER);
        navigation.setPadding(views.dp(10), views.dp(6), views.dp(10), views.dp(7));
        navigation.setBackground(views.roundStroke(Color.rgb(21, 23, 45), views.dp(18), Color.rgb(42, 44, 70)));
        navigation.setElevation(views.dp(8));
        addTab(navigation, "任务", android.R.drawable.ic_lock_idle_alarm, TAB_TASKS);
        addTab(navigation, "应用", android.R.drawable.ic_menu_view, TAB_APPS);
        addTab(navigation, "设置", android.R.drawable.ic_menu_manage, TAB_SETTINGS);
        return navigation;
    }

    private void addTab(LinearLayout navigation, String title, int iconRes, int tab) {
        LinearLayout item = new LinearLayout(this);
        item.setOrientation(LinearLayout.VERTICAL);
        item.setGravity(Gravity.CENTER);
        item.setPadding(views.dp(8), views.dp(5), views.dp(8), views.dp(3));
        item.setBackground(views.roundRect(Color.TRANSPARENT, views.dp(14)));
        item.setClickable(true);
        item.setFocusable(true);
        item.setContentDescription("切换到" + title + "页面");

        ImageView icon = new ImageView(this);
        try {
            icon.setImageResource(iconRes);
        } catch (Exception e) {
            icon.setImageDrawable(null);
        }
        icon.setImageTintList(ColorStateList.valueOf(PageViews.MUTED));
        item.addView(icon, new LinearLayout.LayoutParams(views.dp(22), views.dp(22)));
        TextView label = views.text(title, 11, PageViews.MUTED);
        label.setGravity(Gravity.CENTER);
        label.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        LinearLayout.LayoutParams labelParams = new LinearLayout.LayoutParams(-1, -2);
        labelParams.topMargin = views.dp(2);
        item.addView(label, labelParams);
        item.setOnClickListener(v -> showTab(tab));

        navigation.addView(item, new LinearLayout.LayoutParams(0, -1, 1f));
        tabItems.add(item);
        tabIcons.add(icon);
        tabLabels.add(label);
    }

    private void showTab(int tab) {
        if (pagePager != null && pagePager.getCurrentItem() != tab) {
            pagePager.setCurrentItem(tab, true);
            return;
        }
        boolean tabChanged = selectedTab != tab;
        selectedTab = tab;
        for (int i = 0; i < tabItems.size(); i++) {
            boolean selected = i == tab;
            tabItems.get(i).setBackground(views.roundRect(selected ? Color.rgb(47, 44, 82) : Color.TRANSPARENT, views.dp(14)));
            tabIcons.get(i).setImageTintList(ColorStateList.valueOf(selected ? Color.rgb(203, 195, 255) : PageViews.MUTED));
            tabLabels.get(i).setTextColor(selected ? Color.rgb(218, 213, 255) : PageViews.MUTED);
            tabItems.get(i).setSelected(selected);
        }
        if (tabChanged) {
            View focusedView = getCurrentFocus();
            if (focusedView != null) {
                focusedView.clearFocus();
                InputMethodManager keyboard = (InputMethodManager) getSystemService(INPUT_METHOD_SERVICE);
                if (keyboard != null) keyboard.hideSoftInputFromWindow(focusedView.getWindowToken(), 0);
            }
        }
        if (tab == TAB_APPS) appsPage.onSelected();
    }

    private void confirmAndStart(PendingSchedule schedule) {
        StringBuilder names = new StringBuilder();
        for (int i = 0; i < schedule.labels.size(); i++) {
            if (i > 0) names.append("、");
            names.append(schedule.labels.get(i));
        }
        String message = "为所选 " + schedule.packages.size() + " 个应用分别安排定时：\n" + names
                + "\n\n每个应用初始均为 " + views.formatDuration(schedule.durationMs)
                + " 后停止；添加后可在任务列表中单独调整或移除。强停可能导致未保存内容丢失。";
        new AlertDialog.Builder(this)
                .setTitle("添加独立定时")
                .setMessage(message)
                .setNegativeButton("返回修改", (dialog, which) -> { })
                .setPositiveButton("添加定时", (dialog, which) -> startSchedule(schedule))
                .show();
    }

    private void startSchedule(PendingSchedule schedule) {
        Intent intent = new Intent(this, TimerService.class)
                .setAction(TimerService.ACTION_START)
                .putStringArrayListExtra(TimerService.EXTRA_PACKAGES, schedule.packages)
                .putStringArrayListExtra(TimerService.EXTRA_LABELS, schedule.labels)
                .putExtra(TimerService.EXTRA_DURATION_MS, schedule.durationMs)
                .putExtra(TimerService.EXTRA_BACKEND, schedule.backend);
        try {
            if (Build.VERSION.SDK_INT >= 26) startForegroundService(intent);
            else startService(intent);
            appsPage.clearSelection();
            tasksPage.refresh();
            tasksPage.setStatus("独立定时已添加；可在上方任务列表分别调整。", PageViews.GREEN);
        } catch (Exception e) {
            tasksPage.setStatus("无法启动倒计时：" + String.valueOf(e.getMessage()), Color.rgb(255, 166, 130));
            views.toast("启动失败，请确认通知权限已允许");
        }
    }

}
