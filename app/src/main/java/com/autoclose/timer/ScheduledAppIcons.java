/*
 * SPDX-License-Identifier: AGPL-3.0-only
 * Copyright (C) 2026 AutoClose contributors
 * See the repository LICENSE file for the complete license text.
 */

package com.autoclose.timer;

import android.content.Context;
import android.graphics.drawable.Drawable;
import android.os.Handler;
import android.os.Looper;
import android.util.LruCache;

import java.util.HashSet;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.BiConsumer;

/** Activity-scoped, asynchronous icon cache; only the shown task packages are requested. */
final class ScheduledAppIcons implements AutoCloseable {
    private final LaunchableAppsRepository apps;
    private final BiConsumer<String, Drawable> onIconLoaded;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private final LruCache<String, Drawable> cache = new LruCache<>(64);
    private final Set<String> loading = new HashSet<>();
    private boolean closed;

    ScheduledAppIcons(Context context, BiConsumer<String, Drawable> onIconLoaded) {
        apps = new LaunchableAppsRepository(context);
        this.onIconLoaded = onIconLoaded;
    }

    Drawable getOrRequest(String packageName) {
        Drawable cached = cache.get(packageName);
        if (cached != null) return cached;
        if (!closed && loading.add(packageName)) {
            worker.execute(() -> {
                Drawable icon = apps.loadIcon(packageName);
                main.post(() -> {
                    if (closed) return;
                    loading.remove(packageName);
                    if (icon != null) {
                        cache.put(packageName, icon);
                        onIconLoaded.accept(packageName, icon);
                    }
                });
            });
        }
        return null;
    }

    @Override public void close() {
        closed = true;
        worker.shutdownNow();
        main.removeCallbacksAndMessages(null);
        cache.evictAll();
        loading.clear();
    }
}
