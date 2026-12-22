/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/340
 * https://github.com/MorpheApp/morphe-patches/pull/3655
 * https://github.com/MorpheApp/morphe-patches/pull/5170
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to Morphe contributions.
 */

package app.morphe.extension.shared.spoof.js;

import static app.morphe.extension.shared.Utils.isNotEmpty;

import android.util.Pair;

import androidx.annotation.Nullable;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.UnsupportedEncodingException;
import java.net.HttpURLConnection;
import java.net.SocketTimeoutException;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.innertube.PlayerResponseOuterClass.Format;
import app.morphe.extension.shared.innertube.PlayerResponseOuterClass.StreamingData;
import app.morphe.extension.shared.requests.Requester;
import app.morphe.extension.shared.settings.BaseSettings;
import app.morphe.extension.shared.settings.LongSetting;
import app.morphe.extension.shared.settings.SharedYouTubeSettings;
import app.morphe.extension.shared.settings.StringSetting;

import meow.nyx.quackjs.PlayerHints;
import meow.nyx.quackjs.PlayerProgram;

/**
 * The functions used in this class are referenced below:
 * - <a href="https://github.com/TeamNewPipe/NewPipeExtractor/blob/d9e9911e78d5a6db45c1daeeea5280d10ca3f70d/extractor/src/main/java/org/schabi/newpipe/extractor/services/youtube/YoutubeJavaScriptExtractor.java">TeamNewPipe/NewPipeExtractor#YoutubeJavaScriptExtractor</a>
 * - <a href="https://github.com/TeamNewPipe/NewPipeExtractor/blob/d9e9911e78d5a6db45c1daeeea5280d10ca3f70d/extractor/src/main/java/org/schabi/newpipe/extractor/services/youtube/YoutubeJavaScriptPlayerManager.java">TeamNewPipe/NewPipeExtractor#YoutubeJavaScriptPlayerManager</a>
 * - <a href="https://github.com/TeamNewPipe/NewPipeExtractor/blob/d9e9911e78d5a6db45c1daeeea5280d10ca3f70d/extractor/src/main/java/org/schabi/newpipe/extractor/services/youtube/YoutubeSignatureUtils.java">TeamNewPipe/NewPipeExtractor#YoutubeSignatureUtils</a>
 * - <a href="https://github.com/TeamNewPipe/NewPipeExtractor/blob/d9e9911e78d5a6db45c1daeeea5280d10ca3f70d/extractor/src/main/java/org/schabi/newpipe/extractor/services/youtube/YoutubeThrottlingParameterUtils.java">TeamNewPipe/NewPipeExtractor#YoutubeThrottlingParameterUtils</a>
 */
