/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * Original hard forked code:
 * https://github.com/ReVanced/revanced-patches/commit/724e6d61b2ecd868c1a9a37d465a688e83a74799
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to Morphe contributions.
 */

package app.morphe.extension.youtube.patches.components;

import static app.morphe.extension.shared.StringRef.str;

import android.net.Uri;
import android.support.v7.widget.RecyclerView;
import android.util.Base64;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewParent;
import android.view.ViewTreeObserver;
import android.widget.ImageView;
import android.widget.LinearLayout;

import androidx.annotation.Nullable;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.ResourceType;
import app.morphe.extension.shared.ResourceUtils;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.patches.RenderNextElementsPatch;
import app.morphe.extension.shared.patches.components.BufferAsciiStrings;
import app.morphe.extension.shared.patches.components.ByteArrayFilterGroup;
import app.morphe.extension.shared.patches.components.ByteArrayFilterGroupList;
import app.morphe.extension.shared.patches.components.ContextInterface;
import app.morphe.extension.shared.patches.components.Filter;
import app.morphe.extension.shared.patches.components.StringFilterGroup;
import app.morphe.extension.shared.settings.BooleanSetting;
import app.morphe.extension.youtube.innertube.NextResponseOuterClass.ChannelGuidelinesStateEntityPayload;
import app.morphe.extension.youtube.innertube.NextResponseOuterClass.NewElement;
import app.morphe.extension.youtube.patches.VersionCheckPatch;
import app.morphe.extension.youtube.patches.utils.FeedVideoCardsPatch;
import app.morphe.extension.youtube.patches.utils.ProtoNode;
import app.morphe.extension.youtube.settings.DiscoveredNames;
import app.morphe.extension.youtube.settings.Settings;
import app.morphe.extension.youtube.shared.PlayerType;

@SuppressWarnings("unused")
public class CommentsFilter extends Filter {

    /**
     * Type of the entity that tells if the channel guidelines must be acknowledged before commenting.
     */
    private static final int CHANNEL_GUIDELINES_STATE_ENTITY_TYPE = 263;
    /**
     * Field of the live chat parameters with the chat filter.
     */
    private static final int CHAT_FILTER_FIELD = 16;
    private static final long CHAT_FILTER_MODE_ALL_MESSAGES = 1;
    /**
     * Field of the chat filter with the filter mode.
     */
    private static final int CHAT_FILTER_MODE_FIELD = 1;
    private static final long CHAT_FILTER_MODE_TOP_MESSAGES = 4;
    private static final String CHIP_BAR_PATH_PREFIX = "chip_bar.e";
    private static final String COMMENT_COMPOSER_PATH = "comment_composer.e";
    private static final String COMMENT_PATH = "|comment.e";
    /**
     * Type of the entity with the commands of a comment thread, such as the one that opens its replies on their own page.
     */
    private static final int COMMENT_THREAD_COMMANDS_ENTITY_TYPE = 79;
    private static final String COMMENT_THREAD_PATH = "comment_thread.e";
    /** Texts that all comments use. */
    private static final int COMMENT_SHARED_ENTITY_TYPE = 43;
    private static final int COMMENT_SHARED_STRINGS_FIELD = 3;
    private static final int COMMENT_SHARED_REPLY_FIELD = 20;
    /** Menu and buttons of a comment. */
    private static final int COMMENT_TOOLBAR_ENTITY_TYPE = 70;
    private static final int CONTINUATION_BASE64_FLAGS = Base64.URL_SAFE | Base64.NO_WRAP;
    private static final int ID_LIVE_CHAT_ACTION_PANEL =
            ResourceUtils.getIdentifierOrThrow(ResourceType.ID, "live_chat_action_panel");
    /**
     * Field of the continuation with the parameters of the live chat.
     */
    private static final int LIVE_CHAT_PARAMETERS_FIELD = 119693434;
    /**
     * Icon types of the Shop button in the header of the live chat panel.
     */
    private static final List<String> SHOP_BUTTON_ICON_TYPES = List.of(
            "BAG", "OUTLINE_BAG", "SHOPPING_BAG"
    );
    private static final String REPLIES_PAGE_BROWSE_ID = "FEcomment_watch_replies_panel";
    /**
     * The button text is localized, and the component also holds other tri-state buttons.
     */
    private static final String TRANSLATE_BUTTON_ACCESSIBILITY_ID = "id.ui.comments.translate.button";
    private static final String VIDEO_LOCKUP_WITH_ATTACHMENT_PATH = "video_lockup_with_attachment.e";
    private static final String VIDEO_METADATA_CAROUSEL_PATH = "video_metadata_carousel.e";
    private static final String VIEW_REPLIES_BUTTON_PATH = "view_replies_button_cell.e";

