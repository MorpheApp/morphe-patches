/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/6339
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.settings.preference;

import static app.morphe.extension.shared.StringRef.str;

import android.annotation.SuppressLint;
import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Typeface;
import android.graphics.drawable.InsetDrawable;
import android.os.Bundle;
import android.preference.Preference;
import android.util.AttributeSet;
import android.util.DisplayMetrics;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.HapticFeedbackConstants;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.accessibility.AccessibilityNodeInfo;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.settings.BooleanSetting;
import app.morphe.extension.shared.settings.IntegerSetting;
import app.morphe.extension.shared.settings.Setting;
import app.morphe.extension.shared.settings.StringSetting;
import app.morphe.extension.shared.settings.preference.AbstractPreferenceFragment;
import app.morphe.extension.shared.settings.preference.SeekBarPreference;
import app.morphe.extension.shared.theme.ThemeUtils;
import app.morphe.extension.shared.ui.CustomDialog;
import app.morphe.extension.shared.ui.Dim;
import app.morphe.extension.youtube.patches.LegacyPlayerControlsPatch;
import app.morphe.extension.youtube.settings.Settings;
import app.morphe.extension.youtube.videoplayer.PlayerButton;
import app.morphe.extension.youtube.videoplayer.PlayerButtonsLayout;
import app.morphe.extension.youtube.videoplayer.PlayerIcons;
import app.morphe.extension.youtube.videoplayer.PlayerOverlayButton;

/**
 * Moves the player buttons by dragging them in a small picture of the player.
 * Only has the buttons that are turned on.
 */
@SuppressWarnings({"unused", "deprecation"})
public final class PlayerButtonsLayoutPreference extends Preference {

    // Preferences are compared by subtracting the order, which must not overflow.
    private static final int PINNED_TO_TOP_ORDER = -10_000;

    @Nullable
    private PlayerView playerView;

    public PlayerButtonsLayoutPreference(Context context, AttributeSet attrs) {
        super(context, attrs);
        setSelectable(false);
        setPersistent(false);
    }

    /**
     * The screen is sorted by title, but the picture belongs above the buttons it shows.
     * The first order is the place in the XML, which must be kept until the preferences are translated.
     */
    @Override
    public void setOrder(int order) {
        super.setOrder(getOrder() == DEFAULT_ORDER ? order : PINNED_TO_TOP_ORDER);
    }

    @SuppressLint("MissingSuperCall")
    @Override
    protected View onCreateView(ViewGroup parent) {
        Context context = getContext();
        playerView = new PlayerView(context, getSummary());

        FrameLayout container = new FrameLayout(context);
        container.setPadding(Dim.dp16, Dim.dp8, Dim.dp16, Dim.dp8);
        container.addView(playerView);
        return container;
    }

    @Override
    protected void onBindView(View view) {
        super.onBindView(view);
        if (playerView != null) {
            playerView.refresh();
        }
    }

    /**
     * Buttons of the app, which cannot be moved but can be hidden, and then leave their space to the others.
     */
    private enum AppButton {
        COLLAPSE(Settings.HIDE_COLLAPSE_BUTTON,
                "yt_outline_chevron_down_white_24", "yt_outline_experimental_chevron_down_black_24"),
        AUTOPLAY(Settings.HIDE_AUTOPLAY_BUTTON,
                "quantum_ic_play_circle_filled_white_36", "quantum_ic_play_circle_filled_white_36"),
        CAST(Settings.HIDE_CAST_BUTTON, "morphe_player_cast",
                "yt_outline_chromecast_white_24", "yt_outline_experimental_chromecast_black_24"),
        CAPTIONS(Settings.HIDE_CAPTIONS_BUTTON, "morphe_player_captions_off",
                "quantum_ic_closed_caption_off_white_24", "yt_outline_experimental_closed_captions_black_24"),
        SETTINGS(Settings.HIDE_SETTINGS_BUTTON, "morphe_player_settings",
                "yt_outline_gear_white_24", "yt_outline_experimental_gear_black_24"),
        FULLSCREEN(Settings.HIDE_FULLSCREEN_BUTTON, "morphe_fullscreen_enter",
                "yt_outline_screen_full_white_24", "yt_outline_experimental_player_full_enter_black_24");

        /**
         * Buttons at the end of the top, from right to left.
         */
        static final AppButton[] TOP_END = {SETTINGS, CAPTIONS, CAST, AUTOPLAY};

