/*
 * SPDX-License-Identifier: AGPL-3.0-only
 * Copyright (C) 2026 AutoClose contributors
 * See the repository LICENSE file for the complete license text.
 */

package com.autoclose.timer.execution;

import com.autoclose.timer.StopCommands;

import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.TimeUnit;

/** Root authorization probe and bounded, package-scoped stop command. Call off the UI thread. */
public final class RootAccess {
    private RootAccess() { }

    public static String checkPermission() {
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

    static String forceStop(String packageName) {
        Process process = null;
        try {
            process = new ProcessBuilder("su", "-c", StopCommands.rootCommand(packageName))
                    .redirectErrorStream(true).start();
            if (!process.waitFor(12, TimeUnit.SECONDS)) {
                process.destroyForcibly();
                return "执行超时";
            }
            String output;
            try (InputStream stream = process.getInputStream()) {
                output = ExecutionIo.readAll(stream).trim();
            }
            if (StopCommands.isForceStopSuccessful(process.exitValue(), output)) {
                return "成功：系统已接受强停请求";
            }
            if (process.exitValue() == 0) return "失败：系统返回错误信息 " + output;
            return "失败：退出码 " + process.exitValue() + " " + output;
        } catch (InterruptedException e) {
            if (process != null) process.destroyForcibly();
            Thread.currentThread().interrupt();
            return "失败：执行已中断";
        } catch (Exception e) {
            return "失败：" + e.getClass().getSimpleName() + " " + String.valueOf(e.getMessage());
        }
    }
}
