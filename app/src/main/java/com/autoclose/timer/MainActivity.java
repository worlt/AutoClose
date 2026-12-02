package com.autoclose.timer;

import android.Manifest;
import android.app.Activity;
import android.app.AlarmManager;
import android.app.AlertDialog;
import android.content.ComponentName;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.text.Editable;
import android.text.InputType;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowInsets;
import android.view.inputmethod.InputMethodManager;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ImageView;
import android.widget.ListView;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import androidx.viewpager2.widget.ViewPager2;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.HashMap;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.io.BufferedReader;
import java.io.File;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;

import rikka.shizuku.Shizuku;

import com.autoclose.timer.update.ApkUpdateInstaller;
import com.autoclose.timer.update.GitHubReleaseClient;

public final class MainActivity extends Activity {
    private static final int REQUEST_SHIZUKU = 701;
    private static final int REQUEST_NOTIFICATIONS = 702;
    private static final int TAB_TASKS = 0;
    private static final int TAB_APPS = 1;
    private static final int TAB_SETTINGS = 2;
    private static final String SHIZUKU_MANAGER = "moe.shizuku.privileged.api";
    private static final int BG = Color.rgb(16, 17, 38);
    private static final int CARD = Color.rgb(27, 29, 57);
    private static final int TEXT = Color.rgb(245, 246, 255);
    private static final int MUTED = Color.rgb(163, 167, 194);
    private static final int ACCENT = Color.rgb(109, 94, 247);
    private static final int GREEN = Color.rgb(92, 214, 164);

    private final List<AppEntry> apps = new ArrayList<>();
    private final List<AppEntry> visibleApps = new ArrayList<>();
    private final Set<String> selectedPackageNames = new LinkedHashSet<>();
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final ExecutorService checker = Executors.newSingleThreadExecutor();
    private final ExecutorService appLoader = Executors.newSingleThreadExecutor();
    private final ExecutorService updateWorker = Executors.newSingleThreadExecutor();
    private Button updateCheckButton;
    private TextView updateStatusText;
    private File pendingUpdateApk;
    private boolean updateInProgress;
    private ViewPager2 pagePager;
    private int selectedTab = TAB_TASKS;
    private final List<LinearLayout> tabItems = new ArrayList<>();
    private final List<ImageView> tabIcons = new ArrayList<>();
    private final List<TextView> tabLabels = new ArrayList<>();
    private final Runnable refreshRunnable = new Runnable() {
        @Override public void run() {
            refreshScheduleState();
            refreshShizukuStatus();
            handler.postDelayed(this, 1500L);
        }
    };

    private ListView appList;
    private FrameLayout appListFrame;
    private LinearLayout appLoadingView;
    private ProgressBar appLoadingProgress;
    private TextView appLoadingText;
    private Button appRefreshButton;
    private boolean appsLoaded;
    private boolean appLoadInProgress;
    private boolean appLoadFailed;
    private AppAdapter appAdapter;
    private LaunchableAppsRepository appRepository;
    private EditText appSearchInput;
    private TextView appCountText;
    private TextView selectedSummaryText;
    private TextView taskSummaryText;
    private TextView taskModeText;
    private Button appDoneButton;
    private LinearLayout shizukuModeCard;
    private LinearLayout rootModeCard;
    private TextView shizukuStatusText;
    private TextView rootStatusText;
    private TextView selectedModeText;
    private TextView shizukuSelectionText;
    private TextView rootSelectionText;
    private String selectedBackend = TimerService.BACKEND_SHIZUKU;
    private boolean rootCheckInProgress;
    private EditText hoursInput;
    private EditText minutesInput;
    private EditText secondsInput;
    private TextView statusText;
    private TextView countdownText;
    private TextView resultText;
    private LinearLayout scheduledTasksList;
    private TextView scheduledTasksEmpty;
    private String renderedTaskSignature = "";
    private final Map<String, TextView> taskCountdownViews = new HashMap<>();
    private Button startButton;
    private Button cancelButton;
    private PendingSchedule pendingSchedule;
    private boolean awaitingExactAlarmPermission;

    private final Shizuku.OnRequestPermissionResultListener permissionListener = (requestCode, grantResult) -> {
        if (requestCode != REQUEST_SHIZUKU) return;
        runOnUiThread(() -> {
            refreshShizukuStatus();
            if (grantResult == PackageManager.PERMISSION_GRANTED) {
                setStatus("Shizuku 已授权，可以开始定时。", GREEN);
                if (pendingSchedule != null && TimerService.BACKEND_SHIZUKU.equals(pendingSchedule.backend)) {
                    confirmAndStart(pendingSchedule);
                }
            } else {
                pendingSchedule = null;
                setStatus("未获得 Shizuku 权限。", Color.rgb(255, 166, 130));
                toast("需要授予 Shizuku 权限后才能执行强停");
            }
        });
    };

