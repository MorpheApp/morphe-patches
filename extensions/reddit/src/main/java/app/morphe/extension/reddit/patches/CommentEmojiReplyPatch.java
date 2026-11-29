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
import android.app.Dialog;
import android.content.Context;
import android.content.SharedPreferences;
import android.content.res.ColorStateList;
import android.content.res.Configuration;
import android.graphics.Color;
import android.graphics.Rect;
import android.graphics.Typeface;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.os.Bundle;
import android.util.DisplayMetrics;
import android.util.TypedValue;
import android.view.ActionMode;
import android.view.Gravity;
import android.view.HapticFeedbackConstants;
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

import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;

import app.morphe.extension.reddit.settings.Settings;
import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import kotlin.coroutines.CoroutineContext;
import kotlin.coroutines.EmptyCoroutineContext;
import kotlin.jvm.functions.Function0;

/**
 * Press and hold a comment to reply with an emoji.
 */
@SuppressWarnings("unused")
public final class CommentEmojiReplyPatch {

    /**
     * Comment long-press action lambda. Interface and methods are added during patching.
     */
    public interface CommentAction {
        @Nullable
        String patch_getCommentId();

        @Nullable
        Object patch_getEventSink();
    }

    /**
     * Continuation passed to Reddit's createMarkdown coroutine.
     * The obfuscated Kotlin Continuation interface is added during patching.
     */
    public static final class ReplyCompletion {
        private final Context appContext;
        private final String parentCommentId;
        private final Object eventSink;
        private final String emoji;
        private boolean handled;

        ReplyCompletion(Context appContext, String parentCommentId, Object eventSink, String emoji) {
            this.appContext = appContext;
            this.parentCommentId = parentCommentId;
            this.eventSink = eventSink;
            this.emoji = emoji;
        }

        public CoroutineContext getContext() {
            return EmptyCoroutineContext.INSTANCE;
        }

        public void resumeWith(@Nullable Object result) {
            try {
                if (!markHandled()) {
                    return;
                }
                postResultToMain(appContext, parentCommentId, eventSink, emoji, result);
            } catch (Exception ex) {
                Logger.printException(() -> "resumeWith failure", ex);
            }
        }

        synchronized boolean markHandled() {
            if (handled) {
                return false;
            }
            handled = true;
            return true;
        }
    }

    private static final String PREFS_NAME = "morphe_comment_emoji_reply";
    private static final String COUNT_PREFIX = "count_";
    private static final String TS_PREFIX = "ts_";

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

    private static final int GRID_COLUMNS = 6;
    private static final long POPUP_ANIMATION_DURATION_MS = 150L;
    private static final float POPUP_INITIAL_SCALE = 0.82f;
    private static final int DARK_SURFACE_COLOR = 0xFF222426;
    private static final int LIGHT_SURFACE_COLOR = 0xFFFFFFFF;
    private static final int DARK_TEXT_COLOR = 0xFFE8EAED;
    private static final int LIGHT_TEXT_COLOR = 0xFF1A1A1A;
    private static final int DARK_BORDER_COLOR = 0x26FFFFFF;
    private static final int LIGHT_BORDER_COLOR = 0x18000000;
    private static final int OLED_LIFT_THRESHOLD = 24;
    private static final int RIPPLE_ALPHA = 38;
    private static final int PLUS_FILL_ALPHA = 22;
    private static final int HANDLE_ALPHA = 64;

    private static boolean lifecycleRegistered;
    @Nullable
    private static WeakReference<Activity> currentActivityRef;
    @Nullable
    private static WeakReference<Object> commentRepositoryRef;
    @Nullable
    private static WeakReference<PopupWindow> activePopupRef;
    @Nullable
    private static WeakReference<Dialog> activeDialogRef;
    @Nullable
    private static List<String> cachedTopEmojis;

    private static float lastTouchRawX;
    private static float lastTouchRawY;
    private static boolean hasTouchPoint;