        private final BooleanSetting hideSetting;
        private final String styleBaseName;
        private final String regularIconName;
        private final String boldIconName;

        /**
         * For a button the player icon styles have no icon for.
         */
        AppButton(BooleanSetting hideSetting, String regularIconName, String boldIconName) {
            this(hideSetting, regularIconName, regularIconName, boldIconName);
        }

        AppButton(BooleanSetting hideSetting, String styleBaseName, String regularIconName, String boldIconName) {
            this.hideSetting = hideSetting;
            this.styleBaseName = styleBaseName;
            this.regularIconName = regularIconName;
            this.boldIconName = boldIconName;
        }

        boolean isShown() {
            return !hideSetting.get();
        }

        int getIconId() {
            return PlayerIcons.id(styleBaseName, regularIconName, boldIconName);
        }
    }

    @SuppressLint("ViewConstructor")
    private static final class PlayerView extends FrameLayout {
        // Not black, so the dark circles of the bottom buttons can be seen.
        private static final int BACKGROUND_COLOR = 0xFF3D3D3D;
        private static final int BORDER_ALPHA = 0x33;
        private static final int HINT_COLOR = 0xB3FFFFFF;
        private static final int DROP_ROW_COLOR = 0x22FFFFFF;
        private static final int SEEKBAR_COLOR = 0x66FFFFFF;
        private static final int SEEKBAR_PLAYED_COLOR = 0xFFFF0033;
        private static final float SEEKBAR_PLAYED_FRACTION = 0.3f;

        /**
         * The buttons of the app are dimmed because they cannot be moved.
         */
        private static final int APP_BUTTON_ICON_ALPHA = 0x66;
        private static final float DRAG_SCALE = 1.3f;
        private static final int ANIMATION_DURATION = 150;

        private static final int BUTTON_SIZE = Dim.dp40;
        private static final int ICON_PADDING = Dim.dp(9);
        private static final int CIRCLE_INSET = Dim.dp4;
        private static final int ROW_MARGIN = Dim.dp4;
        private static final int PLAYER_FULLSCREEN_BUTTON_WIDTH = Dim.dp(60);
        private static final int SEEKBAR_BOTTOM_MARGIN = Dim.dp8;
        private static final String TIME_TEXT = "0:00 / 10:35";
        private static final int TIME_HEIGHT = Dim.dp(22);
        private static final int TIME_PADDING = Dim.dp8;

        private final StringSetting setting = Settings.PLAYER_BUTTONS_LAYOUT;
        private PlayerButtonsLayout layout = PlayerButtonsLayout.load();
        private final Map<PlayerButton, View> buttonViews = new EnumMap<>(PlayerButton.class);
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint timePaint = new Paint(Paint.ANTI_ALIAS_FLAG);

        private final Map<AppButton, View> appButtonViews = new EnumMap<>(AppButton.class);
        private final TextView hintView;
        private final CharSequence hint;
        private final View resetButton;

        @Nullable
        private PlayerButton dragged;
        /**
         * Where the dragged button is held, from its center.
         */
        private float dragOffsetX;
        private float dragOffsetY;

        /**
         * Buttons appear when they are turned on below the picture. Kept in a field,
         * because the preferences only hold a weak reference.
         */
        private final SharedPreferences.OnSharedPreferenceChangeListener settingsListener =
                (preferences, key) -> {
                    // The layout itself only changes here, where it is already refreshed.
                    if (!setting.key.equals(key)) {
                        post(this::refresh);
                    }
                };

        PlayerView(Context context, CharSequence hint) {
            super(context);
            this.hint = hint;
            setWillNotDraw(false);
            // The player has the buttons of the app at the same sides in this picture for every language.
            //noinspection WrongConstant
            setLayoutDirection(View.LAYOUT_DIRECTION_LTR);

            // Also the custom font of the Custom font patch, which a paint without a typeface does not use.
            timePaint.setTypeface(Typeface.DEFAULT);
            timePaint.setTextSize(Dim.dp(12));
            timePaint.setColor(Utils.withAlpha(Color.WHITE, APP_BUTTON_ICON_ALPHA));

            for (AppButton button : AppButton.values()) {
                ImageView view = createIconView(button.getIconId());
                view.setImageAlpha(APP_BUTTON_ICON_ALPHA);
                view.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
                appButtonViews.put(button, view);
                addView(view, new LayoutParams(BUTTON_SIZE, BUTTON_SIZE));
            }

            hintView = new TextView(context);
            hintView.setTextColor(HINT_COLOR);
            hintView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
            hintView.setGravity(Gravity.CENTER);

            resetButton = CustomDialog.createButton(context, str("morphe_settings_reset"), this::reset);
            LinearLayout.LayoutParams resetParams = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT, Dim.dp32);
            resetParams.topMargin = Dim.dp6;

