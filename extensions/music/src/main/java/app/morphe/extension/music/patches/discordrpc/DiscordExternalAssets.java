/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/5609
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches.discordrpc;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.requests.Requester;

/**
 * Resolves external image URLs to Discord {@code mp:...} asset paths
 * using Discord's external-assets API, modeled after Metrolist's DiscordExternalAssets.
 */
public final class DiscordExternalAssets {
    private static final String EXTERNAL_ASSETS_API = "https://discord.com/api/v9/applications/%s/external-assets";
    private static final int CACHE_MAX_SIZE = 128;

    private static final class CacheEntry {
        final String asset;
        final int attempts;
        final long retryAtMs;

        CacheEntry(String asset, int attempts, long retryAtMs) {
            this.asset = asset;
            this.attempts = attempts;
            this.retryAtMs = retryAtMs;
        }
    }

    private static final Map<String, CacheEntry> cache = new LinkedHashMap<String, CacheEntry>(CACHE_MAX_SIZE, 0.75f, true) {
        @Override
        protected boolean removeEldestEntry(Map.Entry<String, CacheEntry> eldest) {
            return size() > CACHE_MAX_SIZE;
        }
    };

    private DiscordExternalAssets() {
    }

    public static synchronized String peekCache(String imageUrl) {
        if (imageUrl == null || imageUrl.isBlank()) return null;
        if (imageUrl.startsWith("mp:")) return imageUrl;
        CacheEntry entry = cache.get(imageUrl);
        return entry != null ? entry.asset : null;
    }

    public static synchronized void clearCache() {
        cache.clear();
    }

    public static synchronized String resolve(String imageUrl, String appId, String token) {
        Utils.verifyOffMainThread();
        if (imageUrl == null || imageUrl.isBlank()) return null;
        if (imageUrl.startsWith("mp:")) return imageUrl;

        long now = System.currentTimeMillis();
        CacheEntry existing = cache.get(imageUrl);
        if (existing != null) {
            if (existing.asset != null) return existing.asset;
            if (now < existing.retryAtMs) return null;
        }

        if (token == null || token.isBlank()) return null;

        long retryAfterMs = 0L;
        try {
            String url = String.format(EXTERNAL_ASSETS_API, appId);
            HttpURLConnection conn = Requester.openConnection(url);
            conn.setRequestMethod("POST");
            conn.setDoOutput(true);
            conn.setConnectTimeout(10000);
            conn.setReadTimeout(10000);
            conn.setRequestProperty("Authorization", token);
            conn.setRequestProperty("User-Agent", DiscordSuperProperties.USER_AGENT);
            conn.setRequestProperty("X-Super-Properties", DiscordSuperProperties.getBase64());
            conn.setRequestProperty("Content-Type", "application/json");

            JSONObject body = new JSONObject();
            JSONArray urls = new JSONArray();
            urls.put(imageUrl);
            body.put("urls", urls);

            try (OutputStream os = conn.getOutputStream()) {
                os.write(body.toString().getBytes(StandardCharsets.UTF_8));
            }

            int status = conn.getResponseCode();
            if (status >= 200 && status < 300) {
                String responseBody = Requester.parseString(conn);
                if (responseBody != null && !responseBody.isBlank()) {
                    JSONArray arr = new JSONArray(responseBody);
                    if (arr.length() > 0) {
                        JSONObject item = arr.getJSONObject(0);
                        String assetPath = item.optString("external_asset_path", "");
                        if (!assetPath.isBlank()) {
                            String result = "mp:" + assetPath;
                            cache.put(imageUrl, new CacheEntry(result, 0, 0L));
                            return result;
                        }
                    }
                }
            } else {
                if (status == 429) {
                    String retryHeader = conn.getHeaderField("Retry-After");
                    if (retryHeader != null) {
                        try {
                            retryAfterMs = (long) (Double.parseDouble(retryHeader) * 1000.0);
                        } catch (NumberFormatException ignored) {
                        }
                    }
                } else if (status >= 400 && status < 500) {
                    retryAfterMs = 30 * 60_000L;
                }
                Logger.printDebug(() -> "Discord external-assets HTTP " + status + " for " + imageUrl);
            }
        } catch (Exception ex) {
            Logger.printDebug(() -> "Discord external-assets failed: " + ex.getMessage());
        }

        int attempts = Math.min(7, (existing != null ? existing.attempts : 0) + 1);
        long backoffMs = Math.min(30 * 60_000L, 30_000L * (1L << (attempts - 1)));
        cache.put(imageUrl, new CacheEntry(null, attempts, now + Math.max(backoffMs, retryAfterMs)));
        return null;
    }

    public static Map<String, String> resolveAll(List<String> urls, String appId, String token) {
        Map<String, String> map = new HashMap<>();
        if (urls == null) return map;
        for (String u : urls) {
            String res = resolve(u, appId, token);
            if (res != null) map.put(u, res);
        }
        return map;
    }
}