public final class JavaScriptManager {
    /**
     * Regular expression pattern to find the signature timestamp.
     */
    private static final Pattern SIGNATURE_TIMESTAMP_PATTERN = Pattern.compile("signatureTimestamp[=:](\\d+)");
    /**
     * Regular expression pattern to find the 'n' parameter in streamingUrl.
     */
    private static final Pattern THROTTLING_PARAM_N_PATTERN = Pattern.compile("[&?]n=([^&]+)");
    /**
     * Regular expression pattern to find the 's' parameter in signatureCipher.
     */
    private static final Pattern THROTTLING_PARAM_S_PATTERN = Pattern.compile("s=([^&]+)");
    /**
     * Regular expression pattern to find the 'url' parameter in signatureCipher.
     */
    private static final Pattern THROTTLING_PARAM_URL_PATTERN = Pattern.compile("&url=([^&]+)");
    /**
     * Regular expression pattern to find variables used in JavaScript url.
     */
    private static final Pattern PLAYER_JS_HASH_PATTERN =
            Pattern.compile("player\\\\/([a-z0-9]{8})\\\\/");
    /**
     * JavaScript cached time setting.
     */
    private static final LongSetting PLAYER_JS_SAVED_MILLISECONDS =
            SharedYouTubeSettings.SPOOF_VIDEO_STREAMS_PLAYER_JS_SAVED_MILLISECONDS;
    /**
     * JavaScript hash setting.
     */
    private static final StringSetting PLAYER_JS_HASH =
            SharedYouTubeSettings.SPOOF_VIDEO_STREAMS_PLAYER_JS_HASH_VALUE;
    /**
     * Whether to use QuackJS instead of yt-dlp-ejs.
     */
    private static final boolean USE_QUACK_JS =
            SharedYouTubeSettings.SPOOF_VIDEO_STREAMS_PLAYER_JS_QUACK.get();
    /**
     * Variant of JavaScript url.
     * If {@link #USE_QUACK_JS} is true, the player hints are fetched from the MetrolistGroup/faraday repository,
     * which supports only {@link JavaScriptVariant#WEB}.
     */
    private static final JavaScriptVariant PLAYER_JS_VARIANT = USE_QUACK_JS
            ? JavaScriptVariant.WEB
            : SharedYouTubeSettings.SPOOF_VIDEO_STREAMS_PLAYER_JS_VARIANT.get();
    /**
     * Format of JavaScript url.
     */
    private static final String BASE_JS_PLAYER_URL_FORMAT = PLAYER_JS_VARIANT.format;
    /**
     * Url used to find variables used in JavaScript url.
     */
    private static final String IFRAME_API_URL = "https://www.youtube.com/iframe_api";
    /**
     * Host of the player JavaScript and the iframe API.
     */
    private static final String YOUTUBE_HOST = "://www.youtube.com/";
    /**
     * Hosts with the same files, used if {@link #YOUTUBE_HOST} cannot be reached, as some networks block it
     * but not the hosts the app uses. The mobile website has the player JavaScript but not the iframe API.
     */
    private static final String[] YOUTUBE_FALLBACK_HOSTS = {
            "://youtube.googleapis.com/",
            "://m.youtube.com/"
    };
    /**
     * Player config url within the MetrolistGroup/faraday repository.
     */
    private static final String FARADAY_CONFIG_URL =
            "https://raw.githubusercontent.com/MetrolistGroup/faraday/master/registry/player_configs.json";
    /**
     * Player JavaScript is approximately 3MB in size,
     * So downloading it every time the app is launched results in unnecessary data usage.
     * Player JavaScript has a lifespan of approximately one month.
     * Downloaded player JavaScript is saved in the cache directory and remains valid for approximately 7 days.
     */
    private static final long PLAYER_JS_CACHE_EXPIRATION_MILLISECONDS = 7 * 24 * 60 * 60 * 1000L; // 7 days.
    /**
     * User-agent of the Mobile client.
     */
    private static final String USER_AGENT =
            "Mozilla/5.0 (Android 13; Mobile; rv:100.0) Gecko/100.0 Firefox/100.0";
    /**
     * Faraday config file saved in the cache directory.
     * The hints of a player never change, so the file is only downloaded again
     * when it does not have the current player.
     */
    private static final File FARADAY_CONFIG_FILE =
            new File(Utils.getContext().getCacheDir(), "faraday_player_configs.json");
    /**
     * Class used to deobfuscate, powered by SmartTube.
     */
    @Nullable
    private volatile static PlayerDataExtractor cachedPlayerDataExtractor;
    /**
     * Class used to deobfuscate, powered by QuackJS.
     */
    @Nullable
    private volatile static PlayerProgram cachedPlayerProgram;
    /**
     * If QuackJS cannot compile the player, as it does not support every player yet,
     * and the device has the JavaScript engine yt-dlp-ejs runs in.
     * The player is then deobfuscated with yt-dlp-ejs instead.
     */
    private volatile static boolean quackJsUnsupportedPlayer;
    /**
     * JavaScript contents.
     */
    @Nullable
    private volatile static String cachedPlayerJs;
    /**
     * JavaScript file to be saved in the cache directory.
     */
    @Nullable
    private volatile static File cachedPlayerJsFile;
    /**
     * JavaScript url hash.
     */
    @Nullable
    private volatile static String cachedPlayerJsHash;
    /**
     * JavaScript url.
     */
    @Nullable
    private volatile static String cachedPlayerJsUrl;
    /**
     * Field value included when sending a request.
     */
    @Nullable
    private volatile static Integer cachedSignatureTimestamp;

