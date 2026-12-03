/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/3014
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches.jam;

import android.app.Service;
import android.content.Intent;
import android.os.IBinder;
import app.morphe.extension.music.patches.jam.ipc.BridgeProtocol;
import app.morphe.extension.music.patches.jam.ipc.IJamBridge;
import app.morphe.extension.music.patches.jam.ipc.Trust;
import app.morphe.extension.shared.Utils;
import java.util.Arrays;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import org.json.JSONArray;
import org.json.JSONObject;

public final class JamBridgeService extends Service {

    private static final Object LOCK = new Object();
    private static final Map<String, String> results = new HashMap<>(),
            requests = new HashMap<>();
    private static final String generation = UUID.randomUUID().toString();
    private static String signature = "";
    private static long revision;
    private final IJamBridge.Stub binder = new IJamBridge.Stub() {
        public String call(String capability, String request) {
            Trust.caller(
                    JamBridgeService.this,
                    getSharedPreferences("jam", 0).getString(
                            "companionPackage",
                            Trust.COMPANION
                    )
            );
            Trust.capability(
                    getSharedPreferences("jam", 0).getString("cap", null),
                    capability
            );
            if (
                    request == null || request.length() > 32768
            ) throw new IllegalArgumentException("Request size");
            synchronized (LOCK) {
                try {
                    return BridgeProtocol.advertise(
                            execute(
                                    BridgeProtocol.validate(new JSONObject(request))
                            )
                    ).toString();
                } catch (Exception e) {
                    return error(e.getMessage()).toString();
                }
            }
        }
    };

    @Override
    public IBinder onBind(Intent intent) {
        return JamUI.enabled() ? binder : null;
    }

