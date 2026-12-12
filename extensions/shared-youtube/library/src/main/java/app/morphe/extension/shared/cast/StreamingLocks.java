/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/6159
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.shared.cast;

import android.content.Context;
import android.net.wifi.WifiManager;
import android.os.Build;
import android.os.PowerManager;

import androidx.annotation.Nullable;

/**
 * Keeps Wi-Fi fast and the CPU awake while the phone serves media to a device on the network,
 * so the stream does not stall while the screen is off.
 */
public final class StreamingLocks {

    private final WifiManager.WifiLock highPerfWifiLock;
    @Nullable
    private final WifiManager.WifiLock lowLatencyWifiLock;
    private final PowerManager.WakeLock wakeLock;

    @SuppressWarnings("deprecation")
    public StreamingLocks(Context context, String tag) {
        WifiManager wifiManager = context.getSystemService(WifiManager.class);
        // Works in the background, but does nothing on Android 14 and later.
        highPerfWifiLock = wifiManager.createWifiLock(WifiManager.WIFI_MODE_FULL_HIGH_PERF, tag);
        highPerfWifiLock.setReferenceCounted(false);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            // Only works while the app is in the foreground.
            lowLatencyWifiLock = wifiManager.createWifiLock(WifiManager.WIFI_MODE_FULL_LOW_LATENCY, tag);
            lowLatencyWifiLock.setReferenceCounted(false);
        } else {
            lowLatencyWifiLock = null;
        }
        wakeLock = context.getSystemService(PowerManager.class).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, tag);
        wakeLock.setReferenceCounted(false);
    }

    /**
     * Acquires the locks. Calling it again while held only moves the timeout of the wake lock.
     *
     * @param timeoutMillis Releases the wake lock after this long, in case the release is missed.
     */
    public void acquire(long timeoutMillis) {
        highPerfWifiLock.acquire();
        if (lowLatencyWifiLock != null) {
            lowLatencyWifiLock.acquire();
        }
        wakeLock.acquire(timeoutMillis);
    }

    public void release() {
        highPerfWifiLock.release();
        if (lowLatencyWifiLock != null) {
            lowLatencyWifiLock.release();
        }
        if (wakeLock.isHeld()) {
            wakeLock.release();
        }
    }
}