    /**
     * Separate from the player js lock, so the signature timestamp is not blocked while the engine starts.
     */
    private static final Object EXTRACTOR_LOCK = new Object();
    private static final Object PLAYER_JS_LOCK = new Object();
    private static final AtomicBoolean warmUpStarted = new AtomicBoolean();

    private JavaScriptManager() {
    }

    /**
     * Starts the JavaScript engine while the player request is still on the network,
     * instead of after its response.
     */
    public static void warmUpInBackground() {
        if (!Utils.isNetworkConnected() || cachedPlayerDataExtractor != null || cachedPlayerProgram != null || !warmUpStarted.compareAndSet(false, true)) {
            return;
        }
        Utils.runOnBackgroundThread(() -> {
            try {
                final long start = System.currentTimeMillis();
                if (!USE_QUACK_JS || (getPlayerProgram() == null && quackJsUnsupportedPlayer)) {
                    getPlayerDataExtractor();
                }
                Logger.printDebug(() -> "JavaScript warm up took: " + (System.currentTimeMillis() - start) + "ms");
            } catch (Exception ex) {
                Logger.printException(() -> "JavaScript warm up failure", ex);
            } finally {
                warmUpStarted.set(false);
            }
        });
    }

    private static void handleDebugToast(String message) {
        if (Logger.isDebugEnabled() && BaseSettings.DEBUG_TOAST_ON_ERROR.get()) {
            Utils.showToastShort(message);
        } else {
            Logger.printInfo(() -> message);
        }
    }

    @Nullable
    private static PlayerDataExtractor getPlayerDataExtractor() {
        synchronized (EXTRACTOR_LOCK) {
            if (cachedPlayerDataExtractor == null) {
                String playerJs = getPlayerJs();
                if (isNotEmpty(playerJs)) {
                    cachedPlayerDataExtractor = new PlayerDataExtractor(playerJs, Objects.requireNonNull(cachedPlayerJsHash));
                } else if (Utils.isNetworkConnected()) {
                    Logger.printException(() -> "playerJs not found");
                } else {
                    Logger.printInfo(() -> "playerJs not found (network disconnected)");
                }
            }

            return cachedPlayerDataExtractor;
        }
    }

    @Nullable
    private static PlayerProgram getPlayerProgram() {
        synchronized (EXTRACTOR_LOCK) {
            if (cachedPlayerProgram == null && !quackJsUnsupportedPlayer) {
                String playerJs = getPlayerJs();
                if (isNotEmpty(playerJs)) {
                    try {
                        cachedPlayerProgram = PlayerProgram.compile(playerJs, getFaradayPlayerHints());
                    } catch (Exception ex) {
                        if (JavaScriptEngineSupport.supportsJavaScriptEngine()) {
                            quackJsUnsupportedPlayer = true;
                            Logger.printInfo(() -> "QuackJS cannot compile the player: "
                                    + cachedPlayerJsHash + ", using yt-dlp-ejs instead", ex);
                        } else {
                            Logger.printException(() -> "Failed to compile playerJs", ex);
                        }
                    }
                } else if (Utils.isNetworkConnected()) {
                    Logger.printException(() -> "playerJs not found");
                } else {
                    Logger.printInfo(() -> "playerJs not found (network disconnected)");
                }
            }

            return cachedPlayerProgram;
        }
    }

