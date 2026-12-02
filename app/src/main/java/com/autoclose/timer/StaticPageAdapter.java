/*
 * SPDX-License-Identifier: AGPL-3.0-only
 * Copyright (C) 2026 AutoClose contributors
 * See the repository LICENSE file for the complete license text.
 */

package com.autoclose.timer;

import android.view.View;
import android.view.ViewGroup;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.RecyclerView;

import java.util.List;

/** Adapter for the fixed set of top-level UI pages. */
final class StaticPageAdapter extends RecyclerView.Adapter<StaticPageAdapter.PageHolder> {
    interface PageFactory {
        View create();
    }

    private final List<PageFactory> pageFactories;

    StaticPageAdapter(List<PageFactory> pageFactories) {
        this.pageFactories = pageFactories;
    }

    @Override public int getItemCount() {
        return pageFactories.size();
    }

    @Override public int getItemViewType(int position) {
        return position;
    }

    @NonNull @Override public PageHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        View page = pageFactories.get(viewType).create();
        page.setLayoutParams(new RecyclerView.LayoutParams(-1, -1));
        return new PageHolder(page);
    }

    @Override public void onBindViewHolder(@NonNull PageHolder holder, int position) {
        // Each page view is created once for its stable view type; its state stays in that view.
    }

    static final class PageHolder extends RecyclerView.ViewHolder {
        PageHolder(View page) {
            super(page);
        }
    }
}
