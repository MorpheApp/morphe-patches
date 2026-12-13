/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.addon;

import android.view.View;

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Consumer;
import java.util.function.LongConsumer;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.youtube.patches.VideoInformation;
import app.morphe.extension.youtube.shared.VideoState;

/**
 * Hooks that add-on patch bundles can attach to at runtime.
 * <p>
 * Add-on bundles cannot depend on Morphe patch code at patch time, because the patcher loads
 * every bundle in its own class loader. Instead, the patches that own a hook inject the calls
 * to the injection points below, and an add-on subscribes to them from the registration method
 * it added to {@link AddOnManager#registerAddOns()}.
 * <p>
 * All listeners are called on the same thread as the hook that fires them, which for every hook
 * declared here is the main thread. Anything thrown by a listener is logged and does not prevent
 * the remaining listeners from being called. That includes errors, since an add-on built against
 * another version of this bundle throws {@link NoSuchMethodError} for a method that has changed.
 * <p>
 * Every listener declared here uses a functional interface of the Android platform, so that an
 * add-on can use a Java lambda for it. Add-ons must not use a Java lambda for the Kotlin event
 * classes of the extension, such as {@code VideoState.getOnChange()}: the interface of those
 * events is not on the dex classpath of an add-on bundle, so the lambda is compiled into a class
 * that does not implement the interface, which throws {@link AbstractMethodError} when the event
 * fires. That is why the events an add-on commonly needs are also declared here.
 * <p>
 * This class is a public contract. Existing method signatures must not be changed.
 */
@SuppressWarnings("unused")
public final class AddOnApi {

    private static final List<Consumer<View>> playerOverlayButtonsListeners = new CopyOnWriteArrayList<>();
    private static final List<Runnable> newVideoStartedListeners = new CopyOnWriteArrayList<>();
    private static final List<Consumer<String>> videoIdListeners = new CopyOnWriteArrayList<>();
    private static final List<LongConsumer> videoTimeListeners = new CopyOnWriteArrayList<>();
    private static final List<Consumer<VideoState>> videoStateListeners = new CopyOnWriteArrayList<>();

    /**
     * Whether the video state event of the extension is observed.
     * The observer is added with the first listener, so the event is not observed if no add-on uses it.
     */
    private static boolean videoStateObserverAdded;

    //
    // Add-on API.
    //

    /**
     * Adds a listener that is called when the player overlay buttons are created.
     * The parameter is the view of an existing player button, which can be passed to
     * {@link app.morphe.extension.youtube.videoplayer.PlayerOverlayButton#addButton}.
     */
    public static void addPlayerOverlayButtonsListener(Consumer<View> listener) {
        playerOverlayButtonsListeners.add(listener);
    }

    /**
     * Adds a listener that is called when a video is opened or the current video is changed.
     * <p>
     * The listener is called very early, before the video id, video time, video length
     * and most other {@link VideoInformation} fields are set.
     */
    public static void addNewVideoStartedListener(Runnable listener) {
        newVideoStartedListeners.add(listener);
    }

    /**
     * Adds a listener that is called when the video id of the current video changes.
     * Supports regular videos and Shorts, and can be called more than once for the same video id.
     */
    public static void addVideoIdListener(Consumer<String> listener) {
        videoIdListeners.add(listener);
    }

    /**
     * Adds a listener that is called when the playback state of the video changes.
     */
    public static void addVideoStateListener(Consumer<VideoState> listener) {
        if (!videoStateObserverAdded) {
            videoStateObserverAdded = true;

            VideoState.getOnChange().addObserver(videoState -> {
                for (Consumer<VideoState> videoStateListener : videoStateListeners) {
                    try {
                        videoStateListener.accept(videoState);
                    } catch (Throwable ex) {
                        Logger.printException(() -> "Video state listener failure", ex);
                    }
                }
            });
        }

        videoStateListeners.add(listener);
    }

    /**
     * Adds a listener that is called with the current playback time, usually once per second.
     */
    public static void addVideoTimeListener(LongConsumer listener) {
        videoTimeListeners.add(listener);
    }

    //
    // Injection points.
    //

    /**
     * Injection point.
     */
    public static void initializeButton(View controlsView) {
        AddOnManager.ensureLoaded();
        for (Consumer<View> listener : playerOverlayButtonsListeners) {
            try {
                listener.accept(controlsView);
            } catch (Throwable ex) {
                Logger.printException(() -> "Player overlay buttons listener failure", ex);
            }
        }
    }

    /**
     * Injection point.
     */
    public static void newVideoStarted(VideoInformation.PlaybackController ignoredPlayerController) {
        AddOnManager.ensureLoaded();
        for (Runnable listener : newVideoStartedListeners) {
            try {
                listener.run();
            } catch (Throwable ex) {
                Logger.printException(() -> "New video started listener failure", ex);
            }
        }
    }

    /**
     * Injection point.
     */
    public static void videoIdChanged(String videoId) {
        AddOnManager.ensureLoaded();
        for (Consumer<String> listener : videoIdListeners) {
            try {
                listener.accept(videoId);
            } catch (Throwable ex) {
                Logger.printException(() -> "Video id listener failure", ex);
            }
        }
    }

    /**
     * Injection point.
     */
    public static void videoTimeChanged(long videoTime) {
        AddOnManager.ensureLoaded();
        for (LongConsumer listener : videoTimeListeners) {
            try {
                listener.accept(videoTime);
            } catch (Throwable ex) {
                Logger.printException(() -> "Video time listener failure", ex);
            }
        }
    }

    private AddOnApi() {
    }
}
