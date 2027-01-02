/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/6489
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.patches.utils;

import androidx.annotation.Nullable;

import com.google.protobuf.InvalidProtocolBufferException;

import java.nio.charset.StandardCharsets;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.patches.BaseVideoInformation;
import app.morphe.extension.youtube.innertube.FeedCardLayoutOuterClass.ComponentType;
import app.morphe.extension.youtube.innertube.FeedCardLayoutOuterClass.Element;
import app.morphe.extension.youtube.innertube.FeedCardLayoutOuterClass.ElementModel;
import app.morphe.extension.youtube.innertube.FeedCardLayoutOuterClass.LockupViewModel;
import app.morphe.extension.youtube.innertube.FeedCardLayoutOuterClass.LockupViewModelHolder;
import app.morphe.extension.youtube.innertube.FeedCardLayoutOuterClass.VideoWithContextData;
import app.morphe.extension.youtube.innertube.WatchProgress;

/**
 * Finds the video of a flyout menu in the element the menu was opened from.
 * Uses no views and no settings, so it can be used by unit tests.
 */
final class FlyoutVideoParser {

    /**
     * @param videoId           The video of the element, or empty if it is not known.
     * @param accessibilityText The label of the card, or empty if it is not known.
     * @param isShort           If the element is a Short or a shelf of Shorts.
     * @param isNotVideo        If the element is known to not be of a video, such as a playlist, a mix or a post.
     */
    record Result(String videoId, String accessibilityText, boolean isShort, boolean isNotVideo) {
    }

    private static final Result UNKNOWN = new Result("", "", false, false);
    private static final Result SHORTS_SHELF = new Result("", "", true, false);
    private static final Result NOT_VIDEO = new Result("", "", false, true);

    private static final int LOCKUP_CONTENT_TYPE_VIDEO = 1;
    private static final int LOCKUP_CONTENT_TYPE_SHORT = 3;

    private static final int[] WATCH_ENDPOINTS = {
            48687757, // watchEndpoint
            139608561 // reelWatchEndpoint
    };
    private static final int WATCH_ENDPOINT_VIDEO_ID = 1;

    private static final Pattern SHORTS_ITEM_PATTERN = Pattern.compile(
            FeedVideoCardsPatch.SHORTS_ITEM_PREFIX + "([A-Za-z0-9_-]{11})");

    /**
     * Everything that has the id of a video after the title of the video in a shelf.
     */
    private static final Pattern VIDEO_ID_PATTERN = Pattern.compile(
            "(?:\\.ytimg\\.com/vi(?:_\\w+)?/|youtube\\.com/watch\\?v=|"
                    + FeedVideoCardsPatch.SHORTS_ITEM_PREFIX + ")([A-Za-z0-9_-]{11})");

    private static final Pattern WORD_DELIMITER_PATTERN = Pattern.compile("[^\\p{L}\\p{N}\\p{M}]+");
    /**
     * Largest number of bytes between two words of a text, such as punctuation and emojis.
     */
    private static final int MAX_WORD_GAP = 30;
    /**
     * Words of a description that are searched. The description starts with the title,
     * and the other parts of it are not beside the title in the buffer.
     */
    private static final int DESCRIPTION_WORDS = 3;

    private FlyoutVideoParser() {
    }

