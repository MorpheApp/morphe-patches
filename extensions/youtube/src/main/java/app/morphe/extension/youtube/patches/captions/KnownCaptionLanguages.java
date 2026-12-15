/*
 * Copyright 2026 Morphe.
 * Adapted from https://github.com/itolkien/morphe-universal-captions
 * https://github.com/MorpheApp/morphe-patches/pull/5788
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to Morphe contributions.
 */

package app.morphe.extension.youtube.patches.captions;

import static app.morphe.extension.shared.patches.BaseVideoInformation.isVideoId;

import androidx.annotation.Nullable;

import java.lang.ref.WeakReference;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Objects;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.innertube.utils.AuthUtils;
import app.morphe.extension.youtube.patches.captions.PreferredCaptionLanguagePatch.CaptionTrackInterface;
import app.morphe.extension.youtube.patches.captions.PreferredCaptionLanguagePatch.SubtitleManagerInterface;
import app.morphe.extension.youtube.settings.Settings;

@SuppressWarnings("unused") // Called from native patches.
public final class KnownCaptionLanguages {
    public interface Dispatcher {
        void patch_dispatchCaptionEvent(Event event);
        String patch_captionPlaybackNonce();
    }

    public interface Event {
        /** Legacy selection events expose the reason only. */
        @Nullable
        default String patch_captionPlaybackNonce() { return null; }
        int patch_captionSelectionReason();
    }

    public interface SabrAudioFormat {
        boolean patch_matchesSabrAudioFormat(AudioModel model);
    }

    public interface AudioModel {
        @Nullable
        String patch_captionAudioTrackId();
    }

    record Audio(String nonce, String video, @Nullable String track) {}
    private record Buffer(WeakReference<Object> sink, @Nullable String nonce, @Nullable String rawTrack,
                          @Nullable String track, @Nullable SabrAudioFormat sabr,
                          @Nullable WeakReference<List<?>> catalog) {
        boolean matches(Object sink, @Nullable String nonce, @Nullable String rawTrack,
                        @Nullable SabrAudioFormat sabr, @Nullable List<?> catalog) {
            return this.sink.get() == sink && same(this.nonce, nonce) && same(this.rawTrack, rawTrack)
                    && this.sabr == sabr && (this.catalog == null ? catalog == null
                            : catalog != null && this.catalog.get() == catalog);
        }
    }
    private record Selection(WeakReference<Dispatcher> dispatcher, WeakReference<Object> catalog,
                             Event event, CaptionTrackInterface track, String video,
                             @Nullable Boolean shorts, boolean suppressed) {
        CaptionVisibility.ManualVisibility memory() {
            return shorts == null ? CaptionVisibility.ManualVisibility.UNSET
                    : AutoCaptionsPatch.rememberedVisibility(shorts);
        }
    }

    private static final int MAX_SESSIONS = 8;
    private static final LinkedHashMap<String, Session> sessions = new LinkedHashMap<>(MAX_SESSIONS, 0.75f, true);
    @Nullable private static volatile Object account;
    @Nullable private static volatile Buffer lastBuffer;
    private static volatile boolean hasSessionEvidence;

    private static final class Session {
        @Nullable Audio format;
        @Nullable Audio confirmed;
        @Nullable Buffer buffer;
        @Nullable Selection selection;
        boolean updateQueued;

        boolean updateConfirmed() {
            Audio previous = confirmed;
            Audio accepted = format == null || buffer == null || buffer.track == null ? null
                    : new Audio(format.nonce, format.video, buffer.track);
            confirmed = confirmedTrack(previous, format, accepted);
            return !Objects.equals(previous, confirmed);
        }
    }

    private KnownCaptionLanguages() {}

    // Called under the class monitor. Audio and deferred selection evidence expire together.
    private static Session currentSession(String nonce) {
        Object current = AuthUtils.getAccountEpoch();
        if (account != current) {
            sessions.clear();
            lastBuffer = null;
            hasSessionEvidence = false;
            account = current;
        }
        return sessions.get(nonce);
    }