    private static final List<String> commentsCarouselFilterStrings =
            Utils.getFilterStrings(Settings.HIDE_COMMENTS_CAROUSEL_FILTER_STRINGS);
    private static final DiscoveredNames commentsCarouselNames =
            new DiscoveredNames(Settings.HIDE_COMMENTS_CAROUSEL_FILTER_STRINGS_DISCOVERED);

    /**
     * Text of the reply button in the app language, or null if the server did not send it yet.
     */
    @Nullable
    private static volatile String commentReplyLabel;

    private final StringFilterGroup commentCardsIndicator;
    private final StringFilterGroup commentComposer;
    private final StringFilterGroup commentComposerButtons;
    private final ByteArrayFilterGroupList commentComposerButtonsGroupList = new ByteArrayFilterGroupList();
    private final StringFilterGroup comments;
    private final StringFilterGroup commentsFilterBar;
    private final StringFilterGroup commentThreads;
    private final StringFilterGroup dislikeButton;
    private final StringFilterGroup emojiButton;
    private final StringFilterGroup gifsAndImages;
    private final StringFilterGroup menuButton;
    private final StringFilterGroup translateButton;

    public CommentsFilter() {
        var channelGuidelines = new StringFilterGroup(
                Settings.HIDE_COMMENTS_CHANNEL_GUIDELINES,
                "channel_guidelines_entry_banner",
                "viewer_engagement_message"
        );

        var chatSummary = new StringFilterGroup(
                Settings.HIDE_LIVE_CHAT_AI_CHAT_SUMMARY,
                "live_chat_summary_banner.e"
        );

        commentCardsIndicator = new StringFilterGroup(
                Settings.HIDE_COMMENTS_PREVIEW_COMMENT_CARDS,
                VIDEO_METADATA_CAROUSEL_PATH
        );

        commentComposer = new StringFilterGroup(
                null,
                COMMENT_COMPOSER_PATH
        );

        commentComposerButtons = new StringFilterGroup(
                null,
                "|ContainerType|ContainerType|ContainerType|ContainerType|",
                "composer_main_action_button.e"
        );

        commentComposerButtonsGroupList.addAll(
                new ByteArrayFilterGroup(
                        Settings.HIDE_COMMENTS_CREATE_A_SHORT_BUTTON,
                        "composer_short_creation_button.e"
                ),
                new ByteArrayFilterGroup(
                        Settings.HIDE_COMMENTS_THANKS_BUTTON,
                        "super_thanks_button.e"
                )
        );

        comments = new StringFilterGroup(
                null,
                "video_metadata_carousel",
                "_comments",
                "teaser_carousel_with_controller"
        );

        var commentsByMembers = new StringFilterGroup(
                Settings.HIDE_COMMENTS_BY_MEMBERS_HEADER,
                "sponsorships_comments_header.e",
                "sponsorships_comments_footer.e"
        );

        var commentsContexts = new StringFilterGroup(
                Settings.HIDE_COMMENTS_CONTEXTS,
                "comment_filter_context.e",
                "timed_comments_welcome.e",
                "timed_comments_end.e"
        );

        commentsFilterBar = new StringFilterGroup(
                Settings.HIDE_FILTER_BAR_IN_COMMENTS,
                CHIP_BAR_PATH_PREFIX
        );

        commentThreads = new StringFilterGroup(
                null,
                COMMENT_THREAD_PATH
        );

        var communityGuidelines = new StringFilterGroup(
                Settings.HIDE_COMMENTS_COMMUNITY_GUIDELINES,
                "community_guidelines",
                "viewer_engagement_message"
        );

        var createAShortButton = new StringFilterGroup(
                Settings.HIDE_COMMENTS_CREATE_A_SHORT_BUTTON,
                "composer_short_creation_button.e"
        );

        dislikeButton = new StringFilterGroup(
                Settings.HIDE_COMMENTS_DISLIKE_BUTTON,
                "engagement_dislike_button.e"
        );

        emojiButton = new StringFilterGroup(
                Settings.HIDE_COMMENTS_EMOJI_BUTTON,
                "id.comment.quick_emoji.button"
        );

        var gifButton = new StringFilterGroup(
                Settings.HIDE_COMMENTS_GIF_BUTTON,
                "composer_gif_button.e"
        );

        gifsAndImages = new StringFilterGroup(
                Settings.HIDE_COMMENTS_GIFS_AND_IMAGES,
                "comment_image_attachment.e"
        );

        var giftAnimationAndCards = new StringFilterGroup(
                Settings.HIDE_LIVE_CHAT_GIFT_ANIMATION_AND_CARDS,
                "gift_overlay.e",
                "gift_attribution_card_classic_live.e"
        );

        // Overflow buttons are also used outside of comments.
        menuButton = new StringFilterGroup(
                Settings.HIDE_COMMENTS_MENU_BUTTON,
                "overflow_button.e"
        );

        var noCommentsYet = new StringFilterGroup(
                Settings.HIDE_COMMENTS_NONE_YET,
                "comment_zero_state"
        );

        var previewComment = new StringFilterGroup(
                Settings.HIDE_COMMENTS_PREVIEW_COMMENT_CARDS,
                "|carousel_item.e"
        );

        var thanksButton = new StringFilterGroup(
                Settings.HIDE_COMMENTS_THANKS_BUTTON,
                "super_thanks_button.e"
        );

        var timedReactions = new StringFilterGroup(
                Settings.HIDE_LIVE_CHAT_TIMED_REACTIONS,
                "emoji_control_panel",
                "timed_reaction"
        );

        var timestampButton = new StringFilterGroup(
                Settings.HIDE_COMMENTS_TIMESTAMP_BUTTON,
                "composer_timestamp_button.e"
        );

        var topFansButton = new StringFilterGroup(
                Settings.HIDE_LIVE_CHAT_TOP_FANS_BUTTON,
                "live_viewer_leaderboard_chat_entry_point.e"
        );

        translateButton = new StringFilterGroup(
                Settings.HIDE_COMMENTS_TRANSLATE_BUTTON,
                "tri_state_button.e"
        );

        var visitTheCommunity = new StringFilterGroup(
                Settings.HIDE_COMMENTS_VISIT_THE_COMMUNITY_SECTION,
                "communities_entrypoint.e"
        );

        addPathCallbacks(
                channelGuidelines,
                chatSummary,
                commentCardsIndicator,
                commentComposer,
                commentComposerButtons,
                comments,
                commentsByMembers,
                commentsContexts,
                commentsFilterBar,
                commentThreads,
                communityGuidelines,
                createAShortButton,
                dislikeButton,
                emojiButton,
                gifButton,
                gifsAndImages,
                giftAnimationAndCards,
                menuButton,
                noCommentsYet,
                previewComment,
                thanksButton,
                timedReactions,
                timestampButton,
                topFansButton,
                translateButton,
                visitTheCommunity
        );
    }

