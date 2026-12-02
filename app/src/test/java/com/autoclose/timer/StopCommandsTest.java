/*
 * SPDX-License-Identifier: AGPL-3.0-only
 * Copyright (C) 2026 AutoClose contributors
 * See the repository LICENSE file for the complete license text.
 */

package com.autoclose.timer;

import org.junit.Test;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class StopCommandsTest {
    @Test public void acceptsTypicalAndroidPackageNames() {
        assertTrue(StopCommands.isSafePackageName("com.example.game"));
        assertTrue(StopCommands.isSafePackageName("com.google.android.youtube"));
        assertTrue(StopCommands.isSafePackageName("org.example.app_2"));
    }

    @Test public void rejectsShellMetacharactersAndMalformedNames() {
        assertFalse(StopCommands.isSafePackageName("com.example;reboot"));
        assertFalse(StopCommands.isSafePackageName("com.example app"));
        assertFalse(StopCommands.isSafePackageName(".example.app"));
        assertFalse(StopCommands.isSafePackageName("null"));
        assertFalse(StopCommands.isSafePackageName(null));
    }

    @Test public void buildsArgumentVectorWithoutShellExpansion() {
        assertArrayEquals(new String[]{"/system/bin/am", "force-stop", "--user", "current", "com.example.game"},
                StopCommands.forceStopArgs("com.example.game"));
    }

    @Test public void recognizesOnlyUidZeroAsRoot() {
        assertTrue(StopCommands.isRootUidOutput("0\n"));
        assertFalse(StopCommands.isRootUidOutput("2000\n"));
        assertFalse(StopCommands.isRootUidOutput("uid=0(root)"));
        assertFalse(StopCommands.isRootUidOutput(""));
        assertFalse(StopCommands.isRootUidOutput(null));
    }

    @Test public void commandOutputErrorsAreNotReportedAsSuccess() {
        assertTrue(StopCommands.isForceStopSuccessful(0, ""));
        assertTrue(StopCommands.isForceStopSuccessful(0, "Force stopping com.example.game"));
        assertFalse(StopCommands.isForceStopSuccessful(0, "Error: Unknown package"));
        assertFalse(StopCommands.isForceStopSuccessful(0, "Permission Denial"));
        assertFalse(StopCommands.isForceStopSuccessful(1, ""));
    }

    @Test public void validatesBeforeBuildingRootCommand() {
        assertEquals("/system/bin/am force-stop --user current com.example.game", StopCommands.rootCommand("com.example.game"));
        try {
            StopCommands.rootCommand("com.example;reboot");
            throw new AssertionError("unsafe package name was accepted");
        } catch (IllegalArgumentException expected) {
            // Expected.
        }
    }
}
