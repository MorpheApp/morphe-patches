/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/6988
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.assistant;

import android.content.Context;

import com.google.mlkit.common.internal.CommonComponentRegistrar;
import com.google.mlkit.common.sdkinternal.MlKitContext;
import com.google.mlkit.vision.common.internal.VisionCommonRegistrar;
import com.google.mlkit.vision.text.internal.TextRegistrar;

import java.util.Arrays;

public final class MlKitInit {

    private MlKitInit() {
    }

    public static void ensure(Context context) {
        // MlKitContext only honours the first registrar list in a process.
        MlKitContext.initializeIfNeeded(
                context.getApplicationContext(),
                Arrays.asList(
                        new CommonComponentRegistrar(),
                        new VisionCommonRegistrar(),
                        new TextRegistrar()));
    }
}