    private static Session session(String nonce) {
        Session current = currentSession(nonce);
        if (current != null) return current;
        if (sessions.size() == MAX_SESSIONS) sessions.remove(sessions.keySet().iterator().next());
        current = new Session();
        sessions.put(nonce, current);
        hasSessionEvidence = true;
        return current;
    }

    /**
     * Injection point.
     * The playback that owns the audio could not be resolved from the timeline of the audio sink.
     */
    public static void audioOwnerLookupFailure(RuntimeException ex) {
        Logger.printInfo(() -> "audioOwnerLookupFailure", ex);
    }

    public static boolean observeAudio() {
        if (!Settings.CAPTION_KNOWN_AUDIO_LANGUAGES.get().isEmpty()) return true;
        if (hasSessionEvidence || lastBuffer != null && !CaptionPlaybackTrace.enabled()) clearEvidence();
        return CaptionPlaybackTrace.enabled();
    }

    private static synchronized void clearEvidence() {
        if (!Settings.CAPTION_KNOWN_AUDIO_LANGUAGES.get().isEmpty()) return;
        if (hasSessionEvidence) {
            sessions.clear();
            hasSessionEvidence = false;
        }
        if (!CaptionPlaybackTrace.enabled()) lastBuffer = null;
    }

    public static void onAudioBuffer(Object sink, @Nullable String nonce, @Nullable String rawTrack) {
        onAudioBuffer(sink, nonce, rawTrack, null, null);
    }

    public static void onSabrAudioBuffer(Object sink, @Nullable String nonce, SabrAudioFormat format,
                                         @Nullable List<?> catalog) {
        onAudioBuffer(sink, nonce, null, format, catalog);
    }

    private static void onAudioBuffer(Object sink, @Nullable String nonce, @Nullable String rawTrack,
                                      @Nullable SabrAudioFormat sabr, @Nullable List<?> catalog) {
        Buffer previous = lastBuffer;
        if (previous != null && account == AuthUtils.getAccountEpoch() && previous.matches(sink, nonce, rawTrack, sabr, catalog)
                && (hasSessionEvidence || Settings.CAPTION_KNOWN_AUDIO_LANGUAGES.get().isEmpty())) return;
        acceptBuffer(sink, nonce, rawTrack, sabr, catalog);
    }

    private static synchronized void acceptBuffer(Object sink, @Nullable String nonce, @Nullable String rawTrack,
                                                  @Nullable SabrAudioFormat sabr, @Nullable List<?> catalog) {
        boolean owned = nonce != null && !nonce.isEmpty();
        boolean enabled = !Settings.CAPTION_KNOWN_AUDIO_LANGUAGES.get().isEmpty();
        Session current = enabled && owned ? session(nonce) : null;
        if (current != null && current.buffer != null
                && current.buffer.matches(sink, nonce, rawTrack, sabr, catalog)) {
            lastBuffer = current.buffer;
            return;
        }

        String track = sabr == null ? observedTrackId(rawTrack) : resolveSabrAudioTrack(sabr, catalog);
        Buffer next = new Buffer(new WeakReference<>(sink), nonce, rawTrack, track, sabr,
                catalog == null ? null : new WeakReference<>(catalog));
        lastBuffer = next;
        if (CaptionPlaybackTrace.enabled()) CaptionPlaybackTrace.audioAccepted(owned, track, sabr != null);
        if (!enabled) return;

        // A sink can be reused. Its first unbound write invalidates evidence from its previous format.
        for (Session other : sessions.values()) {
            if (other != current && other.buffer != null && other.buffer.sink.get() == sink) {
                other.buffer = null;
                if (other.updateConfirmed()) scheduleUpdate(other);
            }
        }
        if (current != null) {
            current.buffer = next;
            if (current.updateConfirmed()) scheduleUpdate(current);
        }
    }

