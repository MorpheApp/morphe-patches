/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/3942
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.patches.components;

import static app.morphe.extension.shared.StringRef.str;

import android.content.Context;
import android.graphics.drawable.Drawable;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewParent;
import android.view.ViewTreeObserver;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.RelativeLayout;

import androidx.annotation.Nullable;

import com.google.protobuf.CodedInputStream;
import com.google.protobuf.WireFormat;

import java.lang.ref.WeakReference;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.ResourceType;
import app.morphe.extension.shared.ResourceUtils;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.patches.BaseVideoInformation;
import app.morphe.extension.shared.patches.components.BufferAsciiStrings;
import app.morphe.extension.shared.patches.components.ContextInterface;
import app.morphe.extension.shared.patches.components.Filter;
import app.morphe.extension.shared.patches.components.LithoFilterPatch;
import app.morphe.extension.shared.patches.components.StringFilterGroup;
import app.morphe.extension.shared.theme.ThemeUtils;
import app.morphe.extension.shared.ui.Dim;
import app.morphe.extension.youtube.innertube.ElementTexts.CommentData;
import app.morphe.extension.youtube.innertube.ElementTexts.Element;
import app.morphe.extension.youtube.patches.VideoInformation;
import app.morphe.extension.youtube.patches.utils.FeedVideoCardsPatch;
import app.morphe.extension.youtube.patches.utils.SearchDialog;
import app.morphe.extension.youtube.settings.Settings;
import app.morphe.extension.youtube.shared.EngagementPanel;
import app.morphe.extension.youtube.shared.SectionList;

/**
 * Shows only the comments that contain the searched words.
 * <p>
 * YouTube has no search of comments, so only the comments that are loaded are searched.
 * Comments are filtered when they are loaded, so after a search the comments are reloaded,
 * as when the sort order is changed.
 * As the hidden comments do not fill the list, scrolling loads the next comments sooner.
 */
@SuppressWarnings("unused")
public final class CommentsSearchFilter extends Filter {

    private static final String SEARCH_BUTTON_TAG = "morphe_comment_search_button";

    /**
     * Start of the ids of the comments panels of videos, posts and Shorts. Newer app versions use
     * the first id for videos, and the id of the panel of a post ends with the id of the post.
     * The separate replies panel can also be opened from a comment notification.
     */
    private static final String[] COMMENTS_PANEL_ID_PREFIXES = {
            "comment-item-section",
            "engagement-panel-comments-section",
            "post-comments-",
            "shorts-comments-panel"
    };

    private static final String[] THREAD_PANEL_ID_PREFIXES = {
            "comment-replies-item-section",
            "engagement-panel-comment-replies",
            "highlighted-comment",
            "comment-highlight",
            "engagement-panel-comments-highlight",
            "engagement-panel-highlighted-comment"
    };

    private static boolean isThreadPanel(@Nullable String id) {
        return id != null && Utils.startsWithAny(id, THREAD_PANEL_ID_PREFIXES);
    }

    private static final int ID_CLOSE_BUTTON =
            ResourceUtils.getIdentifier(ResourceType.ID, "close_button");

    // Publish terms and their scope together. Litho reads them off the UI thread.
    private record Search(String text, List<String> terms, String videoId,
                          @Nullable EngagementPanel.Panel threadPanel, WeakReference<View> owner) {
        boolean searchesReplies() {
            return threadPanel != null || owner.get() != null;
        }
    }

    private static final Search EMPTY = new Search("", Collections.emptyList(), "", null,
            new WeakReference<>(null));
    private static volatile Search mainSearch = EMPTY;
    private static volatile Search threadSearch = EMPTY;
    private static volatile Search pageSearch = EMPTY;

    private static final String COMMENT_PATH = "comment.e";
    private static final String COMMENT_THREAD_PATH = "comment_thread.e";

    /**
     * Separator between the id of a comment and the id of its reply in the id of a reply.
     */
    private static final char REPLY_ID_SEPARATOR = '.';

    /**
     * Shortest text of a buffer that is taken as an id, such as the id of a comment
     * or the token that loads its replies.
     */
    private static final int MIN_ID_LENGTH = 24;
    private static final int MAX_IDS_PER_COMMENT = 40;
    private static final int MAX_IDS = 4000;

    /**
     * The decision of the last layout of each comment, by comment id. Used to hide the replies
     * of a hidden comment, and to keep the replies of a shown comment unfiltered.
     */
    private static final Map<String, CommentDecision> commentDecisions = Collections.synchronizedMap(
            Utils.createSizeRestrictedMap(MAX_IDS));

    private static final Pattern SEARCH_TERM_PATTERN = Pattern.compile("\"([^\"]*)\"|(\\S+)");

    /**
     * The last comment searched, whose replies can be laid out after it outside the comment.
     * <p>
     * Litho lays out on more than one thread, so each thread keeps its own comment.
     */
    private static final ThreadLocal<CommentDecision> lastComment = new ThreadLocal<>();

