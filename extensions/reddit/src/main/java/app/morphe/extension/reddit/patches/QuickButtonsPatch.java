/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/5758
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.reddit.patches;

import android.os.SystemClock;

import androidx.annotation.Nullable;

import com.reddit.domain.model.Link;
import com.reddit.postdetail.refactor.events.PostUnitEvents;

import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.WeakHashMap;
import java.util.concurrent.ConcurrentHashMap;

import app.morphe.extension.reddit.settings.Settings;
import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.ResourceUtils;
import kotlin.jvm.functions.Function0;

@SuppressWarnings("unused")
public final class QuickButtonsPatch {

    public enum QuickButton {
        NONE(null, null),
        REPOST(null, "Crosspost"),
        SHARE(null, "Share"),
        DOWNLOAD("action_download", "Download"),
        COPY_LINK("label_copy_link_v2", "Link"),
        COPY_TEXT("label_copy_text", "Duplicate"),
        AWARD("label_overflow_award_post", "Award"),
        SAVE("action_save", "Save"),
        FOLLOW("action_subscribe_to_post", "Notifications"),
        HIDE("action_hide", "Hide");

        @Nullable
        final String labelResName;
        @Nullable
        final String iconName;

        QuickButton(@Nullable String labelResName, @Nullable String iconName) {
            this.labelResName = labelResName;
            this.iconName = iconName;
        }

        boolean isOverflow() {
            return this == SAVE || this == FOLLOW || this == HIDE;
        }
    }

    public interface ActionBarAction {
        @Nullable
        Function0<?> patch_getOnClick();

        @Nullable
        String patch_getContentDescription();

        Object patch_newAction(@Nullable String contentDescription, Function0<?> onClick);

        Object patch_copyWithOnClick(Function0<?> onClick);
    }

    public interface ShareSheetLinkLoader {
        @Nullable
        ShareActionHandler patch_getShareActionHandler();

        @Nullable
        Object patch_getEventHandler();
    }

    public interface ShareActionHandler {
        Object patch_newDownloadMedia();

        void patch_launchMediaDownload(Object block);
    }

    public interface ShareSheetViewModel {
        @Nullable
        Object patch_getEventHandler();

        int patch_getCopyLinkId();

        int patch_getCopyTextId();

        int patch_getAwardId();

        void patch_clickItem(int id, String label);
    }

    public interface FeedPostClick {
        boolean patch_openOverflowMenu();
    }

    public interface FeedOverflowSheet {
        @Nullable
        Object patch_getHandler();
    }

    public interface FeedOverflowHandler {
        @Nullable
        Map<?, ?> patch_getMenuItems();

        void patch_handleAction(int id);
    }

    public interface FeedOverflowItem {
        @Nullable
        String patch_getText();

        @Nullable
        String patch_getContentDescription();
    }

    public interface PostDetailViewModel {
        @Nullable
        Link patch_getLink();
    }

    private static final long PENDING_ACTION_TIMEOUT_MILLIS = 10_000L;

    private static final String[] SAVE_LABELS = {
        "label_save_post",
        "label_unsave_post",
        "action_save",
        "action_unsave"
    };
    private static final String[] FOLLOW_LABELS = {
        "action_subscribe_to_post",
        "action_unsubscribe_from_post"
    };
    private static final String[] HIDE_LABELS = {
        "label_hide_post",
        "action_hide"
    };

    private static final Map<String, String> STRING_CACHE = new ConcurrentHashMap<>();
    private static final Map<String, Boolean> FOLLOW_OVERRIDES = new ConcurrentHashMap<>();
    private static final Set<Object> POST_DETAIL_CLICKS =
            Collections.synchronizedSet(Collections.newSetFromMap(new WeakHashMap<>()));

    @Nullable
    private static volatile Object originalShare;
    @Nullable
    private static volatile WeakReference<ShareSheetViewModel> shareSheetViewModelRef;

    @Nullable
    private static volatile QuickButton pendingShareChoice;
    private static volatile long pendingShareTime;

    @Nullable
    private static volatile QuickButton pendingFeedChoice;
    private static volatile long pendingFeedTime;

    @Nullable
    private static volatile QuickButton pendingDetailChoice;
    private static volatile long pendingDetailTime;

    private abstract static class QuickButtonClick implements Function0<Object> {
        final Function0<?> target;
        final ActionBarAction originalAction;
        final QuickButton choice;

        QuickButtonClick(Function0<?> target, ActionBarAction originalAction, QuickButton choice) {
            this.target = target;
            this.originalAction = originalAction;
            this.choice = choice;
        }

