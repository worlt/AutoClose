/*
 * SPDX-License-Identifier: AGPL-3.0-only
 * Copyright (C) 2026 AutoClose contributors
 * See the repository LICENSE file for the complete license text.
 */

package com.autoclose.timer;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.Typeface;
import android.os.Build;
import android.text.Editable;
import android.text.InputType;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.ProgressBar;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Consumer;

/** Owns the launchable app catalog, search and draft selections. */
final class AppsPage extends PageViews {
    private final List<AppEntry> apps = new ArrayList<>();
    private final List<AppEntry> visibleApps = new ArrayList<>();
    private final Set<String> selectedPackageNames = new LinkedHashSet<>();
    private final ExecutorService appLoader = Executors.newSingleThreadExecutor();
    private ListView appList;
    private LinearLayout appLoadingView;
    private ProgressBar appLoadingProgress;
    private TextView appLoadingText;
    private Button appRefreshButton;
    private boolean appsLoaded;
    private boolean appLoadInProgress;
    private boolean appLoadFailed;
    private AppAdapter appAdapter;
    private EditText appSearchInput;
    private TextView appCountText;
    private TextView selectedSummaryText;
    private Button appDoneButton;
    private final LaunchableAppsRepository appRepository;
    private final Runnable showTasks;
    private final Consumer<List<AppEntry>> onSelection;

    AppsPage(Activity activity, Runnable showTasks, Consumer<List<AppEntry>> onSelection) {
        super(activity);
        appRepository = new LaunchableAppsRepository(activity);
        this.showTasks = showTasks;
        this.onSelection = onSelection;
    }

    void onSelected() {
        if (!appsLoaded && !appLoadInProgress) loadLaunchableApps();
        else filterApps();
    }

    void close() { appLoader.shutdownNow(); }

    void clearSelection() {
        selectedPackageNames.clear();
        if (appAdapter != null) appAdapter.notifyDataSetChanged();
        updateSelectionSummary();
    }

