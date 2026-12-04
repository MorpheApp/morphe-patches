/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/5575
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.reddit.patches;

import static app.morphe.extension.shared.StringRef.str;

import android.app.Activity;
import android.app.Application;
import android.content.Context;
import android.content.SharedPreferences;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.Rect;
import android.graphics.Typeface;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.os.Bundle;
import android.util.TypedValue;
import android.view.ActionMode;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.KeyboardShortcutGroup;
import android.view.Menu;
import android.view.MenuItem;
import android.view.MotionEvent;
import android.view.SearchEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;
import android.view.accessibility.AccessibilityEvent;
import android.view.animation.DecelerateInterpolator;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.PopupWindow;
import android.widget.ScrollView;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.graphics.ColorUtils;

import com.reddit.domain.model.Comment;

import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

import app.morphe.extension.reddit.settings.Settings;
import app.morphe.extension.reddit.settings.preference.RedditSettingsStyle;
import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.settings.preference.SharedPrefCategory;
import app.morphe.extension.shared.theme.ThemeUtils;
import app.morphe.extension.shared.ui.Dim;
import app.morphe.extension.shared.ui.SheetBottomDialog;
import kotlin.coroutines.CoroutineContext;
import kotlin.coroutines.EmptyCoroutineContext;
import kotlin.jvm.functions.Function0;

/**
 * Press and hold a comment to reply with an emoji.
 */
@SuppressWarnings("unused")
public final class CommentEmojiReplyPatch {

    /**
     * Comment long press action. Added during patching.
     */
    public interface CommentAction {
        String patch_getCommentId();

        /**
         * Adds a posted reply to the comment thread, the same way Reddit does after
         * a reply is posted with the composer.
         */
        void patch_addReplyToThread(Comment reply);
    }

    /**
     * Comment repository. Added during patching.
     */
    public interface CommentRepository {
        /**
         * @param completion Gets the result if posting suspends.
         * @return The result, or null if posting suspended and the result goes to the completion.
         */
        @Nullable
        Object patch_createReply(String parentId, String markdown, ReplyCompletion completion);
    }

    /**
     * Successful result of a repository call. Added during patching.
     */
    public interface SuccessResult {
        @Nullable
        Object patch_getValue();
    }

    /**
     * Completion of the coroutine that posts a reply.
     * The renamed Kotlin Continuation interface of the app is added during patching.
     */
    public static final class ReplyCompletion {
        private final CommentAction action;
        private final String emoji;

        private ReplyCompletion(CommentAction action, String emoji) {
            this.action = action;
            this.emoji = emoji;
        }

        public CoroutineContext getContext() {
            return EmptyCoroutineContext.INSTANCE;
        }

        public void resumeWith(@Nullable Object result) {
            Utils.runOnMainThread(() -> onReplyResult(action, emoji, result));
        }
    }

    private static final String[] DEFAULT_EMOJIS = {
            "👍", "❤️", "😂", "😮", "😢", "🙏"
    };

    private static final String[] PICKER_EMOJIS = {
            "👍", "👎", "❤️", "😂", "😮", "😢",
            "🙏", "🔥", "💯", "👏", "🎉", "🤩",
            "😍", "🥰", "🤔", "🤷", "🙄", "😭",
            "😡", "🤯", "😱", "🥳", "😎", "💀",
            "🤡", "👀", "🫡", "🤝", "🙌", "💪",
            "🫶", "💔", "💖", "✨", "⭐", "⚡",
            "🚀", "🏆", "🎯", "💡", "✅", "❌",
            "😅", "🤣", "😊", "🥲", "😌", "😏",
            "😬", "🫠", "🤨", "😴", "🤢", "🤮",
            "☕", "🍻", "🍿", "🐶", "🐱", "🌈"
    };

    /**
     * Read once, because the setting requires a restart.
     */
    private static final boolean ENABLED = isPatchIncluded() && Settings.COMMENT_EMOJI_REPLY.get();