    /**
     * Comments of the ids found in their buffers. On some app versions the button that shows the replies
     * of a comment is not inside the comment, and it's found by the ids it shares with its comment,
     * as it can be laid out apart from its comment, such as when scrolling back to it.
     */
    private static final Map<String, CommentDecision> commentIds = Collections.synchronizedMap(
            Utils.createSizeRestrictedMap(MAX_IDS));

    /**
     * If a button that shows the replies of a comment was laid out outside the comments. Until then,
     * the ids of the comments are not needed, and they are found only for the comments already searched
     * when the first button is laid out, as finding them takes most of the time of a search of a comment.
     */
    private static volatile boolean repliesOutsideComments;

    private static final int MAX_SEARCHED_COMMENTS = 50;

    /**
     * Comments already searched, by the hash of their buffer. Litho lays out a comment again with a new buffer
     * of the same content, such as on the main thread when the layout made on another thread is not ready,
     * or when the comment is scrolled back to.
     */
    private static final Map<Integer, SearchedComment> searchedComments = Collections.synchronizedMap(
            Utils.createSizeRestrictedMap(MAX_SEARCHED_COMMENTS));

    private static final class SearchedComment {
        final byte[] buffer;
        final List<String> terms;
        final boolean hidden;
        /**
         * Found when they are first needed, see {@link #repliesOutsideComments}.
         */
        @Nullable
        volatile List<String> ids;
        /**
         * Decision of the last layout of the comment.
         */
        volatile CommentDecision decision;

        SearchedComment(byte[] buffer, List<String> terms, boolean hidden) {
            this.buffer = buffer;
            this.terms = terms;
            this.hidden = hidden;
        }
    }

    /**
     * Type of the entity of a comment, the field number of its payload in the mutation of the entity.
     * The entity has the text, the author and the date of the comment.
     */
    private static final int COMMENT_ENTITY_TYPE = 40;

    private static final int MAX_ENTITIES = 500;

    private static final class Entity {
        final int type;
        final byte[] payload;

        Entity(int type, byte[] payload) {
            this.type = type;
            this.payload = payload;
        }
    }

    /**
     * Entities sent while searching, by the start of their key that is an id (see {@link #findIds(byte[], int)}).
     * The element of a comment has no text of the comment, but the keys of the entities that have the texts.
     */
    private static final Map<String, Entity> entities = Collections.synchronizedMap(
            Utils.createSizeRestrictedMap(MAX_ENTITIES));

    private static final byte[] EMPTY_ELEMENT = new byte[0];

    /**
     * Marks an id found in comments that are shown and in comments that are hidden,
     * such as an id of the layout, which tells nothing of the comment.
     */
    private static final CommentDecision AMBIGUOUS_ID = new CommentDecision(Collections.emptyList(), false);

    private static final class CommentDecision {
        final List<String> terms;
        final boolean hidden;
        /**
         * If the replies of the hidden comment, which are laid out after it, are not yet hidden.
         */
        boolean hideReplies;

        CommentDecision(List<String> terms, boolean hidden) {
            this.terms = terms;
            this.hidden = hidden;
            this.hideReplies = hidden;
        }
    }

    /**
     * The button that shows the replies of a comment, which is not inside the comment on some app versions.
     */
    private final StringFilterGroup commentReplies = new StringFilterGroup(
            Settings.COMMENT_SEARCH,
            "repl"
    );