    View createView() {
        LinearLayout page = new LinearLayout(activity);
        page.setOrientation(LinearLayout.VERTICAL);
        page.setPadding(dp(18), dp(13), dp(18), dp(10));
        page.setBackgroundColor(BG);
        addPageHeader(page, "选择应用", "点击列表中的应用即可选择；最多可选 32 个。");

        LinearLayout appCard = card();
        appCard.setPadding(dp(13), dp(12), dp(13), dp(10));
        LinearLayout.LayoutParams appCardParams = new LinearLayout.LayoutParams(-1, 0, 1f);
        appCardParams.topMargin = dp(3);
        page.addView(appCard, appCardParams);

        LinearLayout searchRow = new LinearLayout(activity);
        searchRow.setGravity(Gravity.CENTER_VERTICAL);
        appCard.addView(searchRow, new LinearLayout.LayoutParams(-1, dp(46)));
        appSearchInput = new EditText(activity);
        appSearchInput.setSingleLine(true);
        appSearchInput.setTextSize(14);
        appSearchInput.setTextColor(TEXT);
        appSearchInput.setHintTextColor(MUTED);
        appSearchInput.setHint("搜索应用名称或包名");
        appSearchInput.setInputType(InputType.TYPE_CLASS_TEXT);
        appSearchInput.setPadding(dp(14), 0, dp(14), 0);
        appSearchInput.setBackground(roundRect(Color.rgb(22, 24, 48), dp(12)));
        searchRow.addView(appSearchInput, new LinearLayout.LayoutParams(0, -1, 1f));
        appRefreshButton = smallButton("刷新");
        LinearLayout.LayoutParams refreshParams = new LinearLayout.LayoutParams(dp(76), -1);
        refreshParams.leftMargin = dp(8);
        searchRow.addView(appRefreshButton, refreshParams);
        appRefreshButton.setOnClickListener(v -> loadLaunchableApps());

        LinearLayout selectionRow = new LinearLayout(activity);
        selectionRow.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams selectionParams = new LinearLayout.LayoutParams(-1, -2);
        selectionParams.topMargin = dp(8);
        appCard.addView(selectionRow, selectionParams);
        Button selectAll = smallButton("全选结果");
        Button clearAll = smallButton("清空");
        selectionRow.addView(selectAll, new LinearLayout.LayoutParams(0, dp(38), 1f));
        LinearLayout.LayoutParams clearParams = new LinearLayout.LayoutParams(dp(76), dp(38));
        clearParams.leftMargin = dp(8);
        selectionRow.addView(clearAll, clearParams);
        appCountText = text("已选 0/32", 11, MUTED);
        appCountText.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams countParams = new LinearLayout.LayoutParams(dp(96), dp(38));
        countParams.leftMargin = dp(4);
        selectionRow.addView(appCountText, countParams);

        selectedSummaryText = text("尚未选择应用", 11, MUTED);
        selectedSummaryText.setMaxLines(2);
        selectedSummaryText.setEllipsize(android.text.TextUtils.TruncateAt.END);
        LinearLayout.LayoutParams summaryParams = new LinearLayout.LayoutParams(-1, -2);
        summaryParams.topMargin = dp(6);
        summaryParams.bottomMargin = dp(3);
        appCard.addView(selectedSummaryText, summaryParams);
        selectedSummaryText.setOnClickListener(v -> showSelectedAppsDialog());

        FrameLayout appListFrame = new FrameLayout(activity);
        LinearLayout.LayoutParams listFrameParams = new LinearLayout.LayoutParams(-1, 0, 1f);
        listFrameParams.topMargin = dp(2);
        appCard.addView(appListFrame, listFrameParams);
        appList = new ListView(activity);
        appList.setChoiceMode(ListView.CHOICE_MODE_NONE);
        appList.setDividerHeight(dp(6));
        appList.setDivider(new android.graphics.drawable.ColorDrawable(Color.TRANSPARENT));
        appList.setBackgroundColor(Color.TRANSPARENT);
        appAdapter = new AppAdapter();
        appList.setAdapter(appAdapter);
        appListFrame.addView(appList, new FrameLayout.LayoutParams(-1, -1));

        appLoadingView = new LinearLayout(activity);
        appLoadingView.setOrientation(LinearLayout.VERTICAL);
        appLoadingView.setGravity(Gravity.CENTER);
        appLoadingView.setPadding(dp(18), dp(18), dp(18), dp(18));
        appLoadingProgress = new ProgressBar(activity);
        if (Build.VERSION.SDK_INT >= 21) {
            appLoadingProgress.setIndeterminateTintList(ColorStateList.valueOf(ACCENT));
        }
        appLoadingView.addView(appLoadingProgress, new LinearLayout.LayoutParams(dp(36), dp(36)));
        appLoadingText = text("进入此页后加载应用列表", 13, MUTED);
        appLoadingText.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams loadingTextParams = new LinearLayout.LayoutParams(-1, -2);
        loadingTextParams.topMargin = dp(12);
        appLoadingView.addView(appLoadingText, loadingTextParams);
        appListFrame.addView(appLoadingView, new FrameLayout.LayoutParams(-1, -1));
        appLoadingProgress.setVisibility(View.GONE);
        updateAppListState();

        appList.setOnItemClickListener((parent, view, position, id) -> {
            if (position < 0 || position >= visibleApps.size()) return;
            String packageName = visibleApps.get(position).packageName;
            if (selectedPackageNames.contains(packageName)) {
                selectedPackageNames.remove(packageName);
            } else if (selectedPackageNames.size() >= TimerService.MAX_TARGET_APPS) {
                toast("最多选择 " + TimerService.MAX_TARGET_APPS + " 个应用");
            } else {
                selectedPackageNames.add(packageName);
            }
            if (appAdapter != null) appAdapter.notifyDataSetChanged();
            updateSelectionSummary();
        });
        appSearchInput.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) { }
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) { filterApps(); }
            @Override public void afterTextChanged(Editable s) { }
        });
        selectAll.setOnClickListener(v -> {
            if (!appsLoaded) {
                toast("应用列表还在加载，请稍候");
                return;
            }
            int added = 0;
            for (AppEntry entry : visibleApps) {
                if (selectedPackageNames.contains(entry.packageName)) continue;
                if (selectedPackageNames.size() >= TimerService.MAX_TARGET_APPS) break;
                selectedPackageNames.add(entry.packageName);
                added++;
            }
            if (appAdapter != null) appAdapter.notifyDataSetChanged();
            updateSelectionSummary();
            if (selectedPackageNames.size() >= TimerService.MAX_TARGET_APPS) {
                toast("最多选择 " + TimerService.MAX_TARGET_APPS + " 个；本次新增 " + added + " 个");
            }
        });
        clearAll.setOnClickListener(v -> {
            selectedPackageNames.clear();
            if (appAdapter != null) appAdapter.notifyDataSetChanged();
            updateSelectionSummary();
        });

        appDoneButton = primaryButton("完成选择");
        LinearLayout.LayoutParams doneParams = new LinearLayout.LayoutParams(-1, dp(48));
        doneParams.topMargin = dp(10);
        page.addView(appDoneButton, doneParams);
        appDoneButton.setOnClickListener(v -> showTasks.run());
        filterApps();
        updateSelectionSummary();
        return page;
    }

    private void updateSelectionSummary() {
        List<AppEntry> selected = selectedApps();
        int count = selected.size();
        if (appCountText != null) appCountText.setText("已选 " + count + "/" + TimerService.MAX_TARGET_APPS);
        if (selectedSummaryText != null) {
            selectedSummaryText.setText(count == 0 ? "尚未选择应用" :
                    "将停止：" + selectionPreview(selected) + " · 点按查看全部");
            selectedSummaryText.setTextColor(count == 0 ? MUTED : Color.rgb(195, 188, 255));
        }
        if (appDoneButton != null) appDoneButton.setText("完成选择 · " + count + " 个");
        onSelection.accept(selected);
    }

    static String selectionPreview(List<AppEntry> entries) {
        StringBuilder preview = new StringBuilder();
        int shown = Math.min(3, entries.size());
        for (int i = 0; i < shown; i++) {
            if (i > 0) preview.append("、");
            preview.append(entries.get(i).label);
        }
        if (entries.size() > shown) preview.append(" 等 ").append(entries.size()).append(" 个");
        return preview.toString();
    }

    private void showSelectedAppsDialog() {
        List<AppEntry> selected = selectedApps();
        if (selected.isEmpty()) {
            toast("还没有选择应用");
            return;
        }
        String[] labels = new String[selected.size()];
        for (int i = 0; i < selected.size(); i++) labels[i] = "移除  ·  " + selected.get(i).label;
        new AlertDialog.Builder(activity)
                .setTitle("已选应用（点按移除）")
                .setItems(labels, (dialog, which) -> {
                    selectedPackageNames.remove(selected.get(which).packageName);
                    if (appAdapter != null) appAdapter.notifyDataSetChanged();
                    updateSelectionSummary();
                })
                .setNegativeButton("完成", null)
                .show();
    }

    private void filterApps() {
        if (appSearchInput == null || !appsLoaded) {
            updateAppListState();
            return;
        }
        String query = appSearchInput.getText().toString().trim().toLowerCase(Locale.ROOT);
        visibleApps.clear();
        for (AppEntry entry : apps) {
            if (query.isEmpty() || entry.label.toLowerCase(Locale.ROOT).contains(query)
                    || entry.packageName.toLowerCase(Locale.ROOT).contains(query)) {
                visibleApps.add(entry);
            }
        }
        if (appAdapter != null) appAdapter.notifyDataSetChanged();
        if (selectedSummaryText != null) updateSelectionSummary();
        updateAppListState();
    }

    private void updateAppListState() {
        if (appList == null || appLoadingView == null) return;
        if (appRefreshButton != null) {
            appRefreshButton.setEnabled(!appLoadInProgress);
            appRefreshButton.setAlpha(appLoadInProgress ? 0.6f : 1f);
            appRefreshButton.setText(appLoadInProgress ? "加载中" : "刷新");
        }
        if (appLoadInProgress) {
            appList.setVisibility(View.GONE);
            appLoadingView.setVisibility(View.VISIBLE);
            appLoadingProgress.setVisibility(View.VISIBLE);
            appLoadingText.setText("正在获取已安装应用…");
            return;
        }
        appLoadingProgress.setVisibility(View.GONE);
        if (!appsLoaded) {
            appList.setVisibility(View.GONE);
            appLoadingView.setVisibility(View.VISIBLE);
            appLoadingText.setText(appLoadFailed ? "加载失败，点击右上角“刷新”重试" : "进入此页后自动加载应用列表");
            return;
        }
        if (visibleApps.isEmpty()) {
            appList.setVisibility(View.GONE);
            appLoadingView.setVisibility(View.VISIBLE);
            String query = appSearchInput == null ? "" : appSearchInput.getText().toString().trim();
            appLoadingText.setText(apps.isEmpty() ? "没有找到可启动的应用" :
                    (query.isEmpty() ? "没有可显示的应用" : "没有匹配“" + query + "”的应用"));
            return;
        }
        appLoadingView.setVisibility(View.GONE);
        appList.setVisibility(View.VISIBLE);
    }

    private void loadLaunchableApps() {
        if (appLoadInProgress || appLoader.isShutdown()) return;
        appLoadInProgress = true;
        appLoadFailed = false;
        updateAppListState();
        appLoader.execute(() -> {
            List<AppEntry> loadedApps = new ArrayList<>();
            String error = null;
            try {
                loadedApps.addAll(appRepository.loadLaunchableApps());
            } catch (Throwable e) {
                error = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
            }
            final String loadError = error;
            final List<AppEntry> result = loadedApps;
            activity.runOnUiThread(() -> {
                if (activity.isFinishing() || activity.isDestroyed()) return;
                appLoadInProgress = false;
                if (loadError == null) {
                    apps.clear();
                    apps.addAll(result);
                    Set<String> availablePackages = new HashSet<>();
                    for (AppEntry entry : apps) availablePackages.add(entry.packageName);
                    selectedPackageNames.retainAll(availablePackages);
                    appsLoaded = true;
                    appLoadFailed = false;
                    filterApps();
                    updateSelectionSummary();
                } else {
                    appLoadFailed = !appsLoaded;
                    updateAppListState();
                    toast("应用列表加载失败：" + loadError);
                }
            });
        });
    }

    List<AppEntry> selectedApps() {
        List<AppEntry> selected = new ArrayList<>();
        for (AppEntry entry : apps) {
            if (selectedPackageNames.contains(entry.packageName)) selected.add(entry);
        }
        return selected;
    }

    private final class AppAdapter extends ArrayAdapter<AppEntry> {
        private final ColorStateList checkTint = new ColorStateList(
                new int[][]{new int[]{android.R.attr.state_checked}, new int[]{}},
                new int[]{Color.rgb(190, 177, 255), Color.rgb(119, 124, 158)});

        AppAdapter() { super(activity, 0, visibleApps); }

        @Override public View getView(int position, View convertView, ViewGroup parent) {
            RowHolder holder;
            LinearLayout row;
            if (convertView == null) {
                row = new LinearLayout(activity);
                row.setOrientation(LinearLayout.HORIZONTAL);
                row.setGravity(Gravity.CENTER_VERTICAL);
                row.setPadding(dp(10), dp(8), dp(10), dp(8));
                row.setMinimumHeight(dp(70));
                CheckBox checkBox = new CheckBox(activity);
                checkBox.setClickable(false);
                checkBox.setFocusable(false);
                checkBox.setFocusableInTouchMode(false);
                checkBox.setButtonTintList(checkTint);
                row.addView(checkBox, new LinearLayout.LayoutParams(dp(36), dp(48)));

                ImageView icon = new ImageView(activity);
                icon.setScaleType(ImageView.ScaleType.FIT_CENTER);
                LinearLayout.LayoutParams iconParams = new LinearLayout.LayoutParams(dp(38), dp(38));
                iconParams.leftMargin = dp(4);
                row.addView(icon, iconParams);

                LinearLayout labels = new LinearLayout(activity);
                labels.setOrientation(LinearLayout.VERTICAL);
                LinearLayout.LayoutParams labelsParams = new LinearLayout.LayoutParams(0, -2, 1f);
                labelsParams.leftMargin = dp(9);
                labelsParams.rightMargin = dp(5);
                row.addView(labels, labelsParams);
                TextView appName = text("", 14, TEXT);
                appName.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
                appName.setMaxLines(1);
                appName.setEllipsize(android.text.TextUtils.TruncateAt.END);
                labels.addView(appName);
                TextView packageName = text("", 10, MUTED);
                packageName.setMaxLines(1);
                packageName.setEllipsize(android.text.TextUtils.TruncateAt.END);
                LinearLayout.LayoutParams packageParams = new LinearLayout.LayoutParams(-1, -2);
                packageParams.topMargin = dp(3);
                labels.addView(packageName, packageParams);

                TextView selection = text("已选", 10, Color.rgb(216, 210, 255));
                selection.setGravity(Gravity.CENTER);
                selection.setPadding(dp(8), dp(5), dp(8), dp(5));
                row.addView(selection, new LinearLayout.LayoutParams(-2, -2));
                holder = new RowHolder(checkBox, icon, appName, packageName, selection);
                row.setTag(holder);
            } else {
                row = (LinearLayout) convertView;
                holder = (RowHolder) row.getTag();
            }

            AppEntry entry = getItem(position);
            if (entry == null) return row;
            boolean selected = selectedPackageNames.contains(entry.packageName);
            holder.checkBox.setChecked(selected);
            holder.icon.setImageDrawable(entry.icon == null ? activity.getDrawable(android.R.drawable.sym_def_app_icon) : entry.icon);
            holder.appName.setText(entry.label);
            holder.packageName.setText(entry.packageName);
            holder.selection.setVisibility(selected ? View.VISIBLE : View.INVISIBLE);
            holder.selection.setBackground(roundRect(Color.rgb(69, 60, 124), dp(9)));
            row.setBackground(roundStroke(selected ? Color.rgb(43, 39, 78) : Color.rgb(23, 25, 49),
                    dp(13), selected ? ACCENT : Color.rgb(48, 51, 81)));
            row.setContentDescription((selected ? "已选择，" : "未选择，") + entry.label + "，" + entry.packageName);
            return row;
        }
    }

    private static final class RowHolder {
        final CheckBox checkBox;
        final ImageView icon;
        final TextView appName;
        final TextView packageName;
        final TextView selection;
        RowHolder(CheckBox checkBox, ImageView icon, TextView appName, TextView packageName, TextView selection) {
            this.checkBox = checkBox;
            this.icon = icon;
            this.appName = appName;
            this.packageName = packageName;
            this.selection = selection;
        }
    }
}