    /**
     * @return The hints of the current player from the Faraday config,
     *         or null if it does not have the player, and QuackJS then finds them in the player JavaScript.
     */
    @Nullable
    private static PlayerHints getFaradayPlayerHints() {
        String javaScriptHash = Objects.requireNonNull(cachedPlayerJsHash);

        if (FARADAY_CONFIG_FILE.exists()) {
            PlayerHints hints = findFaradayPlayerHints(readFromFile(FARADAY_CONFIG_FILE), javaScriptHash);
            if (hints != null) {
                return hints;
            }
        }

        String configData = downloadUrl(FARADAY_CONFIG_URL);
        if (isNotEmpty(configData)) {
            saveToFile(FARADAY_CONFIG_FILE, configData);
            PlayerHints hints = findFaradayPlayerHints(configData, javaScriptHash);
            if (hints != null) {
                return hints;
            }
        }

        Logger.printInfo(() -> "Faraday config has no hints for player: " + javaScriptHash);
        return null;
    }

    @Nullable
    private static PlayerHints findFaradayPlayerHints(@Nullable String configData, String javaScriptHash) {
        if (!isNotEmpty(configData)) {
            return null;
        }

        try {
            JSONObject players = new JSONObject(configData).getJSONObject("players");
            JSONObject player = players.optJSONObject(javaScriptHash);
            if (player == null) {
                // Players with the same code are listed once, with the hashes of the others as aliases.
                Iterator<String> keys = players.keys();
                while (player == null && keys.hasNext()) {
                    JSONObject entry = players.getJSONObject(keys.next());
                    if (hasAlias(entry, javaScriptHash)) {
                        player = entry;
                    }
                }
            }

            if (player == null) {
                return null;
            }

            PlayerHints hints = new PlayerHints(
                    player.getString("sig"),
                    player.getString("nClass"),
                    player.getInt("sts")
            );
            Logger.printDebug(() -> "Faraday player hints: " + hints + ", javaScriptHash: " + javaScriptHash);
            return hints;
        } catch (JSONException ex) {
            Logger.printException(() -> "Failed to parse Faraday config", ex);
            return null;
        }
    }

    private static boolean hasAlias(JSONObject player, String javaScriptHash) {
        JSONArray aliases = player.optJSONArray("aliases");
        if (aliases != null) {
            for (int i = 0, length = aliases.length(); i < length; i++) {
                if (javaScriptHash.equals(aliases.optString(i))) {
                    return true;
                }
            }
        }
        return false;
    }

    @Nullable
    private static String getPlayerJs() {
        synchronized (PLAYER_JS_LOCK) {
            return getPlayerJsLocked();
        }
    }

    @Nullable
    private static String getPlayerJsLocked() {
        if (cachedPlayerJs == null) {
            String playerJsUrl = getPlayerJsUrl();
            if (isNotEmpty(playerJsUrl)) {
                File cacheFile = Objects.requireNonNull(cachedPlayerJsFile);
                String cacheFileName = cacheFile.getName();
                long currentTime = System.currentTimeMillis();

                // There is a player JavaScript saved in the cache, and it was saved within 7 days.
                // Use the player JavaScript saved in the cache.
                if (cacheFile.exists() && (currentTime - cacheFile.lastModified()) < PLAYER_JS_CACHE_EXPIRATION_MILLISECONDS) {
                    String cachedData = readFromFile(cacheFile);
                    if (isNotEmpty(cachedData)) {
                        Logger.printDebug(() -> "Player js cache found: " + cacheFileName);
                        cachedPlayerJs = cachedData;
                        return cachedData;
                    }
                }

                // There is no player JavaScript save in the cache,
                // or if there is a player JavaScript, it has been more than 7 days since it was last saved.
                // Download the latest player JavaScript.
                String playerJs = downloadYouTubeUrl(playerJsUrl);
                if (isNotEmpty(playerJs)) {
                    cachedPlayerJs = playerJs;
                    saveToFile(cacheFile, playerJs);
                    Logger.printDebug(() -> "Saved Player js cache: " + cacheFileName);
                    deleteOtherPlayerJsFiles(cacheFile);
                }
            } else {
                Logger.printException(() -> "playerJsUrl not found");
            }
        }

        return cachedPlayerJs;
    }

