/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.patches.utils;

import androidx.annotation.Nullable;

import com.google.protobuf.CodedInputStream;
import com.google.protobuf.InvalidProtocolBufferException;
import com.google.protobuf.WireFormat;

import java.io.File;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.regex.Pattern;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.youtube.innertube.FeedCardLayoutOuterClass.CapabilitiesSubscriptionConfig;
import app.morphe.extension.youtube.innertube.FeedCardLayoutOuterClass.SubscriptionConfig;
import app.morphe.extension.youtube.innertube.FeedCardLayoutOuterClass.TemplateConfig;
import app.morphe.extension.youtube.innertube.FeedCardLayoutOuterClass.ThemeSubscriptionConfig;
import app.morphe.extension.youtube.innertube.FeedCardLayoutOuterClass.UriTemplateConfig;

/**
 * Template that new elements are built with. The uri includes the hash of the template version,
 * and the subscriptions of the element write the theme and the capabilities to fields of the model.
 * Both are taken from the elements of the template that the server sends, if any, so they follow
 * the new versions of the template. Until such an element is seen, the uri is taken from the template
 * cache of the app, or from the templates the app receives, and the fields are the known ones.
 */
public final class ElementTemplate {
    /**
     * Minimum time between the lookups of the template in the template cache of the app.
     */
    private static final long LOOKUP_INTERVAL_MILLIS = 10_000;
    /**
     * Time before the cache is looked up again while no version of the template is known,
     * or while the version that is used was not found by the last lookup.
     */
    private static final long CONFIRM_INTERVAL_MILLIS = 1000;
    /**
     * Minimum time between the checks of the elements of the template, after the template is taken from an element.
     */
    private static final long ELEMENT_CHECK_INTERVAL_MILLIS = 60_000;
    /**
     * What follows the template name, before "|hash", such as "-fe" or "-w". Anything can follow the name,
     * as it changes with the A/B tests, except another variant of the template, such as "-js-fe".
     */
    private static final Pattern SUFFIX_PATTERN = Pattern.compile("(?!-js-)[^|]*");

    /**
     * Template name without the end of the extension, as YouTube sends the same templates with the extension
     * ".eml", or ".e" in a newer A/B test, such as "lockup.e".
     */
    private final String name;
    /**
     * Name of another variant of the template, used only while no version of {@link #name} is cached.
     */
    @Nullable
    private final String fallbackName;
    public final int modelField;
    private volatile int themeField;
    private volatile int capabilitiesField;
    @Nullable
    private volatile String uri;
    /**
     * Whether the uri was taken from an element, with the fields, or from a template the app received,
     * which the app can use before it's written to the cache.
     */
    private volatile boolean fromElement;
    /**
     * Whether the last lookup did not find the version of the uri in the cache,
     * which is replaced only if the next lookup does not find it either.
     */
    private volatile boolean missingInCache;
    private volatile long cacheLookupTime;
    private volatile long synchronousLookupTime;
    private long elementCheckTime;

    public ElementTemplate(String name, @Nullable String fallbackName, int modelField, int themeField,
                           int capabilitiesField) {
        this.name = name;
        this.fallbackName = fallbackName;
        this.modelField = modelField;
        this.themeField = themeField;
        this.capabilitiesField = capabilitiesField;
    }

    /**
     * The app writes the templates it receives to its cache later, which can be after the first elements
     * are shown, such as after the data of the app is cleared.
     *
     * @param receivedUri The name and the version of a resource the app received, such as "lockup.eml-fe|a8d3a40d".
     */
    public void onReceived(String receivedUri) {
        if (uri != null || !isTemplate(receivedUri, name)) {
            return;
        }
        synchronized (this) {
            if (uri == null) {
                Logger.printDebug(() -> "Received template: " + receivedUri);
                uri = receivedUri;
                fromElement = true;
                missingInCache = false;
            }
        }
    }