    public CommentsSearchFilter() {
        StringFilterGroup commentThread = new StringFilterGroup(
                Settings.COMMENT_SEARCH,
                COMMENT_THREAD_PATH, "|" + COMMENT_PATH, "comment.e|"
        );
        addPathCallbacks(commentThread, commentReplies);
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
        Search search = currentSearch();
        List<String> terms = search.terms;
        if (terms.isEmpty()) {
            return false;
        }

        // Replies can be standalone comments. Never filter an inner comment a second time,
        // or mistake its controls for a separate replies button.
        if (!Utils.contains(path, COMMENT_THREAD_PATH) && Utils.contains(path, COMMENT_PATH)) {
            if (!search.searchesReplies() || matchedGroup == commentReplies
                    || !COMMENT_PATH.equals(identifier)) {
                return false;
            }
        }

        CommentDecision last = lastComment.get();

        if (matchedGroup == commentReplies) {
            if (Utils.contains(path, COMMENT_THREAD_PATH)) {
                return false; // Part of a comment.
            }
            if (!repliesOutsideComments) {
                repliesOutsideComments = true;
                synchronized (searchedComments) {
                    for (SearchedComment searched : searchedComments.values()) {
                        CommentDecision decision = searched.decision;
                        if (decision != null) {
                            rememberIds(searched, decision);
                        }
                    }
                }
            }
            return isRepliesHidden(path, buffer, search, last);
        }

        // Only the outermost component of the comment, the component right inside the thread such as
        // 'comment_thread.e|ContainerType|', holds the whole comment, such as its author and its text,
        // and it shows or hides the comment as a whole. The inner components are never hidden: Litho also
        // lays them out apart from their comment, such as the like button when its count changes or the
        // button that shows the replies, and their buffer holds only their own part of the comment.
        // As all comments are laid out from the same components, their paths do not tell which comment
        // an inner component is of, but the inner components of a hidden comment are never shown anyway.
        String commentPath = path.toString();
        final int identifierStart = commentPath.lastIndexOf('|', commentPath.length() - 2)
                - identifier.length();
        if (identifierStart < 0 || !commentPath.startsWith(identifier, identifierStart)
                || (identifierStart > 0 && commentPath.charAt(identifierStart - 1) != '|')) {
            return false;
        }

        if (buffer.length == 0) {
            return false; // Nothing to search.
        }

        String commentId = getCommentId(buffer);
        if (commentId != null) {
            final int separator = commentId.indexOf(REPLY_ID_SEPARATOR);
            if (separator >= 0 && !search.searchesReplies()) {
                // In the main list, replies are not searched. The replies of a shown comment stay shown,
                // and the replies of a hidden comment are hidden with it.
                CommentDecision parent = findDecision(commentDecisions,
                        commentId.substring(0, separator), terms);
                return parent != null && parent.hidden;
            }
        }

        final int contentHash = Arrays.hashCode(buffer);
        SearchedComment searched = searchedComments.get(contentHash);
        if (searched == null || searched.terms != terms || !Arrays.equals(searched.buffer, buffer)) {
            // The buffer is not text, but the text of the comment is in it as UTF-8.
            String text = foldCase(new String(buffer, StandardCharsets.UTF_8));
            searched = new SearchedComment(buffer, terms, !containsAllTerms(text, terms));
            searchedComments.put(contentHash, searched);
        }
        final boolean hidden = searched.hidden;
        CommentDecision decision = new CommentDecision(terms, hidden);
        lastComment.set(decision);
        searched.decision = decision;
        if (commentId != null) {
            commentDecisions.put(commentId, decision);
        }
        if (repliesOutsideComments) {
            rememberIds(searched, decision);
        }
        if (hidden) {
            // The comment is not the root of its element, so its list item would stay in the list with
            // no height, and scrolling would lay out and bind many empty items for each comment shown.
            // The list is loaded again when the search changes, which brings the removed comments back.
            LithoFilterPatch.removeFilteredElementListItem(contextInterface);
        }
        Logger.printDebug(() -> (hidden ? "Hiding comment: " : "Showing comment: ") + commentPath);
        return hidden;
    }

    private static boolean isRepliesHidden(CharSequence path, byte[] buffer,
                                           Search search, @Nullable CommentDecision last) {
        List<String> terms = search.terms;
        // The model of a reply button or of a reply holds the id of the comment whose replies they are.
        // Looking it up directly avoids matching unrelated shared ids, and works even when the search
        // reloaded the comments without laying out their components again.
        String repliedCommentId = getRepliedCommentId(buffer, search.searchesReplies());
        CommentDecision comment;
        if (repliedCommentId != null) {
            comment = findDecision(commentDecisions, repliedCommentId, terms);
            if (comment == null) {
                // The decision of the comment is not known. Showing the replies of a shown comment
                // is better than hiding them with a stale decision or an unrelated shared id.
                return false;
            }
        } else {
            comment = findCommentOfReplies(buffer, terms);
        }
        if (comment == null) {
            // No id is shared with a comment, so the replies are of the comment laid out before them.
            if (last == null || last.terms != terms || !last.hideReplies) {
                return false;
            }
            comment = last;
        } else if (!comment.hidden) {
            return false;
        }

        comment.hideReplies = false;
        String repliesPath = path.toString();
        Logger.printDebug(() -> "Hiding replies of hidden comment: " + repliesPath);
        return true;
    }

    /**
     * @return The comment whose comment id is in the replies, else the comment that shares an id with the replies,
     *         preferring a shown comment so the replies of a shown comment are never hidden, or null if none is found.
     */
    @Nullable
    private static CommentDecision findCommentOfReplies(byte[] buffer, List<String> terms) {
        CommentDecision hiddenComment = null;
        for (String id : findIds(buffer, MAX_IDS_PER_COMMENT)) {
            CommentDecision decision = findDecision(commentDecisions, id, terms);
            if (decision != null) {
                return decision;
            }
            decision = findDecision(commentIds, id, terms);
            if (decision == null || decision == AMBIGUOUS_ID) {
                continue;
            }
            if (!decision.hidden) {
                return decision;
            }
            hiddenComment = decision;
        }
        return hiddenComment;
    }

