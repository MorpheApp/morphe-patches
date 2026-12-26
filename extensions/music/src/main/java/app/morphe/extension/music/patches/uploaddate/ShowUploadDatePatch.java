/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7018
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches.uploaddate;

import android.icu.text.DisplayContext;
import android.icu.text.MeasureFormat;
import android.icu.text.RelativeDateTimeFormatter;
import android.icu.text.RelativeDateTimeFormatter.AbsoluteUnit;
import android.icu.text.RelativeDateTimeFormatter.Direction;
import android.icu.util.Measure;
import android.icu.util.MeasureUnit;
import android.icu.util.ULocale;
import android.text.SpannableString;
import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.style.CharacterStyle;
import android.text.style.ClickableSpan;
import android.view.ViewGroup;
import android.widget.TextView;

import androidx.annotation.Nullable;

import com.google.protobuf.MessageLite;

import java.lang.ref.WeakReference;
import java.time.LocalDate;
import java.time.Period;
import java.time.format.DateTimeFormatter;
import java.time.format.FormatStyle;
import java.util.Locale;
import java.util.Objects;

import app.morphe.extension.music.patches.downloads.ExportMenuItem;
import app.morphe.extension.music.settings.Settings;
import app.morphe.extension.music.shared.SongDetailsRequest;
import app.morphe.extension.music.shared.SongDetailsRequest.SongDetails;
import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.innertube.Menu.MenuRenderer;
import app.morphe.extension.shared.patches.LithoRelayoutPatch;
import app.morphe.extension.shared.patches.components.ContextInterface;
import app.morphe.extension.shared.requests.Requester;

/**
 * Shows the upload date of songs and videos under the artist, in the player and in the song menus.
 * <p>
 * The menu header is a Litho component or a native view, depending on the menu.
 */
@SuppressWarnings("unused")
public final class ShowUploadDatePatch {

    public enum UploadDateFormat {
        OFF,
        RELATIVE,
        EXACT
    }

    /**
     * The setting requires a restart, as the views are set up when the player is created.
     */
    public static final boolean ENABLED = Settings.UPLOAD_DATE.get() != UploadDateFormat.OFF;

    private static final String MENU_HEADER_PATH = "panel_header.";

    /**
     * Lines added to the line limit of the artist, for the date and for an artist that needs
     * a second line. Without it a long artist is wrapped to the line of the date.
     */
    private static final int ADDITIONAL_LINES = 2;

    private static final int DAYS_PER_WEEK = 7;

    private static final MeasureUnit[] AGE_UNITS = {
            MeasureUnit.YEAR, MeasureUnit.MONTH, MeasureUnit.WEEK, MeasureUnit.DAY
    };

    private static WeakReference<UploadDateView> playerDateRef = new WeakReference<>(null);

    /**
     * Song of the player, or null if it is not known. Main thread only.
     */
    @Nullable
    private static String playerVideoId;

    /**
     * Header of the last opened Litho menu, or null if the menu is not for a song.
     */
    @Nullable
    private static volatile MenuHeader menuHeader;

    /**
     * Song of the last opened native menu, or null if the menu is not for a song.
     */
    @Nullable
    private static String nativeMenuVideoId;

    /**
     * Texts of a Litho menu header. The first text is the title and the second is the artist.
     */
    private static final class MenuHeader {
        final String videoId;
        @Nullable
        private String title;
        @Nullable
        private String artist;

        MenuHeader(String videoId) {
            this.videoId = videoId;
        }

        /**
         * Litho can create the same text more than once.
         */
        synchronized boolean isArtist(String text) {
            if (title == null) title = text;
            if (title.equals(text)) return false;
            if (artist == null) artist = text;
            return artist.equals(text);
        }
    }

    /**
     * Marks the artist of a Litho menu header. Litho caches the text without the date,
     * and the date is added each time the text is bound.
     */
    private record UploadDateSpan(String videoId, boolean showsDate) implements LithoRelayoutPatch.RelayoutSpan {
        @Override
        public boolean isOutdated() {
            return !showsDate && getCachedDate(videoId) != null;
        }
    }