    @Nullable
    static String resolveSabrAudioTrack(SabrAudioFormat format, @Nullable List<?> catalog) {
        if (catalog == null) return null;
        String accepted = null;
        try {
            for (Object entry : catalog) {
                if (!(entry instanceof AudioModel model) || !format.patch_matchesSabrAudioFormat(model)) continue;
                String candidate = observedTrackId(model.patch_captionAudioTrackId());
                if (candidate == null || accepted != null && !accepted.equals(candidate)) return null;
                accepted = candidate;
            }
        } catch (RuntimeException ex) {
            Logger.printException(() -> "resolveSabrAudioTrack failure", ex);
            return null;
        }
        return accepted;
    }

    /** Injection point for the playback statistics audio format. */
    public static void onPlaybackAudioFormat(String video, @Nullable String nonce,
                                                           @Nullable String rawTrack) {
        if (Settings.CAPTION_KNOWN_AUDIO_LANGUAGES.get().isEmpty()) return;
        try {
            final boolean owned = nonce != null && !nonce.isEmpty();
            if (CaptionPlaybackTrace.enabled()) CaptionPlaybackTrace.audioFormat(owned, rawTrack);
            // No format is different from a real format whose track ID is empty.
            if (!owned || !isVideoId(video) || rawTrack == null) return;
            Audio next = new Audio(nonce, video, observedTrackId(rawTrack));
            synchronized (KnownCaptionLanguages.class) {
                Session current = session(nonce);
                if (next.equals(current.format)) return;
                current.format = next;
                if (current.updateConfirmed()) scheduleUpdate(current);
            }
        } catch (Exception ex) {
            Logger.printException(() -> "onPlaybackAudioFormat failure", ex);
        }
    }

    static synchronized void onAudioCatalogChanged(String video) {
        for (Session current : sessions.values()) {
            Audio audio = current.confirmed;
            if (audio != null && video.equals(audio.video) && "".equals(audio.track)) scheduleUpdate(current);
        }
    }

    /** Empty denotes an observed unlabelled track. Null denotes an unrecognized identifier. */
    @Nullable
    static String observedTrackId(@Nullable String rawTrack) {
        return rawTrack == null || rawTrack.isEmpty() ? "" : canonicalTrackId(rawTrack);
    }

    /** A new format can be reported before the current audio stops playing. */
    @Nullable
    static Audio confirmedTrack(@Nullable Audio previous, @Nullable Audio format, @Nullable Audio accepted) {
        if (accepted == null || accepted.track == null) return null;
        return accepted.equals(previous) || accepted.equals(format) ? accepted : null;
    }

    private static boolean same(@Nullable String first, @Nullable String second) {
        return first == second || first != null && first.equals(second);
    }

    @Nullable
    static String canonicalTrackId(@Nullable String rawTrack) {
        if (rawTrack == null || rawTrack.length() > 80) return null;
        int separator = rawTrack.lastIndexOf('.');
        if (separator <= 0 || separator == rawTrack.length() - 1) return null;
        for (int i = separator + 1; i < rawTrack.length(); i++) {
            char character = rawTrack.charAt(i);
            if (character < '0' || character > '9') return null;
        }
        String tag = rawTrack.substring(0, separator).replace('_', '-').toLowerCase(Locale.ROOT);
        Locale locale = Locale.forLanguageTag(tag);
        String parsed = locale.toLanguageTag();
        // Locale can rewrite a legacy language (e.g. iw -> he). Keep the original audio ID
        // for exact buffer/format agreement and still reject any truncated or malformed tag.
        if (locale.getLanguage().isEmpty() || !parsed.equalsIgnoreCase(tag)
                && !parsed.equalsIgnoreCase(CaptionLanguage.normalizeLanguageCode(tag))) return null;
        return tag + rawTrack.substring(separator);
    }

