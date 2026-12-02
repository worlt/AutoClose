/*
 * SPDX-License-Identifier: AGPL-3.0-only
 * Copyright (C) 2026 AutoClose contributors
 * See the repository LICENSE file for the complete license text.
 */

package com.autoclose.timer;

interface IPrivilegedStopper {
    String forceStop(String packageName) = 1;
    void exit() = 16777114;
}