    /**
     * @return The decision of the id for the current search, or null if none.
     *         The terms are compared by identity, as each search has its own list,
     *         so a decision of a previous search is never used.
     */
    @Nullable
    private static CommentDecision findDecision(Map<String, CommentDecision> decisions,
                                                String id, List<String> terms) {
        CommentDecision decision = decisions.get(id);
        return decision == null || decision.terms != terms ? null : decision;
    }

    private static void rememberIds(SearchedComment searched, CommentDecision decision) {
        List<String> ids = searched.ids;
        if (ids == null) {
            ids = findIds(searched.buffer, MAX_IDS_PER_COMMENT);
            searched.ids = ids;
        }
        synchronized (commentIds) {
            for (String id : ids) {
                CommentDecision existing = commentIds.get(id);
                if (existing == AMBIGUOUS_ID) {
                    continue; // Stays ambiguous until the search changes.
                }
                if (existing == null || existing.terms != decision.terms
                        // The same comment, such as when scrolled back to, or a comment of the same result.
                        || existing.hidden == decision.hidden) {
                    commentIds.put(id, decision);
                } else {
                    commentIds.put(id, AMBIGUOUS_ID);
                }
            }
        }
    }

    private static void rememberShownComment(String commentId, List<String> terms) {
        CommentDecision existing = commentDecisions.get(commentId);
        if (existing != null && existing.terms == terms && !existing.hidden) {
            return;
        }
        commentDecisions.put(commentId, new CommentDecision(terms, false));
    }

    /**
     * @return Texts of the buffer that look like ids, such as the id of the comment.
     */
    private static List<String> findIds(byte[] buffer, int maxIds) {
        List<String> ids = new ArrayList<>();
        int start = -1;
        for (int i = 0, length = buffer.length; i <= length; i++) {
            if (i < length && BaseVideoInformation.isIdCharacter(buffer[i])) {
                if (start < 0) start = i;
                continue;
            }
            if (start >= 0) {
                if (i - start >= MIN_ID_LENGTH) {
                    ids.add(new String(buffer, start, i - start, StandardCharsets.US_ASCII));
                    if (ids.size() >= maxIds) break;
                }
                start = -1;
            }
        }
        return ids;
    }

    private static boolean containsAllTerms(String text, List<String> terms) {
        for (String term : terms) {
            if (!text.contains(term)) {
                return false;
            }
        }
        return true;
    }

    /**
     * Ignores the case, and the dotted and dotless i of Turkish, whatever the language of the device.
     * Otherwise, with a Turkish device "IPHONE" is not found when searching "iphone".
     */
    private static String foldCase(String text) {
        return text.toLowerCase(Locale.ROOT)
                .replace("̇", "") // Combining dot above, left by lowercasing the dotted capital I.
                .replace('ı', 'i'); // Dotless small i.
    }

    /**
     * @return Words and quoted phrases of the search, all of which a comment must contain.
     */
    private static List<String> parseSearch(String text) {
        List<String> terms = new ArrayList<>();
        Matcher matcher = SEARCH_TERM_PATTERN.matcher(foldCase(text));
        while (matcher.find()) {
            String phrase = matcher.group(1);
            String term = phrase != null
                    ? phrase.trim().replaceAll("\\s+", " ")
                    // An unclosed quote is ignored.
                    : Objects.requireNonNull(matcher.group(2)).replace("\"", "");
            if (!term.isEmpty()) {
                terms.add(term);
            }
        }
        return terms;
    }

    private static Search currentSearch() {
        Search page = pageSearch;
        Search main = mainSearch;
        Search thread = threadSearch;
        if (page == EMPTY && main == EMPTY && thread == EMPTY) return EMPTY;
        if (!Settings.COMMENT_SEARCH.get()) return EMPTY;

        EngagementPanel.Panel panel = EngagementPanel.getLastOpenedPanel();
        if (panel == null) {
            // A video search stays saved for reopening its comments, but must not
            // filter other surfaces while its panel is closed.
            return page.owner.get() != null ? page : EMPTY;
        }
        if (isThreadPanel(panel.id())) {
            return panel == thread.threadPanel && thread.owner.get() != null
                    && thread.videoId.equals(VideoInformation.getVideoId()) ? thread : EMPTY;
        }
        if (!Utils.startsWithAny(panel.id(), COMMENTS_PANEL_ID_PREFIXES)) return EMPTY;
        return main != EMPTY && main.videoId.equals(VideoInformation.getVideoId()) ? main : EMPTY;
    }

    private static Search searchForButton(View button) {
        if (PAGE_BUTTON_TAG.equals(button.getTag())) {
            Search page = pageSearch;
            return page.owner.get() == button ? page : EMPTY;
        }
        Search search = currentSearch();
        return search == mainSearch || search.owner.get() == button ? search : EMPTY;
    }