    static Result parse(@Nullable byte[] bytes) {
        if (bytes == null) {
            return UNKNOWN;
        }
        String elementText = ElementVideoParser.getElementText(bytes);
        if (elementText.contains("posts_lockup") || elementText.contains("FEpost_home")) {
            return NOT_VIDEO;
        }
        try {
            Element element = Element.parseFrom(bytes);
            ComponentType componentType = element.getType().getComponentType();
            String template = componentType.getTemplateConfig().getUriTemplateConfig().getUri();
            if (template.isEmpty()) {
                template = element.getProperties().getIdentifierProperties().getIdentifier();
            }
            if (template.contains("post") || template.contains("comment")) {
                return NOT_VIDEO;
            }

            ElementModel model = componentType.getModel();
            // The video of a shelf is found by the tapped card.
            if (model.hasHorizontalShelfModel()) {
                return UNKNOWN;
            }
            if (model.hasShortsShelfModel()) {
                return SHORTS_SHELF;
            }
            if (ElementVideoParser.isCollection(model)
                    || model.hasVideoActionBarModel()
                    || model.hasCompactChannelBarModel()
                    || model.hasQuickActionsModel()) {
                return NOT_VIDEO;
            }

            if (model.hasLockupModel()) {
                return parseLockup(bytes, model.getLockupModel().getViewModel());
            }
            if (model.hasVideoWithContextModel()) {
                VideoWithContextData data = model.getVideoWithContextModel().getData();
                // The attachment of the card can open another video, so only the command of the card is used.
                String videoId = findEndpointVideoId(ProtoNode.parse(data.getOnTap().toByteArray()));
                if (videoId.isEmpty()) {
                    videoId = findThumbnailVideoId(ProtoNode.parse(bytes));
                }
                return new Result(videoId, data.getAccessibilityText(), false, false);
            }
            if (model.hasShortsVideoCellModel() || model.hasShortsPivotItemModel()) {
                String label = (model.hasShortsVideoCellModel()
                        ? model.getShortsVideoCellModel().getData()
                        : model.getShortsPivotItemModel().getData()).getAccessibilityText();
                String videoId = findShortsItemVideoId(elementText);
                return new Result(videoId.isEmpty() ? findVideoId(bytes) : videoId, label, true, false);
            }

            WatchProgress.ElementModel watchModel = WatchProgress.Element.parseFrom(bytes)
                    .getType().getComponentType().getModel();
            if (model.hasGridVideoModel()) {
                // Videos use grid_video_wrapper.e, and playlists and podcasts use grid_video.e.
                return template.contains("grid_video.e")
                        || isCollection(watchModel.getGridVideoModel().getData().getThumbnail())
                        ? NOT_VIDEO
                        : new Result(findVideoId(bytes), model.getGridVideoModel().getAccessibilityText(),
                                false, false);
            }
            if (watchModel.hasCompactVideoModel()) {
                return isCollection(watchModel.getCompactVideoModel().getData().getVideoData().getThumbnail())
                        ? NOT_VIDEO
                        : new Result(findVideoId(bytes), "", false, false);
            }
        } catch (InvalidProtocolBufferException ex) {
            // Some menus have a buffer of another message.
            Logger.printDebug(() -> "Flyout buffer is not an element", ex);
        }
        return UNKNOWN;
    }

    private static Result parseLockup(byte[] bytes, LockupViewModelHolder holder) {
        LockupViewModel card = holder.getLockupViewModel();
        final boolean isShort = card.getContentType() == LOCKUP_CONTENT_TYPE_SHORT;
        if (!isShort && card.getContentType() != LOCKUP_CONTENT_TYPE_VIDEO) {
            return NOT_VIDEO;
        }
        String videoId = card.getContentId();
        if (videoId.isEmpty()) {
            videoId = findVideoId(bytes);
        } else if (!BaseVideoInformation.isVideoId(videoId)) {
            // The content of a playlist or a mix has the id of the playlist.
            return NOT_VIDEO;
        }
        return new Result(videoId, card.getRendererContext().getAccessibilityContext().getLabel(), isShort, false);
    }

    private static boolean isCollection(WatchProgress.VideoThumbnail thumbnail) {
        return thumbnail.getIsPlaylist() || thumbnail.getIsMix();
    }

    /**
     * @return The only video of the element, or empty if the element has none or many videos.
     */
    private static String findVideoId(byte[] bytes) {
        List<ProtoNode> root = ProtoNode.parse(bytes);
        String videoId = findEndpointVideoId(root);
        return videoId.isEmpty() ? findThumbnailVideoId(root) : videoId;
    }

    private static String findThumbnailVideoId(@Nullable List<ProtoNode> root) {
        if (root == null) {
            return "";
        }
        String videoId = ElementVideoParser.findThumbnails(ProtoNode.textNodes(root)).findSingleVideoId();
        return videoId == null ? "" : videoId;
    }

    /**
     * @return The only video opened by the commands of the message, or empty if there are none or many.
     */
    private static String findEndpointVideoId(@Nullable List<ProtoNode> message) {
        if (message == null) {
            return "";
        }
        Set<String> videoIds = new HashSet<>();
        for (int endpointField : WATCH_ENDPOINTS) {
            for (ProtoNode endpoint : ProtoNode.findMessages(message, endpointField)) {
                ProtoNode videoId = ProtoNode.field(endpoint.children, WATCH_ENDPOINT_VIDEO_ID);
                if (videoId != null && videoId.isText() && BaseVideoInformation.isVideoId(videoId.getText())) {
                    videoIds.add(videoId.getText());
                }
            }
        }
        return videoIds.size() == 1 ? videoIds.iterator().next() : "";
    }

    private static String findShortsItemVideoId(String elementText) {
        Matcher matcher = SHORTS_ITEM_PATTERN.matcher(elementText);
        String videoId = "";
        while (matcher.find()) {
            if (!videoId.isEmpty() && !videoId.equals(matcher.group(1))) {
                return "";
            }
            videoId = matcher.group(1);
        }
        return videoId;
    }

    /**
     * @param description Accessibility label of a card, which starts with the title of the video.
     * @return The video of the card with the label, or the first video after the start of the title
     *         if the buffer does not have the label. Empty if not found.
     */
    static String findVideoIdOfDescription(byte[] buffer, String description) {
        String videoId = findVideoIdOfCard(buffer, description, List.of());
        return videoId.isEmpty() ? findVideoIdAfterWords(buffer, description, DESCRIPTION_WORDS) : videoId;
    }

