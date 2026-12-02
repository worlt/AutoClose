/*
 * SPDX-License-Identifier: AGPL-3.0-only
 * Copyright (C) 2026 AutoClose contributors
 * See the repository LICENSE file for the complete license text.
 */

package com.autoclose.timer;

import java.util.regex.Pattern;

/** Shared validation for commands sent through Shizuku or su. */
public final class StopCommands {
    private static final Pattern PACKAGE_NAME = Pattern.compile(
            "^[A-Za-z][A-Za-z0-9_]*(\\.[A-Za-z][A-Za-z0-9_]*)+$");

    private StopCommands() { }

    public static boolean isSafePackageName(String packageName) {
        return packageName != null && PACKAGE_NAME.matcher(packageName).matches();
    }

    public static boolean isRootUidOutput(String output) {
        return output != null && "0".equals(output.trim());
    }

    public static boolean isForceStopSuccessful(int exitCode, String output) {
        if (exitCode != 0) return false;
        if (output == null || output.trim().isEmpty()) return true;
        String normalized = output.toLowerCase(java.util.Locale.ROOT);
        return !normalized.contains("error:")
                && !normalized.contains("exception")
                && !normalized.contains("permission denial")
                && !normalized.contains("remote exception");
    }

    public static String[] forceStopArgs(String packageName) {
        if (!isSafePackageName(packageName)) {
            throw new IllegalArgumentException("Invalid Android package name");
        }
        return new String[]{"/system/bin/am", "force-stop", "--user", "current", packageName};
    }

    public static String rootCommand(String packageName) {
        if (!isSafePackageName(packageName)) {
            throw new IllegalArgumentException("Invalid Android package name");
        }
        // Package names are strictly validated above before being placed in this shell command.
        return "/system/bin/am force-stop --user current " + packageName;
    }
}
