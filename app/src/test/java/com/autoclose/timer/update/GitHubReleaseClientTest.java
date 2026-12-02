/*
 * SPDX-License-Identifier: AGPL-3.0-only
 * Copyright (C) 2026 AutoClose contributors
 * See the repository LICENSE file for the complete license text.
 */

package com.autoclose.timer.update;

import org.junit.Test;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public final class GitHubReleaseClientTest {
    @Test public void comparesNumericVersionsAndOptionalVPrefix() {
        assertTrue(GitHubReleaseClient.isNewerVersion("v1.0.2", "1.0.1"));
        assertTrue(GitHubReleaseClient.isNewerVersion("1.1", "1.0.99"));
        assertFalse(GitHubReleaseClient.isNewerVersion("1.0.1", "v1.0.1"));
        assertFalse(GitHubReleaseClient.isNewerVersion("1.0.0", "1.0.1"));
    }

    @Test public void rejectsMalformedVersionTags() {
        assertFalse(GitHubReleaseClient.isNewerVersion("release-next", "1.0.1"));
        assertFalse(GitHubReleaseClient.isNewerVersion("1.0.2-beta", "1.0.1"));
        assertFalse(GitHubReleaseClient.isNewerVersion("1..2", "1.0.1"));
    }
}