        @Override
        public boolean equals(@Nullable Object obj) {
            if (this == obj) {
                return true;
            }
            if (obj == null || getClass() != obj.getClass()) {
                return false;
            }
            QuickButtonClick other = (QuickButtonClick) obj;
            return choice == other.choice && target.equals(other.target);
        }

        @Override
        public int hashCode() {
            return 31 * target.hashCode() + choice.hashCode();
        }
    }

    private static final class ForwardClick extends QuickButtonClick {
        ForwardClick(Function0<?> target, ActionBarAction originalAction, QuickButton choice) {
            super(target, originalAction, choice);
        }

        @Override
        public Object invoke() {
            return target.invoke();
        }
    }

    private static final class ShareSheetClick extends QuickButtonClick {
        ShareSheetClick(Function0<?> target, ActionBarAction originalAction, QuickButton choice) {
            super(target, originalAction, choice);
        }

        @Override
        public Object invoke() {
            pendingShareChoice = choice;
            pendingShareTime = SystemClock.elapsedRealtime();
            return target.invoke();
        }
    }

    private static final class OverflowClick extends QuickButtonClick {
        OverflowClick(Function0<?> target, ActionBarAction originalAction, QuickButton choice) {
            super(target, originalAction, choice);
        }

        @Override
        public Object invoke() {
            try {
                if (POST_DETAIL_CLICKS.contains(target)) {
                    pendingDetailChoice = choice;
                    pendingDetailTime = SystemClock.elapsedRealtime();
                    target.invoke();
                    return kotlinUnit();
                }
                if (target instanceof FeedPostClick feedClick) {
                    pendingFeedChoice = choice;
                    pendingFeedTime = SystemClock.elapsedRealtime();
                    boolean opened = false;
                    try {
                        opened = feedClick.patch_openOverflowMenu();
                    } finally {
                        if (!opened) {
                            pendingFeedChoice = null;
                            pendingFeedTime = 0;
                        }
                    }
                }
            } catch (Exception ex) {
                Logger.printException(() -> "OverflowClick failure", ex);
            }
            return kotlinUnit();
        }
    }

    private QuickButtonsPatch() {
    }

    @SuppressWarnings("SameReturnValue")
    public static boolean isPatchIncluded() {
        return false; // Modified during patching.
    }

    @Nullable
    public static Object secondSlot(@Nullable Object repost, @Nullable Object share) {
        originalShare = share;
        try {
            if (isOurAction(share)) {
                return share;
            }
            return build(Settings.QUICK_BUTTON_2.get(), share, repost, share, false);
        } catch (Exception ex) {
            Logger.printException(() -> "secondSlot failure", ex);
            return share;
        }
    }

    @Nullable
    public static Object firstSlot(@Nullable Object repost, @Nullable Object newShare) {
        Object share = originalShare;
        originalShare = null;
        try {
            if (isOurAction(repost)) {
                return repost;
            }
            return build(Settings.QUICK_BUTTON_1.get(), repost, repost, share, true);
        } catch (Exception ex) {
            Logger.printException(() -> "firstSlot failure", ex);
            return repost;
        }
    }

    @Nullable
    private static Object kotlinUnit() {
        return null; // Modified during patching.
    }

    @Nullable
    public static String getIconName(@Nullable Object action) {
        try {
            if (action instanceof ActionBarAction barAction
                    && barAction.patch_getOnClick() instanceof QuickButtonClick click) {
                return click.choice.iconName;
            }
        } catch (Exception ex) {
            Logger.printException(() -> "getIconName failure", ex);
        }
        return null;
    }

    public static void onShareSheetViewModel(@Nullable ShareSheetViewModel vm) {
        if (vm != null) {
            shareSheetViewModelRef = new WeakReference<>(vm);
        }
    }

    public static void onShareSheetLinkLoaded(@Nullable ShareSheetLinkLoader loader) {
        QuickButton choice = pendingShareChoice;
        final long clickTime = pendingShareTime;
        pendingShareChoice = null;
        pendingShareTime = 0;
        if (choice == null
                || loader == null
                || clickTime == 0
                || SystemClock.elapsedRealtime() - clickTime > PENDING_ACTION_TIMEOUT_MILLIS) {
            return;
        }

        try {
            if (choice == QuickButton.DOWNLOAD) {
                ShareActionHandler handler = loader.patch_getShareActionHandler();
                if (handler == null) {
                    return;
                }

                Object block = handler.patch_newDownloadMedia();
                if (handler instanceof DownloadAllFromGalleryPatch.ShareActionHandler galleryHandler) {
                    DownloadAllFromGalleryPatch.launchDownload(galleryHandler, block);
                } else {
                    handler.patch_launchMediaDownload(block);
                }
                return;
            }

            dispatchSheetAction(loader.patch_getEventHandler(), choice);
        } catch (Exception ex) {
            Logger.printException(() -> "onShareSheetLinkLoaded failure", ex);
        }
    }