    @Override
    public boolean isFiltered(ContextInterface contextInterface,
                              String identifier,
                              String accessibility,
                              CharSequence path,
                              byte[] buffer,
                              BufferAsciiStrings asciiStrings,
                              StringFilterGroup matchedGroup,
                              FilterContentType contentType,
                              int contentIndex) {
        if (matchedGroup == commentCardsIndicator) {
            return Utils.contains(path, "carousel_header") &&
                            // Old action buttons layout.
                            (Utils.endsWith(path, "|ContainerType|ContainerType|ContainerType|")
                                    // New action buttons layout.
                                    || Utils.contains(path, "|dot_indicator.e"));
        }

        if (matchedGroup == commentComposer) {
            return emojiButton.check(accessibility).isFiltered();
        }

        if (matchedGroup == commentComposerButtons) {
            if (!VersionCheckPatch.IS_20_31_OR_GREATER) {
                return false;
            }
            // A comment has no composer buttons, and its buffer is large and laid out again while the comments scroll.
            if (Utils.contains(path, COMMENT_PATH)) {
                return false;
            }
            return commentComposerButtonsGroupList.check(buffer).isFiltered();
        }

        if (matchedGroup == comments) {
            if (RenderNextElementsPatch.isRenderNextContext(contextInterface)
                    && Utils.startsWith(path, VIDEO_METADATA_CAROUSEL_PATH)
                    && Settings.HIDE_COMMENTS_PREVIEW_COMMENT_CARDS.get()) {
                return true;
            }
            if (Utils.startsWith(path, VIDEO_LOCKUP_WITH_ATTACHMENT_PATH)) {
                return Settings.HIDE_COMMENTS_SECTION_IN_HOME_FEED.get();
            }
            return Settings.HIDE_COMMENTS_SECTION.get();
        }

        if (matchedGroup == commentsFilterBar) {
            return Settings.HIDE_FILTER_BAR_IN_COMMENTS.get() && PlayerType.getCurrent().isMaximizedOrFullscreen();
        }

        if (matchedGroup == commentThreads) {
            return RenderNextElementsPatch.isRenderNextContext(contextInterface)
                    && (Settings.HIDE_COMMENTS_DISLIKE_BUTTON.get()
                    || Settings.HIDE_COMMENTS_GIFS_AND_IMAGES.get()
                    || Settings.HIDE_COMMENTS_MENU_BUTTON.get()
                    || Settings.HIDE_COMMENTS_TRANSLATE_BUTTON.get());
        }

        if (matchedGroup == dislikeButton) {
            // Only the buttons of comments and replies.
            return Utils.contains(path, COMMENT_PATH);
        }

        if (matchedGroup == gifsAndImages) {
            // Only posted comments and replies, not the preview of an attachment in the composer.
            return Utils.contains(path, COMMENT_PATH);
        }

        if (matchedGroup == menuButton) {
            return Utils.contains(path, COMMENT_PATH);
        }

        if (matchedGroup == translateButton) {
            return accessibility.startsWith(TRANSLATE_BUTTON_ACCESSIBILITY_ID)
                    && Utils.contains(path, COMMENT_PATH);
        }

        return true;
    }