    static boolean matches(@Nullable Audio audio, String nonce, String video, String languages,
                           @Nullable SubtitleManagerInterface manager) {
        if (audio == null || audio.track == null || !audio.nonce.equals(nonce)
                || !audio.video.equals(video) || languages.isEmpty()) return false;

        String tag;
        if (audio.track.isEmpty()) {
            tag = manager == null ? null : CaptionOriginalLanguage.associatedAudioAsr(video, manager);
            if (tag == null) return false;
        } else {
            tag = audio.track.substring(0, audio.track.lastIndexOf('.'));
        }
        tag = CaptionLanguage.normalizeLanguageCode(tag);
        int variant = tag.indexOf('-');
        String base = variant < 0 ? tag : tag.substring(0, variant);
        for (String preferred : languages.split(",")) {
            String choice = CaptionLanguage.normalizeLanguageCode(preferred);
            if (tag.equals(choice) || base.equals(choice)) return true;
            // A script-only choice also covers equivalent regional tags of that script.
            // An explicit region remains an exact preference.
            Locale locale = Locale.forLanguageTag(choice);
            if (!locale.getScript().isEmpty() && locale.getCountry().isEmpty()
                    && locale.getVariant().isEmpty() && locale.getExtensionKeys().isEmpty()
                    && CaptionLanguage.matchRank(tag, choice) >= 3) return true;
        }
        return false;
    }

    @Nullable
    static String selectionNonce(@Nullable String event, @Nullable String manager) {
        return event != null && !event.isEmpty() && event.equals(manager) ? event : null;
    }

    private static boolean shouldHide(@Nullable Audio audio, String nonce, String video,
                                      String languages, Dispatcher dispatcher) {
        return matches(audio, nonce, video, languages,
                dispatcher instanceof SubtitleManagerInterface manager ? manager : null);
    }

    static synchronized boolean selectionUsesShorts(Dispatcher dispatcher, Event event, boolean currentScope) {
        // A replay keeps the scope of that exact native event, even if another player has moved in front.
        if (!hasSessionEvidence || Settings.CAPTION_KNOWN_AUDIO_LANGUAGES.get().isEmpty()) return currentScope;
        String nonce = selectionNonce(event.patch_captionPlaybackNonce(), dispatcher.patch_captionPlaybackNonce());
        Session current = nonce == null ? null : currentSession(nonce);
        Selection selection = current == null ? null : current.selection;
        return selection != null && selection.event == event && selection.dispatcher.get() == dispatcher
                && selection.shorts != null ? selection.shorts : currentScope;
    }

    static synchronized boolean filter(boolean baselineDisabled, Dispatcher dispatcher, Event event,
            CaptionTrackInterface track, boolean forced, int reason, @Nullable Boolean shorts,
            CaptionVisibility.ManualVisibility memory) {
        String languages = Settings.CAPTION_KNOWN_AUDIO_LANGUAGES.get();
        if (languages.isEmpty()) return baselineDisabled;

        String nonce = selectionNonce(event.patch_captionPlaybackNonce(), dispatcher.patch_captionPlaybackNonce());
        if (nonce != null && CaptionVisibility.isManualSelection(reason)) {
            onNativeTrackCleared(dispatcher, nonce);
        }
        String video = track.patch_getCaptionTrackVideoId();
        Object catalog = dispatcher instanceof SubtitleManagerInterface manager
                ? manager.patch_getCaptionCatalogIdentity() : null;
        if (nonce == null || catalog == null || !isVideoId(video)) {
            traceDecision("session-unavailable", reason, memory, baselineDisabled, baselineDisabled);
            return baselineDisabled;
        }
        Session previous = currentSession(nonce);
        if (PreferredCaptionLanguagePatch.hasManualOn((SubtitleManagerInterface) dispatcher)) {
            if (previous != null) previous.selection = null;
            traceDecision("manual-playback", reason, memory, baselineDisabled, baselineDisabled);
            return baselineDisabled;
        }
        if (!eligible(baselineDisabled, forced, reason, memory)
                || !PreferredCaptionLanguagePatch.canDisplayTrack(track)) {
            if (previous != null) previous.selection = null;
            traceDecision("native-selection", reason, memory, baselineDisabled, baselineDisabled);
            return baselineDisabled;
        }

        Session current = session(nonce);
        Audio audio = current.confirmed;
        boolean suppressed = shouldHide(audio, nonce, video, languages, dispatcher);
        current.selection = new Selection(new WeakReference<>(dispatcher), new WeakReference<>(catalog),
                event, track, video, shorts, suppressed);
        String stage = audio == null || !video.equals(audio.video) ? "unconfirmed-session-audio"
                : "".equals(audio.track) ? "confirmed-unlabelled-audio" : "confirmed-audio";
        traceDecision(stage, reason, memory, baselineDisabled, suppressed);
        return suppressed;
    }