    public static boolean onFeedOverflowReady(@Nullable FeedOverflowSheet sheet) {
        QuickButton choice = pendingFeedChoice;
        final long clickTime = pendingFeedTime;
        pendingFeedChoice = null;
        pendingFeedTime = 0;
        if (choice == null
                || sheet == null
                || clickTime == 0
                || SystemClock.elapsedRealtime() - clickTime > PENDING_ACTION_TIMEOUT_MILLIS) {
            return false;
        }

        try {
            String[] resNames = targetResourceNames(choice);
            if (resNames == null) {
                return false;
            }
            List<String> targetLabels = new ArrayList<>(resNames.length);
            for (String resName : resNames) {
                String label = getRedditString(resName);
                if (label != null) {
                    targetLabels.add(label);
                }
            }
            if (targetLabels.isEmpty()) {
                return false;
            }
            if (!(sheet.patch_getHandler() instanceof FeedOverflowHandler handler)) {
                return false;
            }
            Integer actionId = findMenuActionId(handler.patch_getMenuItems(), targetLabels);
            if (actionId == null) {
                return false;
            }
            handler.patch_handleAction(actionId);
            return true;
        } catch (Exception ex) {
            Logger.printException(() -> "onFeedOverflowReady failure", ex);
            return false;
        }
    }

    public static void setPostDetailActions(@Nullable Object repost, @Nullable Object share) {
        try {
            addPostDetailClick(repost);
            addPostDetailClick(share);
        } catch (Exception ex) {
            Logger.printException(() -> "setPostDetailActions failure", ex);
        }
    }

    @Nullable
    public static Object onPostDetailEvent(@Nullable PostDetailViewModel vm, @Nullable Object event) {
        if (pendingDetailChoice == null) {
            return event;
        }
        if (!(event instanceof PostUnitEvents.RepostButton)
                && !(event instanceof PostUnitEvents.Share.ShareButton)) {
            return event;
        }

        QuickButton choice = pendingDetailChoice;
        final long clickTime = pendingDetailTime;
        pendingDetailChoice = null;
        pendingDetailTime = 0;
        if (vm == null
                || clickTime == 0
                || SystemClock.elapsedRealtime() - clickTime > PENDING_ACTION_TIMEOUT_MILLIS) {
            return event;
        }

        try {
            Link link = vm.patch_getLink();
            if (link == null) {
                return event;
            }
            Object replacement = resolveDetailEvent(link, choice);
            return replacement != null ? replacement : event;
        } catch (Exception ex) {
            Logger.printException(() -> "onPostDetailEvent failure", ex);
            return event;
        }
    }

    @Nullable
    private static Object build(
            QuickButton choice,
            @Nullable Object stock,
            @Nullable Object repost,
            @Nullable Object share,
            final boolean isFirstSlot) {
        if (choice == QuickButton.NONE) {
            return null;
        }
        if (choice == QuickButton.REPOST) {
            return isFirstSlot ? repost : buildForwardCopy(unwrapOriginal(repost), choice);
        }
        if (choice == QuickButton.SHARE) {
            return isFirstSlot ? buildForwardCopy(unwrapOriginal(share), choice) : share;
        }
        if (choice.labelResName == null) {
            return stock;
        }

        final boolean overflowChoice = choice.isOverflow();
        Object sourceShare = unwrapOriginal(share);
        Object sourceAction = overflowChoice
                ? (repost != null ? unwrapOriginal(repost) : sourceShare)
                : sourceShare;
        if (!(sourceAction instanceof ActionBarAction barAction)) {
            return null;
        }

        Function0<?> stockOnClick = barAction.patch_getOnClick();
        if (overflowChoice && stockOnClick == null
                && sourceShare instanceof ActionBarAction shareBarAction
                && sourceShare != sourceAction) {
            barAction = shareBarAction;
            stockOnClick = barAction.patch_getOnClick();
        }
        if (stockOnClick == null) {
            return overflowChoice ? null : stock;
        }
        if (stockOnClick instanceof QuickButtonClick) {
            return stock;
        }

        ActionBarAction source = stock instanceof ActionBarAction stockAction ? stockAction : barAction;
        String contentDescription = getRedditString(choice.labelResName);
        if (contentDescription == null) {
            contentDescription = source.patch_getContentDescription();
        }
        Function0<?> click = overflowChoice
                ? new OverflowClick(stockOnClick, barAction, choice)
                : new ShareSheetClick(stockOnClick, barAction, choice);
        return source.patch_newAction(contentDescription, click);
    }