    private static void setSearch(String text, View source) {
        text = text.trim();
        List<String> terms = Collections.unmodifiableList(parseSearch(text));
        EngagementPanel.Panel panel = EngagementPanel.getLastOpenedPanel();
        String video = VideoInformation.getVideoId();
        if (PAGE_BUTTON_TAG.equals(source.getTag())) {
            pageSearch = new Search(text, terms, video, null, new WeakReference<>(source));
        } else if (panel != null && isThreadPanel(panel.id())) {
            threadSearch = terms.isEmpty() ? EMPTY
                    : new Search(text, terms, video, panel, new WeakReference<>(source));
        } else if (panel != null && Utils.startsWithAny(panel.id(), COMMENTS_PANEL_ID_PREFIXES)) {
            mainSearch = terms.isEmpty() ? EMPTY
                    : new Search(text, terms, video, null, EMPTY.owner);
        } else {
            return;
        }
        commentIds.clear();
        commentDecisions.clear();
        searchedComments.clear();
        entities.clear();
        Logger.printDebug(() -> "Comment search terms: " + terms.size());
    }

    /**
     * @return The id of the comment of the element, or null if the element has no comment.
     */
    @Nullable
    private static String getCommentId(byte[] buffer) {
        try {
            var model = KeywordContentFilter.findModel(Element.parseFrom(buffer));
            if (model != null && model.hasCommentModel()) {
                String commentId = model.getCommentModel().getData().getProperties().getCommentId();
                return commentId.isEmpty() ? null : commentId;
            }
        } catch (Exception ex) {
            Logger.printException(() -> "getCommentId failure", ex);
        }
        return null;
    }

    /**
     * @return The id of the comment whose replies are the element, or are shown by its button,
     *         or null if the element is not a reply and does not show replies.
     */
    @Nullable
    private static String getRepliedCommentId(byte[] buffer, boolean searchReplies) {
        try {
            var model = KeywordContentFilter.findModel(Element.parseFrom(buffer));
            if (model == null) {
                return null;
            }
            if (model.hasCommentModel()) {
                String commentId = model.getCommentModel().getData().getProperties().getCommentId();
                final int separator = commentId.indexOf(REPLY_ID_SEPARATOR);
                if (separator >= 0) {
                    return searchReplies ? commentId : commentId.substring(0, separator);
                }
            }
            var viewModel = model.getYoutubeModel().getViewModel();
            if (viewModel.hasViewRepliesButtonViewModel()) {
                String commentId = viewModel.getViewRepliesButtonViewModel().getCommentId();
                if (!commentId.isEmpty()) {
                    // The button of a reply can hold the id of the reply.
                    final int separator = commentId.indexOf(REPLY_ID_SEPARATOR);
                    return searchReplies || separator < 0 ? commentId : commentId.substring(0, separator);
                }
            }
        } catch (Exception ex) {
            Logger.printException(() -> "getRepliedCommentId failure", ex);
        }
        return null;
    }

    /**
     * Injection point.
     * Called for each entity sent by the server, before the elements that refer to it.
     *
     * @param entityType Field number of the payload in its mutation, the type of the entity.
     */
    public static byte[] onEntityLoaded(int entityType, byte[] payload) {
        if (currentSearch().terms.isEmpty()) {
            return payload;
        }

        try {
            CodedInputStream input = CodedInputStream.newInstance(payload);
            // The key of the entity is the first field of its payload.
            final int tag = input.readTag();
            if (WireFormat.getTagFieldNumber(tag) == 1
                    && WireFormat.getTagWireType(tag) == WireFormat.WIRETYPE_LENGTH_DELIMITED) {
                List<String> keyIds = findIds(input.readByteArray(), 1);
                if (!keyIds.isEmpty()) {
                    entities.put(keyIds.get(0), new Entity(entityType, payload));
                }
            }
        } catch (Exception ex) {
            Logger.printException(() -> "onEntityLoaded failure", ex);
        }

        return payload;
    }