            LinearLayout center = new LinearLayout(context);
            center.setOrientation(LinearLayout.VERTICAL);
            center.setGravity(Gravity.CENTER_HORIZONTAL);
            center.addView(hintView);
            center.addView(resetButton, resetParams);
            LayoutParams centerParams = new LayoutParams(
                    LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT, Gravity.CENTER);
            centerParams.leftMargin = centerParams.rightMargin = Dim.dp16;
            // The seekbar leaves less space at the bottom.
            centerParams.bottomMargin = SEEKBAR_BOTTOM_MARGIN;
            addView(center, centerParams);
        }

        @Override
        protected void onAttachedToWindow() {
            super.onAttachedToWindow();
            Setting.preferences.preferences.registerOnSharedPreferenceChangeListener(settingsListener);
        }

        @Override
        protected void onDetachedFromWindow() {
            Setting.preferences.preferences.unregisterOnSharedPreferenceChangeListener(settingsListener);
            super.onDetachedFromWindow();
        }

        /**
         * Shows the saved layout, with the buttons that are turned on now.
         */
        void refresh() {
            if (dragged != null) return;
            layout = PlayerButtonsLayout.load();

            List<PlayerButton> shown = new ArrayList<>(layout.getShownButtons(true));
            shown.addAll(layout.getShownButtons(false));

            buttonViews.entrySet().removeIf(entry -> {
                if (shown.contains(entry.getKey())) return false;
                removeView(entry.getValue());
                return true;
            });

            for (PlayerButton button : shown) {
                if (!buttonViews.containsKey(button)) {
                    View view = createButtonView(button);
                    buttonViews.put(button, view);
                    addView(view, new LayoutParams(BUTTON_SIZE, BUTTON_SIZE));
                }
            }

            updateHint();
            resetButton.setVisibility(setting.isSetToDefault() ? GONE : VISIBLE);
            if (getWidth() != 0) placeButtons(true);
            invalidate();
        }

        private void updateHint() {
            final boolean overlapping = isOverlapping(true) || isOverlapping(false);
            hintView.setTextColor(overlapping ? Color.WHITE : HINT_COLOR);
            if (overlapping) {
                hintView.setText(str("morphe_player_buttons_layout_overlapping"));
            } else {
                hintView.setText(buttonViews.isEmpty() ? str("morphe_player_buttons_layout_empty") : hint);
            }
        }

        /**
         * @return If the visible parts of the buttons cover each other, the icons at the top
         *         and the circles at the bottom.
         */
        private boolean isOverlapping(boolean isTop) {
            if (getWidth() == 0) return false;
            final int visibleSize = BUTTON_SIZE - 2 * (isTop ? ICON_PADDING : CIRCLE_INSET);
            return slotWidth(isTop, layout.getShownButtons(isTop).size()) < visibleSize;
        }

        private void reset() {
            save(setting.defaultValue);
            refresh();
        }

        private void save(String newValue) {
            // The default layout is saved as the default value, so later changes of the default order apply.
            if (newValue.equals(PlayerButtonsLayout.parse(setting.defaultValue).serialize())) {
                newValue = setting.defaultValue;
            }
            if (!newValue.equals(setting.get())) {
                setting.save(newValue);
                // The buttons are placed when the player is created.
                AbstractPreferenceFragment.setRestartNeeded();
            }
        }

        private ImageView createIconView(int iconId) {
            ImageView view = new ImageView(getContext());
            view.setScaleType(ImageView.ScaleType.FIT_CENTER);
            addCircle(view, ICON_PADDING);
            view.setImageResource(iconId);
            view.setColorFilter(Color.WHITE);
            return view;
        }

