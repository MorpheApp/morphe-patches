/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/5992
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package androidx.swiperefreshlayout.widget;

import android.content.Context;
import android.view.ViewGroup;

public abstract class SwipeRefreshLayout extends ViewGroup {
    public SwipeRefreshLayout(Context context) {
        super(context);
        throw new RuntimeException("Stub");
    }
}