    @Nullable
    private static String getPlayerJsUrl() {
        if (cachedPlayerJsUrl == null) {
            long currentTime = System.currentTimeMillis();
            long lastSavedTime = PLAYER_JS_SAVED_MILLISECONDS.get();

            if (!PLAYER_JS_HASH.get().isEmpty()
                    && currentTime - lastSavedTime < PLAYER_JS_CACHE_EXPIRATION_MILLISECONDS) {
                // There is a hash saved in the settings and it was saved within 7 days.
                // Use the hash saved in the settings.
                cachedPlayerJsHash = PLAYER_JS_HASH.get();
                String playerJsHash = cachedPlayerJsHash;
                Logger.printDebug(() -> "Player js hash found in cache: " + playerJsHash);
            } else {
                // There is no hash save in the settings,
                // or if there is a hash, it has been more than 7 days since it was last saved.
                // To get the latest hash, fetch the iframe API.
                String iframeContent = downloadYouTubeUrl(IFRAME_API_URL);
                if (isNotEmpty(iframeContent)) {
                    Matcher matcher = PLAYER_JS_HASH_PATTERN.matcher(iframeContent);
                    if (matcher.find()) {
                        cachedPlayerJsHash = matcher.group(1);

                        PLAYER_JS_HASH.save(cachedPlayerJsHash);

                        PLAYER_JS_SAVED_MILLISECONDS.save(currentTime);
                    } else {
                        Logger.printException(() -> "iframeContent not found");
                    }
                }
            }

            if (isNotEmpty(cachedPlayerJsHash)) {
                cachedPlayerJsFile = new File(Utils.getContext().getCacheDir(),
                        getPlayerJsFilePrefix(PLAYER_JS_VARIANT) + cachedPlayerJsHash + ".js");
                cachedPlayerJsUrl = String.format(BASE_JS_PLAYER_URL_FORMAT, cachedPlayerJsHash);
            }
        }

        return cachedPlayerJsUrl;
    }

    @Nullable
    public static Integer getSignatureTimestamp() {
        if (cachedSignatureTimestamp == null) {
            try {
                String playerJs = getPlayerJs();
                if (isNotEmpty(playerJs)) {
                    Matcher matcher = SIGNATURE_TIMESTAMP_PATTERN.matcher(playerJs);
                    if (matcher.find()) {
                        String signatureTimestamp = matcher.group(1);
                        if (isNotEmpty(signatureTimestamp)) {
                            cachedSignatureTimestamp = Integer.parseInt(signatureTimestamp);
                        } else {
                            Logger.printException(() -> "SignatureTimestamp is null or empty");
                        }
                    } else {
                        Logger.printException(() -> "SignatureTimestamp not found");
                    }
                }
            } catch (Exception ex) {
                Logger.printException(() -> "Failed to set SignatureTimestamp", ex);
            }
        }

        return cachedSignatureTimestamp;
    }

    @Nullable
    public static String getJavaScriptHash() {
        return cachedPlayerJsHash;
    }

    public static boolean isUseQuackJs() {
        return USE_QUACK_JS;
    }

    public static String getJavaScriptVariant() {
        return PLAYER_JS_VARIANT.name();
    }

    /**
     * Downloads a url of {@link #YOUTUBE_HOST}, or the same file of another host if that fails.
     */
    @Nullable
    private static String downloadYouTubeUrl(String url) {
        String content = downloadUrl(url);
        for (int i = 0; !isNotEmpty(content) && i < YOUTUBE_FALLBACK_HOSTS.length; i++) {
            content = downloadUrl(url.replace(YOUTUBE_HOST, YOUTUBE_FALLBACK_HOSTS[i]));
        }
        return content;
    }