    /**
     * @param title     Title drawn by a card. Videos of a series can have titles with the same start,
     *                  so the start is used only if the buffer does not have the whole title.
     * @param cardTexts All texts drawn by the card, which tell apart videos with the same title.
     * @return The video of the card with the texts, or the first video after the title in the buffer
     *         if the card is not known. Empty if not found.
     */
    static String findVideoIdOfTitle(byte[] buffer, String title, List<String> cardTexts) {
        String videoId = findVideoIdOfCard(buffer, title, cardTexts);
        if (videoId.isEmpty()) {
            videoId = findVideoIdOfText(buffer, title);
        }
        return videoId.isEmpty() ? findVideoIdAfterWords(buffer, title, DESCRIPTION_WORDS) : videoId;
    }

    /**
     * @param text      Whole text that the card must have.
     * @param cardTexts Texts that tell apart the cards that have the text.
     * @return The video of the card that has the most texts, or empty if there is no such card
     *         or if cards of different videos have as many.
     */
    private static String findVideoIdOfCard(byte[] buffer, String text, List<String> cardTexts) {
        String textWords = getWords(text);
        List<ProtoNode> root = textWords.isEmpty() ? null : ProtoNode.parse(buffer);
        if (root == null) {
            return "";
        }
        Set<String> cardWords = new HashSet<>();
        for (String cardText : cardTexts) {
            cardWords.add(getWords(cardText));
        }

        String bestVideoId = "";
        int bestCount = -1;
        Set<String> videoIds = new LinkedHashSet<>();
        for (ProtoNode node : ProtoNode.textNodes(root)) {
            if (!getWords(node.getText()).equals(textWords)) {
                continue;
            }
            // The card is the largest message around the text that opens only one video.
            String videoId = "";
            List<ProtoNode> card = null;
            for (ProtoNode parent = node.getParent(); parent != null; parent = parent.getParent()) {
                String parentVideoId = findEndpointVideoId(parent.children);
                if (!parentVideoId.isEmpty()) {
                    videoId = parentVideoId;
                    card = parent.children;
                } else if (card != null) {
                    break;
                }
            }
            if (card == null) {
                continue;
            }

            Set<String> foundWords = new HashSet<>();
            for (ProtoNode cardNode : ProtoNode.textNodes(card)) {
                foundWords.add(getWords(cardNode.getText()));
            }
            foundWords.retainAll(cardWords);
            final int count = foundWords.size();
            videoIds.add(videoId);
            if (count > bestCount) {
                bestCount = count;
                bestVideoId = videoId;
            } else if (count == bestCount && !videoId.equals(bestVideoId)) {
                bestVideoId = "";
            }
        }
        final int matchingTexts = bestCount;
        String foundVideoId = bestVideoId;
        Logger.printDebug(() -> "Flyout cards with the text: " + text + " videos: " + videoIds
                + " matching texts: " + matchingTexts + " of: " + cardTexts
                + " found: " + (foundVideoId.isEmpty() ? "none, using the first video after the text" : foundVideoId));
        return bestVideoId;
    }

    /**
     * @return The words of the text, without the punctuation, emojis and icons between them.
     */
    private static String getWords(String text) {
        return WORD_DELIMITER_PATTERN.matcher(text).replaceAll(" ").trim();
    }

    /**
     * @return The first video after the whole text in the buffer, or empty if not found.
     */
    static String findVideoIdOfText(byte[] buffer, String text) {
        return findVideoIdAfterWords(buffer, text, Integer.MAX_VALUE);
    }

    private static String findVideoIdAfterWords(byte[] buffer, String text, int maxWords) {
        // The text of the buffer has one character for each byte, so the words are searched by their bytes.
        StringBuilder wordsRegex = new StringBuilder();
        int wordCount = 0;
        for (String word : WORD_DELIMITER_PATTERN.split(text)) {
            if (word.isEmpty()) {
                continue;
            }
            if (wordCount == maxWords) {
                break;
            }
            if (wordCount > 0) {
                wordsRegex.append(".{0,").append(MAX_WORD_GAP).append("}?");
            }
            wordsRegex.append(Pattern.quote(new String(
                    word.getBytes(StandardCharsets.UTF_8), StandardCharsets.ISO_8859_1)));
            wordCount++;
        }
        if (wordCount == 0) {
            return "";
        }

        String bufferText = ElementVideoParser.getElementText(buffer);
        Matcher words = Pattern.compile(wordsRegex.toString(), Pattern.DOTALL).matcher(bufferText);
        if (!words.find()) {
            return "";
        }
        Matcher videoId = VIDEO_ID_PATTERN.matcher(bufferText);
        return videoId.find(words.end()) ? videoId.group(1) : "";
    }
}
