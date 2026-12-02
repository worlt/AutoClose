/*
 * SPDX-License-Identifier: AGPL-3.0-only
 * Copyright (C) 2026 AutoClose contributors
 * See the repository LICENSE file for the complete license text.
 */

package com.autoclose.timer.privileged;

import android.os.RemoteException;

import com.autoclose.timer.IPrivilegedStopper;
import com.autoclose.timer.StopCommands;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.TimeUnit;

/** Runs inside the Shizuku user-service process, using the identity granted by Shizuku. */
public final class PrivilegedStopperService extends IPrivilegedStopper.Stub {
    @Override public String forceStop(String packageName) throws RemoteException {
        if (!StopCommands.isSafePackageName(packageName)) {
            return "失败：应用包名格式无效";
        }
        try {
            Process process = new ProcessBuilder(StopCommands.forceStopArgs(packageName))
                    .redirectErrorStream(true)
                    .start();
            if (!process.waitFor(12, TimeUnit.SECONDS)) {
                process.destroyForcibly();
                return "失败：执行超时 " + packageName;
            }
            String output = readAll(process.getInputStream()).trim();
            if (StopCommands.isForceStopSuccessful(process.exitValue(), output)) {
                return "成功：系统已接受强停请求 " + packageName;
            }
            if (process.exitValue() == 0) return "失败：系统返回错误信息 " + output;
            return "失败：退出码 " + process.exitValue() + " · " + output;
        } catch (Exception e) {
            return "失败：" + e.getClass().getSimpleName() + " " + String.valueOf(e.getMessage());
        }
    }

    @Override public void exit() {
        // Shizuku calls this reserved AIDL method when the user service is removed.
        System.exit(0);
    }

    private static String readAll(InputStream input) throws Exception {
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        byte[] buffer = new byte[1024];
        int count;
        while ((count = input.read(buffer)) >= 0) {
            output.write(buffer, 0, count);
        }
        return new String(output.toByteArray(), StandardCharsets.UTF_8);
    }
}
