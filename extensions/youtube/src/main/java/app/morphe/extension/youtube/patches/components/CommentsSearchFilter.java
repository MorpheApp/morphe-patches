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
import android.view.Menu;
import android.view.MenuItem;
import android.view.View;
import android.view.ViewGroup;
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
import java.util.Set;
import java.util.WeakHashMap;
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
import app.morphe.extension.youtube.shared.ActionBarMenu;
import app.morphe.extension.youtube.shared.EngagementPanel;
import app.morphe.extension.youtube.shared.NavigationBar;
import app.morphe.extension.youtube.shared.PlayerType;
import app.morphe.extension.youtube.shared.SectionList;
import app.morphe.extension.youtube.shared.ShortsPlayerState;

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
     * Start of the id of the comments panel of a post, which ends with the id of the post.
     */
    private static final String POST_COMMENTS_PANEL_ID_PREFIX = "post-comments-";

    /**
     * Start of the ids of the comments panels of videos, posts and Shorts. Newer app versions use
     * the first id for videos.
     */
    private static final String[] COMMENTS_PANEL_ID_PREFIXES = {
            "comment-item-section",
            "engagement-panel-comments-section",
            POST_COMMENTS_PANEL_ID_PREFIX,
            "shorts-comments-panel"
    };

    /**
     * Start of the ids of the panels with the replies of a comment, such as 'FEcomment_watch_replies_panel',
     * and of the browse ids of the pages with comments. A comment notification or a link to a comment opens
     * 'FEcomment_stream', and the replies open there in 'FEcomment_notifications_inbox_replies_page'.
     */
    private static final String COMMENTS_BROWSE_ID_PREFIX = "FEcomment";

    private static final int ID_CLOSE_BUTTON =
            ResourceUtils.getIdentifier(ResourceType.ID, "close_button");

    /**
     * @param terms      Words and phrases of the search, all of which a comment must contain, or empty if not searching.
     * @param commentsId The id of the video or of the panel of the post whose comments are searched,
     *                   or null for the comments of a page of their own.
     */
    private record Search(String text, List<String> terms, @Nullable String commentsId) {
        /**
         * The replies in the comments of a video or a post are shown or hidden with their comment.
         */
        boolean searchesReplies() {
            return commentsId == null;
        }
    }

    private static final Search NO_SEARCH = new Search("", Collections.emptyList(), "");

    /**
     * Search of the comments of a video or a post. It applies only to the video or the post it was made for,
     * and is kept while the replies of a comment or a page with comments is shown.
     */
    private static volatile Search videoSearch = NO_SEARCH;

    /**
     * Searches of the panels with replies and of the pages with comments, which are searched on their own.
     */
    private static final Map<Object, Search> pageSearches = Collections.synchronizedMap(new WeakHashMap<>());

    /**
     * The page with comments that is shown, below the player if a video is open.
     */
    private static volatile WeakReference<NavigationBar.BrowsePage> commentsPageRef = new WeakReference<>(null);

    /**
     * All pages with comments, also those that the user can go back to.
     */
    private static final Set<NavigationBar.BrowsePage> commentsPages =
            Collections.newSetFromMap(Collections.synchronizedMap(new WeakHashMap<>()));

    private static final int MENU_SEARCH_ID = ResourceUtils.getIdIdentifier("menu_search");

    /**
     * Comment search item of the action bar menu, which is shown only on a page with comments.
     */
    private static final int MENU_COMMENT_SEARCH_ID = View.generateViewId();
    private static WeakReference<MenuItem> menuItemRef = new WeakReference<>(null);

    private static final String COMMENT_THREAD_PATH = "comment_thread.e";
    /**
     * A reply in a panel or a page with the replies of a comment.
     */
    private static final String REPLY_PATH = "comment_cell.e";
    /**
     * The button that shows the replies of a comment, which is an element of its own on some app versions.
     */
    private static final String REPLIES_BUTTON_PATH = "view_replies_button_cell.e";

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
     * An entity that is sent again, such as for the same comment on another page, is kept as long as a new one.
     */
    private static final Map<String, Entity> entities = Collections.synchronizedMap(
            Utils.createSizeRestrictedMap(MAX_ENTITIES, true));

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
                COMMENT_THREAD_PATH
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
        Search search = getSearch();
        List<String> terms = search.terms;
        if (terms.isEmpty() || search.searchesReplies() || hasOtherComments()) {
            return false; // Hidden only when loaded.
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
            return isRepliesHidden(path, buffer, terms, last);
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
        CommentDecision replyDecision = getReplyDecision(commentId, search);
        if (replyDecision != null) {
            return replyDecision.hidden;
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
                                           List<String> terms, @Nullable CommentDecision last) {
        // The model of a reply button or of a reply holds the id of the comment whose replies they are.
        // Looking it up directly avoids matching unrelated shared ids, and works even when the search
        // reloaded the comments without laying out their components again.
        String repliedCommentId = getRepliedCommentId(buffer);
        CommentDecision comment;
        if (repliedCommentId != null) {
            comment = findCommentDecision(repliedCommentId, terms);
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

    /**
     * @return The decision of the comment. A reply that was not searched is shown or hidden with its comment.
     */
    @Nullable
    private static CommentDecision findCommentDecision(String commentId, List<String> terms) {
        CommentDecision decision = findDecision(commentDecisions, commentId, terms);
        return decision == null ? findParentDecision(commentId, terms) : decision;
    }

    /**
     * @return The decision of the comment the reply is of, or null if none or if the comment is not a reply.
     */
    @Nullable
    private static CommentDecision findParentDecision(String commentId, List<String> terms) {
        final int separator = commentId.indexOf(REPLY_ID_SEPARATOR);
        return separator < 0 ? null : findDecision(commentDecisions, commentId.substring(0, separator), terms);
    }

    /**
     * The replies of a shown comment stay shown. The other replies are searched if they are on a page of their own,
     * and are hidden with their comment in the comments of a video.
     *
     * @return The decision of a reply that is not searched, or null if the comment is searched.
     */
    @Nullable
    private static CommentDecision getReplyDecision(@Nullable String commentId, Search search) {
        if (commentId == null || commentId.indexOf(REPLY_ID_SEPARATOR) < 0) {
            return null;
        }
        CommentDecision parent = findParentDecision(commentId, search.terms);
        if (search.searchesReplies()) {
            return parent == null || parent.hidden ? null : parent;
        }
        return parent == null ? new CommentDecision(search.terms, false) : parent;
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

    /**
     * @return What the shown comments are of: the panel with replies or the page with comments, which are searched
     *         on their own, or else the id of the panel of the post or the id of the video.
     */
    private static Object getShownComments() {
        NavigationBar.BrowsePage page = commentsPageRef.get();
        if (page != null && !PlayerType.getCurrent().isMaximizedOrFullscreen() && !ShortsPlayerState.isOpen()) {
            return page;
        }

        EngagementPanel.Panel panel = EngagementPanel.getLastOpenedPanel();
        if (panel != null) {
            if (panel.id().startsWith(COMMENTS_BROWSE_ID_PREFIX)) {
                return panel;
            }
            if (panel.id().startsWith(POST_COMMENTS_PANEL_ID_PREFIX)) {
                return panel.id();
            }
        }
        return VideoInformation.getVideoId();
    }

    /**
     * Lists that are not shown are laid out again too, such as the comments of a minimized player or of the previous
     * page when the keyboard is closed, and which list an element is in is not known then. So if more than one list
     * with comments is open, comments are hidden only when they are loaded, which is done by the shown list.
     */
    private static boolean hasOtherComments() {
        return !commentsPages.isEmpty() || EngagementPanel.count(panel -> isCommentsPanel(panel.id())) > 1;
    }

    private static boolean isCommentsPanel(@Nullable String panelId) {
        return Utils.startsWithAny(panelId, COMMENTS_PANEL_ID_PREFIXES)
                || Utils.startsWithAny(panelId, COMMENTS_BROWSE_ID_PREFIX);
    }

    /**
     * @return The search of the shown comments.
     */
    private static Search getSearch() {
        Search search = videoSearch;
        if ((search == NO_SEARCH && pageSearches.isEmpty()) || !Settings.COMMENT_SEARCH.get()) {
            return NO_SEARCH;
        }

        Object comments = getShownComments();
        Search pageSearch = pageSearches.get(comments);
        if (pageSearch != null) {
            return pageSearch;
        }
        return comments.equals(search.commentsId) ? search : NO_SEARCH;
    }

    private static void setSearch(Object comments, String text) {
        text = text.trim();
        List<String> terms = Collections.unmodifiableList(parseSearch(text));

        if (comments instanceof String commentsId) {
            videoSearch = terms.isEmpty() ? NO_SEARCH : new Search(text, terms, commentsId);
            commentIds.clear();
            commentDecisions.clear();
            searchedComments.clear();
            entities.clear();
        } else if (terms.isEmpty()) {
            pageSearches.remove(comments);
        } else {
            // The decisions of the video search are kept, as its comments are shown again after this page.
            pageSearches.put(comments, new Search(text, terms, null));
        }
        Logger.printDebug(() -> "Comments search: " + terms);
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
     * @return The id of the reply, or the id of the comment or of the reply whose replies are shown by the button,
     *         or null if the element is not a reply and does not show replies.
     */
    @Nullable
    private static String getRepliedCommentId(byte[] buffer) {
        try {
            var model = KeywordContentFilter.findModel(Element.parseFrom(buffer));
            if (model == null) {
                return null;
            }
            if (model.hasCommentModel()) {
                String commentId = model.getCommentModel().getData().getProperties().getCommentId();
                if (commentId.indexOf(REPLY_ID_SEPARATOR) >= 0) {
                    return commentId;
                }
            }
            var viewModel = model.getYoutubeModel().getViewModel();
            if (viewModel.hasViewRepliesButtonViewModel()) {
                String commentId = viewModel.getViewRepliesButtonViewModel().getCommentId();
                if (!commentId.isEmpty()) {
                    return commentId;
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
        if (getSearch().terms.isEmpty()) {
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
     * @param id Id found in an element.
     */
    @Nullable
    private static Entity findEntity(String id) {
        Entity entity = entities.get(id);
        // The byte before a key is its length, which is also a character of the id if the key is long,
        // such as the key of a reply.
        return entity == null ? entities.get(id.substring(1)) : entity;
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
        Search search = getSearch();
        List<String> terms = search.terms;
        if (terms.isEmpty()) {
            return bytes;
        }

        try {
            // The identifier of the element is the first template in the element,
            // as other elements can have a comment thread inside them.
            String elementText = FeedVideoCardsPatch.getElementText(bytes);
            final int templateEnd = FeedVideoCardsPatch.indexOfTemplateExtension(elementText, 0) + ".e".length();
            if (elementText.startsWith(REPLIES_BUTTON_PATH, templateEnd - REPLIES_BUTTON_PATH.length())) {
                String repliedCommentId = getRepliedCommentId(bytes);
                CommentDecision comment = repliedCommentId == null ? null : findCommentDecision(repliedCommentId, terms);
                return comment != null && comment.hidden ? EMPTY_ELEMENT : bytes;
            }
            if (!elementText.startsWith(COMMENT_THREAD_PATH, templateEnd - COMMENT_THREAD_PATH.length())
                    && !(search.searchesReplies()
                    && elementText.startsWith(REPLY_PATH, templateEnd - REPLY_PATH.length()))) {
                return bytes;
            }

            byte[] commentEntity = null;
            StringBuilder text = new StringBuilder(new String(bytes, StandardCharsets.UTF_8));
            for (String id : new LinkedHashSet<>(findIds(bytes, Integer.MAX_VALUE))) {
                Entity entity = findEntity(id);
                if (entity != null) {
                    if (entity.type == COMMENT_ENTITY_TYPE) {
                        commentEntity = entity.payload;
                    }
                    text.append('\n').append(new String(entity.payload, StandardCharsets.UTF_8));
                }
            }
            String commentId = getCommentId(bytes);
            if (commentId == null && commentEntity != null) {
                // The element has no comment model, but the entity of the comment has its id,
                // which the replies button of the comment holds.
                String entityCommentId = CommentData.parseFrom(commentEntity).getProperties().getCommentId();
                if (!entityCommentId.isEmpty()) {
                    commentId = entityCommentId;
                }
            }
            CommentDecision replyDecision = getReplyDecision(commentId, search);
            if (replyDecision != null) {
                return replyDecision.hidden ? EMPTY_ELEMENT : bytes;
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

        final boolean isCommentsPanel = isCommentsPanel(EngagementPanel.getLastOpenedPanelId());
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

        FrameLayout button = new FrameLayout(context);
        button.setTag(SEARCH_BUTTON_TAG);
        button.setContentDescription(str("morphe_comment_search_title"));
        button.setClickable(true);
        button.setFocusable(true);

        ImageView iconView = new ImageView(context);
        iconView.setImageDrawable(icon.mutate());
        iconView.setScaleType(ImageView.ScaleType.FIT_CENTER);
        button.addView(iconView, new FrameLayout.LayoutParams(Dim.dp24, Dim.dp24, Gravity.CENTER));
        button.setOnClickListener(CommentsSearchFilter::showSearchDialog);

        header.addView(button, Math.max(header.indexOfChild(closeButton), 0), params);
        return button;
    }

    /**
     * Injection point.
     * Called when a browse page is shown, also when it's returned to.
     */
    public static void setBrowsePage(@Nullable NavigationBar.BrowsePage page, @Nullable String browseId) {
        try {
            final boolean isCommentsPage = Settings.COMMENT_SEARCH.get()
                    && Utils.startsWithAny(browseId, COMMENTS_BROWSE_ID_PREFIX);
            commentsPageRef = new WeakReference<>(isCommentsPage ? page : null);
            if (isCommentsPage && page != null) {
                commentsPages.add(page);
            }
            updateMenuItem();
        } catch (Exception ex) {
            Logger.printException(() -> "setBrowsePage failure", ex);
        }
    }

    /**
     * Injection point.
     * The search feed is not a browse page, and returning to it from a page with comments sets no browse page.
     */
    public static void clearBrowsePage() {
        setBrowsePage(null, null);
    }

    /**
     * Injection point.
     * Called after the menu of the action bar of a page is created, which is created again
     * when the color of the action bar changes.
     */
    public static void addSearchMenuItem(Menu menu) {
        try {
            if (!Settings.COMMENT_SEARCH.get()) {
                return;
            }
            MenuItem searchItem = menu.findItem(MENU_SEARCH_ID);
            if (searchItem == null || menu.findItem(MENU_COMMENT_SEARCH_ID) != null) {
                return;
            }

            Drawable icon = ResourceUtils.getDrawable("morphe_comment_search_button");
            if (icon == null) {
                Logger.printException(() -> "Comment search drawable not found");
                return;
            }
            icon.mutate().setTint(ActionBarMenu.getIconColor());

            // Placed before the search item of YouTube.
            MenuItem menuItem = menu.add(Menu.NONE, MENU_COMMENT_SEARCH_ID, searchItem.getOrder() - 1,
                    str("morphe_comment_search_title"));
            menuItem.setIcon(icon);
            // Always a button of the action bar, as the list to reload is found from it.
            menuItem.setShowAsAction(MenuItem.SHOW_AS_ACTION_ALWAYS);
            menuItem.setOnMenuItemClickListener(item -> {
                showSearchDialog(Utils.getActivity().findViewById(MENU_COMMENT_SEARCH_ID));
                return true;
            });
            menuItemRef = new WeakReference<>(menuItem);
            updateMenuItem();
        } catch (Exception ex) {
            Logger.printException(() -> "addSearchMenuItem failure", ex);
        }
    }

    private static void updateMenuItem() {
        MenuItem menuItem = menuItemRef.get();
        if (menuItem != null) {
            NavigationBar.BrowsePage page = commentsPageRef.get();
            menuItem.setVisible(page != null);
            menuItem.getIcon().setLevel(pageSearches.containsKey(page) ? 1 : 0);
        }
    }

    /**
     * The icon is filled while searching, so it's clear why comments are missing.
     */
    private static void updateSearchButtonIcon(View searchButton) {
        if (searchButton instanceof ViewGroup group && group.getChildAt(0) instanceof ImageView iconView) {
            Drawable icon = iconView.getDrawable();
            if (icon != null) {
                icon.setTint(ThemeUtils.getAppForegroundColor());
                iconView.setImageLevel(getSearch().terms.isEmpty() ? 0 : 1);
            }
        }
    }

    private static void showSearchDialog(View searchButton) {
        Object comments = getShownComments();
        SearchDialog.show(
                searchButton.getContext(),
                str("morphe_comment_search_title"),
                str("morphe_comment_search_hint"),
                getSearch().text,
                newText -> searchComments(searchButton, comments, newText),
                str("morphe_settings_clear"),
                () -> searchComments(searchButton, comments, "")
        );
    }

    private static void searchComments(View searchButton, Object comments, String text) {
        if (!comments.equals(getShownComments())) {
            // Such as when the next video started while the dialog was shown.
            Logger.printDebug(() -> "Comments to search are no longer shown");
            return;
        }

        setSearch(comments, text);
        updateSearchButtonIcon(searchButton);
        updateMenuItem();
        if (!SectionList.reloadClosest(searchButton)) {
            // The text can also be only quotes, which are not a search.
            Utils.showSnackbarLong(str(getSearch().terms.isEmpty()
                    ? "morphe_comment_search_cleared"
                    : "morphe_comment_search_applied"));
        }
    }
}