    /**
     * Injection point.
     * Called on the main thread for each element that is loaded, before it's laid out.
     * <p>
     * The filter hides a comment only when Litho lays it out. While searching, most comments of each page are hidden,
     * so a page fills little of the list and all its comments are laid out at once on the main thread, which makes
     * scrolling lag. A comment that does not contain the searched words is removed here instead, before it's laid out.
     * The comment is searched in its element and in the entities its element refers to, which the server sends before
     * the elements. Those have every text of the comment that the filter searches, except the names of the templates
     * that lay out the comment and the labels of its buttons, which are not words of the comment.
     */
    public static byte[] onElementLoaded(byte[] bytes) {
        Search search = currentSearch();
        List<String> terms = search.terms;
        if (terms.isEmpty()) {
            return bytes;
        }

        try {
            // The identifier of the element is the first template in the element,
            // as other elements can have a comment thread inside them.
            String elementText = FeedVideoCardsPatch.getElementText(bytes);
            final int templateEnd = FeedVideoCardsPatch.indexOfTemplateExtension(elementText, 0) + ".e".length();
            if (!elementText.startsWith(COMMENT_THREAD_PATH, templateEnd - COMMENT_THREAD_PATH.length())) {
                return bytes;
            }

            String commentId = getCommentId(bytes);
            final int replySeparator = commentId == null ? -1 : commentId.indexOf(REPLY_ID_SEPARATOR);
            if (replySeparator >= 0 && !search.searchesReplies()) {
                // In the main list, replies are not searched. Only the replies of a hidden comment are hidden.
                CommentDecision parent = findDecision(commentDecisions,
                        commentId.substring(0, replySeparator), terms);
                return parent != null && parent.hidden ? EMPTY_ELEMENT : bytes;
            }

            byte[] commentEntity = null;
            StringBuilder text = new StringBuilder(new String(bytes, StandardCharsets.UTF_8));
            for (String id : new LinkedHashSet<>(findIds(bytes, Integer.MAX_VALUE))) {
                Entity entity = entities.get(id);
                if (entity != null) {
                    if (entity.type == COMMENT_ENTITY_TYPE) {
                        commentEntity = entity.payload;
                    }
                    text.append('\n').append(new String(entity.payload, StandardCharsets.UTF_8));
                }
            }
            if (commentId == null && commentEntity != null) {
                // The element has no comment model, but the entity of the comment has its id,
                // which the replies button of the comment holds.
                String entityCommentId = CommentData.parseFrom(commentEntity).getProperties().getCommentId();
                if (!entityCommentId.isEmpty()) {
                    commentId = entityCommentId;
                }
            }
            final boolean matchesTerms = containsAllTerms(foldCase(text.toString()), terms);
            if (commentEntity == null) {
                if (matchesTerms && commentId != null) {
                    rememberShownComment(commentId, terms);
                }
                return bytes; // The filter searches the comment when it's laid out.
            }
            if (matchesTerms) {
                // Remember that the comment is shown, so its replies and replies button are not
                // mistaken for the replies of a hidden comment when they are laid out separately.
                if (commentId != null) {
                    rememberShownComment(commentId, terms);
                }
                return bytes;
            }

            // The replies of the comment can be laid out outside the comment on some app versions,
            // and are hidden by the ids they share with the comment.
            SearchedComment searched = new SearchedComment(commentEntity, terms, true);
            CommentDecision decision = new CommentDecision(terms, true);
            if (commentId != null) {
                commentDecisions.put(commentId, decision);
            }
            searched.decision = decision;
            searchedComments.put(Arrays.hashCode(commentEntity), searched);
            if (repliesOutsideComments) {
                rememberIds(searched, decision);
            }
            Logger.printDebug(() -> "Removing comment before it's laid out");
            return EMPTY_ELEMENT;
        } catch (Exception ex) {
            Logger.printException(() -> "onElementLoaded failure", ex);
        }

        return bytes;
    }

    /**
     * Injection point.
     * Called on the main thread when the header of an engagement panel is set up.
     * Panels reuse their header, so the search button is shown or hidden for every panel,
     * also for the panels with no subheader, such as the comments of Shorts and the description.
     *
     * @param panel The layout of the panel, which holds its header.
     */
    public static void onPanelHeaderSetUp(View panel) {
        if (panel == null || !Settings.COMMENT_SEARCH.get() || ID_CLOSE_BUTTON == 0) {
            return;
        }

        // The panel is opened after its header is set up.
        panel.post(() -> {
            try {
                updateSearchButton(panel);
            } catch (Exception ex) {
                Logger.printException(() -> "updateSearchButton failure", ex);
            }
        });
    }

    private static void updateSearchButton(View panel) {
        View closeButton = panel.findViewById(ID_CLOSE_BUTTON);
        if (closeButton == null || !(closeButton.getParent() instanceof ViewGroup header)) {
            Logger.printDebug(() -> "Panel close button not found");
            return;
        }

        View searchButton = header.findViewWithTag(SEARCH_BUTTON_TAG);
        if (searchButton == null) {
            searchButton = createSearchButton(header, closeButton);
            if (searchButton == null) {
                return;
            }
        }

        EngagementPanel.Panel panelOccurrence = EngagementPanel.getLastOpenedPanel();
        String panelId = panelOccurrence == null ? null : panelOccurrence.id();
        Search thread = threadSearch;
        if (thread != EMPTY && (thread.owner.get() == searchButton
                ? thread.threadPanel != panelOccurrence : isThreadPanel(panelId))) {
            threadSearch = EMPTY;
        }
        final boolean isCommentsPanel = panelId != null
                && (Utils.startsWithAny(panelId, COMMENTS_PANEL_ID_PREFIXES) || isThreadPanel(panelId));
        searchButton.setVisibility(isCommentsPanel ? View.VISIBLE : View.GONE);
        if (isCommentsPanel) {
            updateSearchButtonIcon(searchButton);
        }
    }