    /**
     * Hides a button container of the chat input bar, including its size and margins.
     * The app can show the container again later, so its size stays zero.
     */
    private static void collapseLiveChatButtonContainer(@Nullable View view) {
        if (view == null) {
            return;
        }

        ViewGroup.LayoutParams lp = view.getLayoutParams();
        // Can be called each time the app gets the button container, so it is hidden only once.
        if (view.getVisibility() == View.GONE && lp != null && lp.width == 0 && lp.height == 0) {
            return;
        }

        if (lp != null) {
            lp.width = 0;
            lp.height = 0;

            if (lp instanceof ViewGroup.MarginLayoutParams marginLp) {
                marginLp.setMargins(0, 0, 0, 0);
                marginLp.setMarginStart(0);
                marginLp.setMarginEnd(0);
            }

            view.setLayoutParams(lp);
        }

        view.setPadding(0, 0, 0, 0);
        view.setVisibility(View.GONE);
    }

    /**
     * Injection point.
     */
    public static void hideCommentsFilterBarOptions(CharSequence path, List<Object> treeNodeResultList) {
        try {
            if (Settings.HIDE_COMMENTS_FILTER_BAR_OPTIONS.get()
                    && Utils.startsWith(path, CHIP_BAR_PATH_PREFIX)
                    // Playlist sort button uses same components and must only filter if the player is opened.
                    && PlayerType.getCurrent().isMaximizedOrFullscreen()
            ) {
                final int treeNodeResultListSize = treeNodeResultList.size();
                if (treeNodeResultListSize > 2) {
                    treeNodeResultList.subList(1, treeNodeResultListSize - 1).clear();
                }
            }
        } catch (Exception ex) {
            Logger.printException(() -> "Failed to hide comment filter bar options", ex);
        }
    }