    static JSONObject error(String s) {
        try {
            return new JSONObject()
                    .put("ok", false)
                    .put("error", s == null ? "Native queue operation failed" : s);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private static <T> T nativeCall(Callable<T> call) throws Exception {
        YouTubeMusicBridge.QueueAccess access = YouTubeMusicBridge.access();
        FutureTask<T> task = new FutureTask<>(() -> {
            if (YouTubeMusicBridge.access() != access) throw new IllegalStateException(
                    "Player changed"
            );
            return call.call();
        });
        access.patch_jamExecutor().execute(task);
        try {
            return task.get(8, TimeUnit.SECONDS);
        } catch (TimeoutException e) {
            task.cancel(false);
            throw new IllegalStateException(
                    "Native operation timed out; refresh queue"
            );
        }
    }

    private static JSONObject snapshotOnExecutor(YouTubeMusicBridge.QueueAccess a)
            throws Exception {
        if (!a.patch_jamLocal()) throw new IllegalStateException(
                "Jam supports local playback only; stop casting first"
        );
        Object[] items = a.patch_jamItems();
        if (items.length > 500) throw new IllegalStateException(
                "Queue exceeds 500-item Jam limit"
        );
        Object[] autoplay = a.patch_jamAutoplayItems();
        if (
                items.length + autoplay.length > 500
        ) throw new IllegalStateException("Queue exceeds 500-item Jam limit");
        JSONArray rows = new JSONArray();
        StringBuilder key = new StringBuilder();
        int current = a.patch_jamCurrent();
        for (int i = 0; i < items.length; i++) {
            Object item = items[i];
            String id = Long.toString(a.patch_jamItemId(item));
            String video = a.patch_jamVideoId(item);
            String title = a.patch_jamTitle(item);
            String artist = a.patch_jamArtist(item);
            rows.put(
                    new JSONObject()
                            .put("id", id)
                            .put("videoId", video)
                            .put(
                                    "title",
                                    title == null
                                            ? video
                                            : title.substring(0, Math.min(title.length(), 200))
                            )
                            .put(
                                    "artist",
                                    artist == null
                                            ? ""
                                            : artist.substring(
                                            0,
                                            Math.min(artist.length(), 200)
                                    )
                            )
                            .put("current", i == current)
            );
            key.append(id).append(':').append(video).append(';');
        }
        if (current >= 0 && current < items.length) rows.getJSONObject(
                current
        ).put(
                "thumbnail",
                QueueModel.thumbnail(
                        YouTubeMusicBridge.thumbnail(items[current]),
                        a.patch_jamVideoId(items[current])
                )
        );
        if (current >= 0 && current < items.length) {
            String artwork = JamClock.artwork(
                    a.patch_jamVideoId(items[current])
            );
            if (!artwork.isEmpty()) rows.getJSONObject(current).put(
                    "artwork",
                    artwork
            );
        }
        JSONArray suggested = new JSONArray();
        key.append("|autoplay|");
        for (Object item : autoplay) {
            String id = Long.toString(a.patch_jamItemId(item)),
                    video = a.patch_jamVideoId(item),
                    title = a.patch_jamTitle(item),
                    artist = a.patch_jamArtist(item);
            suggested.put(
                    new JSONObject()
                            .put("id", id)
                            .put("videoId", video)
                            .put(
                                    "title",
                                    title == null
                                            ? video
                                            : title.substring(0, Math.min(title.length(), 200))
                            )
                            .put(
                                    "artist",
                                    artist == null
                                            ? ""
                                            : artist.substring(
                                            0,
                                            Math.min(artist.length(), 200)
                                    )
                            )
                            .put("current", false)
            );
            key.append(id).append(':').append(video).append(';');
        }
        key.append(rows)
                .append(suggested)
                .append('@')
                .append(current);
        String next = key.toString();
        if (!signature.equals(next)) {
            signature = next;
            revision++;
        }
        return new JSONObject()
                .put("ok", true)
                .put("revision", generation + ":" + revision)
                .put("items", rows)
                .put("autoplay", suggested)
                .put("clock", JamClock.snapshot())
                .put("sessionPlayback", true);
    }

    private static JSONObject snapshot() throws Exception {
        return nativeCall(() -> snapshotOnExecutor(YouTubeMusicBridge.access()));
    }

    @SuppressWarnings("BusyWait")
    private static JSONObject execute(JSONObject r) throws Exception {
        String op = r.getString("op");
        if ("HELLO".equals(op)) return new JSONObject().put("ok", true);
        if ("SNAPSHOT".equals(op)) return snapshot();
        if (
                !Arrays.asList(
                        "ADD",
                        "PLAY_NEXT",
                        "PLAY_SONG",
                        "PLAY_COLLECTION",
                        "REMOVE",
                        "MOVE",
                        "PLAY",
                        "SEEK",
                        "SKIP_NEXT",
                        "SKIP_PREVIOUS"
                ).contains(op)
        ) return error("Unsupported operation");
        String id = r.getString("id");
        if (!UUID.fromString(id).toString().equals(id)) return error(
                "Invalid command id"
        );
        String body = r.toString();
        if (requests.containsKey(id)) return body.equals(requests.get(id))
                ? new JSONObject(Objects.requireNonNull(results.get(id)))
                : error("Command id reused");
        if (requests.size() >= 8192) return error(
                "Restart YouTube Music to reset command capacity"
        );
        requests.put(id, body);
        JSONObject result;
        try {
            switch (op) {
                case "SKIP_NEXT", "SKIP_PREVIOUS" -> {
                    snapshot(); // Validate the host's local queue before controlling playback.

                    JamClock.skipHost("SKIP_NEXT".equals(op));
                    result = snapshot().put("dispatched", true);
                }
                case "SEEK" -> {
                    JamClock.seekHost(
                            r.getString("videoId"),
                            r.getLong("position")
                    );
                    result = snapshot().put("dispatched", true);
                }
                case "PLAY" -> {
                    String video = r.getString("videoId"),
                            itemId = r.getString("item");
                    long selectedId = nativeCall(() -> {
                        YouTubeMusicBridge.QueueAccess a = YouTubeMusicBridge.access();
                        snapshotOnExecutor(a);
                        Object selected = null;
                        for (Object item : a.patch_jamItems())
                            if (
                                    itemId.equals(
                                            Long.toString(a.patch_jamItemId(item))
                                    ) &&
                                            video.equals(a.patch_jamVideoId(item))
                            ) {
                                selected = item;
                                break;
                            }
                        if (
                                selected == null
                        ) for (Object item : a.patch_jamAutoplayItems())
                            if (
                                    itemId.equals(
                                            Long.toString(a.patch_jamItemId(item))
                                    ) &&
                                            video.equals(a.patch_jamVideoId(item))
                            ) {
                                selected = item;
                                break;
                            }
                        if (selected == null) throw new IllegalStateException(
                                "Track is no longer in the host queue"
                        );
                        return a.patch_jamItemId(selected);
                    });
                    if (r.has("playing")) {
                        JamClock.setHostPlaying(
                                video,
                                selectedId,
                                r.getBoolean("playing")
                        );
                        result = snapshot().put("dispatched", true);
                    } else {
                        JamClock.playHost(selectedId);
                        result = snapshot().put("confirmed", true);
                    }
                }
                case "PLAY_COLLECTION" -> {
                    snapshot();
                    byte[] command = QueueCommand.playPlaylist(r.getString("playlistId"));
                    FutureTask<Void> dispatch = new FutureTask<>(() -> {
                        JamPlayback.dispatchLocal(command);
                        return null;
                    });
                    Utils.runOnMainThread(dispatch);
                    try {
                        dispatch.get(5, TimeUnit.SECONDS);
                    } finally {
                        dispatch.cancel(false);
                    }
                    result = new JSONObject().put("ok", true).put("dispatched", true);
                }
                case "ADD", "PLAY_NEXT", "PLAY_SONG" -> {
                    String video = r.getString("videoId");
                    byte[] command = QueueCommand.encode(
                            video,
                            !"ADD".equals(op)
                    );
                    JamCompletion.Ticket ticket = nativeCall(() -> {
                        YouTubeMusicBridge.QueueAccess a = YouTubeMusicBridge.access();
                        snapshotOnExecutor(a);
                        JamCompletion.Ticket pending = JamCompletion.begin();
                        try {
                            a.patch_jamEnqueue(command);
                            return pending;
                        } finally {
                            JamCompletion.end();
                        }
                    });
                    Set<String> inserted = ticket.result.get(10, TimeUnit.SECONDS);
                    result = error(
                            "Insertion outcome unknown; refresh before adding again"
                    );
                    long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(9);
                    while (System.nanoTime() < deadline) {
                        Thread.sleep(150);
                        JSONObject s = snapshot();
                        JSONArray rows = s.getJSONArray("items");
                        boolean found = false;
                        for (int i = 0; i < rows.length(); i++) {
                            JSONObject item = rows.getJSONObject(i);
                            if (
                                    video.equals(item.optString("videoId")) &&
                                            inserted.contains(item.getString("id"))
                            ) {
                                if ("PLAY_SONG".equals(op)) JamClock.playHost(item.getLong("id"));
                                found = true;
                                break;
                            }
                        }
                        if (found) {
                            result = ("PLAY_SONG".equals(op) ? snapshot() : s).put("confirmed", true);
                            break;
                        }
                    }
                }
                default -> result = nativeCall(() -> {
                    YouTubeMusicBridge.QueueAccess a = YouTubeMusicBridge.access();
                    JSONObject s = snapshotOnExecutor(a);
                    if (
                            !s.getString("revision").equals(r.getString("revision"))
                    ) return error("Queue changed; refresh and retry").put(
                            "snapshot",
                            s
                    );
                    int lane = r.optInt("lane", 0);
                    if (lane != 0 && lane != 1) return error("Invalid queue lane");
                    JSONArray rows = s.getJSONArray(
                            lane == 0 ? "items" : "autoplay"
                    );
                    int from = -1,
                            to = -1;
                    for (int i = 0; i < rows.length(); i++) {
                        String item = rows.getJSONObject(i).getString("id");
                        if (item.equals(r.getString("item"))) from = i;
                        if (item.equals(r.optString("target"))) to = i;
                    }
                    if (from < 0 || ("MOVE".equals(op) && to < 0)) return error(
                            "Queue item no longer exists"
                    );
                    if ("REMOVE".equals(op)) a.patch_jamRemoveFrom(lane, from);
                    else a.patch_jamMoveFrom(lane, from, to);
                    return snapshotOnExecutor(a).put("confirmed", true);
                });
            }
        } catch (TimeoutException e) {
            result = error(
                    "Insertion outcome unknown; wait for queue sync before adding again"
            );
        } catch (Exception e) {
            result = error(e.getMessage());
        }
        results.put(id, result.toString());
        return result;
    }
}