    @Nullable
    private static View createSearchButton(ViewGroup header, View closeButton) {
        Context context = header.getContext();
        Drawable icon = ResourceUtils.getDrawable("morphe_comment_search_button");
        if (icon == null) {
            Logger.printException(() -> "Comment search drawable not found");
            return null;
        }

        ViewGroup.LayoutParams params;
        if (header instanceof LinearLayout) {
            LinearLayout.LayoutParams linearParams = new LinearLayout.LayoutParams(Dim.dp48, Dim.dp48);
            linearParams.gravity = Gravity.CENTER_VERTICAL;
            params = linearParams;
        } else if (header instanceof RelativeLayout && closeButton.getId() != View.NO_ID) {
            RelativeLayout.LayoutParams relativeParams = new RelativeLayout.LayoutParams(Dim.dp48, Dim.dp48);
            relativeParams.addRule(RelativeLayout.START_OF, closeButton.getId());
            relativeParams.addRule(RelativeLayout.CENTER_VERTICAL);
            params = relativeParams;
        } else {
            Logger.printDebug(() -> "Unsupported panel header layout: " + header.getClass().getName());
            return null;
        }

        FrameLayout button = makeButton(context, icon);
        header.addView(button, Math.max(header.indexOfChild(closeButton), 0), params);
        return button;
    }

    // A comment notification can also open a full browse page without a panel header.
    private static final String PAGE_BUTTON_TAG = "morphe_comment_page_search";
    private static WeakReference<View> pageList = new WeakReference<>(null);

    private static final View.OnAttachStateChangeListener SEARCH_LIFECYCLE =
            new View.OnAttachStateChangeListener() {
                @Override
                public void onViewAttachedToWindow(View view) {
                    if (PAGE_BUTTON_TAG.equals(view.getTag())) {
                        // An unfiltered page must also mask the video query behind it.
                        pageSearch = new Search("", Collections.emptyList(), "", null, new WeakReference<>(view));
                        updateSearchButtonIcon(view);
                    }
                }

                @Override
                public void onViewDetachedFromWindow(View view) {
                    if (pageSearch.owner.get() == view) pageSearch = EMPTY;
                    if (threadSearch.owner.get() == view) threadSearch = EMPTY;
                }
            };

    public static void onSectionListCreated(View list) {
        if (!Settings.COMMENT_SEARCH.get()) return;
        list.post(() -> {
            PageBinding binding = new PageBinding();
            list.addOnAttachStateChangeListener(binding);
            if (list.isAttachedToWindow()) binding.onViewAttachedToWindow(list);
        });
    }

    /**
     * Older notification pages share the activity toolbar outside the browse fragment.
     * Bind it to the actual section list, and observe the title even when the toolbar
     * retains the same size as the previous page.
     */
    private static final class PageBinding implements View.OnAttachStateChangeListener,
            ViewTreeObserver.OnGlobalLayoutListener {
        private View list;
        private ViewGroup toolbar;
        private ViewTreeObserver observer;

        @Override
        public void onViewAttachedToWindow(View view) {
            if (observer != null) return;
            list = view;
            observer = view.getViewTreeObserver();
            observer.addOnGlobalLayoutListener(this);
        }

        @Override
        public void onViewDetachedFromWindow(View view) {
            if (observer != null && observer.isAlive()) {
                observer.removeOnGlobalLayoutListener(this);
            }
            removeButton();
            observer = null;
            toolbar = null;
            list = null;
        }

        private void removeButton() {
            if (toolbar == null || pageList.get() != list) return;
            View button = toolbar.findViewWithTag(PAGE_BUTTON_TAG);
            if (button != null) toolbar.removeView(button);
            pageList = new WeakReference<>(null);
        }

        @Override
        public void onGlobalLayout() {
            try {
                if (list == null || !list.isShown() || !Settings.COMMENT_SEARCH.get()) {
                    removeButton();
                    return;
                }
                if (toolbar == null || !toolbar.isAttachedToWindow()) {
                    removeButton();
                    toolbar = findPageToolbar(list);
                }
                if (toolbar == null) return;
                if (!hasCommentsTitle(toolbar)) {
                    removeButton();
                    return;
                }
                View owner = pageList.get();
                if (owner != null && owner != list && owner.isAttachedToWindow() && owner.isShown()) return;
                View button = toolbar.findViewWithTag(PAGE_BUTTON_TAG);
                if (button != null && owner == list) return;
                if (button != null) toolbar.removeView(button);
                Drawable icon = ResourceUtils.getDrawable("morphe_comment_search_button");
                if (icon == null) return;
                FrameLayout search = makeButton(toolbar.getContext(), icon);
                search.setTag(PAGE_BUTTON_TAG);
                pageList = new WeakReference<>(list);
                toolbar.addView(search, Dim.dp48, Dim.dp48);
                updateSearchButtonIcon(search);
            } catch (Exception ex) {
                Logger.printException(() -> "Comment page button failure", ex);
            }
        }
    }

