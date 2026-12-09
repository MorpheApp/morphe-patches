/*
 * Copyright 2026 Morphe.
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches;

import static app.morphe.extension.music.patches.AndroidAutoPatch.mainHandler;

import android.annotation.SuppressLint;
import android.content.Context;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;

import androidx.annotation.GuardedBy;
import androidx.annotation.NonNull;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;

/**
 * Decides when an Android Auto request stops waiting for its answer.
 * <p>
 * A request ends by itself when YTM answers it or fails it. How long that takes says nothing about whether it will:
 * the first request after the device has started takes about ten seconds, because YTM first has to get its
 * tokens, and it does get its answer. So a request is not given up on for being slow. It is given up on when:
 * <ul>
 * <li>the device has no network and the request cannot be answered without one, or the network is lost while
 * the request waits. Android says so at once, there is nothing to wait for;</li>
 * <li>part of the answer has arrived and {@link #COLLECT_MS} have passed since. What has arrived is then
 * delivered instead of being held back for the rest;</li>
 * <li>YTM has neither answered nor failed the request after {@link #STALLED_MS}. This only keeps Android Auto
 * from showing a loading screen without end.</li>
 * </ul>
 */
final class AndroidAutoDeadline {
    /** How long a request goes on collecting once part of its answer has arrived. */
    static final long COLLECT_MS = 8_000;
    /** After this long without any answer the request is taken to be one that YTM will never complete. */
    static final long STALLED_MS = 30_000;

    @GuardedBy("waiting")
    private static final Set<AndroidAutoDeadline> waiting = new HashSet<>();
    @GuardedBy("waiting")
    private static boolean watchingNetwork;

    private final boolean needsNetwork;
    private final Runnable expire;
    private final Runnable giveUp = this::giveUp;
    private final AtomicBoolean answered = new AtomicBoolean();
    private final AtomicBoolean ended = new AtomicBoolean();

    /**
     * @param needsNetwork Whether only the network can answer the request. A request that YTM may answer
     *                     from what it has stored is not given up on for the lack of a network.
     * @param expire       Completes the request with what has arrived. Runs on the main thread.
     */
    AndroidAutoDeadline(boolean needsNetwork, Runnable expire) {
        this.needsNetwork = needsNetwork;
        this.expire = expire;
    }

    /** Starts the wait. Can be called on any thread. */
    void start() {
        if (!waitsForAnswer(needsNetwork, hasNetwork())) {
            mainHandler.post(giveUp);
            return;
        }
        synchronized (waiting) {
            waiting.add(this);
            watchNetwork();
        }
        mainHandler.postDelayed(giveUp, waitAfter(false));
    }

    /** Part of the answer has arrived. Can be called on any thread, and more than once. */
    void answerArrived() {
        if (!answered.compareAndSet(false, true) || ended.get()) return;
        mainHandler.removeCallbacks(giveUp);
        mainHandler.postDelayed(giveUp, waitAfter(true));
    }

    /** The request has completed. Can be called on any thread. */
    void cancel() {
        ended.set(true);
        mainHandler.removeCallbacks(giveUp);
        synchronized (waiting) {
            waiting.remove(this);
        }
    }

    private void giveUp() {
        if (!ended.compareAndSet(false, true)) return;
        synchronized (waiting) {
            waiting.remove(this);
        }
        expire.run();
    }

    /** @return Whether a request that is about to start has anything to wait for. */
    static boolean waitsForAnswer(boolean needsNetwork, boolean hasNetwork) {
        return hasNetwork || !needsNetwork;
    }

    /** @return How long to wait before the request is given up on. */
    static long waitAfter(boolean answered) {
        return answered ? COLLECT_MS : STALLED_MS;
    }

    /**
     * Whether the device has a network that gives access to the internet, as far as Android knows. A network
     * that Android could not check against its own server counts: the check fails behind some filters and tunnels
     * through which YTM works.
     */
    @SuppressLint("MissingPermission")
    private static boolean hasNetwork() {
        try {
            Context context = Utils.getContext();
            if (context == null) return true;
            ConnectivityManager manager = context.getSystemService(ConnectivityManager.class);
            NetworkCapabilities capabilities = manager.getNetworkCapabilities(manager.getActiveNetwork());
            return capabilities != null && capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET);
        } catch (Exception ex) {
            Logger.printException(() -> "Could not read the network state", ex);
            return true;
        }
    }

    /** Requests that wait when the network is lost are completed with what they have, and not left to stall. */
    @GuardedBy("waiting")
    @SuppressLint("MissingPermission")
    private static void watchNetwork() {
        if (watchingNetwork) return;
        try {
            Context context = Utils.getContext();
            if (context == null) return;
            context.getSystemService(ConnectivityManager.class).registerDefaultNetworkCallback(
                    new ConnectivityManager.NetworkCallback() {
                        @Override
                        public void onLost(@NonNull Network network) {
                            List<AndroidAutoDeadline> lost;
                            synchronized (waiting) {
                                lost = new ArrayList<>(waiting);
                            }
                            for (AndroidAutoDeadline deadline : lost) deadline.giveUp();
                        }
                    }, mainHandler);
            watchingNetwork = true;
        } catch (Exception ex) {
            // Without the callback a request that loses its network waits until it is taken to have stalled.
            Logger.printException(() -> "Could not watch the network", ex);
        }
    }
}