    @Nullable
    public static String downloadUrl(String url) {
        if (!Utils.isNetworkConnected()) {
            Logger.printDebug(() -> "No internet connection: " + url);
            return null;
        }

        try {
            Logger.printDebug(() -> "Starting download of: " + url);
            Logger.printExceptionIfDebug(() -> Utils.isCurrentlyOnMainThread()
                    ? "Debug: downloadUrl() called on main thread!"
                    : null);

            final long start = System.currentTimeMillis();
            final int connectionTimeoutMillis = 5000;
            HttpURLConnection connection = Requester.openConnection(url);
            connection.setFixedLengthStreamingMode(0);
            connection.setRequestMethod("GET");
            connection.setRequestProperty("User-Agent", USER_AGENT);
            connection.setConnectTimeout(connectionTimeoutMillis);
            connection.setReadTimeout(connectionTimeoutMillis);
            final int responseCode = connection.getResponseCode();

            final String content;
            if (responseCode == HttpURLConnection.HTTP_OK) {
                content = Requester.parseString(connection);
            } else {
                Logger.printDebug(() -> "Ignoring response code: " + responseCode);
                content = null;
            }
            // Don't disconnect, as connection may be reused in the near future.

            Logger.printDebug(() -> "Download took: " + (System.currentTimeMillis() - start) + "ms for URL: " + url);
            return content;
        } catch (SocketTimeoutException ex) {
            Logger.printInfo(() -> "Download timed out: " + url);
        } catch (IOException ex) {
            Logger.printInfo(() -> "Could not download URL: " + url, ex);
        }

        if (Logger.isDebugEnabled()) {
            Utils.showToastLong("Could not download URL: " + url);
        }

        return null;
    }

    /**
     * JavaScript clients require deciphering.
     * Deciphering is performed in format, adaptiveFormat, and serverAbrStreamingUrl.
     * Deciphering is performed by executing the player JavaScript with the V8 runtime.
     * A single execution of the V8 runtime requires significant computational time.
     * To minimize computational time, all query parameters requiring deciphering are stored in a single request (List),
     * and all query parameters are deobfuscated with a single run of the runtime.
     *
     * @param streamingData StreamingData containing obfuscated parameters.
     * @return              StreamingData builder containing deobfuscated parameters.
     */
    @Nullable
    public static StreamingData.Builder getDeobfuscatedStreamingData(StreamingData streamingData,
                                                                     String poToken,
                                                                     boolean requireSABR) {
        StreamingData.Builder streamingDataBuilder = streamingData.toBuilder();
        String serverAbrStreamingUrl = streamingData.getServerAbrStreamingUrl();

        List<Format> formats = streamingData.getFormatsList();
        String fallbackParam = "";

        // Initialize streamingDataBuilder before adding formats.
        streamingDataBuilder.clearFormats();

        if (isNotEmpty(serverAbrStreamingUrl)) {
            fallbackParam = getNQueryParameter(serverAbrStreamingUrl);
        } else if (!formats.isEmpty()) {
            String url = formats.get(0).getUrl();
            if (isNotEmpty(url)) {
                fallbackParam = getNQueryParameter(url);
            }
        }

        // Deobfuscate formats.
        deobfuscateFormat(
                streamingDataBuilder,
                formats,
                serverAbrStreamingUrl,
                fallbackParam,
                poToken,
                false,
                requireSABR
        );

        // Initialize streamingDataBuilder before adding adaptiveFormats.
        streamingDataBuilder.clearAdaptiveFormats();

        // Deobfuscate adaptiveFormats.
        boolean deobfuscateResult = deobfuscateFormat(
                streamingDataBuilder,
                streamingData.getAdaptiveFormatsList(),
                serverAbrStreamingUrl,
                fallbackParam,
                poToken,
                true,
                requireSABR
        );

        if (!deobfuscateResult) {
            return null;
        }

        return streamingDataBuilder;
    }