        private View createButtonView(PlayerButton button) {
            final View view;
            if (button.iconBaseName != null) {
                view = createIconView(button.getIconId());
            } else {
                TextView text = new TextView(getContext());
                PlayerIcons.styleText(text);
                text.setTextSize(TypedValue.COMPLEX_UNIT_PX, Dim.dp(13));
                text.setGravity(Gravity.CENTER);
                text.setSingleLine(true);
                addCircle(text, 0);
                text.setText(switch (button) {
                    case PLAYBACK_SPEED -> "1.0";
                    case VIDEO_QUALITY -> "HD";
                    case VIDEO_DELAY -> "0";
                    case AUTOPLAY -> str("morphe_autoplay_mode_entry_1");
                    default -> throw new IllegalStateException("Button has no text: " + button);
                });
                view = text;
            }

            view.setContentDescription(str(switch (button) {
                // Turned on by the setting of the whole feature, which has no title of its own.
                case NICONICO_COMMENTS -> "morphe_niconico_comments_screen_title";
                case VOICE_OVER_TRANSLATION -> "morphe_vot_screen_title";
                default -> button.setting.key + "_title";
            }));
            view.setFocusable(true);
            view.setAccessibilityDelegate(new MoveActionsDelegate(button));
            return view;
        }

        @Override
        protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
            final int height = MeasureSpec.getSize(widthMeasureSpec) * 9 / 16;
            super.onMeasure(widthMeasureSpec, MeasureSpec.makeMeasureSpec(height, MeasureSpec.EXACTLY));
        }

        @Override
        protected void onLayout(boolean changed, int left, int top, int right, int bottom) {
            super.onLayout(changed, left, top, right, bottom);
            if (!changed) return;

            placeButtons(false);
            // The text cannot change while the views are laid out.
            post(this::updateHint);
        }

        private float rowCenterY(boolean isTop) {
            final float offset = ROW_MARGIN + BUTTON_SIZE / 2f;
            // The bottom buttons are above the seekbar.
            return isTop ? offset : getHeight() - offset - SEEKBAR_BOTTOM_MARGIN;
        }

        /**
         * @return Right edge of the slots of the movable buttons of the row.
         */
        private float rowEnd(boolean isTop, int buttonCount) {
            if (isTop) {
                final int appButtons = shownTopEndButtons();
                return appButtons == 0
                        ? getWidth() - ROW_MARGIN
                        : topEdgeCenterX() - slotWidth(true, buttonCount) * (appButtons - 0.5f);
            }

            // Without the fullscreen button the first button is in its place.
            return fullscreenCenterX()
                    + slotWidth(false, buttonCount) * (AppButton.FULLSCREEN.isShown() ? -0.5f : 0.5f);
        }

        /**
         * Many buttons are placed closer together but keep their size, the same as in the player.
         */
        private float slotWidth(boolean isTop, int buttonCount) {
            if (isTop) {
                // The player also places its own buttons at the top closer together, and the one at the edge
                // keeps its place, so only half of it takes part.
                final float start = ROW_MARGIN + (AppButton.COLLAPSE.isShown() ? BUTTON_SIZE : 0);
                final int appButtons = shownTopEndButtons();
                if (appButtons == 0) {
                    return Math.min(BUTTON_SIZE, (getWidth() - ROW_MARGIN - start) / Math.max(1, buttonCount));
                }
                return Math.min(BUTTON_SIZE, (topEdgeCenterX() - start) / (buttonCount + appButtons - 0.5f));
            }

            final int extraButtons = AppButton.FULLSCREEN.isShown() ? buttonCount : buttonCount - 1;
            final float playerSlotWidth = fullscreenWidth()
                    * PlayerOverlayButton.getButtonWidthPercentage(extraButtons, false);
            // The player also places too many buttons closer together to keep them on the screen.
            final float available = fullscreenCenterX() - ROW_MARGIN - BUTTON_SIZE / 2f;
            return Math.min(playerSlotWidth, available / Math.max(1, extraButtons));
        }

        private static int shownTopEndButtons() {
            int count = 0;
            for (AppButton button : AppButton.TOP_END) {
                if (button.isShown()) count++;
            }
            return count;
        }

        /**
         * @return Center of the button of the app at the end of the top, which keeps its place.
         */
        private float topEdgeCenterX() {
            return getWidth() - ROW_MARGIN - BUTTON_SIZE / 2f;
        }

        /**
         * @return Width of the fullscreen button, which the player places the bottom buttons by,
         *         in the scale of this picture. The picture is the player in portrait, where space is tight.
         */
        private float fullscreenWidth() {
            DisplayMetrics metrics = getResources().getDisplayMetrics();
            return PLAYER_FULLSCREEN_BUTTON_WIDTH * getWidth()
                    / (float) Math.min(metrics.widthPixels, metrics.heightPixels);
        }

        private float fullscreenCenterX() {
            return getWidth() - fullscreenWidth() / 2;
        }

        private static int getButtonBackgroundColor() {
            // The old style has no backgrounds.
            if (LegacyPlayerControlsPatch.RESTORE_OLD_PLAYER_BUTTONS) return Color.TRANSPARENT;

            // The player keeps the circles of the bottom buttons if the other backgrounds are hidden,
            // and only does not change their opacity then.
            IntegerSetting opacity = Settings.PLAYER_CONTROL_BUTTONS_BACKGROUND_OPACITY;
            final int percentage = Settings.HIDE_PLAYER_CONTROL_BUTTONS_BACKGROUND.get()
                    ? opacity.defaultValue
                    : SeekBarPreference.clampToRange(opacity);
            return Utils.withAlpha(Color.BLACK, percentage * 255 / 100);
        }

        private static void addCircle(View view, int padding) {
            view.setBackground(new InsetDrawable(CustomDialog.createCircleBackground(Color.WHITE), CIRCLE_INSET));
            // The inset of the background replaces the padding of the view.
            view.setPadding(padding, padding, padding, padding);
        }

        /**
         * The top buttons have a circle behind them only if turned on, so a button gets or loses it when it is moved.
         */
        private static void updateCircle(View view, boolean isTop) {
            view.getBackground().setTint(isTop && !Settings.PLAYER_TOP_BUTTONS_BACKGROUND.get()
                    ? Color.TRANSPARENT
                    : getButtonBackgroundColor());
        }

        private void placeAppButtons(boolean animate) {
            placeAppButton(AppButton.COLLAPSE, ROW_MARGIN + BUTTON_SIZE / 2f, true, animate);
            placeAppButton(AppButton.FULLSCREEN, fullscreenCenterX(), false, animate);

            final float slotWidth = slotWidth(true, layout.getShownButtons(true).size());
            float centerX = topEdgeCenterX();
            for (AppButton button : AppButton.TOP_END) {
                placeAppButton(button, centerX, true, animate);
                if (button.isShown()) centerX -= slotWidth;
            }
        }

        private void placeAppButton(AppButton button, float centerX, boolean isTop, boolean animate) {
            View view = Objects.requireNonNull(appButtonViews.get(button));
            final boolean wasShown = view.getVisibility() == VISIBLE;
            view.setVisibility(button.isShown() ? VISIBLE : GONE);
            updateCircle(view, isTop);
            placeView(view, centerX, rowCenterY(isTop), 1, animate && wasShown);
        }

        private void placeButtons(boolean animate) {
            placeAppButtons(animate);

            for (boolean isTop : new boolean[]{true, false}) {
                List<PlayerButton> buttons = layout.getShownButtons(isTop);
                final float slotWidth = slotWidth(isTop, buttons.size());
                final float start = rowEnd(isTop, buttons.size()) - slotWidth * buttons.size();

                for (int i = 0; i < buttons.size(); i++) {
                    PlayerButton button = buttons.get(i);
                    View view = getButtonView(button);
                    updateCircle(view, isTop);
                    if (button == dragged) continue;
                    // A button that was just turned on appears in its place, and the others make room for it.
                    placeView(view, start + slotWidth * (i + 0.5f), rowCenterY(isTop), 1,
                            animate && view.isLaidOut());
                }
            }
        }

        private static void placeView(View view, float centerX, float centerY, float scale, boolean animate) {
            final float x = centerX - BUTTON_SIZE / 2f;
            final float y = centerY - BUTTON_SIZE / 2f;
            view.animate().cancel();
            if (animate) {
                view.animate().translationX(x).translationY(y).scaleX(scale).scaleY(scale)
                        .setDuration(ANIMATION_DURATION).start();
            } else {
                view.setTranslationX(x);
                view.setTranslationY(y);
                view.setScaleX(scale);
                view.setScaleY(scale);
            }
        }

        @Override
        protected void onDraw(@NonNull Canvas canvas) {
            final float radius = Dim.dp12;
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(BACKGROUND_COLOR);
            canvas.drawRoundRect(0, 0, getWidth(), getHeight(), radius, radius, paint);

            // The settings can have a background of a similar color.
            final float borderInset = Dim.dp1 / 2f;
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(Dim.dp1);
            paint.setColor(Utils.withAlpha(ThemeUtils.getAppForegroundColor(), BORDER_ALPHA));
            canvas.drawRoundRect(borderInset, borderInset, getWidth() - borderInset, getHeight() - borderInset,
                    radius, radius, paint);
            paint.setStyle(Paint.Style.FILL);

            if (dragged != null) {
                final float centerY = rowCenterY(layout.isTop(dragged));
                final float halfHeight = BUTTON_SIZE / 2f;
                paint.setColor(DROP_ROW_COLOR);
                canvas.drawRoundRect(ROW_MARGIN, centerY - halfHeight, getWidth() - ROW_MARGIN,
                        centerY + halfHeight, radius, radius, paint);
            }

            drawTime(canvas);

            final float seekbarStart = Dim.dp12;
            final float seekbarEnd = getWidth() - Dim.dp12;
            final float seekbarY = getHeight() - SEEKBAR_BOTTOM_MARGIN;
            paint.setStrokeWidth(Dim.dp2);
            paint.setColor(SEEKBAR_COLOR);
            canvas.drawLine(seekbarStart, seekbarY, seekbarEnd, seekbarY, paint);
            paint.setColor(SEEKBAR_PLAYED_COLOR);
            canvas.drawLine(seekbarStart, seekbarY,
                    seekbarStart + (seekbarEnd - seekbarStart) * SEEKBAR_PLAYED_FRACTION, seekbarY, paint);
        }

        /**
         * The bottom buttons cover the time if there are too many of them, the same as in the player.
         */
        private void drawTime(Canvas canvas) {
            final float left = ROW_MARGIN;
            final float centerY = rowCenterY(false);

            if (!Settings.HIDE_PLAYER_CONTROL_BUTTONS_BACKGROUND.get()) {
                final float right = left + timePaint.measureText(TIME_TEXT) + 2 * TIME_PADDING;
                final float halfHeight = TIME_HEIGHT / 2f;
                paint.setColor(getButtonBackgroundColor());
                canvas.drawRoundRect(left, centerY - halfHeight, right, centerY + halfHeight,
                        halfHeight, halfHeight, paint);
            }

            final float baseline = centerY - (timePaint.ascent() + timePaint.descent()) / 2;
            canvas.drawText(TIME_TEXT, left + TIME_PADDING, baseline, timePaint);
        }

        @Override
        public boolean onInterceptTouchEvent(MotionEvent event) {
            // Other touches scroll the screen or reset the layout.
            return event.getActionMasked() == MotionEvent.ACTION_DOWN
                    && findButton(event.getX(), event.getY()) != null;
        }

        @SuppressLint("ClickableViewAccessibility")
        @Override
        public boolean onTouchEvent(MotionEvent event) {
            switch (event.getActionMasked()) {
                case MotionEvent.ACTION_DOWN -> {
                    dragged = findButton(event.getX(), event.getY());
                    if (dragged == null) return false;

                    getParent().requestDisallowInterceptTouchEvent(true);
                    performHapticFeedback(HapticFeedbackConstants.LONG_PRESS);

                    View view = getButtonView(dragged);
                    dragOffsetX = centerX(view) - event.getX();
                    dragOffsetY = centerY(view) - event.getY();
                    view.bringToFront();
                    moveDraggedView(event);
                }
                case MotionEvent.ACTION_MOVE -> {
                    if (dragged == null) return false;
                    moveDraggedView(event);
                    moveDraggedButton(event.getX() + dragOffsetX, event.getY() + dragOffsetY);
                }
                case MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    if (dragged == null) return false;
                    dragged = null;
                    // A canceled drag goes back to the saved layout.
                    if (event.getActionMasked() == MotionEvent.ACTION_UP) {
                        save(layout.serialize());
                    }
                    refresh();
                }
                default -> {
                    return false;
                }
            }
            return true;
        }

        private View getButtonView(PlayerButton button) {
            return Objects.requireNonNull(buttonViews.get(button));
        }

        private static float centerX(View view) {
            return view.getTranslationX() + BUTTON_SIZE / 2f;
        }

        private static float centerY(View view) {
            return view.getTranslationY() + BUTTON_SIZE / 2f;
        }

        private void moveDraggedView(MotionEvent event) {
            placeView(getButtonView(dragged), event.getX() + dragOffsetX, event.getY() + dragOffsetY,
                    DRAG_SCALE, false);
            invalidate();
        }

        /**
         * @return The button under the finger. Buttons placed close together overlap, so it is the nearest one.
         */
        @Nullable
        private PlayerButton findButton(float x, float y) {
            PlayerButton nearest = null;
            float nearestDistance = BUTTON_SIZE / 2f;
            for (Map.Entry<PlayerButton, View> entry : buttonViews.entrySet()) {
                View view = entry.getValue();
                final float distance = Math.abs(centerX(view) - x);
                if (Math.abs(centerY(view) - y) <= BUTTON_SIZE / 2f && distance <= nearestDistance) {
                    nearest = entry.getKey();
                    nearestDistance = distance;
                }
            }
            return nearest;
        }

        private void moveDraggedButton(float x, float y) {
            final boolean toTop = y < getHeight() / 2f;
            List<PlayerButton> others = layout.getShownButtons(toTop);
            final boolean sameRow = others.contains(dragged);
            final int oldIndex = others.indexOf(dragged);
            others.remove(dragged);

            final int count = others.size() + 1;
            final float slotWidth = slotWidth(toTop, count);
            final int slot = (int) Math.floor((x - (rowEnd(toTop, count) - slotWidth * count)) / slotWidth);
            final int index = Utils.clamp(slot, 0, others.size());
            if (sameRow && index == oldIndex) return;

            layout.move(dragged, toTop, index < others.size() ? others.get(index) : null);
            placeButtons(true);
            updateHint();
        }

        /**
         * Screen readers cannot drag, and move the buttons with actions instead.
         */
        private final class MoveActionsDelegate extends AccessibilityDelegate {
            private static final int FIRST_ACTION_ID = 0x00FF0000;
            private static final int MOVE_LEFT = FIRST_ACTION_ID;
            private static final int MOVE_RIGHT = FIRST_ACTION_ID + 1;
            private static final int MOVE_UP = FIRST_ACTION_ID + 2;
            private static final int MOVE_DOWN = FIRST_ACTION_ID + 3;

            private final PlayerButton button;

            MoveActionsDelegate(PlayerButton button) {
                this.button = button;
            }

            @Override
            public void onInitializeAccessibilityNodeInfo(@NonNull View host, @NonNull AccessibilityNodeInfo info) {
                super.onInitializeAccessibilityNodeInfo(host, info);
                final boolean isTop = layout.isTop(button);
                List<PlayerButton> row = layout.getShownButtons(isTop);
                final int index = row.indexOf(button);

                if (index > 0) {
                    addAction(info, MOVE_LEFT, "morphe_player_buttons_layout_move_left");
                }
                if (index < row.size() - 1) {
                    addAction(info, MOVE_RIGHT, "morphe_player_buttons_layout_move_right");
                }
                if (isTop) {
                    addAction(info, MOVE_DOWN, "morphe_settings_move_down");
                } else {
                    addAction(info, MOVE_UP, "morphe_settings_move_up");
                }
            }

            private void addAction(AccessibilityNodeInfo info, int id, String stringName) {
                info.addAction(new AccessibilityNodeInfo.AccessibilityAction(id, str(stringName)));
            }

            @Override
            public boolean performAccessibilityAction(@NonNull View host, int action, @Nullable Bundle args) {
                final boolean isTop = layout.isTop(button);
                List<PlayerButton> row = layout.getShownButtons(isTop);
                final int index = row.indexOf(button);

                switch (action) {
                    case MOVE_LEFT -> {
                        if (index <= 0) return false;
                        layout.move(button, isTop, row.get(index - 1));
                    }
                    case MOVE_RIGHT -> layout.move(button, isTop, index + 2 < row.size() ? row.get(index + 2) : null);
                    case MOVE_UP, MOVE_DOWN -> layout.move(button, action == MOVE_UP, null);
                    default -> {
                        return super.performAccessibilityAction(host, action, args);
                    }
                }
                save(layout.serialize());
                refresh();
                return true;
            }
        }
    }
}