    private CommentEmojiReplyPatch() {
    }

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
    public static void setCommentRepository(@Nullable Object repository) {
        if (repository != null) {
            commentRepositoryRef = new WeakReference<>(repository);
        }
    }

    /**
     * Injection point.
     */
    public static void onActivityResumed(@Nullable Activity activity) {
        try {
            if (activity == null || !Settings.COMMENT_EMOJI_REPLY.get()) {
                return;
            }
            currentActivityRef = new WeakReference<>(activity);
            wrapWindowCallback(activity);
            registerLifecycleCallbacks(activity.getApplication());
        } catch (Exception ex) {
            Logger.printException(() -> "onActivityResumed failure", ex);
        }
    }

    /**
     * Injection point.
     */
    @Nullable
    public static Function0<?> wrapLongPress(@Nullable Function0<?> original) {
        try {
            if (original == null || !Settings.COMMENT_EMOJI_REPLY.get()) {
                return original;
            }
            if (!(original instanceof CommentAction action)) {
                return original;
            }
            String commentId = action.patch_getCommentId();
            Object eventSink = action.patch_getEventSink();
            if (commentId == null || commentId.isEmpty() || eventSink == null) {
                return original;
            }
            return new LongPressWrapper(original, commentId, eventSink);
        } catch (Exception ex) {
            Logger.printException(() -> "wrapLongPress failure", ex);
            return original;
        }
    }

    /**
     * Starts creating a comment reply via Reddit's repository.
     */
    @SuppressWarnings("SameReturnValue")
    @Nullable
    public static Object startReply(Object repository, String parentId, String markdown, Object completion) {
        return null; // Modified during patching.
    }

    /**
     * @return If the coroutine return value is COROUTINE_SUSPENDED.
     */
    @SuppressWarnings("SameReturnValue")
    public static boolean isSuspended(@Nullable Object value) {
        return false; // Modified during patching.
    }

    /**
     * @return The created Comment from a successful repository result, or null.
     */
    @SuppressWarnings("SameReturnValue")
    @Nullable
    public static Object getCreatedComment(@Nullable Object result) {
        return null; // Modified during patching.
    }

    /**
     * Dispatches OnReceiveCommentReplyEvent into the comment event sink.
     */
    @SuppressWarnings("EmptyMethod")
    public static void dispatchReplyEvent(Object sink, Object comment, String parentId) {
        // Modified during patching.
    }

    private static final class LongPressWrapper implements Function0<Object> {
        private final Function0<?> original;
        private final String commentId;
        private final Object eventSink;

        LongPressWrapper(Function0<?> original, String commentId, Object eventSink) {
            this.original = original;
            this.commentId = commentId;
            this.eventSink = eventSink;
        }

        @Override
        public Object invoke() {
            try {
                if (Settings.COMMENT_EMOJI_REPLY.get()) {
                    showEmojiBarOnMain(commentId, eventSink);
                    return null;
                }
            } catch (Exception ex) {
                Logger.printException(() -> "LongPressWrapper invoke failure", ex);
            }
            return original.invoke();
        }
    }

    private static void registerLifecycleCallbacks(@Nullable Application app) {
        if (app == null || lifecycleRegistered) {
            return;
        }
        lifecycleRegistered = true;
        app.registerActivityLifecycleCallbacks(new Application.ActivityLifecycleCallbacks() {
            @Override
            public void onActivityCreated(@NonNull Activity a, @Nullable Bundle savedInstanceState) {
            }

            @Override
            public void onActivityStarted(@NonNull Activity a) {
            }

            @Override
            public void onActivityResumed(@NonNull Activity a) {
                try {
                    if (!Settings.COMMENT_EMOJI_REPLY.get()) {
                        return;
                    }
                    currentActivityRef = new WeakReference<>(a);
                    wrapWindowCallback(a);
                } catch (Exception ex) {
                    Logger.printException(() -> "lifecycle onActivityResumed failure", ex);
                }
            }

            @Override
            public void onActivityPaused(@NonNull Activity a) {
                try {
                    WeakReference<Activity> ref = currentActivityRef;
                    if (ref != null && ref.get() == a) {
                        currentActivityRef = null;
                        dismissActivePopups();
                    }
                } catch (Exception ex) {
                    Logger.printException(() -> "lifecycle onActivityPaused failure", ex);
                }
            }

            @Override
            public void onActivityStopped(@NonNull Activity a) {
            }

            @Override
            public void onActivitySaveInstanceState(@NonNull Activity a, @NonNull Bundle outState) {
            }

            @Override
            public void onActivityDestroyed(@NonNull Activity a) {
            }
        });
    }

