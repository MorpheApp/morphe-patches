/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7142
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.yandex;

import androidx.annotation.Nullable;

import java.io.IOException;
import java.util.regex.Pattern;

import app.morphe.extension.youtube.settings.Settings;

/**
 * Where the requests are sent. The proxy servers run "vot-worker", which has the same paths as Yandex.
 */
public enum YandexServer {
    DIRECT(null),
    VTRANS("vot-worker.vtrans.eu.cc"),
    TOIL_DUMP("vot-new.toil-dump.workers.dev"),
    CUSTOM(null);

    private static final String YANDEX_API_URL = "https://api.browser.yandex.ru";
    private static final String YANDEX_AUDIO_URL = "https://vtrans.s3-private.mds.yandex.net/tts/prod/";
    private static final String PROXY_AUDIO_PATH = "/video-translation/audio-proxy/";

    private static final Pattern SCHEME = Pattern.compile("^https?://", Pattern.CASE_INSENSITIVE);
    private static final Pattern HOST = Pattern.compile("[A-Za-z0-9.-]+(:\\d{1,5})?");

    @Nullable
    private final String host;

    YandexServer(@Nullable String host) {
        this.host = host;
    }

    public static YandexServer selected() {
        return Settings.VOT_YANDEX_SERVER.get();
    }

    /**
     * @return If the server belongs to a stranger, so it must not receive the token of the Yandex account.
     * A custom one can be of the user.
     */
    public boolean isPublicProxy() {
        return host != null;
    }

    /**
     * @return False if the user selected a custom server without a usable address, which no retry can fix.
     */
    boolean hasValidAddress() {
        return this != CUSTOM || isHost(hostOf(Settings.VOT_YANDEX_CUSTOM_SERVER.get()));
    }

    String apiUrl() throws IOException {
        return switch (this) {
            case DIRECT -> YANDEX_API_URL;
            case CUSTOM -> proxyUrl(Settings.VOT_YANDEX_CUSTOM_SERVER.get());
            default -> "https://" + host;
        };
    }

    /**
     * @param url Url of a track as Yandex gives it.
     */
    String audioUrl(String url) throws IOException {
        return this == DIRECT ? url : proxyAudioUrl(url, apiUrl());
    }

    static String proxyAudioUrl(String url, String proxyUrl) {
        return url.startsWith(YANDEX_AUDIO_URL)
                ? proxyUrl + PROXY_AUDIO_PATH + url.substring(YANDEX_AUDIO_URL.length())
                : url;
    }

    /**
     * @param address What the user entered, which can be a copied url.
     */
    static String proxyUrl(String address) throws IOException {
        String customHost = hostOf(address);
        if (!isHost(customHost)) {
            throw new IOException("Not a server: " + address);
        }
        return "https://" + customHost;
    }

    private static String hostOf(String address) {
        String text = SCHEME.matcher(address.trim()).replaceFirst("");
        final int pathStart = text.indexOf('/');
        return pathStart < 0 ? text : text.substring(0, pathStart);
    }

    private static boolean isHost(String text) {
        return HOST.matcher(text).matches();
    }
}