    @Nullable
    private static Object buildForwardCopy(@Nullable Object source, QuickButton choice) {
        if (!(source instanceof ActionBarAction barAction)) {
            return source;
        }
        Function0<?> stockOnClick = barAction.patch_getOnClick();
        if (stockOnClick == null || stockOnClick instanceof QuickButtonClick) {
            return source;
        }
        return barAction.patch_copyWithOnClick(new ForwardClick(stockOnClick, barAction, choice));
    }

    private static boolean isOurAction(@Nullable Object action) {
        return action instanceof ActionBarAction barAction
                && barAction.patch_getOnClick() instanceof QuickButtonClick;
    }

    @Nullable
    private static Object unwrapOriginal(@Nullable Object action) {
        if (action instanceof ActionBarAction barAction
                && barAction.patch_getOnClick() instanceof QuickButtonClick click) {
            return click.originalAction;
        }
        return action;
    }

    private static void dispatchSheetAction(@Nullable Object eventHandler, QuickButton choice) {
        if (eventHandler == null) {
            return;
        }
        WeakReference<ShareSheetViewModel> vmRef = shareSheetViewModelRef;
        ShareSheetViewModel vm = vmRef != null ? vmRef.get() : null;
        if (vm == null || vm.patch_getEventHandler() != eventHandler) {
            return;
        }

        final int id;
        switch (choice) {
            case COPY_LINK -> id = vm.patch_getCopyLinkId();
            case COPY_TEXT -> id = vm.patch_getCopyTextId();
            case AWARD -> id = vm.patch_getAwardId();
            default -> {
                return;
            }
        }
        String label = choice.labelResName != null ? getRedditString(choice.labelResName) : null;
        if (label == null) {
            label = "";
        }
        vm.patch_clickItem(id, label);
    }

    @Nullable
    private static String[] targetResourceNames(QuickButton choice) {
        return switch (choice) {
            case SAVE -> SAVE_LABELS;
            case FOLLOW -> FOLLOW_LABELS;
            case HIDE -> HIDE_LABELS;
            default -> null;
        };
    }

    @Nullable
    private static Integer findMenuActionId(@Nullable Map<?, ?> menuItems, List<String> targetLabels) {
        if (menuItems == null) {
            return null;
        }
        for (Map.Entry<?, ?> entry : menuItems.entrySet()) {
            if (entry.getKey() instanceof Integer key
                    && entry.getValue() instanceof FeedOverflowItem item
                    && matchesOverflowItem(item, targetLabels)) {
                return key;
            }
        }
        return null;
    }

    private static boolean matchesOverflowItem(FeedOverflowItem item, List<String> targetLabels) {
        return matchesAnyTarget(item.patch_getText(), targetLabels)
                || matchesAnyTarget(item.patch_getContentDescription(), targetLabels);
    }

    private static boolean matchesAnyTarget(@Nullable String value, List<String> targetLabels) {
        if (value == null) {
            return false;
        }
        for (String target : targetLabels) {
            if (value.equalsIgnoreCase(target)) {
                return true;
            }
        }
        return false;
    }

    private static void addPostDetailClick(@Nullable Object action) {
        Object original = unwrapOriginal(action);
        if (original instanceof ActionBarAction barAction) {
            Function0<?> onClick = barAction.patch_getOnClick();
            if (onClick != null) {
                POST_DETAIL_CLICKS.add(onClick);
            }
        }
    }

    @Nullable
    private static Object resolveDetailEvent(Link link, QuickButton choice) {
        return switch (choice) {
            case SAVE -> link.getSaved()
                    ? PostUnitEvents.UnsavePost.INSTANCE
                    : PostUnitEvents.SavePost.INSTANCE;
            case FOLLOW -> {
                String id = link.getId();
                Boolean override = id != null ? FOLLOW_OVERRIDES.get(id) : null;
                final boolean followed = override != null ? override : link.getFollowed();
                if (id != null) {
                    // Link.followed stays stale after following, so remember the toggled state.
                    FOLLOW_OVERRIDES.put(id, !followed);
                }
                yield followed
                        ? PostUnitEvents.Subscription.Unsubscribe.INSTANCE
                        : PostUnitEvents.Subscription.Subscribe.INSTANCE;
            }
            case HIDE -> PostUnitEvents.HidePost.INSTANCE;
            default -> null;
        };
    }

    @Nullable
    private static String getRedditString(String resName) {
        String cached = STRING_CACHE.get(resName);
        if (cached != null) {
            return cached;
        }
        if (ResourceUtils.getStringIdentifier(resName) == 0) {
            return null;
        }
        String text = ResourceUtils.getString(resName);
        if (!text.isEmpty()) {
            STRING_CACHE.put(resName, text);
            return text;
        }
        return null;
    }
}