    private ShowUploadDatePatch() {
    }

    @Nullable
    private static LocalDate getCachedDate(String videoId) {
        SongDetails details = SongDetailsRequest.getCached(videoId);
        return details == null ? null : details.uploadDate();
    }

    /**
     * @return The date in the app language, such as "1 year, 6 months" or "Oct 25, 2009".
     */
    static String formatDate(LocalDate date) {
        Locale locale = Requester.getAppLocale();
        return Settings.UPLOAD_DATE.get() == UploadDateFormat.EXACT
                ? date.format(DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM).withLocale(locale))
                : formatRelativeDate(date, locale);
    }

    /**
     * @return The largest unit of the time since the date, with the next smaller unit if it's not zero.
     */
    private static String formatRelativeDate(LocalDate date, Locale locale) {
        Period age = Period.between(date, LocalDate.now());
        final int days = age.getDays();
        int[] amounts = {age.getYears(), age.getMonths(), days / DAYS_PER_WEEK, days % DAYS_PER_WEEK};

        MeasureFormat format = MeasureFormat.getInstance(locale, MeasureFormat.FormatWidth.WIDE);
        for (int i = 0; i < amounts.length; i++) {
            if (amounts[i] <= 0) continue;
            Measure largest = new Measure(amounts[i], AGE_UNITS[i]);
            final int next = i + 1;
            return next < amounts.length && amounts[next] > 0
                    ? format.formatMeasures(largest, new Measure(amounts[next], AGE_UNITS[next]))
                    : format.formatMeasures(largest);
        }

        // "Today".
        return RelativeDateTimeFormatter.getInstance(ULocale.forLocale(locale), null,
                RelativeDateTimeFormatter.Style.LONG, DisplayContext.CAPITALIZATION_FOR_BEGINNING_OF_SENTENCE
        ).format(Direction.THIS, AbsoluteUnit.DAY);
    }

    /**
     * Called on the main thread when the date of the player is attached.
     * The player can be created again while a song plays, such as after a theme change.
     */
    static void setPlayerView(UploadDateView view) {
        playerDateRef = new WeakReference<>(view);
        view.setVideoId(playerVideoId);
    }

    /**
     * Injection point.
     * Called on the main thread when the title and the artist of the player are set,
     * which can be more than once for a song.
     */
    public static void onPlayerSongBound(@Nullable String videoId) {
        try {
            if (!ENABLED) return;

            String newVideoId = Utils.isEmpty(videoId) ? null : videoId;
            if (Objects.equals(newVideoId, playerVideoId)) return;
            playerVideoId = newVideoId;
            UploadDateView view = playerDateRef.get();
            if (view != null) view.setVideoId(newVideoId);
        } catch (Exception ex) {
            Logger.printException(() -> "onPlayerSongBound failure", ex);
        }
    }

    // region Litho menu header.

    /**
     * Called when the header of a Litho menu is converted, which is before its texts are created.
     *
     * @param videoId Song of the menu, or null if the menu is not for a song.
     */
    public static void onLithoMenuHeader(@Nullable String videoId) {
        if (videoId == null) {
            menuHeader = null;
            return;
        }
        MenuHeader current = menuHeader;
        if (current == null || !current.videoId.equals(videoId)) {
            menuHeader = new MenuHeader(videoId);
        }
        // Litho converts the header again each time it's laid out.
        if (SongDetailsRequest.getCached(videoId) == null) {
            SongDetailsRequest.fetch(videoId, details -> {
                if (details != null && details.uploadDate() != null) {
                    LithoRelayoutPatch.relayoutOutdatedTexts();
                }
            });
        }
    }

    /**
     * Injection point.
     * Called when a Litho text is created. Usually called off the main thread.
     */
    public static CharSequence onLithoTextLoaded(ContextInterface context, CharSequence original) {
        try {
            if (!ENABLED || Utils.isEmpty(original)) return original;

            MenuHeader header = menuHeader;
            if (header == null) return original;

            StringBuilder path = context.patch_getPathBuilder();
            if (Utils.isEmpty(path) || !Utils.startsWith(path, MENU_HEADER_PATH)
                    || !header.isArtist(original.toString())) {
                return original;
            }
            SpannableString text = new SpannableString(original);
            text.setSpan(new UploadDateSpan(header.videoId, false), 0, text.length(),
                    Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            return text;
        } catch (Exception ex) {
            Logger.printException(() -> "onLithoTextLoaded failure", ex);
            return original;
        }
    }

    /**
     * Injection point.
     * Called when a Litho text is bound, which can be a text Litho cached.
     */
    public static CharSequence onLithoTextBound(CharSequence original) {
        try {
            UploadDateSpan span = findSpan(original);
            if (span == null) return original;
            LocalDate date = getCachedDate(span.videoId);
            if (date == null) return original;

            final int artistLength = original.length();
            SpannableStringBuilder text = new SpannableStringBuilder(original)
                    .append('\n').append(formatDate(date));
            text.removeSpan(span);
            // Use the style of the artist, but do not open the artist when the date is tapped.
            for (CharacterStyle style : text.getSpans(0, artistLength, CharacterStyle.class)) {
                if (text.getSpanEnd(style) == artistLength && !(style instanceof ClickableSpan)) {
                    text.setSpan(style, text.getSpanStart(style), text.length(), text.getSpanFlags(style));
                }
            }
            text.setSpan(new UploadDateSpan(span.videoId, true), 0, text.length(),
                    Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            return text;
        } catch (Exception ex) {
            Logger.printException(() -> "onLithoTextBound failure", ex);
            return original;
        }
    }

    /**
     * Injection point.
     *
     * @return The line limit of a Litho text.
     */
    public static int getLithoTextMaxLines(CharSequence text, int maxLines) {
        UploadDateSpan span = findSpan(text);
        return span != null && span.showsDate ? maxLines + ADDITIONAL_LINES : maxLines;
    }

    @Nullable
    private static UploadDateSpan findSpan(CharSequence text) {
        if (!ENABLED || !(text instanceof Spanned spanned)) return null;
        UploadDateSpan[] spans = spanned.getSpans(0, spanned.length(), UploadDateSpan.class);
        return spans.length == 0 ? null : spans[0];
    }

    // endregion

    // region Native menu header.

    /**
     * Injection point.
     * Called on the main thread when the items of a native menu are created, before the header is bound.
     */
    public static void onNativeMenuCreated(@Nullable Object menu) {
        try {
            if (!ENABLED) return;
            nativeMenuVideoId = menu instanceof MessageLite message
                    ? ExportMenuItem.getVideoId(MenuRenderer.parseFrom(message.toByteArray()))
                    : null;
        } catch (Exception ex) {
            nativeMenuVideoId = null;
            Logger.printException(() -> "onNativeMenuCreated failure", ex);
        }
    }

    /**
     * Injection point.
     * Called on the main thread when the header of a native menu is bound. The header can be reused.
     */
    public static void onNativeMenuHeaderBound(TextView artist) {
        try {
            if (!ENABLED || !(artist.getParent() instanceof ViewGroup container)) return;

            UploadDateView view;
            if (container.getChildAt(container.getChildCount() - 1) instanceof UploadDateView existing) {
                view = existing;
            } else {
                view = new UploadDateView(artist.getContext());
                view.setStyleOf(artist);
                container.addView(view, new ViewGroup.LayoutParams(
                        ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            }
            view.setVideoId(nativeMenuVideoId);
        } catch (Exception ex) {
            Logger.printException(() -> "onNativeMenuHeaderBound failure", ex);
        }
    }

    // endregion
}
