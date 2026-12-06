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
        // Home feed only. The related videos below the player, search results and the other
        // tabs are never touched, so the patch cannot hide something the user did not opt into.
        if (PlayerType.getCurrent().isMaximizedOrFullscreen()) {
            return false;
        }
        if (NavigationBar.isSearchBarActive()) {
            return false;
        }
        return NavigationBar.NavigationButton.getSelectedNavigationButton(contextInterface)
                == NavigationBar.NavigationButton.HOME;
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

            final FeedCard card = extractCard(model);
            if (card == null || card.title.isEmpty()) {
                return null;
            }
            return LocalLearningAccess.shouldHide(card.title, card.context) ? HIDDEN_MATCH : null;
        } catch (InvalidProtocolBufferException | RuntimeException ex) {
            // Fail open: a parse failure shows the card.
            Logger.printException(() -> "matchBuffer failure", ex);
            return null;
        }
    }

    /**
     * Title and channel line of a Home video card.
     */
    private static final class FeedCard {
        final String title;
        final String context;

        FeedCard(String title, String context) {
            this.title = title;
            this.context = context;
        }
    }

    /**
     * Both card layouts end in the same two texts, so they are read in one place.
     *
     * @return The title and channel line of the card, or null if the item is not a single video.
     */
    @Nullable
    private static FeedCard extractCard(ElementModel model) {
        if (model.hasVideoWithContextModel()) {
            // Classic layout.
            VideoWithContextData data = model.getVideoWithContextModel().getData();
            if (!FeedVideoRules.isVideoWithContext(data.getCollectionStack())) {
                return null; // Playlist or mix.
            }
            VideoData video = data.getVideoData();
            VideoMetadata metadata = video.getMetadata();
            LockupMetadataViewModel lockup = video.getLockupMetadata().getLockupMetadataViewModel();
            final String title = metadata.getTitle().isEmpty()
                    ? lockup.getTitle().getContent() : metadata.getTitle();
            return new FeedCard(title, cardText(metadata.getByline(), lockup));
        }

        if (model.getYoutubeModel().getViewModel().hasLockupViewModel()) {
            // Card layout.
            LockupViewModel lockupView = model.getYoutubeModel().getViewModel().getLockupViewModel();
            if (!FeedVideoRules.isVideoLockup(lockupView.getContentType())) {
                return null; // Playlist, mix, channel or a type added by a newer YouTube.
            }
            LockupMetadataViewModel lockup = lockupView.getMetadata().getLockupMetadataViewModel();
            return new FeedCard(lockup.getTitle().getContent(), cardText(null, lockup));
        }

        return null; // Comments, posts, Shorts and other items are never hidden.
    }

    /**
     * The channel line of a card, as shown below its title.
     *
     * @param channel Channel name of the classic layout, or null if the layout has none.
     */
    private static String cardText(@Nullable String channel, LockupMetadataViewModel lockup) {
        StringBuilder text = new StringBuilder();
        if (channel != null) {
            text.append(channel).append(' ');
        }
        for (MetadataRow row : lockup.getMetadata().getContentMetadataViewModel().getMetadataRowsList()) {
            for (MetadataPart part : row.getMetadataPartsList()) {
                text.append(part.getText().getContent()).append(' ');
            }
        }
        return text.toString();
    }
}
