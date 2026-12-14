/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/5927
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.shared.settings.search;

import android.os.Build;

import androidx.annotation.Nullable;

import app.morphe.extension.shared.settings.Setting;

/**
 * AI search runs only on 64-bit phones. The downloaded search model has native libraries only
 * for these, and phones with Gemini Nano are all 64-bit, so older 32-bit phones get neither.
 */
public final class AiSearchAvailability implements Setting.Availability {

    /**
     * Processor types the native libraries of the search model are built for.
     */
    private static final String[] SUPPORTED_ABIS = {"arm64-v8a", "x86_64"};

    /**
     * @return The first processor type of this phone that AI search supports, or null if none.
     */
    @Nullable
    public static String getSupportedAbi() {
        for (String abi : Build.SUPPORTED_ABIS) {
            for (String supported : SUPPORTED_ABIS) {
                if (supported.equals(abi)) {
                    return abi;
                }
            }
        }
        return null;
    }

    public static boolean isSupported() {
        return getSupportedAbi() != null;
    }

    @Override
    public boolean isAvailable() {
        return isSupported();
    }
}