    @Nullable
    private static ViewGroup findPageToolbar(View list) {
        int browseId = ResourceUtils.getIdentifier(ResourceType.ID, "browse_fragment_layout_coordinator_layout");
        int paneId = ResourceUtils.getIdentifier(ResourceType.ID, "pane_fragment_container");
        boolean inBrowsePage = false;
        for (ViewParent parent = list.getParent(); parent instanceof View page; parent = page.getParent()) {
            int id = page.getId();
            if ((browseId != 0 && id == browseId) || (paneId != 0 && id == paneId)) inBrowsePage = true;
            if (!inBrowsePage) continue;
            ViewGroup toolbar = Utils.getChildViewByResourceName(page, "toolbar");
            if (toolbar != null) return toolbar;
        }
        return null;
    }

    private static boolean hasCommentsTitle(View view) {
        if (view.getVisibility() != View.VISIBLE) return false;
        if (view instanceof android.widget.TextView title) {
            return str("morphe_comments_screen_title").contentEquals(title.getText());
        }
        if (view instanceof ViewGroup group) {
            for (int i = 0; i < group.getChildCount(); i++) {
                if (hasCommentsTitle(group.getChildAt(i))) return true;
            }
        }
        return false;
    }

    private static boolean reloadComments(View button) {
        return PAGE_BUTTON_TAG.equals(button.getTag())
                ? SectionList.refreshList(pageList.get())
                : SectionList.reloadClosest(button);
    }

    private static FrameLayout makeButton(Context context, Drawable icon) {
        FrameLayout button = new FrameLayout(context);
        button.setTag(SEARCH_BUTTON_TAG);
        button.addOnAttachStateChangeListener(SEARCH_LIFECYCLE);
        button.setContentDescription(str("morphe_comment_search_title"));
        button.setClickable(true);
        button.setFocusable(true);

        ImageView iconView = new ImageView(context);
        iconView.setImageDrawable(icon.mutate());
        iconView.setScaleType(ImageView.ScaleType.FIT_CENTER);
        button.addView(iconView, new FrameLayout.LayoutParams(Dim.dp24, Dim.dp24, Gravity.CENTER));
        button.setOnClickListener(view -> showSearchDialog(view.getContext(), view));

        return button;
    }

    /**
     * The icon is filled while searching, so it's clear why comments are missing.
     */
    private static void updateSearchButtonIcon(View searchButton) {
        if (searchButton instanceof ViewGroup group && group.getChildAt(0) instanceof ImageView iconView) {
            Drawable icon = iconView.getDrawable();
            if (icon != null) {
                icon.setTint(ThemeUtils.getAppForegroundColor());
                iconView.setImageLevel(searchForButton(searchButton).terms.isEmpty() ? 0 : 1);
            }
        }
    }

    @Nullable
    private static CommentSearchTarget dialogTarget(View button) {
        if (!button.isAttachedToWindow() || !button.isShown() || !Settings.COMMENT_SEARCH.get()) {
            return null;
        }
        if (PAGE_BUTTON_TAG.equals(button.getTag())) {
            Search page = pageSearch;
            return page.owner.get() == button && EngagementPanel.getLastOpenedPanel() == null
                    ? new CommentSearchTarget(page, null) : null;
        }
        EngagementPanel.Panel panel = EngagementPanel.getLastOpenedPanel();
        if (panel == null || (!isThreadPanel(panel.id())
                && !Utils.startsWithAny(panel.id(), COMMENTS_PANEL_ID_PREFIXES))) {
            return null;
        }
        return new CommentSearchTarget(panel, VideoInformation.getVideoId());
    }

    private static void showSearchDialog(Context context, View searchButton) {
        CommentSearchTarget target = dialogTarget(searchButton);
        if (target == null) return;
        SearchDialog.show(
                context,
                str("morphe_comment_search_title"),
                str("morphe_comment_search_hint"),
                searchForButton(searchButton).text,
                newText -> {
                    if (!target.matches(dialogTarget(searchButton))) return;
                    setSearch(newText, searchButton);
                    updateSearchButtonIcon(searchButton);
                    if (!reloadComments(searchButton)) {
                        // Such as only quotes, which are not a search.
                        Utils.showSnackbarLong(str(searchForButton(searchButton).terms.isEmpty()
                                ? "morphe_comment_search_cleared"
                                : "morphe_comment_search_applied"));
                    }
                },
                str("morphe_settings_clear"),
                () -> {
                    if (!target.matches(dialogTarget(searchButton))) return;
                    setSearch("", searchButton);
                    updateSearchButtonIcon(searchButton);
                    if (!reloadComments(searchButton)) {
                        Utils.showSnackbarLong(str("morphe_comment_search_cleared"));
                    }
                }
        );
    }
}
