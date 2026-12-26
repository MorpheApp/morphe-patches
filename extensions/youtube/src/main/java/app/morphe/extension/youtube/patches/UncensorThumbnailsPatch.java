/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7157
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.patches;

import android.net.Uri;
import android.util.Base64;

import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.youtube.patches.utils.ProtoNode;
import app.morphe.extension.youtube.settings.Settings;

@SuppressWarnings("unused")
public final class UncensorThumbnailsPatch {

    private static final boolean UNCENSOR_THUMBNAILS = Settings.UNCENSOR_THUMBNAILS.get();

    /**
     * Query parameter of the image options, a base64 encoded proto message.
     */
    private static final String IMAGE_OPTIONS_PARAMETER = "sqp";
    private static final int IMAGE_OPTIONS_FIELD = 40734831;
    private static final int IMAGE_EFFECTS_FIELD = 111432382;
    private static final int IMAGE_BLUR_RADIUS_FIELD = 29;

    /**
     * Thumbnail of a video or a Short. Only the images that every video has load without the signed image options,
     * such as 'hq720' or 'hq720_2'. The other images of the video end with what they show, such as the language of
     * 'vi_lc/dQw4w9WgXcQ/hq720_it.jpg', 'hq720_custom_2' or the time of 'hqdefault_12345'. The path can also start
     * with a language, such as 'es/vi/dQw4w9WgXcQ/hq720.jpg'.
     */
    private static final Pattern THUMBNAIL_URL_PATTERN = Pattern.compile(
            "^https://i\\d*\\.ytimg\\.com/(?:[\\w-]+/)?(vi|vi_webp|vi_lc)/([\\w-]+)/"
                    + "([a-z]+\\d*(?:_[1-3](?=\\.))?)[^/.?]*(\\.\\w+)\\?[^#]*(.*)$");

    /**
     * YouTube blurs a thumbnail with the image options of the URL, which also have the size of the image
     * and are signed. A blurred thumbnail has a blur radius in the options.
     *
     * @return If YouTube blurs the thumbnail as sensitive content.
     */
    public static boolean isBlurred(String url) {
        if (!url.contains(IMAGE_OPTIONS_PARAMETER + '=')) {
            return false;
        }
        String options = Uri.parse(url).getQueryParameter(IMAGE_OPTIONS_PARAMETER);
        if (options == null) {
            return false;
        }
        List<ProtoNode> message = ProtoNode.parse(Base64.decode(options, Base64.URL_SAFE));
        return message != null && ProtoNode.field(
                ProtoNode.message(message, IMAGE_OPTIONS_FIELD, IMAGE_EFFECTS_FIELD), IMAGE_BLUR_RADIUS_FIELD) != null;
    }

    /**
     * Injection point. Called off the main thread and by multiple threads at the same time.
     *
     * @param originalURL Image URL for all image URLs loaded.
     */
    public static String overrideImageURL(String originalURL) {
        try {
            if (!UNCENSOR_THUMBNAILS || !isBlurred(originalURL)) {
                return originalURL;
            }
            Matcher matcher = THUMBNAIL_URL_PATTERN.matcher(originalURL);
            if (!matcher.matches()) {
                Logger.printDebug(() -> "Blurred image is not a known thumbnail: " + originalURL);
                return originalURL;
            }

            String path = matcher.group(1);
            // The fragment is kept, as it can be a mark of another patch.
            String replacement = "https://i.ytimg.com/" + ("vi_lc".equals(path) ? "vi" : path) + '/'
                    + matcher.group(2) + '/' + matcher.group(3) + matcher.group(4) + matcher.group(5);
            Logger.printDebug(() -> "Uncensored thumbnail: " + replacement);
            return replacement;
        } catch (Exception ex) {
            Logger.printException(() -> "overrideImageURL failure", ex);
            return originalURL;
        }
    }

    /**
     * Injection point. Called when an image is loaded, with its image model, such as the URL of the image.
     * <p>
     * Images are cached by the image model, so a thumbnail cached before the setting was turned on would stay blurred.
     */
    public static Object overrideImageModel(Object model) {
        if (!UNCENSOR_THUMBNAILS) {
            return model;
        }
        if (model instanceof String url) {
            return overrideImageURL(url);
        }
        if (model instanceof Uri uri) {
            String url = uri.toString();
            String replacement = overrideImageURL(url);
            return replacement.equals(url) ? model : Uri.parse(replacement);
        }
        return model;
    }
}
