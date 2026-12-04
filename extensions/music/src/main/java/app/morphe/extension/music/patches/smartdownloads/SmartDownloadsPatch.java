/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/5782
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to Morphe contributions.
 */

package app.morphe.extension.music.patches.smartdownloads;

import static app.morphe.extension.shared.StringRef.str;

import android.widget.Toast;

import androidx.annotation.Nullable;

import java.lang.ref.WeakReference;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

import app.morphe.extension.music.settings.Settings;
import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.innertube.Offline.OfflineCommand;
import app.morphe.extension.shared.innertube.Offline.OfflineVideoAction;
import app.morphe.extension.shared.innertube.Offline.OfflineVideoEndpoint;
import app.morphe.extension.shared.patches.BaseInAppDownloadsPatch;

/**
 * Extension hooks and native offline command dispatch bridge for Smart Downloads.
 */
@SuppressWarnings("unused")
public final class SmartDownloadsPatch extends BaseInAppDownloadsPatch {

    private static final int FALLBACK_REMOVE_ACTION_NUMBER = 2;

    public interface CommandDispatcher {
        void patch_resolveCommand(byte[] commandBytes);
    }

    public interface OfflineHandler {
        void patch_handleOffline(byte[] commandBytes, byte[] endpointBytes);
    }

    private static final CopyOnWriteArrayList<WeakReference<CommandDispatcher>> dispatchers =
            new CopyOnWriteArrayList<>();
    private static volatile WeakReference<OfflineHandler> offlineHandlerRef = new WeakReference<>(null);
    private static volatile boolean offlineEntered;

    private SmartDownloadsPatch() {
    }

    /** Injection point. */
    public static void setCommandDispatcher(CommandDispatcher dispatcher) {
        if (!Settings.SMART_DOWNLOADS_ENABLED.get()) return;
        dispatchers.removeIf(ref -> ref.get() == null);
        for (WeakReference<CommandDispatcher> ref : dispatchers) {
            if (ref.get() == dispatcher) return;
        }
        dispatchers.add(new WeakReference<>(dispatcher));
    }

    /** Injection point. */
    public static void setOfflineHandler(OfflineHandler handler) {
        if (!Settings.SMART_DOWNLOADS_ENABLED.get()) return;
        offlineHandlerRef = new WeakReference<>(handler);
    }

    /** Injection point. */
    public static void onOfflineEndpointEntered() {
        offlineEntered = true;
    }

    /** Injection point. */
    public static void onVideoTimeUpdate(final long currentPlaybackTimeMs) {
        if (!Settings.SMART_DOWNLOADS_ENABLED.get()) return;
        try {
            SmartDownloadsManager.getInstance().onPlaybackTick(currentPlaybackTimeMs);
        } catch (Exception ex) {
            Logger.printException(() -> "onVideoTimeUpdate failure", ex);
        }
    }

    public static boolean dispatchOfflineAdd(String videoId) {
        OfflineCommand cmd = saveVideoCommand(videoId, List.of());
        return dispatch(cmd.toByteArray(), cmd.getOfflineVideoEndpoint().toByteArray());
    }

    public static boolean dispatchOfflineRemove(String videoId) {
        OfflineVideoAction removeAction = findRemoveAction();
        if (removeAction == null) return false;
        OfflineVideoEndpoint endpoint = OfflineVideoEndpoint.newBuilder()
                .setVideoId(videoId)
                .setAction(removeAction)
                .build();
        OfflineCommand cmd = OfflineCommand.newBuilder()
                .setOfflineVideoEndpoint(endpoint)
                .build();
        return dispatch(cmd.toByteArray(), endpoint.toByteArray());
    }

    @Nullable
    private static OfflineVideoAction findRemoveAction() {
        for (OfflineVideoAction action : OfflineVideoAction.values()) {
            String name = action.name();
            if (name.contains("DELETE") || name.contains("REMOVE")) {
                return action;
            }
        }
        return OfflineVideoAction.forNumber(FALLBACK_REMOVE_ACTION_NUMBER);
    }

    private static boolean dispatch(byte[] commandBytes, byte[] endpointBytes) {
        OfflineHandler offlineHandler = offlineHandlerRef.get();
        if (offlineHandler == null && dispatchers.isEmpty()) {
            return false;
        }
        try {
            Utils.runOnMainThreadNowOrLater(() -> {
                try {
                    OfflineHandler direct = offlineHandlerRef.get();
                    if (direct != null) {
                        direct.patch_handleOffline(commandBytes, endpointBytes);
                        return;
                    }
                    for (WeakReference<CommandDispatcher> ref : dispatchers) {
                        CommandDispatcher d = ref.get();
                        if (d == null) continue;
                        offlineEntered = false;
                        d.patch_resolveCommand(commandBytes);
                        if (offlineEntered) break;
                    }
                } catch (Throwable ex) {
                    Logger.printException(() -> "SmartDownloads dispatch error", ex);
                    if (Utils.getContext() != null) {
                        Toast.makeText(Utils.getContext(),
                                str("morphe_smart_downloads_toast_error", ex.getClass().getSimpleName()),
                                Toast.LENGTH_SHORT).show();
                    }
                }
            });
            return true;
        } catch (Exception ex) {
            Logger.printException(() -> "dispatch failure", ex);
            return false;
        }
    }
}