    private static void wrapWindowCallback(Activity activity) {
        Window window = activity.getWindow();
        if (window == null) {
            return;
        }
        Window.Callback existing = window.getCallback();
        if (existing == null || existing instanceof TouchTrackingCallback) {
            return;
        }
        window.setCallback(new TouchTrackingCallback(existing));
    }

    private static final class TouchTrackingCallback implements Window.Callback {
        private final Window.Callback delegate;

        TouchTrackingCallback(Window.Callback delegate) {
            this.delegate = delegate;
        }

        @Override
        public boolean dispatchTouchEvent(MotionEvent event) {
            try {
                if (event != null
                        && event.getActionMasked() == MotionEvent.ACTION_DOWN
                        && Settings.COMMENT_EMOJI_REPLY.get()) {
                    lastTouchRawX = event.getRawX();
                    lastTouchRawY = event.getRawY();
                    hasTouchPoint = true;
                }
            } catch (Exception ex) {
                Logger.printException(() -> "dispatchTouchEvent failure", ex);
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
        public void onProvideKeyboardShortcuts(
                List<KeyboardShortcutGroup> data,
                @Nullable Menu menu,
                int deviceId) {
            delegate.onProvideKeyboardShortcuts(data, menu, deviceId);
        }

        @Override
        public void onPointerCaptureChanged(boolean hasCapture) {
            delegate.onPointerCaptureChanged(hasCapture);
        }
    }

    @Nullable
    private static Activity getCurrentActivity() {
        WeakReference<Activity> ref = currentActivityRef;
        if (ref == null) {
            return null;
        }
        Activity activity = ref.get();
        if (activity == null || activity.isFinishing() || activity.isDestroyed()) {
            return null;
        }
        return activity;
    }

    private static void dismissActivePopups() {
        WeakReference<PopupWindow> popupRef = activePopupRef;
        activePopupRef = null;
        if (popupRef != null) {
            PopupWindow popup = popupRef.get();
            if (popup != null && popup.isShowing()) {
                try {
                    popup.dismiss();
                } catch (Exception ex) {
                    Logger.printException(() -> "popup dismiss failure", ex);
                }
            }
        }
        WeakReference<Dialog> dialogRef = activeDialogRef;
        activeDialogRef = null;
        if (dialogRef != null) {
            Dialog dialog = dialogRef.get();
            if (dialog != null && dialog.isShowing()) {
                try {
                    dialog.dismiss();
                } catch (Exception ex) {
                    Logger.printException(() -> "dialog dismiss failure", ex);
                }
            }
        }
    }

    private static void showEmojiBarOnMain(String commentId, Object eventSink) {
        Utils.runOnMainThreadNowOrLater(() -> showEmojiBar(commentId, eventSink));
    }

    private static void showEmojiBar(String commentId, Object eventSink) {
        try {
            Activity activity = getCurrentActivity();
            if (activity == null) {
                return;
            }
            Window window = activity.getWindow();
            View decorView = window != null ? window.getDecorView() : null;
            if (decorView == null || decorView.getWindowToken() == null) {
                return;
            }

            dismissActivePopups();

            int[] colors = resolveSurfaceColors(activity);
            final int surfaceColor = colors[0];
            final int textColor = colors[1];
            final int borderColor = colors[2];

            final int shadowPad = dp(activity, 12);
            FrameLayout wrapper = new FrameLayout(activity);
            wrapper.setClipToPadding(false);
            wrapper.setClipChildren(false);
            wrapper.setPadding(shadowPad, shadowPad, shadowPad, shadowPad);

            LinearLayout pill = new LinearLayout(activity);
            pill.setOrientation(LinearLayout.HORIZONTAL);
            pill.setGravity(Gravity.CENTER_VERTICAL);
            final int hPad = dp(activity, 8);
            final int vPad = dp(activity, 4);
            pill.setPadding(hPad, vPad, hPad, vPad);

            GradientDrawable pillBg = new GradientDrawable();
            pillBg.setShape(GradientDrawable.RECTANGLE);
            pillBg.setCornerRadius(dp(activity, 24));
            pillBg.setColor(surfaceColor);
            pillBg.setStroke(dp(activity, 1), borderColor);
            pill.setBackground(pillBg);
            pill.setElevation(dp(activity, 8));

            PopupWindow popup = new PopupWindow(
                    wrapper,
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    true
            );
            popup.setOutsideTouchable(true);
            popup.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
            popup.setElevation(0f);

            final int targetSize = dp(activity, 44);
            final int rippleColor = Color.argb(
                    RIPPLE_ALPHA, Color.red(textColor), Color.green(textColor), Color.blue(textColor));

            List<String> topEmojis = getTopEmojis(activity);
            for (String emoji : topEmojis) {
                TextView emojiView = new TextView(activity);
                emojiView.setLayoutParams(new LinearLayout.LayoutParams(targetSize, targetSize));
                emojiView.setGravity(Gravity.CENTER);
                emojiView.setIncludeFontPadding(false);
                emojiView.setText(emoji);
                emojiView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 26f);
                emojiView.setBackground(createCircleRipple(0, rippleColor));
                emojiView.setOnClickListener(v -> {
                    try {
                        dismissActivePopups();
                        onEmojiPicked(activity, commentId, eventSink, emoji);
                    } catch (Exception ex) {
                        Logger.printException(() -> "emoji click failure", ex);
                    }
                });
                pill.addView(emojiView);
            }

            TextView plusView = createPlusButton(activity, textColor, rippleColor, commentId, eventSink);
            pill.addView(plusView);

            wrapper.addView(pill, new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
            ));

            wrapper.measure(
                    View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED),
                    View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED)
            );
            final int pillW = wrapper.getMeasuredWidth() - 2 * shadowPad;
            final int pillH = wrapper.getMeasuredHeight() - 2 * shadowPad;