    @Override protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        getWindow().setStatusBarColor(BG);
        getWindow().setNavigationBarColor(BG);
        getWindow().getDecorView().setSystemUiVisibility(0);
        Shizuku.addRequestPermissionResultListener(permissionListener);
        appRepository = new LaunchableAppsRepository(getApplicationContext());
        buildUi();
        refreshScheduleState();
    }

    @Override protected void onResume() {
        super.onResume();
        if (pendingUpdateApk != null && ApkUpdateInstaller.canRequestInstallPermission(this)) {
            File readyApk = pendingUpdateApk;
            pendingUpdateApk = null;
            installDownloadedUpdate(readyApk);
        }
        if (awaitingExactAlarmPermission) {
            awaitingExactAlarmPermission = false;
            PendingSchedule schedule = pendingSchedule;
            pendingSchedule = null;
            if (canScheduleExactAlarms()) {
                if (schedule != null) startSchedule(schedule);
            } else {
                setStatus("未授予闹钟和提醒权限，定时任务没有启动。", Color.rgb(255, 166, 130));
                toast("需要允许闹钟和提醒权限，才能在后台准时执行");
            }
        }
        refreshShizukuStatus();
        refreshScheduleState();
        handler.removeCallbacks(refreshRunnable);
        handler.post(refreshRunnable);
    }

    @Override protected void onPause() {
        handler.removeCallbacks(refreshRunnable);
        super.onPause();
    }

    @Override protected void onDestroy() {
        Shizuku.removeRequestPermissionResultListener(permissionListener);
        checker.shutdownNow();
        appLoader.shutdownNow();
        updateWorker.shutdownNow();
        super.onDestroy();
    }

    private void buildUi() {
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(BG);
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
        pages.add(this::buildTasksPage);
        pages.add(this::buildAppsPage);
        pages.add(this::buildSettingsPage);
        pagePager.setAdapter(new StaticPageAdapter(pages));
        pagePager.setOffscreenPageLimit(pages.size() - 1);
        pagePager.registerOnPageChangeCallback(new ViewPager2.OnPageChangeCallback() {
            @Override public void onPageSelected(int position) {
                showTab(position);
            }
        });
        LinearLayout.LayoutParams pageParams = new LinearLayout.LayoutParams(-1, 0, 1f);
        root.addView(pagePager, pageParams);

        root.addView(buildBottomNavigation(), new LinearLayout.LayoutParams(-1, dp(76)));
        setContentView(root);
        root.requestApplyInsets();
        updateBackendCards();
        updateTaskModeSummary();
        refreshShizukuStatus();
        updateSelectionSummary();
        showTab(TAB_TASKS);
    }

    private View buildTasksPage() {
        LinearLayout page = new LinearLayout(this);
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
        cancelButton = dangerButton("取消当前定时");
        LinearLayout.LayoutParams cancelParams = new LinearLayout.LayoutParams(-1, dp(44));
        cancelParams.topMargin = dp(12);
        stateCard.addView(cancelButton, cancelParams);
        cancelButton.setOnClickListener(v -> confirmCancel());
        content.addView(stateCard);
        taskModeText = text("", 12, MUTED);
        LinearLayout.LayoutParams taskModeParams = new LinearLayout.LayoutParams(-1, -2);
        taskModeParams.topMargin = dp(8);
        taskModeParams.leftMargin = dp(4);
        content.addView(taskModeText, taskModeParams);
        taskModeText.setOnClickListener(v -> showTab(TAB_SETTINGS));

        addSectionTitle(content, "应用独立定时");
        TextView taskListHint = text("每个应用可以使用不同的停止时间；点“调整”可单独修改。", 11, MUTED);
        LinearLayout.LayoutParams taskListHintParams = new LinearLayout.LayoutParams(-1, -2);
        taskListHintParams.bottomMargin = dp(8);
        content.addView(taskListHint, taskListHintParams);
        scheduledTasksList = new LinearLayout(this);
        scheduledTasksList.setOrientation(LinearLayout.VERTICAL);
        content.addView(scheduledTasksList, new LinearLayout.LayoutParams(-1, -2));
        scheduledTasksEmpty = text("还没有应用定时。先选择应用并添加。", 12, MUTED);
        scheduledTasksEmpty.setPadding(dp(4), dp(5), dp(4), dp(5));
        content.addView(scheduledTasksEmpty, new LinearLayout.LayoutParams(-1, -2));

        addSectionTitle(content, "新建定时");
        LinearLayout setupCard = card();
        LinearLayout appRow = new LinearLayout(this);
        appRow.setGravity(Gravity.CENTER_VERTICAL);
        TextView appTitle = text("停止哪些应用", 15, TEXT);
        appTitle.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        appRow.addView(appTitle, new LinearLayout.LayoutParams(0, -2, 1f));
        Button chooseApps = smallButton("去选择  ›");
        chooseApps.setTextColor(Color.rgb(205, 199, 255));
        chooseApps.setBackground(roundRect(Color.rgb(48, 44, 83), dp(12)));
        appRow.addView(chooseApps, new LinearLayout.LayoutParams(-2, dp(38)));
        chooseApps.setOnClickListener(v -> showTab(TAB_APPS));
        setupCard.addView(appRow);
        taskSummaryText = text("尚未选择应用", 12, MUTED);
        LinearLayout.LayoutParams taskSummaryParams = new LinearLayout.LayoutParams(-1, -2);
        taskSummaryParams.topMargin = dp(7);
        setupCard.addView(taskSummaryText, taskSummaryParams);
        taskSummaryText.setOnClickListener(v -> showTab(TAB_APPS));

        TextView durationTitle = text("停止时间", 15, TEXT);
        durationTitle.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        LinearLayout.LayoutParams durationTitleParams = new LinearLayout.LayoutParams(-1, -2);
        durationTitleParams.topMargin = dp(18);
        setupCard.addView(durationTitle, durationTitleParams);
        TextView durationHint = text("倒计时最长 24 小时", 11, MUTED);
        LinearLayout.LayoutParams durationHintParams = new LinearLayout.LayoutParams(-1, -2);
        durationHintParams.topMargin = dp(4);
        setupCard.addView(durationHint, durationHintParams);

        LinearLayout timeRow = new LinearLayout(this);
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

        LinearLayout presets = new LinearLayout(this);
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

        page.addView(scrollPage(content), new LinearLayout.LayoutParams(-1, 0, 1f));
        startButton = primaryButton("确认并开始定时");
        LinearLayout.LayoutParams startParams = new LinearLayout.LayoutParams(-1, dp(52));
        startParams.leftMargin = dp(18);
        startParams.rightMargin = dp(18);
        startParams.topMargin = dp(7);
        startParams.bottomMargin = dp(7);
        page.addView(startButton, startParams);
        startButton.setOnClickListener(v -> requestStart());
        return page;
    }

    private View buildAppsPage() {
        LinearLayout page = new LinearLayout(this);
        page.setOrientation(LinearLayout.VERTICAL);
        page.setPadding(dp(18), dp(13), dp(18), dp(10));
        page.setBackgroundColor(BG);
        addPageHeader(page, "选择应用", "点击列表中的应用即可选择；最多可选 32 个。");

        LinearLayout appCard = card();
        appCard.setPadding(dp(13), dp(12), dp(13), dp(10));
        LinearLayout.LayoutParams appCardParams = new LinearLayout.LayoutParams(-1, 0, 1f);
        appCardParams.topMargin = dp(3);
        page.addView(appCard, appCardParams);

        LinearLayout searchRow = new LinearLayout(this);
        searchRow.setGravity(Gravity.CENTER_VERTICAL);
        appCard.addView(searchRow, new LinearLayout.LayoutParams(-1, dp(46)));
        appSearchInput = new EditText(this);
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

        LinearLayout selectionRow = new LinearLayout(this);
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

        appListFrame = new FrameLayout(this);
        LinearLayout.LayoutParams listFrameParams = new LinearLayout.LayoutParams(-1, 0, 1f);
        listFrameParams.topMargin = dp(2);
        appCard.addView(appListFrame, listFrameParams);
        appList = new ListView(this);
        appList.setChoiceMode(ListView.CHOICE_MODE_NONE);
        appList.setDividerHeight(dp(6));
        appList.setDivider(new android.graphics.drawable.ColorDrawable(Color.TRANSPARENT));
        appList.setBackgroundColor(Color.TRANSPARENT);
        appAdapter = new AppAdapter();
        appList.setAdapter(appAdapter);
        appListFrame.addView(appList, new FrameLayout.LayoutParams(-1, -1));

        appLoadingView = new LinearLayout(this);
        appLoadingView.setOrientation(LinearLayout.VERTICAL);
        appLoadingView.setGravity(Gravity.CENTER);
        appLoadingView.setPadding(dp(18), dp(18), dp(18), dp(18));
        appLoadingProgress = new ProgressBar(this);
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
        appDoneButton.setOnClickListener(v -> showTab(TAB_TASKS));
        return page;
    }

    private View buildSettingsPage() {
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
        checkButton.setOnClickListener(v -> checkSelectedBackend(true));
        TextView rootHint = text("Root 授权时建议选择“永久允许”；Shizuku 需要保持服务运行。", 11, MUTED);
        LinearLayout.LayoutParams rootHintParams = new LinearLayout.LayoutParams(-1, -2);
        rootHintParams.topMargin = dp(8);
        permissionCard.addView(rootHint, rootHintParams);
        content.addView(permissionCard);

        addSectionTitle(content, "后台运行");
        LinearLayout backgroundCard = card();
        TextView backgroundHint = text("如果切换到其他应用后任务暂停，请在系统的本应用设置中，把电池或后台运行设为“无限制”。不同品牌的菜单名称可能不同。", 12, MUTED);
        backgroundCard.addView(backgroundHint);
        Button appSettingsButton = smallButton("打开本应用的系统设置");
        appSettingsButton.setTextColor(Color.rgb(205, 199, 255));
        appSettingsButton.setBackground(roundStroke(Color.rgb(47, 45, 91), dp(12), ACCENT));
        LinearLayout.LayoutParams appSettingsParams = new LinearLayout.LayoutParams(-1, dp(44));
        appSettingsParams.topMargin = dp(11);
        backgroundCard.addView(appSettingsButton, appSettingsParams);
        appSettingsButton.setOnClickListener(v -> {
            try {
                startActivity(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                        Uri.parse("package:" + getPackageName())));
            } catch (Exception e) {
                toast("无法打开系统应用设置");
            }
        });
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
                    if (isFinishing() || isDestroyed()) return;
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
                    if (isFinishing() || isDestroyed()) return;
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
        new AlertDialog.Builder(this)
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
                File directory = getExternalFilesDir(android.os.Environment.DIRECTORY_DOWNLOADS);
                if (directory == null) directory = getFilesDir();
                File apk = new File(directory, "autoclose-update.apk");
                File downloaded = GitHubReleaseClient.downloadApk(release, apk, (done, total) -> {
                    int percent = total <= 0 ? 0 : (int) Math.min(100, done * 100L / total);
                    handler.post(() -> {
                        if (!isFinishing() && !isDestroyed()) {
                            updateStatusText.setText("正在下载更新… " + percent + "%");
                        }
                    });
                });
                ApkUpdateInstaller.validateUpdate(this, downloaded, BuildConfig.VERSION_CODE, release.tagName);
                handler.post(() -> {
                    if (isFinishing() || isDestroyed()) return;
                    setUpdateBusy(false, "下载完成，安装包校验通过。");
                    if (!ApkUpdateInstaller.canRequestInstallPermission(this)) {
                        pendingUpdateApk = downloaded;
                        promptUnknownSourcesPermission();
                    } else {
                        installDownloadedUpdate(downloaded);
                    }
                });
            } catch (Exception e) {
                String reason = e.getMessage() == null ? "下载或校验失败。" : e.getMessage();
                handler.post(() -> {
                    if (!isFinishing() && !isDestroyed()) setUpdateBusy(false, "更新失败：" + reason);
                });
            }
        });
    }

    private void promptUnknownSourcesPermission() {
        new AlertDialog.Builder(this)
                .setTitle("允许安装应用更新")
                .setMessage("Android 需要你允许“定时停止”安装自己下载的更新。只需在系统设置中开启本应用的允许安装未知应用，然后返回这里即可继续。")
                .setNegativeButton("稍后", (dialog, which) -> updateStatusText.setText("更新已下载。开启安装权限后返回本应用即可继续安装。"))
                .setPositiveButton("前往系统设置", (dialog, which) -> {
                    try {
                        Intent intent = new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                                Uri.parse("package:" + getPackageName()));
                        startActivity(intent);
                    } catch (Exception e) {
                        pendingUpdateApk = null;
                        updateStatusText.setText("无法打开安装权限设置，请在系统设置中允许本应用安装未知应用后重试。");
                    }
                })
                .show();
    }

    private void installDownloadedUpdate(File apk) {
        if (apk == null || updateInProgress) return;
        if (!ApkUpdateInstaller.canRequestInstallPermission(this)) {
            pendingUpdateApk = apk;
            promptUnknownSourcesPermission();
            return;
        }
        setUpdateBusy(true, "正在交给 Android 安装程序…");
        updateWorker.execute(() -> {
            try {
                ApkUpdateInstaller.validateUpdate(this, apk, BuildConfig.VERSION_CODE);
                ApkUpdateInstaller.install(this, apk);
                handler.post(() -> {
                    if (!isFinishing() && !isDestroyed()) setUpdateBusy(false, "已打开 Android 系统安装确认页面。");
                });
            } catch (Exception e) {
                String reason = e.getMessage() == null ? "无法启动安装程序。" : e.getMessage();
                handler.post(() -> {
                    if (!isFinishing() && !isDestroyed()) setUpdateBusy(false, "安装失败：" + reason);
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

    private LinearLayout pageContent() {
        LinearLayout content = new LinearLayout(this);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setPadding(dp(18), dp(14), dp(18), dp(24));
        return content;
    }

    private void addPageHeader(LinearLayout parent, String title, String subtitle) {
        TextView eyebrow = text("AUTOCLOSE  /  ANDROID", 10, MUTED);
        eyebrow.setLetterSpacing(0.12f);
        parent.addView(eyebrow);
        TextView heading = text(title, 25, TEXT);
        heading.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        LinearLayout.LayoutParams headingParams = new LinearLayout.LayoutParams(-1, -2);
        headingParams.topMargin = dp(5);
        parent.addView(heading, headingParams);
        TextView description = text(subtitle, 12, MUTED);
        description.setMaxLines(2);
        LinearLayout.LayoutParams descriptionParams = new LinearLayout.LayoutParams(-1, -2);
        descriptionParams.topMargin = dp(4);
        descriptionParams.bottomMargin = dp(9);
        parent.addView(description, descriptionParams);
    }

    private ScrollView scrollPage(LinearLayout content) {
        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        scroll.setBackgroundColor(BG);
        scroll.setClipToPadding(false);
        scroll.addView(content);
        return scroll;
    }

    private LinearLayout buildBottomNavigation() {
        LinearLayout navigation = new LinearLayout(this);
        navigation.setGravity(Gravity.CENTER);
        navigation.setPadding(dp(10), dp(6), dp(10), dp(7));
        navigation.setBackground(roundStroke(Color.rgb(21, 23, 45), dp(18), Color.rgb(42, 44, 70)));
        navigation.setElevation(dp(8));
        addTab(navigation, "任务", android.R.drawable.ic_lock_idle_alarm, TAB_TASKS);
        addTab(navigation, "应用", android.R.drawable.ic_menu_view, TAB_APPS);
        addTab(navigation, "设置", android.R.drawable.ic_menu_manage, TAB_SETTINGS);
        return navigation;
    }

    private void addTab(LinearLayout navigation, String title, int iconRes, int tab) {
        LinearLayout item = new LinearLayout(this);
        item.setOrientation(LinearLayout.VERTICAL);
        item.setGravity(Gravity.CENTER);
        item.setPadding(dp(8), dp(5), dp(8), dp(3));
        item.setBackground(roundRect(Color.TRANSPARENT, dp(14)));
        item.setClickable(true);
        item.setFocusable(true);
        item.setContentDescription("切换到" + title + "页面");

        ImageView icon = new ImageView(this);
        try {
            icon.setImageResource(iconRes);
        } catch (Exception e) {
            icon.setImageDrawable(null);
        }
        icon.setImageTintList(ColorStateList.valueOf(MUTED));
        item.addView(icon, new LinearLayout.LayoutParams(dp(22), dp(22)));
        TextView label = text(title, 11, MUTED);
        label.setGravity(Gravity.CENTER);
        label.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        LinearLayout.LayoutParams labelParams = new LinearLayout.LayoutParams(-1, -2);
        labelParams.topMargin = dp(2);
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
            tabItems.get(i).setBackground(roundRect(selected ? Color.rgb(47, 44, 82) : Color.TRANSPARENT, dp(14)));
            tabIcons.get(i).setImageTintList(ColorStateList.valueOf(selected ? Color.rgb(203, 195, 255) : MUTED));
            tabLabels.get(i).setTextColor(selected ? Color.rgb(218, 213, 255) : MUTED);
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
        if (tab == TAB_APPS) {
            if (!appsLoaded && !appLoadInProgress) loadLaunchableApps();
            else {
                filterApps();
                updateAppListState();
            }
        }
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

    private void updateTaskModeSummary() {
        boolean useRoot = TimerService.BACKEND_ROOT.equals(selectedBackend);
        String mode = useRoot ? "Root" : "Shizuku";
        String permissionStatus = useRoot
                ? (rootStatusText == null ? "未检查" : rootStatusText.getText().toString().replace("● ", ""))
                : (shizukuStatusText == null ? "检查中" : shizukuStatusText.getText().toString().replace("● ", ""));
        if (selectedModeText != null) selectedModeText.setText("当前执行方式：" + mode + " · 已选中");
        if (taskModeText != null) taskModeText.setText("执行方式：" + mode + " · " + permissionStatus + "　›");
    }

    private LinearLayout createBackendCard(String title, String subtitle, boolean root) {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.HORIZONTAL);
        box.setGravity(Gravity.CENTER_VERTICAL);
        box.setPadding(dp(12), dp(11), dp(12), dp(11));
        box.setBackground(roundStroke(CARD, dp(14), Color.rgb(57, 59, 91)));

        TextView glyph = text(root ? "R" : "S", 15, root ? Color.rgb(255, 198, 117) : Color.rgb(180, 169, 255));
        glyph.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        glyph.setGravity(Gravity.CENTER);
        glyph.setBackground(roundRect(root ? Color.rgb(67, 48, 45) : Color.rgb(49, 45, 88), dp(12)));
        box.addView(glyph, new LinearLayout.LayoutParams(dp(40), dp(40)));

        LinearLayout labels = new LinearLayout(this);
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

        LinearLayout state = new LinearLayout(this);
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
        box.setOnClickListener(v -> selectBackend(root ? TimerService.BACKEND_ROOT : TimerService.BACKEND_SHIZUKU));
        return box;
    }

    private void selectBackend(String backend) {
        selectedBackend = backend;
        updateBackendCards();
        String name = TimerService.BACKEND_ROOT.equals(backend) ? "Root" : "Shizuku";
        updateTaskModeSummary();
        setStatus("已选择 " + name + "，请检查连接状态。", MUTED);
    }

    private void updateBackendCards() {
        if (shizukuModeCard == null || rootModeCard == null) return;
        boolean useRoot = TimerService.BACKEND_ROOT.equals(selectedBackend);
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

    private void setBackendStatus(TextView view, String value, int color) {
        if (view == null) return;
        view.setText(value);
        view.setTextColor(color);
        boolean useRoot = TimerService.BACKEND_ROOT.equals(selectedBackend);
        if (view == rootStatusText && rootModeCard != null) {
            rootModeCard.setContentDescription("Root，" + value + "，" + (useRoot ? "当前已选" : "点按选择") + "；点击切换");
        } else if (view == shizukuStatusText && shizukuModeCard != null) {
            shizukuModeCard.setContentDescription("Shizuku，" + value + "，" + (useRoot ? "点按选择" : "当前已选") + "；点击切换");
        }
        updateTaskModeSummary();
    }

    private void refreshShizukuStatus() {
        if (shizukuStatusText == null) return;
        try {
            if (!Shizuku.pingBinder()) {
                setBackendStatus(shizukuStatusText, "● 未运行", Color.rgb(255, 178, 123));
                return;
            }
            if (Shizuku.checkSelfPermission() != PackageManager.PERMISSION_GRANTED) {
                setBackendStatus(shizukuStatusText, "● 已连接 · 待授权", Color.rgb(255, 204, 116));
                return;
            }
            int uid = Shizuku.getUid();
            String identity = uid == 0 ? "Root" : uid == 2000 ? "ADB Shell" : "UID " + uid;
            setBackendStatus(shizukuStatusText, "● 已授权 · " + identity, GREEN);
        } catch (Throwable e) {
            setBackendStatus(shizukuStatusText, "● 状态读取失败", Color.rgb(255, 150, 150));
        }
    }

    private void updateSelectionSummary() {
        if (appCountText == null || selectedSummaryText == null) return;
        appCountText.setText("已选 " + selectedPackageNames.size() + "/" + TimerService.MAX_TARGET_APPS);
        if (selectedPackageNames.isEmpty()) {
            selectedSummaryText.setText("尚未选择应用");
            selectedSummaryText.setTextColor(MUTED);
            if (taskSummaryText != null) {
                taskSummaryText.setText("尚未选择应用 · 点此选择");
                taskSummaryText.setTextColor(MUTED);
            }
        } else {
            List<String> labels = new ArrayList<>();
            for (AppEntry entry : apps) {
                if (selectedPackageNames.contains(entry.packageName)) labels.add(entry.label);
            }
            StringBuilder preview = new StringBuilder("将停止：");
            int shown = Math.min(3, labels.size());
            for (int i = 0; i < shown; i++) {
                if (i > 0) preview.append("、");
                preview.append(labels.get(i));
            }
            if (labels.size() > shown) preview.append(" 等 ").append(labels.size()).append(" 个");
            preview.append(" · 点按查看全部");
            selectedSummaryText.setText(preview.toString());
            selectedSummaryText.setTextColor(Color.rgb(195, 188, 255));
            if (taskSummaryText != null) {
                StringBuilder taskPreview = new StringBuilder();
                int taskShown = Math.min(3, labels.size());
                for (int i = 0; i < taskShown; i++) {
                    if (i > 0) taskPreview.append("、");
                    taskPreview.append(labels.get(i));
                }
                if (labels.size() > taskShown) taskPreview.append(" 等 ").append(labels.size()).append(" 个");
                taskSummaryText.setText(taskPreview.toString());
                taskSummaryText.setTextColor(Color.rgb(195, 188, 255));
            }
        }
        if (appDoneButton != null) appDoneButton.setText("完成选择 · " + selectedPackageNames.size() + " 个");
        if (startButton != null) {
            boolean enabled = !selectedPackageNames.isEmpty();
            startButton.setEnabled(enabled);
            startButton.setAlpha(enabled ? 1f : 0.55f);
            startButton.setText(enabled ? "添加所选应用的独立定时" : "先选择要停止的应用");
        }
    }

    private void showSelectedAppsDialog() {
        List<AppEntry> selected = selectedApps();
        if (selected.isEmpty()) {
            toast("还没有选择应用");
            return;
        }
        String[] labels = new String[selected.size()];
        for (int i = 0; i < selected.size(); i++) labels[i] = "移除  ·  " + selected.get(i).label;
        new AlertDialog.Builder(this)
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
        if (appCountText != null) appCountText.setText("已选 " + selectedPackageNames.size() + "/" + TimerService.MAX_TARGET_APPS);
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
            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed()) return;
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
                    renderedTaskSignature = "";
                    refreshScheduleState();
                } else {
                    appLoadFailed = !appsLoaded;
                    updateAppListState();
                    toast("应用列表加载失败：" + loadError);
                }
            });
        });
    }

    private void requestStart() {
        List<AppEntry> selected = selectedApps();
        if (selected.isEmpty()) {
            toast("请先至少选择一个应用");
            return;
        }
        long duration = readDuration();
        if (duration < 1000L) {
            toast("请输入大于 0 秒的时间");
            return;
        }
        if (duration > 24L * 60L * 60L * 1000L) {
            toast("最长只能设置 24 小时");
            return;
        }
        ArrayList<String> packages = new ArrayList<>();
        ArrayList<String> labels = new ArrayList<>();
        for (AppEntry entry : selected) {
            packages.add(entry.packageName);
            labels.add(entry.label);
        }
        pendingSchedule = new PendingSchedule(packages, labels, duration, selectedBackend);

        if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)
                != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, REQUEST_NOTIFICATIONS);
            return;
        }
        checkSelectedBackend(false);
    }

    private void checkSelectedBackend(boolean showFeedback) {
        boolean rootMode = TimerService.BACKEND_ROOT.equals(selectedBackend);
        if (rootMode) {
            if (rootCheckInProgress) return;
            rootCheckInProgress = true;
            setBackendStatus(rootStatusText, "● 正在检查授权…", Color.rgb(255, 204, 116));
            setStatus("正在向 Root 管理器请求授权…", MUTED);
            checker.execute(() -> {
                String result = testRoot();
                runOnUiThread(() -> {
                    rootCheckInProgress = false;
                    if (result == null) {
                        setBackendStatus(rootStatusText, "● 已验证 · UID 0", GREEN);
                        setStatus("Root 权限已验证（UID 0），可以执行强停。", GREEN);
                        if (pendingSchedule != null && TimerService.BACKEND_ROOT.equals(pendingSchedule.backend)) {
                            confirmAndStart(pendingSchedule);
                        }
                    } else {
                        setBackendStatus(rootStatusText, "● 不可用 · " + result, Color.rgb(255, 150, 150));
                        setStatus("Root 未就绪：" + result, Color.rgb(255, 166, 130));
                        if (showFeedback) showRootHelp(result);
                        pendingSchedule = null;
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
            setStatus("Shizuku 服务未启动。", Color.rgb(255, 190, 130));
            if (pendingSchedule != null && TimerService.BACKEND_SHIZUKU.equals(pendingSchedule.backend)) {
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
                setStatus("Shizuku 已连接并授权。", GREEN);
                if (pendingSchedule != null && TimerService.BACKEND_SHIZUKU.equals(pendingSchedule.backend)) {
                    confirmAndStart(pendingSchedule);
                }
            } else {
                setStatus("Shizuku 已连接，正在等待本应用授权。", MUTED);
                if (pendingSchedule == null && !showFeedback) return;
                Shizuku.requestPermission(REQUEST_SHIZUKU);
            }
        } catch (Throwable e) {
            refreshShizukuStatus();
            setStatus("Shizuku 检查失败：" + String.valueOf(e.getMessage()), Color.rgb(255, 166, 130));
            pendingSchedule = null;
        }
    }

    private String testRoot() {
        Process process = null;
        try {
            process = new ProcessBuilder("su", "-c", "id -u").redirectErrorStream(true).start();
            if (!process.waitFor(7, TimeUnit.SECONDS)) {
                process.destroyForcibly();
                return "授权检查超时";
            }
            String uid;
            try (BufferedReader reader = new BufferedReader(
                    new InputStreamReader(process.getInputStream(), StandardCharsets.UTF_8))) {
                uid = reader.readLine();
            }
            if (process.exitValue() != 0) return "未批准 Root 请求（退出码 " + process.exitValue() + ")";
            if (!StopCommands.isRootUidOutput(uid)) return "su 未返回 Root 身份";
            return null;
        } catch (Exception e) {
            if (process != null) process.destroyForcibly();
            return "未检测到可用的 Root 管理器";
        }
    }

    private void confirmAndStart(PendingSchedule schedule) {
        pendingSchedule = null;
        StringBuilder names = new StringBuilder();
        for (int i = 0; i < schedule.labels.size(); i++) {
            if (i > 0) names.append("、");
            names.append(schedule.labels.get(i));
        }
        String message = "为所选 " + schedule.packages.size() + " 个应用分别安排定时：\n" + names
                + "\n\n每个应用初始均为 " + formatDuration(schedule.durationMs)
                + " 后停止；添加后可在任务列表中单独调整或移除。强停可能导致未保存内容丢失。";
        new AlertDialog.Builder(this)
                .setTitle("添加独立定时")
                .setMessage(message)
                .setNegativeButton("返回修改", (dialog, which) -> { })
                .setPositiveButton("添加定时", (dialog, which) -> startSchedule(schedule))
                .show();
    }

    private void startSchedule(PendingSchedule schedule) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && !canScheduleExactAlarms()) {
            requestExactAlarmPermission(schedule);
            return;
        }
        Intent intent = new Intent(this, TimerService.class)
                .setAction(TimerService.ACTION_START)
                .putStringArrayListExtra(TimerService.EXTRA_PACKAGES, schedule.packages)
                .putStringArrayListExtra(TimerService.EXTRA_LABELS, schedule.labels)
                .putExtra(TimerService.EXTRA_DURATION_MS, schedule.durationMs)
                .putExtra(TimerService.EXTRA_BACKEND, schedule.backend);
        try {
            if (Build.VERSION.SDK_INT >= 26) startForegroundService(intent);
            else startService(intent);
            selectedPackageNames.clear();
            if (appAdapter != null) appAdapter.notifyDataSetChanged();
            updateSelectionSummary();
            refreshScheduleState();
            setStatus("独立定时已添加；可在上方任务列表分别调整。", GREEN);
        } catch (Exception e) {
            setStatus("无法启动倒计时：" + String.valueOf(e.getMessage()), Color.rgb(255, 166, 130));
            toast("启动失败，请确认通知权限已允许");
        }
    }

    private boolean canScheduleExactAlarms() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return true;
        AlarmManager alarmManager = getSystemService(AlarmManager.class);
        return alarmManager != null && alarmManager.canScheduleExactAlarms();
    }

    private void requestExactAlarmPermission(PendingSchedule schedule) {
        pendingSchedule = schedule;
        new AlertDialog.Builder(this)
                .setTitle("需要允许后台准时执行")
                .setMessage("Android 需要“闹钟和提醒”权限，才能在你切换到游戏、视频或其他应用后，于设定时间唤醒停止任务。未授权前不会启动倒计时。")
                .setNegativeButton("暂不", (dialog, which) -> {
                    pendingSchedule = null;
                    setStatus("定时未启动。", MUTED);
                })
                .setPositiveButton("前往设置", (dialog, which) -> {
                    awaitingExactAlarmPermission = true;
                    try {
                        Intent intent = new Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM,
                                Uri.parse("package:" + getPackageName()));
                        startActivity(intent);
                    } catch (Exception e) {
                        awaitingExactAlarmPermission = false;
                        pendingSchedule = null;
                        setStatus("无法打开闹钟权限设置：" + String.valueOf(e.getMessage()), Color.rgb(255, 166, 130));
                        toast("请到系统设置中手动允许本应用的闹钟和提醒权限");
                    }
                })
                .setCancelable(false)
                .show();
    }

    private void confirmCancel() {
        if (!getSharedPreferences("autoclose_state", MODE_PRIVATE).getBoolean("running", false)) {
            toast("当前没有进行中的定时");
            return;
        }
        new AlertDialog.Builder(this)
                .setTitle("取消定时？")
                .setMessage("这会移除所有尚未到时的定时，不会停止应用。")
                .setNegativeButton("继续计时", null)
                .setPositiveButton("取消定时", (dialog, which) -> {
                    Intent intent = new Intent(this, TimerService.class).setAction(TimerService.ACTION_CANCEL);
                    if (Build.VERSION.SDK_INT >= 26) startForegroundService(intent); else startService(intent);
                }).show();
    }

    private void refreshScheduleState() {
        if (scheduledTasksList == null) return;
        android.content.SharedPreferences prefs = getSharedPreferences("autoclose_state", MODE_PRIVATE);
        List<ScheduledTask> tasks = ScheduledTask.load(prefs);
        int boot;
        try { boot = Settings.Global.getInt(getContentResolver(), Settings.Global.BOOT_COUNT, -1); }
        catch (Exception e) { boot = -1; }
        final int currentBoot = boot;
        tasks.removeIf(task -> task.bootCount != currentBoot);
        scheduledTasksEmpty.setVisibility(tasks.isEmpty() ? View.VISIBLE : View.GONE);
        long now = android.os.SystemClock.elapsedRealtime();
        boolean running = prefs.getBoolean("running", false);
        String phase = prefs.getString("phase", "");
        int progress = prefs.getInt("progress", 0);
        String current = prefs.getString("current_label", "");
        StringBuilder signatureBuilder = new StringBuilder().append(running).append('|')
                .append(phase).append('|').append(progress).append('|').append(current);
        for (ScheduledTask task : tasks) {
            signatureBuilder.append('|').append(task.packageName).append(':').append(task.label)
                    .append(':').append(task.endElapsed).append(':').append(task.backend)
                    .append(':').append(task.endElapsed <= now);
        }
        String signature = signatureBuilder.toString();
        if (!signature.equals(renderedTaskSignature)) {
            scheduledTasksList.removeAllViews();
            taskCountdownViews.clear();
            for (ScheduledTask task : tasks) {
                scheduledTasksList.addView(buildScheduledTaskCard(task, now, running, phase, progress, current));
            }
            renderedTaskSignature = signature;
        }
        for (ScheduledTask task : tasks) {
            TextView countdown = taskCountdownViews.get(task.packageName);
            if (countdown != null) countdown.setText(taskCountdownText(task, now, running, current));
        }
        Set<String> legacyTargets = prefs.getStringSet("packages", new HashSet<>());
        boolean legacyRunning = running && tasks.isEmpty() && !legacyTargets.isEmpty();
        if (legacyRunning) {
            countdownText.setText("正在迁移旧版定时…");
            setStatus("旧版任务仍在执行，完成后可使用独立任务。", GREEN);
            resultText.setText(joinSetPreview(legacyTargets, 5));
        } else if (!tasks.isEmpty()) {
            long nearest = Long.MAX_VALUE;
            for (ScheduledTask task : tasks) nearest = Math.min(nearest, task.endElapsed);
            long remain = Math.max(0L, nearest - now);
            countdownText.setText(running ? "正在管理 " + tasks.size() + " 个应用定时"
                    : "待停止 " + tasks.size() + " 个应用");
            setStatus(remain > 0 ? "最近一项将在 " + formatDuration(remain) + " 后执行。" : "到时任务正在等待执行。", GREEN);
            StringBuilder names = new StringBuilder();
            for (ScheduledTask task : tasks) {
                if (names.length() > 0) names.append("、");
                names.append(task.label);
                if (names.length() > 120) { names.append("…"); break; }
            }
            resultText.setText("已安排：" + names);
        } else {
            countdownText.setText("还没有进行中的定时");
            String last = prefs.getString("last_result", "");
            resultText.setText(last == null ? "" : last);
            if (last != null && !last.isEmpty()) setStatus("最近任务已结束，查看下方执行结果。", MUTED);
            else setStatus("先选择应用、设置时间，再添加独立定时。", MUTED);
        }
        cancelButton.setEnabled(!tasks.isEmpty() || legacyRunning);
        cancelButton.setText("取消全部定时");
        updateSelectionSummary();
    }

    private View buildScheduledTaskCard(ScheduledTask task, long now, boolean running,
                                        String phase, int progress, String current) {
        LinearLayout card = card();
        card.setPadding(dp(13), dp(11), dp(13), dp(11));
        LinearLayout top = new LinearLayout(this);
        top.setGravity(Gravity.CENTER_VERTICAL);
        ImageView icon = new ImageView(this);
        icon.setScaleType(ImageView.ScaleType.FIT_CENTER);
        Drawable drawable = null;
        for (AppEntry app : apps) if (task.packageName.equals(app.packageName)) { drawable = app.icon; break; }
        icon.setImageDrawable(drawable == null ? getDrawable(android.R.drawable.sym_def_app_icon) : drawable);
        top.addView(icon, new LinearLayout.LayoutParams(dp(36), dp(36)));
        LinearLayout labels = new LinearLayout(this);
        labels.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams labelsParams = new LinearLayout.LayoutParams(0, -2, 1f);
        labelsParams.leftMargin = dp(10);
        top.addView(labels, labelsParams);
        TextView title = text(task.label, 14, TEXT);
        title.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        labels.addView(title);
        String mode = TimerService.BACKEND_ROOT.equals(task.backend) ? "Root" : "Shizuku";
        TextView detail = text(mode + "  ·  " + task.packageName, 10, MUTED);
        detail.setMaxLines(1);
        detail.setEllipsize(android.text.TextUtils.TruncateAt.MIDDLE);
        labels.addView(detail);
        card.addView(top);

        boolean isExecuting = running && task.endElapsed <= now;
        TextView remain = text(taskCountdownText(task, now, running, current), 18,
                isExecuting ? Color.rgb(255, 196, 123) : Color.rgb(204, 198, 255));
        remain.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        taskCountdownViews.put(task.packageName, remain);
        LinearLayout.LayoutParams remainParams = new LinearLayout.LayoutParams(-1, -2);
        remainParams.topMargin = dp(8);
        card.addView(remain, remainParams);

        LinearLayout actions = new LinearLayout(this);
        actions.setGravity(Gravity.END | Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams actionParams = new LinearLayout.LayoutParams(-1, -2);
        actionParams.topMargin = dp(7);
        Button edit = smallButton("调整时间");
        Button remove = smallButton("移除");
        remove.setTextColor(Color.rgb(255, 158, 166));
        edit.setEnabled(!isExecuting);
        remove.setEnabled(!isExecuting);
        LinearLayout.LayoutParams editParams = new LinearLayout.LayoutParams(0, dp(40), 1f);
        actions.addView(edit, editParams);
        LinearLayout.LayoutParams removeParams = new LinearLayout.LayoutParams(0, dp(40), 1f);
        removeParams.leftMargin = dp(8);
        actions.addView(remove, removeParams);
        card.addView(actions, actionParams);
        edit.setOnClickListener(v -> editScheduledTask(task));
        remove.setOnClickListener(v -> confirmRemoveScheduledTask(task));
        LinearLayout.LayoutParams outer = new LinearLayout.LayoutParams(-1, -2);
        outer.bottomMargin = dp(8);
        card.setLayoutParams(outer);
        return card;
    }

    private String taskCountdownText(ScheduledTask task, long now, boolean running, String current) {
        if (running && task.endElapsed <= now) {
            return task.label.equals(current) ? "正在停止…" : "已到时间，等待执行";
        }
        return "剩余  " + formatDuration(task.endElapsed - now);
    }

    private void editScheduledTask(ScheduledTask task) {
        LinearLayout fields = new LinearLayout(this);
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
        new AlertDialog.Builder(this).setTitle("调整 · " + task.label)
                .setMessage("从现在开始重新倒计时（最长 24 小时）。")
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
        new AlertDialog.Builder(this).setTitle("移除这个定时？")
                .setMessage("只移除“" + task.label + "”的计划，不会停止它，也不影响其他应用任务。")
                .setNegativeButton("保留", null)
                .setPositiveButton("移除", (dialog, which) ->
                        dispatchTaskChange(TimerService.ACTION_CANCEL_TASK, task.packageName, null, 0L, null))
                .show();
    }

    private void dispatchTaskChange(String action, String packageName, String label, long duration, String backend) {
        Intent intent = new Intent(this, TimerService.class).setAction(action);
        if (TimerService.ACTION_START.equals(action)) {
            ArrayList<String> packageNames = new ArrayList<>(); packageNames.add(packageName);
            ArrayList<String> appLabels = new ArrayList<>(); appLabels.add(label);
            intent.putStringArrayListExtra(TimerService.EXTRA_PACKAGES, packageNames)
                    .putStringArrayListExtra(TimerService.EXTRA_LABELS, appLabels)
                    .putExtra(TimerService.EXTRA_DURATION_MS, duration)
                    .putExtra(TimerService.EXTRA_BACKEND, backend);
        } else intent.putExtra(TimerService.EXTRA_PACKAGE, packageName);
        try {
            if (Build.VERSION.SDK_INT >= 26) startForegroundService(intent); else startService(intent);
            handler.postDelayed(this::refreshScheduleState, 250L);
        } catch (Exception e) { toast("操作失败：" + String.valueOf(e.getMessage())); }
    }

    private List<AppEntry> selectedApps() {
        List<AppEntry> selected = new ArrayList<>();
        for (AppEntry entry : apps) {
            if (selectedPackageNames.contains(entry.packageName)) selected.add(entry);
        }
        return selected;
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

    private void showShizukuNotReady(PendingSchedule pending) {
        String message = "Shizuku 模式需要先安装 Shizuku 并启动服务。Android 11 及以上通常可以在手机设置中开启无线调试后，用 Shizuku 的配对/启动流程授权。\n\n启动后回到本应用，重新点“检查 / 授权当前模式”。";
        new AlertDialog.Builder(this)
                .setTitle("先启动 Shizuku")
                .setMessage(message)
                .setNegativeButton("稍后", (dialog, which) -> pendingSchedule = null)
                .setPositiveButton("打开 Shizuku", (dialog, which) -> {
                    pendingSchedule = pending;
                    Intent launch = getPackageManager().getLaunchIntentForPackage(SHIZUKU_MANAGER);
                    if (launch != null) startActivity(launch);
                    else {
                        try { startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse("https://shizuku.rikka.app/"))); }
                        catch (Exception ignored) { toast("请先安装 Shizuku"); }
                    }
                }).show();
    }

    private void showRootHelp(String error) {
        new AlertDialog.Builder(this)
                .setTitle("Root 模式暂不可用")
                .setMessage(error + "\n\n设备必须已经 Root，并安装了 Magisk、KernelSU 等 Root 管理器。未 Root 的手机请选择 Shizuku。")
                .setPositiveButton("知道了", null)
                .show();
    }

    private void showHelp() {
        new AlertDialog.Builder(this)
                .setTitle("准备权限")
                .setMessage("Shizuku（未 Root 手机推荐）：\n1. 安装并启动 Shizuku；按页面提示完成无线调试配对和启动。\n2. 回到这里，看 Shizuku 一栏是否显示“已授权”，并确认身份是 ADB Shell 或 Root。\n3. 手机重启后，通常要重新启动 Shizuku。\n\nRoot：\n1. 手机必须已经 Root，并安装 Magisk、KernelSU 等 Root 管理器。\n2. 选择 Root，点“检查 / 授权所选方式”，在 Root 管理器中允许本应用；到点自动执行需要选择记住/永久允许。\n\n选好应用与时间后，点“确认并开始定时”。任务运行中会显示倒计时；完成后可以在此处查看每个应用的执行结果。强停可能导致未保存内容丢失，但不会阻止你以后手动打开应用。")
                .setPositiveButton("知道了", null)
                .show();
    }

    @Override public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode == REQUEST_NOTIFICATIONS) {
            if (grantResults.length > 0 && grantResults[0] == PackageManager.PERMISSION_GRANTED) {
                if (pendingSchedule != null) checkSelectedBackend(false);
            } else {
                pendingSchedule = null;
                toast("需要通知权限才能显示可靠的倒计时状态");
            }
        }
    }

    private LinearLayout card() {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(15), dp(14), dp(15), dp(14));
        box.setBackground(roundRect(CARD, dp(16)));
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(-1, -2);
        params.topMargin = dp(7);
        // Caller adds the card to its section; this gives cards a small, consistent gap.
        return box;
    }

    private void addSectionTitle(LinearLayout parent, String value) {
        TextView label = text(value, 15, TEXT);
        label.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(-1, -2);
        params.topMargin = dp(20);
        params.bottomMargin = dp(3);
        parent.addView(label, params);
    }

    private LinearLayout timeField(EditText input, String label) {
        LinearLayout column = new LinearLayout(this);
        column.setOrientation(LinearLayout.VERTICAL);
        input.setGravity(Gravity.CENTER);
        input.setTextColor(TEXT);
        input.setTextSize(24);
        input.setSingleLine(true);
        input.setPadding(dp(8), dp(9), dp(8), dp(9));
        input.setBackground(roundRect(Color.rgb(22, 24, 48), dp(12)));
        column.addView(input, new LinearLayout.LayoutParams(-1, dp(54)));
        TextView caption = text(label, 11, MUTED);
        caption.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams captionParams = new LinearLayout.LayoutParams(-1, -2);
        captionParams.topMargin = dp(5);
        column.addView(caption, captionParams);
        return column;
    }

    private EditText timeInput(String initial) {
        EditText input = new EditText(this);
        input.setInputType(InputType.TYPE_CLASS_NUMBER);
        input.setText(initial);
        input.setSelectAllOnFocus(true);
        return input;
    }

    private void addColon(LinearLayout row) {
        TextView colon = text(":", 24, MUTED);
        colon.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(dp(20), dp(48));
        row.addView(colon, params);
    }

    private TextView text(String value, int size, int color) {
        TextView view = new TextView(this);
        view.setText(value);
        view.setTextSize(size);
        view.setTextColor(color);
        view.setGravity(Gravity.CENTER_VERTICAL);
        return view;
    }

    private Button primaryButton(String value) {
        Button button = new Button(this);
        button.setText(value);
        button.setTextColor(Color.WHITE);
        button.setTextSize(16);
        button.setAllCaps(false);
        button.setBackground(roundRect(ACCENT, dp(16)));
        return button;
    }

    private Button primaryOutlineButton(String value) {
        Button button = smallButton(value);
        button.setTextColor(Color.rgb(197, 190, 255));
        button.setBackground(roundStroke(Color.rgb(47, 45, 91), dp(12), ACCENT));
        return button;
    }

    private Button dangerButton(String value) {
        Button button = smallButton(value);
        button.setTextColor(Color.rgb(255, 170, 170));
        button.setBackground(roundStroke(Color.rgb(55, 31, 48), dp(14), Color.rgb(150, 69, 95)));
        return button;
    }

    private Button smallButton(String value) {
        Button button = new Button(this);
        button.setText(value);
        button.setTextColor(TEXT);
        button.setTextSize(13);
        button.setAllCaps(false);
        button.setMinHeight(0);
        button.setMinimumHeight(0);
        button.setPadding(dp(12), 0, dp(12), 0);
        button.setBackground(roundRect(Color.rgb(42, 44, 76), dp(11)));
        return button;
    }

    private GradientDrawable roundRect(int color, int radius) {
        GradientDrawable drawable = new GradientDrawable();
        drawable.setColor(color);
        drawable.setCornerRadius(radius);
        return drawable;
    }

    private GradientDrawable roundStroke(int color, int radius, int stroke) {
        GradientDrawable drawable = roundRect(color, radius);
        drawable.setStroke(dp(1), stroke);
        return drawable;
    }

    private void setStatus(String value, int color) {
        if (statusText != null) {
            statusText.setText(value);
            statusText.setTextColor(color);
        }
    }

    private void toast(String value) { Toast.makeText(this, value, Toast.LENGTH_LONG).show(); }
    private int dp(float value) { return (int) (value * getResources().getDisplayMetrics().density + 0.5f); }

    private String formatDuration(long millis) {
        long seconds = Math.max(0L, millis / 1000L);
        return String.format(Locale.getDefault(), "%02d:%02d:%02d", seconds / 3600,
                (seconds % 3600) / 60, seconds % 60);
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

    private final class AppAdapter extends ArrayAdapter<AppEntry> {
        private final ColorStateList checkTint = new ColorStateList(
                new int[][]{new int[]{android.R.attr.state_checked}, new int[]{}},
                new int[]{Color.rgb(190, 177, 255), Color.rgb(119, 124, 158)});

        AppAdapter() { super(MainActivity.this, 0, visibleApps); }

        @Override public View getView(int position, View convertView, ViewGroup parent) {
            RowHolder holder;
            LinearLayout row;
            if (convertView == null) {
                row = new LinearLayout(MainActivity.this);
                row.setOrientation(LinearLayout.HORIZONTAL);
                row.setGravity(Gravity.CENTER_VERTICAL);
                row.setPadding(dp(10), dp(8), dp(10), dp(8));
                row.setMinimumHeight(dp(70));
                CheckBox checkBox = new CheckBox(MainActivity.this);
                checkBox.setClickable(false);
                checkBox.setFocusable(false);
                checkBox.setFocusableInTouchMode(false);
                checkBox.setButtonTintList(checkTint);
                row.addView(checkBox, new LinearLayout.LayoutParams(dp(36), dp(48)));

                ImageView icon = new ImageView(MainActivity.this);
                icon.setScaleType(ImageView.ScaleType.FIT_CENTER);
                LinearLayout.LayoutParams iconParams = new LinearLayout.LayoutParams(dp(38), dp(38));
                iconParams.leftMargin = dp(4);
                row.addView(icon, iconParams);

                LinearLayout labels = new LinearLayout(MainActivity.this);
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
            holder.icon.setImageDrawable(entry.icon == null ? getDrawable(android.R.drawable.sym_def_app_icon) : entry.icon);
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

    private static final class PendingSchedule {
        final ArrayList<String> packages;
        final ArrayList<String> labels;
        final long durationMs;
        final String backend;
        PendingSchedule(ArrayList<String> packages, ArrayList<String> labels, long durationMs, String backend) {
            this.packages = packages;
            this.labels = labels;
            this.durationMs = durationMs;
            this.backend = backend;
        }
    }
}