    private static final int BAR_EMOJI_COUNT = DEFAULT_EMOJIS.length;
    private static final int PICKER_COLUMNS = 6;
    private static final float EMOJI_TEXT_SIZE_SP = 26;
    private static final float MORE_BUTTON_TEXT_SIZE_SP = 22;
    private static final int EMOJI_SIZE = Dim.dp(44);
    private static final int MORE_BUTTON_SIZE = Dim.dp36;
    private static final int BAR_SHADOW_PADDING = Dim.dp12;
    private static final int BAR_SCREEN_MARGIN = Dim.dp10;
    /**
     * Distance of the bar center above the touch point, so the finger does not cover it.
     */
    private static final int BAR_OFFSET_ABOVE_TOUCH = Dim.dp(64);
    /**
     * Distance of the bar top below the touch point, if there is no room above it.
     */
    private static final int BAR_OFFSET_BELOW_TOUCH = Dim.dp(36);
    private static final long BAR_ANIMATION_DURATION_MS = 150;
    private static final float BAR_INITIAL_SCALE = 0.82f;
    private static final int PICKER_ANIMATION_DURATION_MS = 200;
    private static final int RIPPLE_ALPHA = 38;
    private static final int BORDER_ALPHA = 30;
    private static final int MORE_BUTTON_FILL_ALPHA = 22;

    private static WeakReference<Activity> resumedActivityRef = new WeakReference<>(null);
    private static WeakReference<CommentRepository> commentRepositoryRef = new WeakReference<>(null);
    private static WeakReference<PopupWindow> emojiBarRef = new WeakReference<>(null);
    private static WeakReference<SheetBottomDialog.SlideDialog> emojiPickerRef = new WeakReference<>(null);

    /**
     * Screen position of the last touch-down.
     */
    private static float lastTouchX, lastTouchY;
    private static boolean hasTouchPoint;

    /**
     * @return If this patch was included during patching.
     */
    @SuppressWarnings("SameReturnValue")
    public static boolean isPatchIncluded() {
        return false; // Modified during patching.
    }

    /**
     * Injection point.
     */
    public static void initialize(Application application) {
        if (!ENABLED) {
            return;
        }

        application.registerActivityLifecycleCallbacks(new Application.ActivityLifecycleCallbacks() {
            @Override
            public void onActivityResumed(@NonNull Activity activity) {
                try {
                    resumedActivityRef = new WeakReference<>(activity);
                    trackTouches(activity.getWindow());
                } catch (Exception ex) {
                    Logger.printException(() -> "onActivityResumed failure", ex);
                }
            }

            @Override
            public void onActivityPaused(@NonNull Activity activity) {
                try {
                    resumedActivityRef = new WeakReference<>(null);
                    dismissEmojiViews();
                } catch (Exception ex) {
                    Logger.printException(() -> "onActivityPaused failure", ex);
                }
            }

            @Override
            public void onActivityCreated(@NonNull Activity activity, @Nullable Bundle state) {}

            @Override
            public void onActivityStarted(@NonNull Activity activity) {}

            @Override
            public void onActivityStopped(@NonNull Activity activity) {}

            @Override
            public void onActivitySaveInstanceState(@NonNull Activity activity, @NonNull Bundle state) {}

            @Override
            public void onActivityDestroyed(@NonNull Activity activity) {}
        });
    }

    /**
     * Injection point.
     */
    public static void setCommentRepository(CommentRepository repository) {
        if (ENABLED) {
            commentRepositoryRef = new WeakReference<>(repository);
        }
    }

    /**
     * Injection point.
     *
     * @param longPress Long press handler of a comment.
     */
    public static Function0<?> wrapLongPress(Function0<?> longPress) {
        if (ENABLED && longPress instanceof CommentAction action) {
            return new ShowEmojiBarAction(action);
        }
        return longPress;
    }

    /**
         * Shows the emoji bar instead of the original long press action.
         * A named class, because the extension shrinker can drop the method of a lambda that the app calls.
         */
        private record ShowEmojiBarAction(CommentAction action) implements Function0<Object> {