    /**
     * @return If an element of the template should be read, see {@link #onElement(String, SubscriptionConfig)}.
     *         After the first element, the elements are read once in a while, to follow a new version.
     */
    public boolean readsElements() {
        return !fromElement || System.currentTimeMillis() - elementCheckTime >= ELEMENT_CHECK_INTERVAL_MILLIS;
    }

    /**
     * Takes the version and the fields from an element that the server sends.
     *
     * @param elementUri The template uri of the element, which can be of another template.
     */
    public void onElement(String elementUri, SubscriptionConfig config) {
        if (!isTemplate(elementUri, name)) {
            return;
        }
        elementCheckTime = System.currentTimeMillis();

        if (config.hasThemeSubscriptionConfig()) {
            ThemeSubscriptionConfig theme = config.getThemeSubscriptionConfig();
            if (theme.getModelField() == modelField && theme.getMapping().getResultField() > 0) {
                themeField = theme.getMapping().getResultField();
            }
        }
        if (config.hasCapabilitiesSubscriptionConfig()) {
            CapabilitiesSubscriptionConfig capabilities = config.getCapabilitiesSubscriptionConfig();
            if (capabilities.getModelField() == modelField && capabilities.getMapping().getResultField() > 0) {
                capabilitiesField = capabilities.getMapping().getResultField();
            }
        }

        if (!elementUri.equals(uri)) {
            Logger.printDebug(() -> "Template of an element: " + elementUri + " theme field: "
                    + themeField + " capabilities field: " + capabilitiesField);
        }
        // A lookup of the cache can replace the uri at the same time.
        synchronized (this) {
            uri = elementUri;
            fromElement = true;
            missingInCache = false;
        }
    }

    /**
     * @return The uri of the template, or null if no version is known.
     */
    @Nullable
    public String getUri() {
        // The app drops the older versions of the templates from its cache, also while it runs,
        // and the elements of a template version that is no longer cached are not shown.
        // So the version is looked up again once in a while, also the version of an element,
        // which is kept while the app has it. Until a version is found, the cache is looked up more often.
        final long now = System.currentTimeMillis();
        if (now - cacheLookupTime <= (uri == null || missingInCache
                ? CONFIRM_INTERVAL_MILLIS
                : LOOKUP_INTERVAL_MILLIS)) {
            return uri;
        }
        // The caller gets the uri of a lookup on its thread, at most as often as before a version is found.
        final boolean synchronous = uri == null && now - synchronousLookupTime > LOOKUP_INTERVAL_MILLIS;
        if (synchronous) {
            synchronousLookupTime = now;
        }
        cacheLookupTime = now;
        if (synchronous) {
            lookUpCache();
        } else {
            Utils.runOnBackgroundThread(this::lookUpCache);
        }
        return uri;
    }