    /**
     * Injection point.
     */
    public static void hideCommentsInfoButton(View view) {
        if (Settings.HIDE_COMMENTS_INFO_BUTTON.get()) {
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, 0);
            view.setLayoutParams(lp);
            view.setVisibility(View.GONE);
        }
    }

    /**
     * Injection point.
     * <p>
     * The channel guidelines and the Community Guidelines are shown in a sheet that must be
     * acknowledged before the comment composer opens, as long as the state entity of the channel
     * requires it. The state is changed as if they are acknowledged already, so the composer and
     * the reply buttons open at once.
     *
     * @param entityType Field number of the payload in its mutation, the type of the entity.
     */
    public static byte[] hideGuidelinesSheet(int entityType, byte[] payload) {
        if (entityType != CHANNEL_GUIDELINES_STATE_ENTITY_TYPE
                || !Settings.HIDE_COMMENTS_COMMUNITY_GUIDELINES.get()) {
            return payload;
        }

        try {
            var state = ChannelGuidelinesStateEntityPayload.parseFrom(payload);
            if (state.getShouldRequireViewerAck()) {
                Logger.printDebug(() -> "Hiding guidelines sheet of: " + state.getKey());
                return state.toBuilder().setShouldRequireViewerAck(false).build().toByteArray();
            }
        } catch (Exception ex) {
            Logger.printException(() -> "hideGuidelinesSheet failure", ex);
        }

        return payload;
    }

    /**
     * Injection point.
     */
    public static void hideInComments(View view) {
        if (view == null || !Settings.HIDE_FILTER_BAR_IN_COMMENTS.get()) {
            return;
        }

        if (PlayerType.getCurrent().isMaximizedOrFullscreen()) {
            ViewGroup.LayoutParams lp = view.getLayoutParams();
            if (lp != null) {
                lp.height = 0;
                view.setLayoutParams(lp);
            }
            view.setVisibility(View.GONE);
        }
    }

    /**
     * Injection point.
     */
    public static void hideLiveChatDonatorsBar(View view) {
        if (view == null || !Settings.HIDE_LIVE_CHAT_DONATORS_BAR.get()) {
            return;
        }

        view.getViewTreeObserver().addOnGlobalLayoutListener(new ViewTreeObserver.OnGlobalLayoutListener() {
            @Override
            public void onGlobalLayout() {
                view.getViewTreeObserver().removeOnGlobalLayoutListener(this);

                if (view.getParent() instanceof RecyclerView shelfContainerRecycleView) {
                    shelfContainerRecycleView.setVisibility(RecyclerView.GONE);
                }
            }
        });
    }

    /**
     * Injection point.
     */
    public static void hideLiveChatEmojiButton(View view) {
        if (Settings.HIDE_LIVE_CHAT_EMOJI_BUTTON.get() && view != null) {
            ViewGroup.LayoutParams lp = view.getLayoutParams();
            if (lp != null) {
                lp.width = 0;
                view.setLayoutParams(lp);
            }

            view.setVisibility(View.INVISIBLE);
        }
    }

    /**
     * Injection point.
     */
    public static void hideLiveChatGiftButton(@Nullable View view) {
        if (Settings.HIDE_LIVE_CHAT_GIFT_BUTTON.get()) {
            collapseLiveChatButtonContainer(view);
        }
    }

    private static void hideLiveChatButton(BooleanSetting setting, @Nullable View view) {
        if (setting.get() && view != null) {
            ViewGroup.LayoutParams lp = view.getLayoutParams();
            if (lp != null) {
                lp.width = 0;
                lp.height = 0;
                view.setLayoutParams(lp);
            }

            view.setVisibility(View.GONE);
        }
    }

    /**
     * Injection point.
     */
    public static void hideLiveChatScrollToBottomButton(View view) {
        hideLiveChatButton(Settings.HIDE_LIVE_CHAT_SCROLL_TO_BOTTOM_BUTTON, view);
    }

    /**
     * Injection point.
     * <p>
     * The app shows the header button again each time it binds a button to it.
     */
    public static void hideLiveChatShopButton(ImageView view, Enum<?> iconType) {
        if (Settings.HIDE_LIVE_CHAT_SHOP_BUTTON.get() && SHOP_BUTTON_ICON_TYPES.contains(iconType.name())) {
            view.setVisibility(View.GONE);
        }
    }

    /**
     * Injection point.
     * <p>
     * The reactions button that opens the timed reactions panel in the chat input bar.
     */
    public static void hideLiveChatTimedReactionsButton(@Nullable View view) {
        if (Settings.HIDE_LIVE_CHAT_TIMED_REACTIONS.get()) {
            collapseLiveChatButtonContainer(view);
        }
    }

    /**
     * Injection point.
     */
    public static void hideLiveChatThanksButton(View view) {
        hideLiveChatButton(Settings.HIDE_LIVE_CHAT_THANKS_BUTTON, view);
    }

    /**
     * Injection point.
     */
    public static View hideLiveChatTooltip(View anchor) {
        if (anchor == null || !Settings.HIDE_LIVE_CHAT_TOOLTIPS.get()) {
            return anchor;
        }

        for (ViewParent parent = anchor.getParent(); parent instanceof View view; parent = view.getParent()) {
            if (view.getId() == ID_LIVE_CHAT_ACTION_PANEL) {
                return null;
            }
        }

        return anchor;
    }

    /**
     * Injection point.
     */
    public static boolean onRenderNextTouch(ViewGroup view, MotionEvent event) {
        try {
            return HiddenPreviewComment.onRenderNextTouch(view, event);
        } catch (Exception ex) {
            Logger.printException(() -> "onRenderNextTouch failure", ex);
            return false;
        }
    }

    /**
     * Injection point.
     */
    public static byte[] onCommentsLoaded(byte[] bytes) {
        try {
            final boolean hideTopics = Settings.HIDE_COMMENTS_TOPICS.get();
            // The titles are also read while none is filtered, so the filter can list them.
            final boolean filterCarousel = Settings.HIDE_COMMENTS_CAROUSEL.get();
            final boolean hidePreviewComment = Settings.HIDE_COMMENTS_PREVIEW_COMMENT.get();
            // Every element is parsed here otherwise, on the main thread. The identifiers of the filter bar,
            // the carousel and the replies button are also in the bytes of their element,
            // see FeedVideoCardsPatch.getElementText().
            String elementText = FeedVideoCardsPatch.getElementText(bytes);
            NewElement newElement = null;
            if (hideTopics && elementText.contains(CHIP_BAR_PATH_PREFIX)) {
                newElement = CommentsElements.removeTopicsFilter(NewElement.parseFrom(bytes));
            } else if ((hideTopics || filterCarousel || hidePreviewComment)
                    && elementText.contains(VIDEO_METADATA_CAROUSEL_PATH)) {
                newElement = CommentsElements.filterCarousel(NewElement.parseFrom(bytes), hideTopics, hidePreviewComment,
                        filterCarousel ? commentsCarouselFilterStrings : Collections.emptyList(),
                        filterCarousel ? commentsCarouselNames : null);
                if (hidePreviewComment && newElement != null) {
                    HiddenPreviewComment.onCarouselParsed();
                }
            } else if (elementText.contains(VIEW_REPLIES_BUTTON_PATH)) {
                newElement = CommentsElements.setRepliesCollapse(NewElement.parseFrom(bytes),
                        !Settings.DISABLE_COMMENT_REPLIES_COLLAPSE.get());
            } else if (Settings.DISABLE_COMMENT_REPLIES_COLLAPSE.get() && elementText.contains(COMMENT_THREAD_PATH)) {
                newElement = CommentsElements.removeReplyShortening(NewElement.parseFrom(bytes));
            }

            if (newElement != null) {
                return newElement.toByteArray();
            }
        } catch (Exception ex) {
            Logger.printException(() -> "onCommentsLoaded failure", ex);
        }

        return bytes;
    }

    /**
     * Injection point.
     * <p>
     * Tapping a comment of the comment threads changed by {@link CommentsElements#removeReplyShortening(NewElement)}
     * opens its replies on their own page, with the commands of the thread. These commands are removed,
     * so tapping the comment does nothing, and the replies are still shown below the comment by its replies button.
     *
     * @param entityType Field number of the payload in its mutation, the type of the entity.
     */
    public static byte[] removeRepliesPageCommands(int entityType, byte[] payload) {
        if (entityType != COMMENT_THREAD_COMMANDS_ENTITY_TYPE || !Settings.DISABLE_COMMENT_REPLIES_COLLAPSE.get()) {
            return payload;
        }

        try {
            List<ProtoNode> entity = ProtoNode.parse(payload);
            if (entity == null) {
                return payload;
            }

            List<ProtoNode> withoutCommands = new ArrayList<>(entity.size());
            for (ProtoNode field : entity) {
                if (field.children == null || !new String(field.getPayload(), StandardCharsets.ISO_8859_1)
                        .contains(REPLIES_PAGE_BROWSE_ID)) {
                    withoutCommands.add(field);
                }
            }
            if (withoutCommands.size() != entity.size()) {
                return ProtoNode.write(withoutCommands);
            }
        } catch (Exception ex) {
            Logger.printException(() -> "removeRepliesPageCommands failure", ex);
        }

        return payload;
    }

    /**
     * Injection point.
     *
     * @param entityType Field number of the payload in its mutation, the type of the entity.
     */
    public static byte[] addReplyToMenu(int entityType, byte[] payload) {
        if ((entityType != COMMENT_SHARED_ENTITY_TYPE && entityType != COMMENT_TOOLBAR_ENTITY_TYPE)
                || !Settings.SHOW_COMMENTS_MENU_REPLY.get()) {
            return payload;
        }

        try {
            if (entityType == COMMENT_SHARED_ENTITY_TYPE) {
                List<ProtoNode> entity = ProtoNode.parse(payload);
                ProtoNode reply = entity == null ? null : ProtoNode.field(
                        ProtoNode.message(entity, COMMENT_SHARED_STRINGS_FIELD), COMMENT_SHARED_REPLY_FIELD);
                if (reply != null && reply.isText()) {
                    commentReplyLabel = reply.getText();
                }
                return payload;
            }

            String label = commentReplyLabel;
            byte[] withReply = CommentsReplyMenuItem.add(payload,
                    label == null ? str("morphe_comments_menu_reply_label") : label);
            if (withReply != null) {
                Logger.printDebug(() -> "Added Reply to the menu of a comment");
                return withReply;
            }
        } catch (Exception ex) {
            Logger.printException(() -> "addReplyToMenu failure", ex);
        }

        return payload;
    }

    /**
     * Injection point.
     *
     * @param continuation The continuation the live chat starts with.
     * @return The continuation of all messages, if the continuation is of top messages.
     */
    public static String setLiveChatInitialFilter(String continuation) {
        if (!Settings.SHOW_LIVE_CHAT_ALL_MESSAGES.get() || continuation.isEmpty()) {
            return continuation;
        }

        try {
            // The padding of some continuations is URL encoded.
            final boolean urlEncoded = continuation.indexOf('%') >= 0;
            String base64 = urlEncoded ? Uri.decode(continuation) : continuation;
            List<ProtoNode> message = ProtoNode.parse(Base64.decode(base64, CONTINUATION_BASE64_FLAGS));
            if (message == null) {
                return continuation;
            }

            ProtoNode filterMode = ProtoNode.field(
                    ProtoNode.message(message, LIVE_CHAT_PARAMETERS_FIELD, CHAT_FILTER_FIELD),
                    CHAT_FILTER_MODE_FIELD
            );
            Long mode = filterMode == null ? null : filterMode.getVarint();
            Logger.printInfo(() -> "Live chat initial filter mode: " + mode);
            if (mode == null || mode != CHAT_FILTER_MODE_TOP_MESSAGES) {
                return continuation;
            }
            // The patch sets the result on the app's proto. Both modes are one byte varints,
            // so the continuation keeps its length and any cached serialized size stays valid.
            filterMode.setVarint(CHAT_FILTER_MODE_ALL_MESSAGES);

            final int flags = base64.endsWith("=")
                    ? CONTINUATION_BASE64_FLAGS
                    : CONTINUATION_BASE64_FLAGS | Base64.NO_PADDING;
            String allMessages = Base64.encodeToString(ProtoNode.write(message), flags);
            Logger.printInfo(() -> "Live chat starts with all messages");
            return urlEncoded ? Uri.encode(allMessages) : allMessages;
        } catch (Exception ex) {
            Logger.printException(() -> "setLiveChatInitialFilter failure", ex);
            return continuation;
        }
    }

    /**
     * Injection point.
     * <p>
     * Logs the steps of the live chat, to find why it is blank. A request without a response means the
     * response was dropped or never received. Uses {@link Logger#printInfo}, which keeps the log even if
     * debugging is turned on after the chat was blank.
     *
     * @param event                 The step that starts now.
     * @param state                 The state before the step: 0 = stopped, 1 = started, 2 = paused.
     * @param awaitsFirstResponse   If the first response of the last request was not received yet.
     * @param requester             The object that requests the messages. Its class depends on an A/B flag.
     */
    public static void logLiveChat(String event, int state, boolean awaitsFirstResponse, @Nullable Object requester) {
        // A chat receives a response every few seconds. Only the first one tells if the chat is blank.
        if (event.equals("response") && !awaitsFirstResponse) {
            return;
        }

        Logger.printInfo(() -> "Live chat " + event + ", state: " + state
                + ", awaits first response: " + awaitsFirstResponse
                + ", requester: " + (requester == null ? null : requester.getClass().getName())
                + ", player: " + PlayerType.getCurrent());
    }

    /**
     * Injection point.
     */
    public static boolean useLiveChatGiftButtonOverlay(boolean original) {
        return original && !Settings.HIDE_LIVE_CHAT_GIFT_BUTTON.get();
    }
}
