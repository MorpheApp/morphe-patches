/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to Morphe contributions.
 */

package app.morphe.extension.youtube.patches.components;

import androidx.annotation.Nullable;

import com.google.protobuf.InvalidProtocolBufferException;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.patches.components.BufferPhraseFilter;
import app.morphe.extension.shared.patches.components.ContextInterface;
import app.morphe.extension.shared.patches.components.StringFilterGroup;
import app.morphe.extension.youtube.innertube.ElementTexts.Element;
import app.morphe.extension.youtube.innertube.ElementTexts.ElementModel;
import app.morphe.extension.youtube.innertube.ElementTexts.LockupMetadataViewModel;
import app.morphe.extension.youtube.innertube.ElementTexts.LockupViewModel;
import app.morphe.extension.youtube.innertube.ElementTexts.MetadataPart;
import app.morphe.extension.youtube.innertube.ElementTexts.MetadataRow;
import app.morphe.extension.youtube.innertube.ElementTexts.VideoData;
import app.morphe.extension.youtube.innertube.ElementTexts.VideoMetadata;
import app.morphe.extension.youtube.innertube.ElementTexts.VideoWithContextData;
import app.morphe.extension.youtube.learning.FeedVideoRules;
import app.morphe.extension.youtube.learning.LocalLearningAccess;
import app.morphe.extension.youtube.settings.Settings;
import app.morphe.extension.youtube.shared.NavigationBar;
import app.morphe.extension.youtube.shared.PlayerType;

/**
 * Hides home feed videos that closely match what the user repeatedly skipped.
 * Only videos are hidden. Shorts, shelves and other feed items are never touched.
 * <p>
 * Uses the same feed paths, element parsing and "everything was hidden" protection as
 * {@link KeywordContentFilter}.
 */
@SuppressWarnings("unused")
public final class LocalLearningFilter extends BufferPhraseFilter {

    private static final String HIDDEN_MATCH = "local learning";

    @Override
    protected void reparseIfNeeded() {
        // Nothing is parsed. The profile is read on demand.
    }

    @Override
    protected boolean isActiveForFeedContext(ContextInterface contextInterface) {
        if (!LocalLearningAccess.isHidingEnabled()) {
            return false;
        }
        // Must check player type first, as search bar can be active behind the player.
        if (PlayerType.getCurrent().isMaximizedOrFullscreen()) {
            return true; // Videos below the player are treated as the home feed.
        }
        if (NavigationBar.isSearchBarActive()) {
            return false; // Search results are never hidden.
        }
        NavigationBar.NavigationButton selected =
                NavigationBar.NavigationButton.getSelectedNavigationButton(contextInterface);
        return selected == null || selected == NavigationBar.NavigationButton.HOME;
    }

    @Nullable
    @Override
    protected String matchBuffer(byte[] buffer, CharSequence path, StringFilterGroup matchedGroup,
                                 ContextInterface contextInterface) {
        try {
            ElementModel model = KeywordContentFilter.findModel(Element.parseFrom(buffer));
            if (model == null) {
                return null;
            }

            final String title;
            final String context;
            if (model.hasVideoWithContextModel()) {
                // Classic layout.
                VideoWithContextData data = model.getVideoWithContextModel().getData();
                if (!FeedVideoRules.isVideoWithContext(data.getCollectionStack())) {
                    return null; // Playlist or mix.
                }
                VideoData video = data.getVideoData();
                VideoMetadata metadata = video.getMetadata();
                LockupMetadataViewModel lockup = video.getLockupMetadata().getLockupMetadataViewModel();
                title = metadata.getTitle().isEmpty() ? lockup.getTitle().getContent() : metadata.getTitle();
                context = metadata.getByline() + ' ' + lockupText(lockup);
            } else if (model.hasCompactVideoMetadataModel()) {
                // Videos below the player.
                title = model.getCompactVideoMetadataModel().getMetadata().getTitle();
                context = "";
            } else if (model.getYoutubeModel().getViewModel().hasLockupViewModel()) {
                // Card layout.
                LockupViewModel lockupView = model.getYoutubeModel().getViewModel().getLockupViewModel();
                if (!FeedVideoRules.isVideoLockup(lockupView.getContentType())) {
                    return null; // Playlist, mix, channel or a type added by a newer YouTube.
                }
                LockupMetadataViewModel lockup = lockupView.getMetadata().getLockupMetadataViewModel();
                title = lockup.getTitle().getContent();
                context = lockupText(lockup);
            } else {
                return null; // Comments, posts, Shorts and other items are never hidden.
            }

            if (title.isEmpty()) {
                return null;
            }
            return LocalLearningAccess.shouldHide(title, context) ? HIDDEN_MATCH : null;
        } catch (IllegalArgumentException | InvalidProtocolBufferException ex) {
            Logger.printException(() -> "matchBuffer failure", ex);
            return null;
        }
    }

    private static String lockupText(LockupMetadataViewModel lockup) {
        StringBuilder text = new StringBuilder();
        for (MetadataRow row : lockup.getMetadata().getContentMetadataViewModel().getMetadataRowsList()) {
            for (MetadataPart part : row.getMetadataPartsList()) {
                text.append(part.getText().getContent()).append(' ');
            }
        }
        return text.toString();
    }
}