    private void lookUpCache() {
        // The cached versions of the template, from the oldest to the newest.
        List<String> cached = new ArrayList<>();
        List<String> fallbackCached = new ArrayList<>();
        try {
            File metadata = new File(Utils.getContext().getFilesDir(), "ElementsResourceCacheMetadata");
            if (metadata.isFile()) {
                CodedInputStream input = CodedInputStream.newInstance(Files.readAllBytes(metadata.toPath()));
                while (!input.isAtEnd()) {
                    final int tag = input.readTag();
                    if (WireFormat.getTagWireType(tag) != WireFormat.WIRETYPE_LENGTH_DELIMITED) {
                        input.skipField(tag);
                        continue;
                    }

                    CodedInputStream entry = CodedInputStream.newInstance(input.readByteArray());
                    while (!entry.isAtEnd()) {
                        final int entryTag = entry.readTag();
                        if (WireFormat.getTagFieldNumber(entryTag) == 1
                                && WireFormat.getTagWireType(entryTag) == WireFormat.WIRETYPE_LENGTH_DELIMITED) {
                            String key = entry.readString();
                            if (isTemplate(key, name)) {
                                cached.add(key);
                            } else if (fallbackName != null && isTemplate(key, fallbackName)) {
                                fallbackCached.add(key);
                            }
                        } else {
                            entry.skipField(entryTag);
                        }
                    }
                }
            }
        } catch (InvalidProtocolBufferException ex) {
            // The app rewrites the cache while it runs, so the file can be read while it's
            // incomplete. The uri found before is kept, and the cache is read again soon.
            Logger.printDebug(() -> "Template cache is being written", ex);
            cacheLookupTime = System.currentTimeMillis() - LOOKUP_INTERVAL_MILLIS + CONFIRM_INTERVAL_MILLIS;
            return;
        } catch (Exception ex) {
            Logger.printException(() -> "lookUpCache failure", ex);
            return;
        }
        if (cached.isEmpty()) {
            cached = fallbackCached;
        }
        synchronized (this) {
            String current = uri;
            // A file that is read while it's rewritten can end before the template without an error,
            // so a version that is not found is replaced only if the next lookup does not find it either.
            if (current != null && !cached.contains(current) && !missingInCache) {
                missingInCache = true;
                Logger.printDebug(() -> "Template not found in the cache: " + current);
                return;
            }
            missingInCache = false;

            String newest = cached.isEmpty() ? null : cached.get(cached.size() - 1);
            // The version of an element is kept while it's cached, and while no version is cached,
            // as the app can use it before it's written to the cache.
            if (fromElement
                    ? newest == null || cached.contains(current)
                    : Objects.equals(current, newest)) {
                return;
            }
            Logger.printDebug(() -> "Cached template: " + newest);
            uri = newest;
            fromElement = false;
        }
    }

    /**
     * Keeps only the theme and capabilities subscriptions, written to the fields of the model of this template.
     */
    public SubscriptionConfig subscriptionConfig(SubscriptionConfig config) {
        SubscriptionConfig.Builder builder = SubscriptionConfig.newBuilder();
        if (config.hasThemeSubscriptionConfig()) {
            ThemeSubscriptionConfig theme = config.getThemeSubscriptionConfig();
            builder.setThemeSubscriptionConfig(theme.toBuilder()
                    .setModelField(modelField)
                    .setMapping(theme.getMapping().toBuilder().setResultField(themeField)));
        }
        if (config.hasCapabilitiesSubscriptionConfig()) {
            CapabilitiesSubscriptionConfig capabilities = config.getCapabilitiesSubscriptionConfig();
            builder.setCapabilitiesSubscriptionConfig(capabilities.toBuilder()
                    .setModelField(modelField)
                    .setMapping(capabilities.getMapping().toBuilder().setResultField(capabilitiesField)));
        }
        return builder.build();
    }

    public static TemplateConfig templateConfig(String uri) {
        return TemplateConfig.newBuilder()
                .setUriTemplateConfig(UriTemplateConfig.newBuilder().setUri(uri))
                .build();
    }

    /**
     * @param template Template name without the end of the extension, such as "lockup.e".
     * @return If the uri is of a version of the template, and not of another variant of it.
     */
    public static boolean isTemplate(String uri, String template) {
        // The extension is ".eml" or ".e", and the name of a variant continues after it, such as ".e-js".
        final int extensionEnd = template.lastIndexOf(".e") + 2;
        if (!uri.startsWith(template.substring(0, extensionEnd))) {
            return false;
        }
        final int variantStart = uri.startsWith("ml", extensionEnd) ? extensionEnd + 2 : extensionEnd;
        String variant = template.substring(extensionEnd);
        final int suffixStart = variantStart + variant.length();
        final int hashStart = uri.indexOf('|', variantStart);
        return hashStart >= suffixStart && uri.startsWith(variant, variantStart)
                && SUFFIX_PATTERN.matcher(uri.substring(suffixStart, hashStart)).matches();
    }
}
