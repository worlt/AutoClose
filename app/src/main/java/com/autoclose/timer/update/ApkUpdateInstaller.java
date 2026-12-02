/*
 * SPDX-License-Identifier: AGPL-3.0-only
 * Copyright (C) 2026 AutoClose contributors
 * See the repository LICENSE file for the complete license text.
 */

package com.autoclose.timer.update;

import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageInfo;
import android.content.pm.PackageInstaller;
import android.content.pm.PackageManager;
import android.content.pm.Signature;
import android.os.Build;

import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.util.Arrays;

/** Validates a downloaded update and hands installation to Android's user-confirmed installer. */
public final class ApkUpdateInstaller {
    private ApkUpdateInstaller() { }

    public static boolean canRequestInstallPermission(Context context) {
        return Build.VERSION.SDK_INT < 26 || context.getPackageManager().canRequestPackageInstalls();
    }

    public static void validateUpdate(Context context, File apk, long currentVersionCode) throws IOException {
        validateUpdate(context, apk, currentVersionCode, null);
    }

    public static void validateUpdate(Context context, File apk, long currentVersionCode,
                                      String expectedVersionName) throws IOException {
        if (apk == null || !apk.isFile() || apk.length() == 0) throw new IOException("更新 APK 不存在或为空。");
        PackageManager packageManager = context.getPackageManager();
        int flags = signingFlags();
        PackageInfo archive = packageManager.getPackageArchiveInfo(apk.getAbsolutePath(), flags);
        if (archive == null) throw new IOException("下载的文件不是有效的 Android APK。");
        if (!context.getPackageName().equals(archive.packageName)) {
            throw new IOException("APK 包名与当前应用不一致，已拒绝安装。");
        }
        long downloadedVersion = versionCode(archive);
        if (downloadedVersion <= currentVersionCode) {
            throw new IOException("APK 版本号没有高于当前版本，已拒绝安装。");
        }
        if (expectedVersionName != null && !normalizeVersion(expectedVersionName)
                .equals(normalizeVersion(archive.versionName))) {
            throw new IOException("APK 版本名称与 GitHub Release 标签不一致，已拒绝安装。");
        }
        try {
            PackageInfo installed = packageManager.getPackageInfo(context.getPackageName(), flags);
            if (!hasCompatibleSigner(installed, archive)) {
                throw new IOException("APK 签名与当前安装版本不一致，已拒绝安装。");
            }
        } catch (PackageManager.NameNotFoundException e) {
            throw new IOException("无法确认当前应用签名，已拒绝安装。");
        }
    }

    public static void install(Context context, File apk) throws IOException {
        PackageInstaller installer = context.getPackageManager().getPackageInstaller();
        PackageInstaller.SessionParams params = new PackageInstaller.SessionParams(
                PackageInstaller.SessionParams.MODE_FULL_INSTALL);
        params.setAppPackageName(context.getPackageName());
        if (Build.VERSION.SDK_INT >= 31) {
            params.setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_REQUIRED);
        }
        int sessionId = installer.createSession(params);
        try (PackageInstaller.Session session = installer.openSession(sessionId);
             FileInputStream input = new FileInputStream(apk);
             OutputStream output = session.openWrite("base.apk", 0, apk.length())) {
            byte[] buffer = new byte[64 * 1024];
            int count;
            while ((count = input.read(buffer)) != -1) output.write(buffer, 0, count);
            session.fsync(output);
            Intent statusIntent = new Intent(context, UpdateInstallStatusReceiver.class)
                    .setAction(context.getPackageName() + ".UPDATE_INSTALL_STATUS");
            PendingIntent statusPendingIntent = PendingIntent.getBroadcast(context, sessionId,
                    statusIntent, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
            session.commit(statusPendingIntent.getIntentSender());
        } catch (IOException | RuntimeException e) {
            try { installer.abandonSession(sessionId); } catch (RuntimeException ignored) { }
            if (e instanceof IOException) throw (IOException) e;
            throw new IOException("无法启动 Android 安装程序。", e);
        }
    }

    private static int signingFlags() {
        return Build.VERSION.SDK_INT >= 28
                ? PackageManager.GET_SIGNING_CERTIFICATES
                : PackageManager.GET_SIGNATURES;
    }

    private static long versionCode(PackageInfo info) {
        return Build.VERSION.SDK_INT >= 28 ? info.getLongVersionCode() : info.versionCode;
    }

    private static String normalizeVersion(String value) {
        if (value == null) return "";
        String normalized = value.trim();
        return normalized.replaceFirst("^[vV]", "");
    }

    @SuppressWarnings("deprecation")
    private static boolean hasCompatibleSigner(PackageInfo installed, PackageInfo downloaded) {
        if (Build.VERSION.SDK_INT >= 28) {
            if (installed.signingInfo == null || downloaded.signingInfo == null) return false;
            Signature[] installedCurrent = installed.signingInfo.getApkContentsSigners();
            Signature[] downloadedCurrent = downloaded.signingInfo.getApkContentsSigners();
            if (installedCurrent == null || downloadedCurrent == null) return false;
            if (installed.signingInfo.hasMultipleSigners() || downloaded.signingInfo.hasMultipleSigners()) {
                return sameSignatureSet(installedCurrent, downloadedCurrent);
            }
            // Permit Android's supported certificate-rotation lineage only when the downloaded
            // APK explicitly includes the currently installed signing certificate in its history.
            Signature[] downloadedHistory = downloaded.signingInfo.getSigningCertificateHistory();
            return downloadedHistory != null && containsAll(downloadedHistory, installedCurrent);
        }
        return sameSignatureSet(installed.signatures, downloaded.signatures);
    }

    private static boolean containsAll(Signature[] container, Signature[] required) {
        for (Signature signature : required) {
            boolean found = false;
            for (Signature candidate : container) {
                if (signature.equals(candidate)) { found = true; break; }
            }
            if (!found) return false;
        }
        return true;
    }

    private static boolean sameSignatureSet(Signature[] left, Signature[] right) {
        if (left == null || right == null || left.length == 0 || left.length != right.length) return false;
        Signature[] leftCopy = left.clone();
        Signature[] rightCopy = right.clone();
        Arrays.sort(leftCopy, (a, b) -> a.toCharsString().compareTo(b.toCharsString()));
        Arrays.sort(rightCopy, (a, b) -> a.toCharsString().compareTo(b.toCharsString()));
        return Arrays.equals(leftCopy, rightCopy);
    }
}
