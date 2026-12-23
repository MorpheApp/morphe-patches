/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/3114
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.series;

import static app.morphe.extension.youtube.series.TrackerModels.Episode;

import androidx.annotation.Nullable;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

import app.morphe.extension.shared.innertube.utils.InnertubeText;
import app.morphe.extension.shared.utils.JsonUtils;
import app.morphe.extension.youtube.patches.VideoInformation;

/** Explicit playlist containers only: recommendations and other shelves are never traversed. */
public final class CatalogParser {
    public static final class Page {
        public final String title, continuation, visitorData;
        public final List<Episode> episodes;

        Page(String title, String continuation, String visitor, List<Episode> episodes) {
            this.title = title;
            this.continuation = continuation;
            visitorData = visitor;
            this.episodes = Collections.unmodifiableList(episodes);
        }
    }

    private final List<Episode> entries = new ArrayList<>();
    private final Set<String> continuations = new LinkedHashSet<>();
    private final int offset;
    private boolean recognized;

    private CatalogParser(int offset) {
        this.offset = offset;
    }

    public static Page parse(String json, int offset, boolean continuationPage)
            throws JSONException {
        JSONObject root = new JSONObject(json);
        if (root.has("error")) throw new JSONException("YouTube returned an error response");
        JSONArray alerts = root.optJSONArray("alerts");
        for (JSONObject entry : JsonUtils.objects(alerts)) {
            JSONObject alert = object(entry, "alertRenderer");
            if (alert.optString("type").equals("ERROR"))
                throw new JSONException(
                        "Catalog unavailable: " + InnertubeText.of(alert.optJSONObject("text")));
        }
        CatalogParser parser = new CatalogParser(offset);
        if (continuationPage) {
            JSONObject container =
                    object(root, "continuationContents")
                            .optJSONObject("playlistVideoListContinuation");
            if (container != null) parser.list(container);
            else {
                JSONArray actions = root.optJSONArray("onResponseReceivedActions");
                for (JSONObject item : JsonUtils.objects(actions)) {
                    JSONObject action = object(item, "appendContinuationItemsAction");
                    if (action.has("continuationItems")) {
                        if (parser.recognized)
                            throw new JSONException("Ambiguous playlist containers");
                        parser.recognized = true;
                        parser.items(action.getJSONArray("continuationItems"));
                    }
                }
            }
        } else {
            JSONObject contents = object(root, "contents");
            JSONObject browse = contents.optJSONObject("singleColumnBrowseResultsRenderer");
            if (browse == null) browse = contents.optJSONObject("twoColumnBrowseResultsRenderer");
            JSONArray tabs = JsonUtils.findArray(browse, "tabs");
            for (JSONObject element : JsonUtils.objects(tabs)) {
                JSONObject tab = object(element, "tabRenderer");
                if (tab.optBoolean("selected", tabs.length() == 1))
                    parser.section(object(tab, "content"), 0);
            }
        }
        if (!parser.recognized)
            throw new JSONException("Unrecognized playlist response; cached episodes were kept");
        if (parser.continuations.size() > 1)
            throw new JSONException("Ambiguous playlist continuation");
        String title = object(root, "header", "pageHeaderRenderer").optString("pageTitle");
        if (title.isEmpty())
            title =
                    InnertubeText.of(
                            object(root, "header").optJSONObject("playlistHeaderRenderer") == null
                                    ? null
                                    : object(root, "header", "playlistHeaderRenderer")
                                            .optJSONObject("title"));
        if (title.isEmpty())
            title = object(root, "metadata", "playlistMetadataRenderer").optString("title");
        String next = parser.continuations.isEmpty() ? "" : parser.continuations.iterator().next();
        return new Page(
                title,
                next,
                object(root, "responseContext").optString("visitorData"),
                parser.entries);
    }

    private void section(JSONObject node, int depth) throws JSONException {
        if (depth > 12) throw new JSONException("Playlist nesting exceeds supported depth");
        if (node.has("playlistVideoListRenderer")) {
            list(node.getJSONObject("playlistVideoListRenderer"));
            return;
        }
        for (String wrapper : new String[] {"sectionListRenderer", "itemSectionRenderer"}) {
            JSONObject container = node.optJSONObject(wrapper);
            if (container == null) continue;
            JSONArray contents = container.optJSONArray("contents");
            for (JSONObject child : JsonUtils.objects(contents)) {
                section(child, depth + 1);
            }
        }
    }

    private void list(JSONObject container) throws JSONException {
        JSONArray contents = container.optJSONArray("contents");
        if (contents == null) throw new JSONException("Playlist contents are missing");
        if (recognized) throw new JSONException("Ambiguous playlist containers");
        recognized = true;
        items(contents);
        JSONArray next = container.optJSONArray("continuations");
        for (JSONObject entry : JsonUtils.objects(next)) {
            String token =
                    object(entry, "nextContinuationData")
                            .optString("continuation");
            if (!token.isEmpty()) continuations.add(token);
        }
    }

    @SuppressWarnings("StatementWithEmptyBody")
    private void items(JSONArray items) throws JSONException {
        for (int i = 0; i < items.length(); i++) {
            JSONObject item = items.optJSONObject(i);
            if (item == null) throw new JSONException("Invalid playlist item");
            JSONObject video = item.optJSONObject("playlistVideoRenderer");
            if (video != null) {
                String id = video.optString("videoId");
                if (!VideoInformation.isVideoId(id)) id = "";
                String title = InnertubeText.of(video.optJSONObject("title"));
                // Keep absent titles empty; the UI selects a fallback in the current locale.
                long duration = video.optLong("lengthSeconds") * 1000;
                entries.add(
                        new Episode(
                                offset + entries.size() + 1,
                                id,
                                title,
                                Math.max(0, duration),
                                video.optBoolean("isPlayable", !id.isEmpty())
                                        && !upcoming(video)
                                        && !"[Private video]".equals(title)
                                        && !"[Deleted video]".equals(title),
                                InnertubeText.of(video.optJSONObject("videoInfo"))));
            } else if ("Unavailable videos will be hidden during playback"
                    .equals(InnertubeText.of(object(item, "messageRenderer").optJSONObject("text")))) {
                // Informational banner from Show unavailable videos. The entries remain below it.
                // A banner saying videos are hidden is deliberately not accepted as a full catalog.
            } else if (item.has("continuationItemRenderer")) {
                String token =
                        object(item, "continuationItemRenderer", "continuationEndpoint", "continuationCommand")
                                .optString("token");
                if (token.isEmpty()) throw new JSONException("Missing continuation token");
                continuations.add(token);
            } else {
                // Unknown content inside the list must not silently shrink its episode count.
                throw new JSONException("Unsupported playlist row");
            }
        }
    }

    private static boolean upcoming(JSONObject video) {
        // A premiere waiting room can be isPlayable=true and already have a duration.
        // Trust the server's current status, not localized labels or the scheduled time:
        // a premiere may still be waiting after its announced start time.
        if (video.optJSONObject("upcomingEventData") != null) return true;
        JSONArray overlays = video.optJSONArray("thumbnailOverlays");
        if (overlays != null)
            for (int i = 0; i < overlays.length(); i++)
                if ("UPCOMING".equals(
                        object(overlays.optJSONObject(i), "thumbnailOverlayTimeStatusRenderer")
                                .optString("style"))) return true;
        return false;
    }

    /** @return The nested object, or an empty object if any part of the path is missing. */
    static JSONObject object(@Nullable JSONObject node, String... path) {
        JSONObject value = JsonUtils.findObject(node, path);
        return value == null ? new JSONObject() : value;
    }
}