    private static boolean deobfuscateFormat(StreamingData.Builder streamingDataBuilder,
                                             List<Format> formats,
                                             String serverAbrStreamingUrl,
                                             String fallbackParam,
                                             String poToken,
                                             boolean isAdaptiveFormats,
                                             boolean requireSABR) {
        if (!isAdaptiveFormats) {
            // Since formats aren't used for playback, there's no problem using the default instance.
            streamingDataBuilder.addFormats(Format.newBuilder().build());
            return true;
        }

        if (formats != null && !formats.isEmpty()) {
            // In streamingData, all n-parameters have the same value.
            String obfuscatedNParameter = null;

            List<String> obfuscatedSParameters = new ArrayList<>();
            List<String> obfuscatedUrlParameters = new ArrayList<>();

            // formats or adaptiveFormats have a signatureCipher or a url.
            // Therefore, the computation time can be reduced by checking whether the first format has a signatureCipher or not.
            final boolean hasSignatureCipher = isNotEmpty(formats.get(0).getSignatureCipher());

            for (Format format : formats) {
                // If a signatureCipher is present, the url field must be assembled while iterating over each format.
                if (hasSignatureCipher) {
                    String signatureCipher = format.getSignatureCipher();
                    Matcher sParamMatcher = THROTTLING_PARAM_S_PATTERN.matcher(signatureCipher);
                    Matcher urlParamMatcher = THROTTLING_PARAM_URL_PATTERN.matcher(signatureCipher);
                    if (sParamMatcher.find() && urlParamMatcher.find()) {
                        // The s-parameter from signatureCipher.
                        String obfuscatedSParameter = sParamMatcher.group(1);
                        // The url-parameter from signatureCipher.
                        String obfuscatedUrl = urlParamMatcher.group(1);
                        if (isNotEmpty(obfuscatedSParameter) && isNotEmpty(obfuscatedUrl)) {
                            obfuscatedUrl = decodeURL(obfuscatedUrl);

                            obfuscatedSParameters.add(decodeURL(obfuscatedSParameter));
                            obfuscatedUrlParameters.add(obfuscatedUrl);

                            if (obfuscatedNParameter == null) {
                                obfuscatedNParameter = getNQueryParameter(obfuscatedUrl);
                            }
                        }
                    }
                } else if (!requireSABR) { // If a url is present, simply iterate over each format and replace the n-parameters.
                    String nQueryParameter = getNQueryParameter(format.getUrl());
                    if (isNotEmpty(nQueryParameter)) {
                        obfuscatedNParameter = nQueryParameter;
                        break;
                    }
                } else if (isNotEmpty(fallbackParam)) {
                    obfuscatedNParameter = fallbackParam;
                    break;
                }
            }

            // streamingData always has one n-parameter.
            if (isNotEmpty(obfuscatedNParameter)) {
                Pair<String, List<String>> results = deobfuscateParameters(obfuscatedNParameter, obfuscatedSParameters);
                if (results == null) {
                    return false;
                }
                String deobfuscatedNParameter = results.first;
                List<String> deobfuscatedSParameters = results.second;
                if (hasSignatureCipher && deobfuscatedSParameters.isEmpty()) {
                    handleDebugToast("Debug: Failed to deobfuscate signatureCipher");
                    return false;
                }

                int i = 0;
                for (Format format : formats) {
                    Format.Builder formatBuilder = format.toBuilder();
                    if (!requireSABR) {
                        String obfuscatedUrl = hasSignatureCipher
                                // Assemble the url.
                                ? obfuscatedUrlParameters.get(i) + "&sig=" + deobfuscatedSParameters.get(i)
                                : format.getUrl();
                        String deobfuscatedUrl = obfuscatedUrl.replace(obfuscatedNParameter, deobfuscatedNParameter);
                        if (isNotEmpty(poToken)) {
                            deobfuscatedUrl = deobfuscatedUrl + "&pot=" + poToken;
                        }
                        formatBuilder.setUrl(deobfuscatedUrl);
                        formatBuilder.clearSignatureCipher();
                    }
                    Format newFormat = formatBuilder.build();
                    streamingDataBuilder.addAdaptiveFormats(newFormat);
                    i++;
                }

                String deobfuscatedServerAbrStreamingUrl = "";
                if (isNotEmpty(serverAbrStreamingUrl)) {
                    deobfuscatedServerAbrStreamingUrl = serverAbrStreamingUrl.replace(obfuscatedNParameter, deobfuscatedNParameter);

                    if (isNotEmpty(poToken)) {
                        deobfuscatedServerAbrStreamingUrl = deobfuscatedServerAbrStreamingUrl + "&pot=" + poToken;
                    }
                }

                streamingDataBuilder.setServerAbrStreamingUrl(deobfuscatedServerAbrStreamingUrl);

                return true;
            }
        }

        return false;
    }