    private static void traceDecision(String stage, int reason, CaptionVisibility.ManualVisibility memory,
                                      boolean nativeDisabled, boolean disabled) {
        if (CaptionPlaybackTrace.enabled()) {
            CaptionPlaybackTrace.ccDecision("cc-known-audio",
                    stage + " memory=" + memory + " reason=" + reason, nativeDisabled, disabled);
        }
    }

    static synchronized void onNativeTrackCleared(Object dispatcher, String nonce) {
        Session current = currentSession(nonce);
        if (current != null && current.selection != null && current.selection.dispatcher.get() == dispatcher) {
            // A clear discards automatic replay, but does not forget a manual choice for this playback.
            current.selection = null;
            CaptionPlaybackTrace.ccNativeClear(dispatcher);
        }
    }

    /** Restores the lookup key for native audio changes while the automatic track is hidden. */
    @Nullable
    public static synchronized CaptionTrackInterface restoreSuppressedTrackForAudioChange(
            Dispatcher dispatcher, @Nullable CaptionTrackInterface track) {
        try {
            return suppressedTrack(dispatcher, track);
        } catch (Exception ex) {
            Logger.printException(() -> "restoreSuppressedTrackForAudioChange failure", ex);
            return track;
        }
    }

    @Nullable
    private static CaptionTrackInterface suppressedTrack(
            Dispatcher dispatcher, @Nullable CaptionTrackInterface track) {
        if (track != null) {
            CaptionPlaybackTrace.ccDubLookup(dispatcher, "native-track");
            return track;
        }
        if (!hasSessionEvidence || Settings.CAPTION_KNOWN_AUDIO_LANGUAGES.get().isEmpty()
                || !(dispatcher instanceof SubtitleManagerInterface manager)) {
            CaptionPlaybackTrace.ccDubLookup(dispatcher, "rule-inactive-or-no-evidence");
            return null;
        }

        String nonce = dispatcher.patch_captionPlaybackNonce();
        Session current = nonce == null ? null : currentSession(nonce);
        Selection selection = current == null ? null : current.selection;
        if (selection == null) {
            CaptionPlaybackTrace.ccDubLookup(dispatcher, current == null ? "no-session" : "no-selection");
            return null;
        }
        if (!selection.suppressed) {
            CaptionPlaybackTrace.ccDubLookup(dispatcher, "selection-not-suppressed");
            return null;
        }
        if (PreferredCaptionLanguagePatch.hasManualOn(manager) || selection.dispatcher.get() != dispatcher
                || selectionNonce(selection.event.patch_captionPlaybackNonce(), nonce) == null
                || !AutoCaptionsPatch.captionScope(manager).isKnown()) {
            CaptionPlaybackTrace.ccDubLookup(dispatcher, "selection-owner-mismatch");
            return null;
        }
        Object catalog = selection.catalog.get();
        if (catalog == null || catalog != manager.patch_getCaptionCatalogIdentity()) {
            CaptionPlaybackTrace.ccDubLookup(dispatcher, "catalog-mismatch");
            return null;
        }
        if (!eligible(false, false, selection.event.patch_captionSelectionReason(),
                selection.memory())) {
            CaptionPlaybackTrace.ccDubLookup(dispatcher, "selection-ineligible");
            return null;
        }

        CaptionPlaybackTrace.ccDubLookup(dispatcher, "candidate");
        CaptionPlaybackTrace.ccSelection(selection.track, "audio-change-remap");
        // Native code resolves this key against the current audio's caption list before dispatch.
        return selection.track;
    }