            Rect visibleFrame = new Rect();
            decorView.getWindowVisibleDisplayFrame(visibleFrame);
            if (visibleFrame.width() <= 0 || visibleFrame.height() <= 0) {
                DisplayMetrics dm = activity.getResources().getDisplayMetrics();
                visibleFrame.set(0, 0, dm.widthPixels, dm.heightPixels);
            }

            final float touchX = hasTouchPoint ? lastTouchRawX : visibleFrame.centerX();
            final float touchY = hasTouchPoint ? lastTouchRawY : visibleFrame.centerY();

            final int screenMargin = dp(activity, 10);
            final int minPillX = visibleFrame.left + screenMargin;
            final int maxPillX = Math.max(minPillX, visibleFrame.right - screenMargin - pillW);
            int pillX = Math.round(touchX - pillW / 2f);
            pillX = Math.max(minPillX, Math.min(maxPillX, pillX));

            final int minPillY = visibleFrame.top + screenMargin;
            final int maxPillY = Math.max(minPillY, visibleFrame.bottom - screenMargin - pillH);
            final int offsetAbove = dp(activity, 64);
            int pillY = Math.round(touchY - offsetAbove - pillH / 2f);
            if (pillY < minPillY) {
                pillY = Math.round(touchY + dp(activity, 36));
            }
            pillY = Math.max(minPillY, Math.min(maxPillY, pillY));