    /**
     * @return The deobfuscated n-parameter and s-parameters, or null if the n-parameter could not be deobfuscated.
     */
    @Nullable
    private static Pair<String, List<String>> deobfuscateParameters(String obfuscatedNParameter,
                                                                    List<String> obfuscatedSParameters) {
        if (USE_QUACK_JS && !quackJsUnsupportedPlayer) {
            PlayerProgram playerProgram = getPlayerProgram();
            if (playerProgram != null) {
                try {
                    List<String> deobfuscatedSParameters = new ArrayList<>(obfuscatedSParameters.size());
                    for (String obfuscatedSParameter : obfuscatedSParameters) {
                        deobfuscatedSParameters.add(playerProgram.decipherSignature(obfuscatedSParameter));
                    }
                    return new Pair<>(playerProgram.transformN(obfuscatedNParameter), deobfuscatedSParameters);
                } catch (Exception ex) {
                    Logger.printException(() -> "QuackJS failed to deobfuscate", ex);
                    return null;
                }
            }

            // The player is deobfuscated with yt-dlp-ejs below if QuackJS cannot compile it.
            if (!quackJsUnsupportedPlayer) {
                return null;
            }
        }

        PlayerDataExtractor playerDataExtractor = getPlayerDataExtractor();
        if (playerDataExtractor == null) {
            return null;
        }

        var results = playerDataExtractor.bulkSigExtract(
                Collections.singletonList(obfuscatedNParameter),
                obfuscatedSParameters
        );

        // Since there is only one obfuscated n-parameter, there is also only one deobfuscated n-parameter
        List<String> deobfuscatedNParameters = results.first;
        if (deobfuscatedNParameters.isEmpty()) {
            handleDebugToast("Debug: Failed to deobfuscate n-parameter");
            return null;
        }
        return new Pair<>(deobfuscatedNParameters.get(0), results.second);
    }

    private static String getNQueryParameter(String url) {
        Matcher matcher = THROTTLING_PARAM_N_PATTERN.matcher(url);
        return matcher.find() ? matcher.group(1) : "";
    }

    private static String decodeURL(String urlDecoded) {
        try {
            //noinspection CharsetObjectCanBeUsed
            urlDecoded = URLDecoder.decode(urlDecoded, "UTF-8");
        } catch (UnsupportedEncodingException ex) {
            Logger.printException(() -> "Failed to decode url", ex);
        }
        return urlDecoded;
    }

    private static String readFromFile(File file) {
        try {
            //noinspection ReadWriteStringCanBeUsed
            return new String(Files.readAllBytes(file.toPath()), StandardCharsets.UTF_8);
        } catch (IOException ex) {
            Logger.printException(() -> "Failed to read file", ex);
            return null;
        }
    }

    /**
     * A new player is released every few days, so the old ones of every variant would pile up.
     */
    private static void deleteOtherPlayerJsFiles(File current) {
        File directory = current.getParentFile();
        if (directory == null) {
            return;
        }
        File[] files = directory.listFiles((dir, name) -> {
            if (name.equals(current.getName())) return false;
            for (JavaScriptVariant variant : JavaScriptVariant.values()) {
                if (name.startsWith(getPlayerJsFilePrefix(variant))) return true;
            }
            return false;
        });
        if (files != null) {
            for (File old : files) {
                Logger.printDebug(() -> "Deleting old Player js cache: " + old.getName());
                Utils.deleteQuietly(old);
            }
        }
    }

    private static String getPlayerJsFilePrefix(JavaScriptVariant variant) {
        return "player_js_" + variant.name().toLowerCase(Locale.ROOT) + "_";
    }

    private static void saveToFile(File file, String content) {
        try (FileOutputStream fos = new FileOutputStream(file)) {
            fos.write(content.getBytes(StandardCharsets.UTF_8));
        } catch (IOException ex) {
            Logger.printException(() -> "Failed to save file", ex);
        }
    }
}