        @Override
            @Nullable
            public Object invoke() {
                showEmojiBar(action);
                return null;
            }
        }

    /**
     * Wraps the window callback to know where the user touches,
     * because the long press handler does not get the position on the screen.
     */
    private static void trackTouches(Window window) {
        Window.Callback callback = window.getCallback();
        if (callback != null && !(callback instanceof TouchTrackingCallback)) {
            window.setCallback(new TouchTrackingCallback(callback));
        }
    }

    private static void dismissEmojiViews() {
        PopupWindow bar = emojiBarRef.get();
        if (bar != null) {
            bar.dismiss();
            emojiBarRef.clear();
        }
        SheetBottomDialog.SlideDialog picker = emojiPickerRef.get();
        if (picker != null) {
            picker.dismiss();
            emojiPickerRef.clear();
        }
    }

    private static void showEmojiBar(CommentAction action) {
        try {
            Activity activity = resumedActivityRef.get();
            if (activity == null) {
                return;
            }

            dismissEmojiViews();

            // Sets the dialog colors of the current Reddit theme.
            RedditSettingsStyle.loadThemeColors(activity);
            final int textColor = ThemeUtils.getDialogTextColor();
            final int rippleColor = ColorUtils.setAlphaComponent(textColor, RIPPLE_ALPHA);

            LinearLayout bar = new LinearLayout(activity);
            bar.setGravity(Gravity.CENTER_VERTICAL);
            bar.setPadding(Dim.dp8, Dim.dp4, Dim.dp8, Dim.dp4);
            GradientDrawable barBackground = new GradientDrawable();
            barBackground.setCornerRadius(Dim.dp24);
            barBackground.setColor(ThemeUtils.getDialogBackgroundColor());
            barBackground.setStroke(Dim.dp1, ColorUtils.setAlphaComponent(textColor, BORDER_ALPHA));
            bar.setBackground(barBackground);
            bar.setElevation(Dim.dp8);

            for (String emoji : EmojiUsage.getMostUsed()) {
                bar.addView(createEmojiView(activity, emoji, rippleColor, action),
                        new LinearLayout.LayoutParams(EMOJI_SIZE, EMOJI_SIZE));
            }
            bar.addView(createMoreButton(activity, textColor, rippleColor, action));

            // Leaves room for the shadow of the bar.
            FrameLayout content = new FrameLayout(activity);
            content.setClipToPadding(false);
            content.setClipChildren(false);
            content.setPadding(BAR_SHADOW_PADDING, BAR_SHADOW_PADDING, BAR_SHADOW_PADDING, BAR_SHADOW_PADDING);
            content.addView(bar);
            final int unspecified = View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED);
            content.measure(unspecified, unspecified);
            final int barWidth = content.getMeasuredWidth() - 2 * BAR_SHADOW_PADDING;
            final int barHeight = content.getMeasuredHeight() - 2 * BAR_SHADOW_PADDING;

            View decorView = activity.getWindow().getDecorView();
            Rect visibleFrame = new Rect();
            decorView.getWindowVisibleDisplayFrame(visibleFrame);
            final float touchX = hasTouchPoint ? lastTouchX : visibleFrame.centerX();
            final float touchY = hasTouchPoint ? lastTouchY : visibleFrame.centerY();

            // Centered above the finger, or below it if there is no room above.
            int barX = Math.round(touchX - barWidth / 2f);
            int barY = Math.round(touchY - BAR_OFFSET_ABOVE_TOUCH - barHeight / 2f);
            final int minX = visibleFrame.left + BAR_SCREEN_MARGIN;
            final int minY = visibleFrame.top + BAR_SCREEN_MARGIN;
            if (barY < minY) {
                barY = Math.round(touchY + BAR_OFFSET_BELOW_TOUCH);
            }
            barX = Utils.clamp(barX, minX, Math.max(minX, visibleFrame.right - BAR_SCREEN_MARGIN - barWidth));
            barY = Utils.clamp(barY, minY, Math.max(minY, visibleFrame.bottom - BAR_SCREEN_MARGIN - barHeight));

            PopupWindow popup = new PopupWindow(content,
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, true);
            popup.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
            popup.setOutsideTouchable(true);
            popup.setElevation(0);
            popup.setOnDismissListener(() -> {
                if (emojiBarRef.get() == popup) {
                    emojiBarRef.clear();
                }
            });
            popup.showAtLocation(decorView, Gravity.NO_GRAVITY,
                    barX - BAR_SHADOW_PADDING, barY - BAR_SHADOW_PADDING);
            emojiBarRef = new WeakReference<>(popup);

            bar.setAlpha(0);
            bar.setScaleX(BAR_INITIAL_SCALE);
            bar.setScaleY(BAR_INITIAL_SCALE);
            bar.animate()
                    .alpha(1)
                    .scaleX(1)
                    .scaleY(1)
                    .setDuration(BAR_ANIMATION_DURATION_MS)
                    .setInterpolator(new DecelerateInterpolator())
                    .start();
        } catch (Exception ex) {
            Logger.printException(() -> "showEmojiBar failure", ex);
        }
    }

    private static TextView createEmojiView(Context context, String emoji, int rippleColor, CommentAction action) {
        TextView view = new TextView(context);
        view.setGravity(Gravity.CENTER);
        view.setIncludeFontPadding(false);
        view.setText(emoji);
        view.setTextSize(TypedValue.COMPLEX_UNIT_SP, EMOJI_TEXT_SIZE_SP);
        view.setBackground(new RippleDrawable(ColorStateList.valueOf(rippleColor), null,
                createCircle(Color.WHITE)));
        view.setOnClickListener(v -> {
            try {
                dismissEmojiViews();
                postReply(action, emoji);
            } catch (Exception ex) {
                Logger.printException(() -> "Emoji click failure", ex);
            }
        });
        return view;
    }

    private static TextView createMoreButton(Activity activity, int textColor, int rippleColor, CommentAction action) {
        TextView view = new TextView(activity);
        view.setGravity(Gravity.CENTER);
        view.setIncludeFontPadding(false);
        view.setText("+");
        view.setTextSize(TypedValue.COMPLEX_UNIT_SP, MORE_BUTTON_TEXT_SIZE_SP);
        view.setTypeface(Typeface.DEFAULT_BOLD);
        view.setTextColor(textColor);
        view.setContentDescription(str("morphe_comment_emoji_reply_more"));
        GradientDrawable circle = createCircle(ColorUtils.setAlphaComponent(textColor, MORE_BUTTON_FILL_ALPHA));
        view.setBackground(new RippleDrawable(ColorStateList.valueOf(rippleColor), circle, circle));

        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(MORE_BUTTON_SIZE, MORE_BUTTON_SIZE);
        params.setMargins(Dim.dp4, Dim.dp4, Dim.dp4, Dim.dp4);
        view.setLayoutParams(params);

        view.setOnClickListener(v -> {
            try {
                dismissEmojiViews();
                showEmojiPicker(activity, rippleColor, action);
            } catch (Exception ex) {
                Logger.printException(() -> "More emojis click failure", ex);
            }
        });
        return view;
    }

    private static GradientDrawable createCircle(int color) {
        GradientDrawable circle = new GradientDrawable();
        circle.setShape(GradientDrawable.OVAL);
        circle.setColor(color);
        return circle;
    }

    private static void showEmojiPicker(Activity activity, int rippleColor, CommentAction action) {
        SheetBottomDialog.DraggableLinearLayout layout = SheetBottomDialog.createMainLayout(activity, null);
        layout.addView(SheetBottomDialog.createTitle(activity,
                str("morphe_comment_emoji_reply_more"), ThemeUtils.getDialogTextColor()));

        LinearLayout grid = new LinearLayout(activity);
        grid.setOrientation(LinearLayout.VERTICAL);
        grid.setPadding(Dim.dp8, 0, Dim.dp8, Dim.dp8);
        LinearLayout row = null;
        for (int i = 0; i < PICKER_EMOJIS.length; i++) {
            if (i % PICKER_COLUMNS == 0) {
                row = new LinearLayout(activity);
                grid.addView(row);
            }
            row.addView(createEmojiView(activity, PICKER_EMOJIS[i], rippleColor, action),
                    new LinearLayout.LayoutParams(0, Dim.dp48, 1));
        }

        ScrollView scrollView = SheetBottomDialog.createCappedScrollView(activity);
        scrollView.addView(grid);
        layout.addView(scrollView);

        SheetBottomDialog.SlideDialog dialog = SheetBottomDialog.createSlideDialog(
                activity, layout, PICKER_ANIMATION_DURATION_MS);
        dialog.setOnDismissListener(d -> {
            if (emojiPickerRef.get() == dialog) {
                emojiPickerRef.clear();
            }
        });
        dialog.show();
        emojiPickerRef = new WeakReference<>(dialog);
    }

    private static void postReply(CommentAction action, String emoji) {
        try {
            EmojiUsage.recordUse(emoji);

            CommentRepository repository = commentRepositoryRef.get();
            if (repository == null) {
                Logger.printException(() -> "Comment repository is not available");
                Utils.showToastShort(str("morphe_comment_emoji_reply_failed"));
                return;
            }

            Object result = repository.patch_createReply(action.patch_getCommentId(), emoji,
                    new ReplyCompletion(action, emoji));
            if (result != null) {
                onReplyResult(action, emoji, result);
            }
        } catch (Exception ex) {
            Logger.printException(() -> "postReply failure", ex);
            Utils.showToastShort(str("morphe_comment_emoji_reply_failed"));
        }
    }

    private static void onReplyResult(CommentAction action, String emoji, @Nullable Object result) {
        if (result instanceof SuccessResult success && success.patch_getValue() instanceof Comment reply) {
            action.patch_addReplyToThread(reply);
            Utils.showToastShort(str("morphe_comment_emoji_reply_sent", emoji));
        } else {
            Logger.printInfo(() -> "Could not post the reply: " + result);
            Utils.showToastShort(str("morphe_comment_emoji_reply_failed"));
        }
    }

    /**
     * How often each emoji was picked, kept on the device so the bar shows the ones used most.
     */
    private static final class EmojiUsage {
        private static final String COUNT_PREFIX = "count_";
        private static final String LAST_USE_PREFIX = "ts_";

        private static final SharedPreferences prefs =
                new SharedPrefCategory("morphe_comment_emoji_reply").preferences;

        @Nullable
        private static List<String> mostUsed;

        static List<String> getMostUsed() {
            if (mostUsed == null) {
                List<String> used = new ArrayList<>();
                for (String key : prefs.getAll().keySet()) {
                    if (key.startsWith(COUNT_PREFIX)) {
                        used.add(key.substring(COUNT_PREFIX.length()));
                    }
                }
                used.sort(Comparator.comparingInt(EmojiUsage::getCount)
                        .thenComparingLong(EmojiUsage::getLastUse)
                        .reversed());

                Set<String> emojis = new LinkedHashSet<>(used);
                Collections.addAll(emojis, DEFAULT_EMOJIS);
                mostUsed = new ArrayList<>(emojis).subList(0, BAR_EMOJI_COUNT);
            }
            return mostUsed;
        }

        static void recordUse(String emoji) {
            prefs.edit()
                    .putInt(COUNT_PREFIX + emoji, getCount(emoji) + 1)
                    .putLong(LAST_USE_PREFIX + emoji, System.currentTimeMillis())
                    .apply();
            mostUsed = null;
        }

        private static int getCount(String emoji) {
            return prefs.getInt(COUNT_PREFIX + emoji, 0);
        }

        private static long getLastUse(String emoji) {
            return prefs.getLong(LAST_USE_PREFIX + emoji, 0);
        }
    }

    private record TouchTrackingCallback(Window.Callback delegate) implements Window.Callback {

        @Override
            public boolean dispatchTouchEvent(MotionEvent event) {
                if (event.getActionMasked() == MotionEvent.ACTION_DOWN) {
                    lastTouchX = event.getRawX();
                    lastTouchY = event.getRawY();
                    hasTouchPoint = true;
                }
                return delegate.dispatchTouchEvent(event);
            }

            @Override
            public boolean dispatchKeyEvent(KeyEvent event) {
                return delegate.dispatchKeyEvent(event);
            }

            @Override
            public boolean dispatchKeyShortcutEvent(KeyEvent event) {
                return delegate.dispatchKeyShortcutEvent(event);
            }

            @Override
            public boolean dispatchTrackballEvent(MotionEvent event) {
                return delegate.dispatchTrackballEvent(event);
            }

            @Override
            public boolean dispatchGenericMotionEvent(MotionEvent event) {
                return delegate.dispatchGenericMotionEvent(event);
            }

            @Override
            public boolean dispatchPopulateAccessibilityEvent(AccessibilityEvent event) {
                return delegate.dispatchPopulateAccessibilityEvent(event);
            }

            @Nullable
            @Override
            public View onCreatePanelView(int featureId) {
                return delegate.onCreatePanelView(featureId);
            }

            @Override
            public boolean onCreatePanelMenu(int featureId, @NonNull Menu menu) {
                return delegate.onCreatePanelMenu(featureId, menu);
            }

            @Override
            public boolean onPreparePanel(int featureId, @Nullable View view, @NonNull Menu menu) {
                return delegate.onPreparePanel(featureId, view, menu);
            }

            @Override
            public boolean onMenuOpened(int featureId, @NonNull Menu menu) {
                return delegate.onMenuOpened(featureId, menu);
            }

            @Override
            public boolean onMenuItemSelected(int featureId, @NonNull MenuItem item) {
                return delegate.onMenuItemSelected(featureId, item);
            }

            @Override
            public void onWindowAttributesChanged(WindowManager.LayoutParams attributes) {
                delegate.onWindowAttributesChanged(attributes);
            }

            @Override
            public void onContentChanged() {
                delegate.onContentChanged();
            }

            @Override
            public void onWindowFocusChanged(boolean hasFocus) {
                delegate.onWindowFocusChanged(hasFocus);
            }

            @Override
            public void onAttachedToWindow() {
                delegate.onAttachedToWindow();
            }

            @Override
            public void onDetachedFromWindow() {
                delegate.onDetachedFromWindow();
            }

            @Override
            public void onPanelClosed(int featureId, @NonNull Menu menu) {
                delegate.onPanelClosed(featureId, menu);
            }

            @Override
            public boolean onSearchRequested() {
                return delegate.onSearchRequested();
            }

            @Override
            public boolean onSearchRequested(SearchEvent searchEvent) {
                return delegate.onSearchRequested(searchEvent);
            }

            @Nullable
            @Override
            public ActionMode onWindowStartingActionMode(ActionMode.Callback callback) {
                return delegate.onWindowStartingActionMode(callback);
            }

            @Nullable
            @Override
            public ActionMode onWindowStartingActionMode(ActionMode.Callback callback, int type) {
                return delegate.onWindowStartingActionMode(callback, type);
            }

            @Override
            public void onActionModeStarted(ActionMode mode) {
                delegate.onActionModeStarted(mode);
            }

            @Override
            public void onActionModeFinished(ActionMode mode) {
                delegate.onActionModeFinished(mode);
            }

            @Override
            public void onProvideKeyboardShortcuts(List<KeyboardShortcutGroup> data, @Nullable Menu menu, int deviceId) {
                delegate.onProvideKeyboardShortcuts(data, menu, deviceId);
            }

            @Override
            public void onPointerCaptureChanged(boolean hasCapture) {
                delegate.onPointerCaptureChanged(hasCapture);
            }
        }
}