            activePopupRef = new WeakReference<>(popup);
            popup.setOnDismissListener(() -> {
                try {
                    WeakReference<PopupWindow> ref = activePopupRef;
                    if (ref != null && ref.get() == popup) {
                        activePopupRef = null;
                        hasTouchPoint = false;
                    }
                } catch (Exception ex) {
                    Logger.printException(() -> "popup onDismiss failure", ex);
                }
            });

            decorView.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS);
            popup.showAtLocation(decorView, Gravity.NO_GRAVITY, pillX - shadowPad, pillY - shadowPad);

            pill.setAlpha(0f);
            pill.setScaleX(POPUP_INITIAL_SCALE);
            pill.setScaleY(POPUP_INITIAL_SCALE);
            pill.animate()
                    .alpha(1f)
                    .scaleX(1f)
                    .scaleY(1f)
                    .setDuration(POPUP_ANIMATION_DURATION_MS)
                    .setInterpolator(new DecelerateInterpolator())
                    .start();
        } catch (Exception ex) {
            Logger.printException(() -> "showEmojiBar failure", ex);
        }
    }

    private static TextView createPlusButton(
            Activity activity,
            int textColor,
            int rippleColor,
            String commentId,
            Object eventSink) {
        final int plusCircleFill = Color.argb(
                PLUS_FILL_ALPHA, Color.red(textColor), Color.green(textColor), Color.blue(textColor));
        TextView plusView = new TextView(activity);
        plusView.setGravity(Gravity.CENTER);
        plusView.setIncludeFontPadding(false);
        plusView.setText("+");
        plusView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 22f);
        plusView.setTypeface(Typeface.DEFAULT_BOLD);
        plusView.setTextColor(textColor);
        String moreDesc = str("morphe_comment_emoji_reply_more");
        if (!moreDesc.isEmpty()) {
            plusView.setContentDescription(moreDesc);
        }

        final int circleInset = dp(activity, 4);
        GradientDrawable plusCircle = new GradientDrawable();
        plusCircle.setShape(GradientDrawable.OVAL);
        plusCircle.setColor(plusCircleFill);
        plusView.setBackground(new RippleDrawable(ColorStateList.valueOf(rippleColor), plusCircle, plusCircle));

        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                dp(activity, 36),
                dp(activity, 36)
        );
        params.setMargins(circleInset, circleInset, circleInset, circleInset);
        plusView.setLayoutParams(params);
        plusView.setOnClickListener(v -> {
            try {
                dismissActivePopups();
                showEmojiPickerDialog(activity, commentId, eventSink);
            } catch (Exception ex) {
                Logger.printException(() -> "plus button click failure", ex);
            }
        });
        return plusView;
    }

    private static void showEmojiPickerDialog(Activity activity, String commentId, Object eventSink) {
        try {
            if (activity.isFinishing() || activity.isDestroyed()) {
                return;
            }
            int[] colors = resolveSurfaceColors(activity);
            final int surfaceColor = colors[0];
            final int textColor = colors[1];
            final int borderColor = colors[2];

            Dialog dialog = new Dialog(activity);
            dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);

            LinearLayout container = new LinearLayout(activity);
            container.setOrientation(LinearLayout.VERTICAL);
            container.setPadding(dp(activity, 12), dp(activity, 10), dp(activity, 12), dp(activity, 16));

            GradientDrawable sheetBg = new GradientDrawable();
            sheetBg.setShape(GradientDrawable.RECTANGLE);
            final float r = dp(activity, 20);
            sheetBg.setCornerRadii(new float[]{r, r, r, r, 0f, 0f, 0f, 0f});
            sheetBg.setColor(surfaceColor);
            sheetBg.setStroke(dp(activity, 1), borderColor);
            container.setBackground(sheetBg);

            View handle = new View(activity);
            LinearLayout.LayoutParams handleParams = new LinearLayout.LayoutParams(dp(activity, 36), dp(activity, 4));
            handleParams.gravity = Gravity.CENTER_HORIZONTAL;
            handleParams.bottomMargin = dp(activity, 10);
            handle.setLayoutParams(handleParams);
            GradientDrawable handleBg = new GradientDrawable();
            handleBg.setShape(GradientDrawable.RECTANGLE);
            handleBg.setCornerRadius(dp(activity, 2));
            handleBg.setColor(Color.argb(
                    HANDLE_ALPHA, Color.red(textColor), Color.green(textColor), Color.blue(textColor)));
            handle.setBackground(handleBg);
            container.addView(handle);

            String title = str("morphe_comment_emoji_reply_more");
            if (!title.isEmpty()) {
                TextView titleView = new TextView(activity);
                LinearLayout.LayoutParams titleParams = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT
                );
                titleParams.setMargins(dp(activity, 6), 0, dp(activity, 6), dp(activity, 8));
                titleView.setLayoutParams(titleParams);
                titleView.setText(title);
                titleView.setTextColor(textColor);
                titleView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f);
                titleView.setTypeface(Typeface.DEFAULT_BOLD);
                container.addView(titleView);
            }

            DisplayMetrics dm = activity.getResources().getDisplayMetrics();
            final int maxScrollHeight = Math.max(
                    dp(activity, 140),
                    Math.min(dp(activity, 360), (int) (dm.heightPixels * 0.45f)));

            ScrollView scrollView = new ScrollView(activity);
            scrollView.setLayoutParams(new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    maxScrollHeight
            ));

            LinearLayout grid = new LinearLayout(activity);
            grid.setOrientation(LinearLayout.VERTICAL);

            final int cellHeight = dp(activity, 48);
            final int rippleColor = Color.argb(
                    RIPPLE_ALPHA, Color.red(textColor), Color.green(textColor), Color.blue(textColor));

            LinearLayout currentRow = null;
            for (int i = 0; i < PICKER_EMOJIS.length; i++) {
                if (i % GRID_COLUMNS == 0) {
                    currentRow = new LinearLayout(activity);
                    currentRow.setOrientation(LinearLayout.HORIZONTAL);
                    currentRow.setLayoutParams(new LinearLayout.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT,
                            ViewGroup.LayoutParams.WRAP_CONTENT
                    ));
                    grid.addView(currentRow);
                }
                String emoji = PICKER_EMOJIS[i];
                TextView cell = new TextView(activity);
                cell.setLayoutParams(new LinearLayout.LayoutParams(0, cellHeight, 1f));
                cell.setGravity(Gravity.CENTER);
                cell.setIncludeFontPadding(false);
                cell.setText(emoji);
                cell.setTextSize(TypedValue.COMPLEX_UNIT_SP, 26f);
                cell.setBackground(createCircleRipple(0, rippleColor));
                cell.setOnClickListener(v -> {
                    try {
                        dismissActivePopups();
                        onEmojiPicked(activity, commentId, eventSink, emoji);
                    } catch (Exception ex) {
                        Logger.printException(() -> "picker emoji click failure", ex);
                    }
                });
                currentRow.addView(cell);
            }

            scrollView.addView(grid);
            container.addView(scrollView);

            final int sheetWidth = Math.min(dm.widthPixels, dp(activity, 480));
            dialog.setContentView(container);
            dialog.setCanceledOnTouchOutside(true);
            Window dialogWindow = dialog.getWindow();
            if (dialogWindow != null) {
                dialogWindow.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
                dialogWindow.setGravity(Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL);
                dialogWindow.setLayout(sheetWidth, ViewGroup.LayoutParams.WRAP_CONTENT);
            }

            activeDialogRef = new WeakReference<>(dialog);
            dialog.setOnDismissListener(d -> {
                try {
                    WeakReference<Dialog> ref = activeDialogRef;
                    if (ref != null && ref.get() == dialog) {
                        activeDialogRef = null;
                    }
                } catch (Exception ex) {
                    Logger.printException(() -> "dialog onDismiss failure", ex);
                }
            });
            dialog.show();
        } catch (Exception ex) {
            Logger.printException(() -> "showEmojiPickerDialog failure", ex);
        }
    }

    private static List<String> getTopEmojis(Context context) {
        if (cachedTopEmojis != null) {
            return cachedTopEmojis;
        }
        List<String> result = new ArrayList<>(DEFAULT_EMOJIS.length);
        try {
            SharedPreferences prefs = context.getApplicationContext()
                    .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
            Map<String, ?> all = prefs.getAll();
            List<EmojiScore> scored = new ArrayList<>();
            for (Map.Entry<String, ?> entry : all.entrySet()) {
                String key = entry.getKey();
                if (key != null && key.startsWith(COUNT_PREFIX) && entry.getValue() instanceof Number countVal) {
                    final int count = countVal.intValue();
                    if (count > 0) {
                        String emoji = key.substring(COUNT_PREFIX.length());
                        Object tsObj = all.get(TS_PREFIX + emoji);
                        final long ts = tsObj instanceof Number tsVal ? tsVal.longValue() : 0L;
                        scored.add(new EmojiScore(emoji, count, ts));
                    }
                }
            }
            scored.sort((a, b) -> {
                if (b.count != a.count) {
                    return Integer.compare(b.count, a.count);
                }
                return Long.compare(b.timestamp, a.timestamp);
            });
            for (EmojiScore item : scored) {
                if (!result.contains(item.emoji)) {
                    result.add(item.emoji);
                    if (result.size() == DEFAULT_EMOJIS.length) {
                        cachedTopEmojis = result;
                        return result;
                    }
                }
            }
        } catch (Exception ex) {
            Logger.printException(() -> "getTopEmojis failure", ex);
        }
        for (String def : DEFAULT_EMOJIS) {
            if (!result.contains(def)) {
                result.add(def);
                if (result.size() == DEFAULT_EMOJIS.length) {
                    break;
                }
            }
        }
        cachedTopEmojis = result;
        return result;
    }

    private static final class EmojiScore {
        final String emoji;
        final int count;
        final long timestamp;

        EmojiScore(String emoji, int count, long timestamp) {
            this.emoji = emoji;
            this.count = count;
            this.timestamp = timestamp;
        }
    }

    private static void recordEmojiUsage(Context context, String emoji) {
        try {
            SharedPreferences prefs = context.getApplicationContext()
                    .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
            final int nextCount = prefs.getInt(COUNT_PREFIX + emoji, 0) + 1;
            prefs.edit()
                    .putInt(COUNT_PREFIX + emoji, nextCount)
                    .putLong(TS_PREFIX + emoji, System.currentTimeMillis())
                    .apply();
            cachedTopEmojis = null;
            getTopEmojis(context);
        } catch (Exception ex) {
            Logger.printException(() -> "recordEmojiUsage failure", ex);
        }
    }

    private static void onEmojiPicked(
            Context context,
            String commentId,
            Object eventSink,
            String emoji) {
        Context appContext = context.getApplicationContext();
        recordEmojiUsage(appContext, emoji);

        Object repo = commentRepositoryRef != null ? commentRepositoryRef.get() : null;
        if (repo == null) {
            showFailureToast();
            return;
        }

        ReplyCompletion completion = new ReplyCompletion(appContext, commentId, eventSink, emoji);
        try {
            Object ret = startReply(repo, commentId, emoji, completion);
            if (!isSuspended(ret) && completion.markHandled()) {
                postResultToMain(appContext, commentId, eventSink, emoji, ret);
            }
        } catch (Exception ex) {
            Logger.printException(() -> "onEmojiPicked failure", ex);
            if (completion.markHandled()) {
                showFailureToast();
            }
        }
    }

    private static void postResultToMain(
            Context appContext,
            String parentCommentId,
            Object eventSink,
            String emoji,
            @Nullable Object result) {
        Utils.runOnMainThreadNowOrLater(
                () -> handlePostResult(parentCommentId, eventSink, emoji, result));
    }

    private static void handlePostResult(
            String parentCommentId,
            Object eventSink,
            String emoji,
            @Nullable Object result) {
        if (result == null) {
            showFailureToast();
            return;
        }

        Object comment = getCreatedComment(result);
        if (comment == null) {
            showFailureToast();
            return;
        }

        try {
            dispatchReplyEvent(eventSink, comment, parentCommentId);
        } catch (Exception ex) {
            Logger.printException(() -> "dispatchReplyEvent failure", ex);
        }
        showSuccessToast(emoji);
    }

    private static void showSuccessToast(String emoji) {
        Utils.runOnMainThreadNowOrLater(
                () -> Utils.showToastShort(str("morphe_comment_emoji_reply_sent", emoji)));
    }

    private static void showFailureToast() {
        Utils.runOnMainThreadNowOrLater(
                () -> Utils.showToastShort(str("morphe_comment_emoji_reply_failed")));
    }

    private static int[] resolveSurfaceColors(Context context) {
        int bgColor = resolveColor(context, android.R.attr.colorBackgroundFloating);
        if (bgColor == 0 || Color.alpha(bgColor) < 255) {
            bgColor = resolveColor(context, android.R.attr.colorBackground);
        }
        if (bgColor == 0 || Color.alpha(bgColor) < 255) {
            bgColor = resolveColor(context, android.R.attr.windowBackground);
        }

        final boolean nightMode = (context.getResources().getConfiguration().uiMode
                & Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES;
        if (bgColor == 0 || Color.alpha(bgColor) < 255) {
            bgColor = nightMode ? DARK_SURFACE_COLOR : LIGHT_SURFACE_COLOR;
        } else {
            bgColor = 0xFF000000 | (bgColor & 0x00FFFFFF);
        }

        final int r = Color.red(bgColor);
        final int g = Color.green(bgColor);
        final int b = Color.blue(bgColor);
        final double luminance = (0.299 * r + 0.587 * g + 0.114 * b) / 255.0;
        final boolean darkSurface = luminance < 0.5;
        if (darkSurface && r < OLED_LIFT_THRESHOLD && g < OLED_LIFT_THRESHOLD && b < OLED_LIFT_THRESHOLD) {
            // Lift pure black surfaces slightly so the floating pill stays distinct from OLED backgrounds.
            bgColor = DARK_SURFACE_COLOR;
        }

        int textColor = resolveColor(context, android.R.attr.textColorPrimary);
        if (textColor == 0) {
            textColor = darkSurface ? DARK_TEXT_COLOR : LIGHT_TEXT_COLOR;
        }
        final int borderColor = darkSurface ? DARK_BORDER_COLOR : LIGHT_BORDER_COLOR;
        return new int[]{bgColor, textColor, borderColor};
    }

    private static int resolveColor(Context context, int attr) {
        TypedValue typedValue = new TypedValue();
        if (context.getTheme().resolveAttribute(attr, typedValue, true)) {
            if (typedValue.type >= TypedValue.TYPE_FIRST_COLOR_INT
                    && typedValue.type <= TypedValue.TYPE_LAST_COLOR_INT) {
                return typedValue.data;
            }
            if (typedValue.resourceId != 0) {
                try {
                    return context.getColor(typedValue.resourceId);
                } catch (Exception ex) {
                    Logger.printException(() -> "resolveColor failure", ex);
                }
            }
        }
        return 0;
    }

    private static RippleDrawable createCircleRipple(int fillColor, int rippleColor) {
        GradientDrawable mask = new GradientDrawable();
        mask.setShape(GradientDrawable.OVAL);
        mask.setColor(Color.WHITE);
        GradientDrawable content = null;
        if (fillColor != 0) {
            content = new GradientDrawable();
            content.setShape(GradientDrawable.OVAL);
            content.setColor(fillColor);
        }
        return new RippleDrawable(ColorStateList.valueOf(rippleColor), content, mask);
    }

    private static int dp(Context context, float dp) {
        return (int) TypedValue.applyDimension(
                TypedValue.COMPLEX_UNIT_DIP,
                dp,
                context.getResources().getDisplayMetrics()
        );
    }
}