    /**
     * Injection point.
     * Called with the track of the new audio that matches the track
     * that {@link #restoreSuppressedTrackForAudioChange} returned.
     *
     * @return The matching track, or if the restored track is a translation that the new audio
     *         has no track for, the same translation of the caption source of the new audio.
     */
    @Nullable
    public static synchronized CaptionTrackInterface restoreTranslationAfterAudioChange(
            Dispatcher dispatcher, @Nullable CaptionTrackInterface saved, @Nullable CaptionTrackInterface remapped) {
        if (remapped != null || saved == null) return remapped;
        try {
            if (!(saved instanceof AutoTranslateCaptionsPatch.CaptionTrackInterface translated)
                    || !AutoTranslateCaptionsPatch.isTranslationTrack(translated)
                    || !(dispatcher instanceof SubtitleManagerInterface manager)) return null;
            CaptionTrackInterface source = PreferredCaptionLanguagePatch.blockTranslationSource(manager, saved);
            if (!(source instanceof AutoTranslateCaptionsPatch.CaptionTrackInterface original)) return null;
            return AutoTranslateCaptionsPatch.createTranslation(original,
                    translated.patch_getLanguageCode(), Locale.getDefault());
        } catch (Exception ex) {
            Logger.printException(() -> "restoreTranslationAfterAudioChange failure", ex);
            return null;
        }
    }

    static boolean eligible(boolean baselineDisabled, boolean forced, int reason,
                            CaptionVisibility.ManualVisibility memory) {
        return !baselineDisabled && !forced && (reason == 0 || reason == 2)
                && memory != CaptionVisibility.ManualVisibility.OFF;
    }

    /** Called with the session lock held. Native dispatch always runs outside it. */
    private static void scheduleUpdate(Session current) {
        if (current.selection == null || current.updateQueued) return;
        current.updateQueued = true;
        Utils.runOnMainThreadDelayed(() -> reapply(current), 0);
    }

    private static void reapply(Session current) {
        Selection selection;
        Audio audio;
        synchronized (KnownCaptionLanguages.class) {
            current.updateQueued = false;
            selection = current.selection;
            audio = current.confirmed;
        }
        if (selection == null || !eligible(false, false, selection.event.patch_captionSelectionReason(),
                selection.memory())) return;
        Dispatcher dispatcher = selection.dispatcher.get();
        Object catalog = selection.catalog.get();
        if (!(dispatcher instanceof SubtitleManagerInterface manager) || catalog == null
                || catalog != manager.patch_getCaptionCatalogIdentity()) return;
        String nonce = selectionNonce(selection.event.patch_captionPlaybackNonce(), dispatcher.patch_captionPlaybackNonce());
        if (nonce == null || !AutoCaptionsPatch.captionScope(manager).isKnown()
                || PreferredCaptionLanguagePatch.hasManualOn(manager)) return;
        try {
            if (selection.suppressed == shouldHide(audio, nonce, selection.video,
                    Settings.CAPTION_KNOWN_AUDIO_LANGUAGES.get(), dispatcher)) return;
            synchronized (KnownCaptionLanguages.class) {
                if (currentSession(nonce) != current || current.selection != selection) return;
            }
            // Keep the original automatic event, including its native owner and reason.
            dispatcher.patch_dispatchCaptionEvent(selection.event);
        } catch (Exception ex) {
            Logger.printException(() -> "Could not reapply automatic caption selection", ex);
        }
    }
}
