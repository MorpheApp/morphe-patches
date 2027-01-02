/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7456
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.reddit.settings.preference;

import static app.morphe.extension.shared.StringRef.str;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.DashPathEffect;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.accessibility.AccessibilityNodeInfo;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.annotation.ColorInt;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.graphics.ColorUtils;

import java.util.ArrayList;
import java.util.List;

import app.morphe.extension.reddit.patches.AppLook;
import app.morphe.extension.reddit.patches.AppLook.Id;
import app.morphe.extension.reddit.patches.AppLooks;
import app.morphe.extension.reddit.patches.AvatarShapePatch.AvatarShape;
import app.morphe.extension.reddit.patches.CornerStylePatch;
import app.morphe.extension.reddit.patches.CornerStylePatch.CornerStyle;
import app.morphe.extension.reddit.patches.GlassNavigationBarPatch.GlassStyle;
import app.morphe.extension.reddit.patches.PostButtonStylePatch.PostButtonStyle;
import app.morphe.extension.reddit.patches.PostCardStylePatch.PostCardStyle;
import app.morphe.extension.reddit.patches.TabStylePatch.TabStyle;
import app.morphe.extension.reddit.patches.ThemePatch;
import app.morphe.extension.reddit.patches.ThemePatch.PreviewColors;
import app.morphe.extension.reddit.settings.Settings;
import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.settings.preference.CustomDialogListPreference;
import app.morphe.extension.shared.settings.preference.SettingsPreviewPreference;
import app.morphe.extension.shared.ui.CustomDialog;
import app.morphe.extension.shared.ui.Dim;
import app.morphe.extension.shared.ui.ViewDirection;

/**
 * Preview cards for built-in app looks and My look at the top of the Appearance page.
 */
public final class AppLookCardsPreference extends SettingsPreviewPreference {

    private static final String KEY = "morphe_app_look";
    private static final int STOCK_LOGO_ORANGE = 0xFFFF4500;
    private static final double DARK_LUMINANCE = 0.5;
    private static final int TITLE_ALPHA = Math.round(0.75f * 255);
    private static final int REMOVE_BADGE_FILL = 0xCC1A1A1A;
    private static final int SKY_LIGHT = 0xFF7CB2E8;
    private static final int SKY_DARK = 0xFF2B4C73;
    private static final int SUN_LIGHT = 0xFFFFDF7A;
    private static final int SUN_DARK = 0xFFEBC860;
    private static final int HILL_BACK_LIGHT = 0xFF6DA68A;
    private static final int HILL_BACK_DARK = 0xFF2F5E4E;
    private static final int HILL_FRONT_LIGHT = 0xFF477A65;
    private static final int HILL_FRONT_DARK = 0xFF204338;
    private static final int REMOVE_BADGE_TOUCH_DP = 40;
    private static final int UPDATE_BUTTON_HEIGHT_DP = 30;
    private static final int UPDATE_BUTTON_MARGIN_DP = 8;

    private static final View.AccessibilityDelegate BUTTON_DELEGATE = new View.AccessibilityDelegate() {
        @Override
        public void onInitializeAccessibilityNodeInfo(@NonNull View host, @NonNull AccessibilityNodeInfo info) {
            super.onInitializeAccessibilityNodeInfo(host, info);
            info.setClassName(Button.class.getName());
        }
    };

    private static final class CardEntry {
        @Nullable
        AppLook look;
        final boolean mineSlot;
        final LinearLayout card;
        final ThumbnailView thumbnail;
        @Nullable
        final RemoveBadgeView removeBadge;
        @Nullable
        final TextView updateButton;
        final TextView label;

        CardEntry(@Nullable AppLook look,
                  boolean mineSlot,
                  LinearLayout card,
                  ThumbnailView thumbnail,
                  @Nullable RemoveBadgeView removeBadge,
                  @Nullable TextView updateButton,
                  TextView label) {
            this.look = look;
            this.mineSlot = mineSlot;
            this.card = card;
            this.thumbnail = thumbnail;
            this.removeBadge = removeBadge;
            this.updateButton = updateButton;
            this.label = label;
        }
    }

    @Nullable
    private RestartBanner restartBanner;
    @Nullable
    private CardRow cardRow;
    private final List<CardEntry> cardEntries = new ArrayList<>();

    public AppLookCardsPreference(Context context) {
        super(context, KEY);
        setTitle(str("morphe_app_look_title"));
        setSummary(currentLookName());
    }

    @Override
    protected void onClick() {
        try {
            AppLooks looks = AppLooks.get();
            List<AppLook> available = looks.getAvailableLooks();
            CharSequence[] entries = new CharSequence[available.size()];
            CharSequence[] entryValues = new CharSequence[available.size()];
            for (int i = 0; i < available.size(); i++) {
                AppLook look = available.get(i);
                entries[i] = look.getName();
                entryValues[i] = look.id.name();
            }
            AppLook current = looks.getCurrent();
            CustomDialogListPreference.createListDialog(
                    getContext(),
                    str("morphe_app_look_title"),
                    entries,
                    entryValues,
                    current != null ? current.id.name() : null,
                    position -> {
                        try {
                            AppLookSheet.show(getContext(), available.get(position), this::refresh);
                        } catch (Exception ex) {
                            Logger.printException(() -> "onClick selection failure", ex);
                        }
                    }
            ).show();
        } catch (Exception ex) {
            Logger.printException(() -> "onClick failure", ex);
        }
    }

    @Override
    protected View createView(Context context) {
        LinearLayout root = new LinearLayout(context);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(0, Dim.dp8, 0, Dim.dp4);

        try {
            restartBanner = new RestartBanner(context, str("morphe_app_look_apply_hint"));
            LinearLayout.LayoutParams bannerParams = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            bannerParams.setMargins(Dim.dp16, 0, Dim.dp16, Dim.dp8);
            root.addView(restartBanner, bannerParams);

            CardRow row = new CardRow(context, str("morphe_app_look_title"), currentLookName());
            cardRow = row;
            cardEntries.clear();

            AppLooks looks = AppLooks.get();
            for (Id id : Id.values()) {
                final boolean mineSlot = id == Id.MINE;
                AppLook look = mineSlot ? null : looks.getBuiltIn(id);
                addCard(context, row, look, mineSlot);
            }
            root.addView(row, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        } catch (Exception ex) {
            Logger.printException(() -> "createView failure", ex);
        }

        return root;
    }

    private void addCard(Context context, CardRow row, @Nullable AppLook look, boolean mineSlot) {
        ThumbnailView thumbnail = new ThumbnailView(context);
        View thumbSlot;
        RemoveBadgeView removeBadge = null;
        TextView updateButton = null;
        if (mineSlot) {
            FrameLayout frame = new FrameLayout(context);
            frame.addView(thumbnail, new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

            removeBadge = new RemoveBadgeView(context);
            removeBadge.setContentDescription(str("morphe_app_look_remove_mine"));
            removeBadge.setAccessibilityDelegate(BUTTON_DELEGATE);
            removeBadge.setOnClickListener(v -> onRemoveMine());
            final int badgeTouch = Dim.dp(REMOVE_BADGE_TOUCH_DP);
            frame.addView(removeBadge, new FrameLayout.LayoutParams(
                    badgeTouch, badgeTouch, Gravity.TOP | Gravity.END));

            updateButton = createUpdateButton(context);
            final int margin = Dim.dp(UPDATE_BUTTON_MARGIN_DP);
            FrameLayout.LayoutParams updateParams = new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    Dim.dp(UPDATE_BUTTON_HEIGHT_DP),
                    Gravity.BOTTOM);
            updateParams.setMargins(margin, 0, margin, margin);
            frame.addView(updateButton, updateParams);
            thumbSlot = frame;
        } else {
            thumbSlot = thumbnail;
        }

        TextView label = row.createLabel(context, "");
        LinearLayout card = row.addCard(thumbSlot, label);
        CardEntry entry = new CardEntry(look, mineSlot, card, thumbnail, removeBadge, updateButton, label);
        card.setOnClickListener(v -> onCardClick(entry));
        cardEntries.add(entry);
    }

    private TextView createUpdateButton(Context context) {
        final int textColor = RedditSettingsStyle.getSettingsTextColor();
        TextView button = new TextView(context);
        button.setText(str("morphe_app_look_update"));
        button.setTextSize(12);
        button.setTypeface(ThemePreviewPreference.MEDIUM_TYPEFACE);
        button.setTextColor(ColorUtils.calculateLuminance(textColor) < DARK_LUMINANCE
                ? Color.WHITE
                : Color.BLACK);
        button.setGravity(Gravity.CENTER);
        button.setSingleLine(true);
        button.setEllipsize(TextUtils.TruncateAt.END);
        button.setPadding(Dim.dp4, 0, Dim.dp4, 0);
        button.setBackground(CustomDialog.createRoundedBackground(15, textColor));
        button.setContentDescription(str("morphe_app_look_update_mine"));
        button.setAccessibilityDelegate(BUTTON_DELEGATE);
        button.setClickable(true);
        button.setFocusable(true);
        button.setVisibility(View.GONE);
        button.setOnClickListener(v -> onUpdateMine());
        return button;
    }

    @Override
    protected void refresh() {
        try {
            AppLooks looks = AppLooks.get();
            AppLook mine = looks.getMine();
            AppLook current = looks.getCurrent();
            final boolean darkMode = Utils.isDarkModeEnabled();
            final int textColor = RedditSettingsStyle.getSettingsTextColor();
            final int secondaryColor = RedditSettingsStyle.getSettingsSecondaryTextColor();
            final int dividerColor = ThemePreviewPreference.getDividerColor(
                    RedditSettingsStyle.getSettingsBackgroundColor(), textColor);
            String currentName = current != null ? current.getName() : str("morphe_app_look_custom");

            if (restartBanner != null) {
                restartBanner.update(looks.isRestartPending(), textColor);
            }
            setSummary(currentName);
            if (cardRow != null) {
                cardRow.setHint(currentName);
            }

            View selectedCard = null;
            for (CardEntry entry : cardEntries) {
                if (entry.mineSlot) {
                    entry.look = mine;
                    if (mine == null) {
                        String saveLabel = str("morphe_app_look_save_mine");
                        entry.card.setSelected(false);
                        entry.card.setAccessibilityDelegate(null);
                        entry.card.setContentDescription(saveLabel);
                        entry.label.setText(saveLabel);
                        entry.label.setTextColor(secondaryColor);
                        entry.label.setTypeface(Typeface.DEFAULT);
                        entry.thumbnail.setSaveMine(dividerColor, secondaryColor);
                        if (entry.removeBadge != null) {
                            entry.removeBadge.setVisibility(View.GONE);
                        }
                        if (entry.updateButton != null) {
                            entry.updateButton.setVisibility(View.GONE);
                        }
                        continue;
                    }
                    entry.card.setAccessibilityDelegate(ThemePreviewPreference.CHECKABLE_DELEGATE);
                    if (entry.removeBadge != null) {
                        entry.removeBadge.setVisibility(View.VISIBLE);
                    }
                    if (entry.updateButton != null) {
                        entry.updateButton.setVisibility(looks.isUpdateAvailable() ? View.VISIBLE : View.GONE);
                        entry.updateButton.setTextColor(ColorUtils.calculateLuminance(textColor) < DARK_LUMINANCE
                                ? Color.WHITE
                                : Color.BLACK);
                        entry.updateButton.setBackground(CustomDialog.createRoundedBackground(15, textColor));
                    }
                }

                AppLook look = entry.look;
                if (look == null) {
                    continue;
                }
                final boolean selected = current != null && current.id == look.id;
                if (selected) {
                    selectedCard = entry.card;
                }
                String name = look.getName();
                entry.card.setSelected(selected);
                entry.card.setContentDescription(look.id == Id.MINE
                        ? name
                        : str("morphe_app_look_card", name));
                entry.label.setText(look.getCardName());
                entry.label.setTextColor(selected ? textColor : secondaryColor);
                entry.label.setTypeface(selected
                        ? ThemePreviewPreference.MEDIUM_TYPEFACE
                        : Typeface.DEFAULT);

                PreviewColors colors = ThemePatch.getPreviewColors(look, darkMode);
                entry.thumbnail.setLook(look, colors, darkMode, selected, textColor, dividerColor);
            }

            if (cardRow != null) {
                cardRow.setSelected(selectedCard);
            }
        } catch (Exception ex) {
            Logger.printException(() -> "refresh failure", ex);
        }
    }

    private void onCardClick(CardEntry entry) {
        try {
            if (entry.mineSlot && entry.look == null) {
                if (AppLooks.get().saveMine()) {
                    Utils.showToastShort(str("morphe_app_look_saved_mine"));
                }
                refresh();
                return;
            }
            if (entry.look != null) {
                AppLookSheet.show(getContext(), entry.look, this::refresh);
            }
        } catch (Exception ex) {
            Logger.printException(() -> "onCardClick failure", ex);
        }
    }

    private void onUpdateMine() {
        try {
            AppLooks looks = AppLooks.get();
            if (looks.isMineChanged()) {
                saveMineUpdate(looks);
                return;
            }
            new CustomDialog.Builder(getContext())
                    .setTitle(str("morphe_app_look_replace_mine_title"))
                    .setMessage(str("morphe_app_look_replace_mine_message"))
                    .setOkButton(str("morphe_app_look_replace_mine"), () -> {
                        try {
                            saveMineUpdate(looks);
                        } catch (Exception ex) {
                            Logger.printException(() -> "replaceMine confirm failure", ex);
                        }
                    })
                    .setCancelButton()
                    .show();
        } catch (Exception ex) {
            Logger.printException(() -> "onUpdateMine failure", ex);
        }
    }

    private void saveMineUpdate(AppLooks looks) {
        if (looks.saveMine()) {
            Utils.showToastShort(str("morphe_app_look_updated_mine"));
        }
        refresh();
    }

    private void onRemoveMine() {
        try {
            AppLooks looks = AppLooks.get();
            if (looks.isMineInUse()) {
                new CustomDialog.Builder(getContext())
                        .setTitle(str("morphe_app_look_remove_mine_title"))
                        .setMessage(str("morphe_app_look_remove_mine_message"))
                        .setOkButton(str("morphe_app_look_remove_mine"), () -> {
                            try {
                                looks.removeMine();
                                Utils.showToastShort(str("morphe_app_look_removed_mine"));
                                refresh();
                            } catch (Exception ex) {
                                Logger.printException(() -> "removeMine confirm failure", ex);
                            }
                        })
                        .setCancelButton()
                        .show();
                return;
            }
            looks.removeMine();
            Utils.showToastShort(str("morphe_app_look_removed_mine"));
            refresh();
        } catch (Exception ex) {
            Logger.printException(() -> "onRemoveMine failure", ex);
        }
    }

    private static String currentLookName() {
        AppLook current = AppLooks.get().getCurrent();
        return current != null ? current.getName() : str("morphe_app_look_custom");
    }

    private static final class RemoveBadgeView extends View {
        private final Paint fillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint xPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final float radius = Dim.dp(10f);
        private final float inset = Dim.dp(14f);
        private final float arm = Dim.dp(3.6f);
        private float cx;
        private float cy;

        RemoveBadgeView(Context context) {
            super(context);
            fillPaint.setColor(REMOVE_BADGE_FILL);
            xPaint.setColor(Color.WHITE);
            xPaint.setStyle(Paint.Style.STROKE);
            xPaint.setStrokeCap(Paint.Cap.ROUND);
            xPaint.setStrokeWidth(Dim.dp(1.8f));
            setClickable(true);
            setFocusable(true);
        }

        @Override
        protected void onSizeChanged(int w, int h, int oldw, int oldh) {
            super.onSizeChanged(w, h, oldw, oldh);
            cx = ViewDirection.isRightToLeft(this) ? inset : w - inset;
            cy = inset;
        }

        @Override
        protected void onDraw(@NonNull Canvas canvas) {
            canvas.drawCircle(cx, cy, radius, fillPaint);
            canvas.drawLine(cx - arm, cy - arm, cx + arm, cy + arm, xPaint);
            canvas.drawLine(cx + arm, cy - arm, cx - arm, cy + arm, xPaint);
        }
    }

    private static final class ThumbnailView extends View {
        private static final float BAND_HEIGHT_DP = 26f;

        private final Paint fillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint strokePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint dashPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint plusPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint fadePaint = new Paint(Paint.ANTI_ALIAS_FLAG);

        private final Path clipPath = new Path();
        private final Path sheetPath = new Path();
        private final Path cardPath = new Path();
        private final Path picClipPath = new Path();
        private final Path backHillPath = new Path();
        private final Path frontHillPath = new Path();
        private final Path btnLeftPath = new Path();
        private final Path btnMidPath = new Path();
        private final Path btnRightPath = new Path();

        private final float[] sheetRadii = new float[8];
        private final float[] btnLeftRadii = new float[8];
        private final float[] btnMidRadii = new float[8];
        private final float[] btnRightRadii = new float[8];

        private final RectF outerRect = new RectF();
        private final RectF borderRect = new RectF();
        private final RectF avatarRect = new RectF();
        private final RectF tabCapsuleRect = new RectF();
        private final RectF[] tabRects = {new RectF(), new RectF(), new RectF()};
        private final RectF tabUnderlineRect = new RectF();
        private final RectF sheetRect = new RectF();
        private final RectF cardRect = new RectF();
        private final RectF titleRect = new RectF();
        private final RectF picRect = new RectF();
        private final RectF[] btnRects = {new RectF(), new RectF(), new RectF()};
        private final RectF navRect = new RectF();
        private final RectF navPillRect = new RectF();
        private final RectF searchRect = new RectF();
        private final float[] dotCx = new float[4];

        private final float outerCorner = Dim.dp(CardRow.OUTER_CORNER_DP);
        private final float selectedStroke = Dim.dp(CardRow.SELECTED_BORDER_DP);
        private final float defaultStroke = Dim.dp(CardRow.DEFAULT_BORDER_DP);
        private final float unit = Dim.dp(1f);

        private boolean saveMineMode;
        @Nullable
        private PreviewColors colors;
        private boolean darkMode;
        private boolean selected;
        @ColorInt
        private int selectedBorderColor;
        @ColorInt
        private int defaultBorderColor;
        @ColorInt
        private int plusColor;

        private TabStyle tabStyle = TabStyle.REDDIT;
        private CornerStyle cornerStyle = CornerStyle.REDDIT;
        private PostCardStyle cardStyle = PostCardStyle.REDDIT;
        private PostButtonStyle buttonStyle = PostButtonStyle.REDDIT;
        private int avatarPercent = AvatarShape.REDDIT.cornerPercent;
        private boolean floatingBar;
        private boolean barFrosted;
        private boolean barSearch;
        private boolean barSlidingPill;
        private int cardFillColor;
        private int skyColor;
        private int sunColor;
        private int hillBackColor;
        private int hillFrontColor;
        private int titleColor;
        private int navFillColor;
        private int navEdgeColor;
        private int glassTabFillColor;
        private int glassTabStrokeColor;
        private int glassTabSelectedColor;
        private int unselectedTabColor;
        private int tabLineColor;
        private int tonalButtonColor;
        private int slidingPillColor;
        private int unselectedDotColor;
        private float searchCx;
        private float searchCy;
        private float searchRadius;
        private float sunCx;
        private float sunCy;
        private float sunR;
        private float cardRadius;
        private float avatarRadius;
        private float dotCy;
        private float dotR;
        private float plusCx;
        private float plusCy;
        private float plusArm;
        @Nullable
        private Shader fadeShader;

        ThumbnailView(Context context) {
            super(context);
            strokePaint.setStyle(Paint.Style.STROKE);
            dashPaint.setStyle(Paint.Style.STROKE);
            dashPaint.setStrokeWidth(Dim.dp(1.5f));
            dashPaint.setPathEffect(new DashPathEffect(new float[]{Dim.dp(6f), Dim.dp(4f)}, 0f));
            plusPaint.setStyle(Paint.Style.STROKE);
            plusPaint.setStrokeCap(Paint.Cap.ROUND);
            plusPaint.setStrokeWidth(Dim.dp(2f));
        }

        void setSaveMine(@ColorInt int borderColor, @ColorInt int iconColor) {
            saveMineMode = true;
            selected = false;
            defaultBorderColor = borderColor;
            plusColor = iconColor;
            invalidate();
        }

        void setLook(AppLook look,
                     PreviewColors colors,
                     boolean darkMode,
                     boolean selected,
                     @ColorInt int selectedBorderColor,
                     @ColorInt int defaultBorderColor) {
            saveMineMode = false;
            this.colors = colors;
            this.darkMode = darkMode;
            this.selected = selected;
            this.selectedBorderColor = selectedBorderColor;
            this.defaultBorderColor = defaultBorderColor;

            tabStyle = look.valueOf(Settings.TAB_STYLE);
            cornerStyle = look.valueOf(Settings.CORNER_STYLE);
            cardStyle = look.valueOf(Settings.POST_CARD_STYLE);
            buttonStyle = look.valueOf(Settings.POST_BUTTON_STYLE);
            avatarPercent = look.valueOf(Settings.AVATAR_SHAPE).cornerPercent;
            floatingBar = look.valueOf(Settings.GLASS_NAVIGATION_BAR);
            barFrosted = look.valueOf(Settings.GLASS_NAVIGATION_BAR_STYLE) == GlassStyle.FROSTED;
            barSearch = floatingBar && look.valueOf(Settings.GLASS_NAVIGATION_BAR_SEARCH_BUTTON);
            barSlidingPill = look.valueOf(Settings.GLASS_NAVIGATION_BAR_SLIDING_SELECTION);
            final int barOpacity = look.valueOf(Settings.GLASS_NAVIGATION_BAR_OPACITY);

            skyColor = darkMode ? SKY_DARK : SKY_LIGHT;
            sunColor = darkMode ? SUN_DARK : SUN_LIGHT;
            hillBackColor = darkMode ? HILL_BACK_DARK : HILL_BACK_LIGHT;
            hillFrontColor = darkMode ? HILL_FRONT_DARK : HILL_FRONT_LIGHT;

            cardFillColor = cardStyle == PostCardStyle.MATCH
                    ? ColorUtils.blendARGB(colors.boxes(), hillFrontColor, darkMode ? 0.42f : 0.28f)
                    : colors.boxes();

            titleColor = cardStyle == PostCardStyle.FULL
                    ? Color.WHITE
                    : ColorUtils.setAlphaComponent(colors.foreground(), TITLE_ALPHA);

            final int alpha = Math.round(Math.max(40, Math.min(100, barOpacity)) * 2.55f);
            final int contrastBase = darkMode ? Color.WHITE : Color.BLACK;
            final int barBase = ColorUtils.blendARGB(
                    colors.canvas(), contrastBase, darkMode ? 0.14f : 0.04f);
            navFillColor = floatingBar
                    ? ColorUtils.setAlphaComponent(barBase, Math.min(245, alpha))
                    : colors.canvas();
            navEdgeColor = barFrosted
                    ? ColorUtils.setAlphaComponent(contrastBase, darkMode ? 70 : 36)
                    : colors.outline();
            glassTabFillColor = ColorUtils.setAlphaComponent(contrastBase, darkMode ? 30 : 18);
            glassTabStrokeColor = ColorUtils.setAlphaComponent(contrastBase, darkMode ? 65 : 35);
            glassTabSelectedColor = ColorUtils.setAlphaComponent(contrastBase, darkMode ? 55 : 28);
            unselectedTabColor = ColorUtils.setAlphaComponent(colors.foreground(), 80);
            tabLineColor = ColorUtils.setAlphaComponent(colors.foreground(), 140);
            tonalButtonColor = ColorUtils.setAlphaComponent(colors.upvote(), darkMode ? 0x66 : 0x40);
            slidingPillColor = ColorUtils.setAlphaComponent(contrastBase, darkMode ? 45 : 22);
            unselectedDotColor = ColorUtils.setAlphaComponent(colors.foreground(), 120);

            layoutGeometry(getWidth(), getHeight());
            invalidate();
        }

        @Override
        protected void onSizeChanged(int w, int h, int oldw, int oldh) {
            super.onSizeChanged(w, h, oldw, oldh);
            layoutGeometry(w, h);
        }

        private void layoutGeometry(int w, int h) {
            if (w <= 0 || h <= 0) {
                return;
            }
            final boolean rtl = ViewDirection.isRightToLeft(this);

            outerRect.set(0, 0, w, h);
            clipPath.rewind();
            clipPath.addRoundRect(outerRect, outerCorner, outerCorner, Path.Direction.CW);

            plusCx = w / 2f;
            plusCy = h / 2f;
            plusArm = Dim.dp(9f);

            final float bandH = Dim.dp(BAND_HEIGHT_DP);
            final float pad = Dim.dp(6f);
            final float avatarSize = Dim.dp(10f);
            final float avatarTop = (bandH - avatarSize) / 2f;
            avatarRect.set(pad, avatarTop, pad + avatarSize, avatarTop + avatarSize);
            avatarRadius = avatarPercent < 0
                    ? avatarSize / 2f
                    : avatarSize * (avatarPercent / 100f);

            tabCapsuleRect.set(avatarRect.right + Dim.dp(4f), Dim.dp(7f), w - pad, Dim.dp(19f));

            final float tabGap = Dim.dp(2f);
            final float innerPad = tabStyle.glass ? Dim.dp(2f) : 0f;
            final float tabAvailW = (tabCapsuleRect.width() - 2f * innerPad - 2f * tabGap) / 3f;
            final float tabTop = tabCapsuleRect.top + innerPad;
            final float tabBottom = tabCapsuleRect.bottom - innerPad;
            for (int i = 0; i < 3; i++) {
                final float left = tabCapsuleRect.left + innerPad + i * (tabAvailW + tabGap);
                tabRects[i].set(left, tabTop, left + tabAvailW, tabBottom);
            }
            tabUnderlineRect.set(
                    tabRects[0].left + unit,
                    tabCapsuleRect.bottom - Dim.dp(1.5f),
                    tabRects[0].right - unit,
                    tabCapsuleRect.bottom);

            sheetRect.set(0, bandH, w, h);
            final float sheetCorner = Dim.dp(CornerStylePatch.getCornerSize(8f, cornerStyle));
            sheetRadii[0] = sheetCorner;
            sheetRadii[1] = sheetCorner;
            sheetRadii[2] = sheetCorner;
            sheetRadii[3] = sheetCorner;
            sheetPath.rewind();
            sheetPath.addRoundRect(sheetRect, sheetRadii, Path.Direction.CW);

            cardRadius = Math.min(Dim.dp(14f),
                    Dim.dp(CornerStylePatch.getCornerSize(6f, cornerStyle)));
            cardRect.set(pad, bandH + Dim.dp(6f), w - pad, h - Dim.dp(25f));
            cardPath.rewind();
            cardPath.addRoundRect(cardRect, cardRadius, cardRadius, Path.Direction.CW);

            final float picRadius;
            if (cardStyle == PostCardStyle.REDDIT) {
                final float titleTop = cardRect.top + Dim.dp(5f);
                titleRect.set(cardRect.left + Dim.dp(5f), titleTop,
                        cardRect.right - Dim.dp(14f), titleTop + Dim.dp(4f));
                final float picPad = Dim.dp(5f);
                picRect.set(cardRect.left + picPad, titleRect.bottom + Dim.dp(4f),
                        cardRect.right - picPad, cardRect.bottom - Dim.dp(14f));
                picRadius = Math.max(Dim.dp(2f), cardRadius * 0.45f);
            } else if (cardStyle == PostCardStyle.FULL) {
                picRect.set(cardRect);
                picRadius = cardRadius;
                titleRect.set(cardRect.left + Dim.dp(6f), cardRect.bottom - Dim.dp(20f),
                        cardRect.right - Dim.dp(14f), cardRect.bottom - Dim.dp(16f));
            } else {
                picRect.set(cardRect.left, cardRect.top, cardRect.right, cardRect.bottom - Dim.dp(12f));
                picRadius = cardRadius;
                titleRect.set(cardRect.left + Dim.dp(6f), cardRect.bottom - Dim.dp(21f),
                        cardRect.right - Dim.dp(14f), cardRect.bottom - Dim.dp(17f));
            }

            picClipPath.rewind();
            picClipPath.addRoundRect(picRect, picRadius, picRadius, Path.Direction.CW);

            sunR = Math.max(Dim.dp(2.5f), Math.min(picRect.width(), picRect.height()) * 0.14f);
            sunCx = picRect.right - picRect.width() * 0.24f;
            sunCy = picRect.top + picRect.height() * 0.28f;

            backHillPath.rewind();
            backHillPath.moveTo(picRect.left - unit, picRect.bottom + unit);
            backHillPath.lineTo(picRect.left - unit, picRect.top + picRect.height() * 0.7f);
            backHillPath.quadTo(
                    picRect.left + picRect.width() * 0.34f,
                    picRect.top + picRect.height() * 0.32f,
                    picRect.left + picRect.width() * 0.72f,
                    picRect.top + picRect.height() * 0.72f);
            backHillPath.lineTo(picRect.right + unit, picRect.top + picRect.height() * 0.56f);
            backHillPath.lineTo(picRect.right + unit, picRect.bottom + unit);
            backHillPath.close();

            frontHillPath.rewind();
            frontHillPath.moveTo(picRect.left - unit, picRect.bottom + unit);
            frontHillPath.lineTo(picRect.left - unit, picRect.top + picRect.height() * 0.82f);
            frontHillPath.quadTo(
                    picRect.left + picRect.width() * 0.62f,
                    picRect.top + picRect.height() * 0.42f,
                    picRect.right + unit,
                    picRect.top + picRect.height() * 0.84f);
            frontHillPath.lineTo(picRect.right + unit, picRect.bottom + unit);
            frontHillPath.close();

            final float btnBottom = cardRect.bottom - Dim.dp(3.5f);
            final float btnTop = btnBottom - Dim.dp(7.5f);
            final float btnLeftStart = cardRect.left + Dim.dp(5f);
            final float btnGap = buttonStyle == PostButtonStyle.REDDIT ? Dim.dp(3.5f) : Dim.dp(1.5f);
            btnRects[0].set(btnLeftStart, btnTop, btnLeftStart + Dim.dp(18f), btnBottom);
            btnRects[1].set(btnRects[0].right + btnGap, btnTop, btnRects[0].right + btnGap + Dim.dp(14f), btnBottom);
            btnRects[2].set(btnRects[1].right + btnGap, btnTop, btnRects[1].right + btnGap + Dim.dp(12f), btnBottom);

            if (floatingBar) {
                final float barH = Dim.dp(14f);
                final float barBottom = h - Dim.dp(6f);
                final float barTop = barBottom - barH;
                if (barSearch) {
                    final float searchLeft = w - pad - barH;
                    searchRect.set(searchLeft, barTop, searchLeft + barH, barBottom);
                    navRect.set(pad, barTop, searchRect.left - Dim.dp(3f), barBottom);
                } else {
                    navRect.set(pad + Dim.dp(2f), barTop, w - pad - Dim.dp(2f), barBottom);
                }
            } else {
                navRect.set(0, h - Dim.dp(16f), w, h);
            }

            final int dotCount = dotCx.length;
            final float navSpan = navRect.width() - Dim.dp(10f);
            final float dotStart = navRect.left + Dim.dp(5f);
            for (int i = 0; i < dotCount; i++) {
                dotCx[i] = dotStart + ((i + 0.5f) / dotCount) * navSpan;
            }
            dotCy = navRect.centerY();
            dotR = Dim.dp(2f);

            final float pillW = navRect.width() / dotCount + Dim.dp(2f);
            navPillRect.set(
                    dotCx[0] - pillW / 2f,
                    navRect.top + Dim.dp(2f),
                    dotCx[0] + pillW / 2f,
                    navRect.bottom - Dim.dp(2f));

            if (rtl) {
                mirror(avatarRect, w);
                mirror(tabCapsuleRect, w);
                for (RectF r : tabRects) {
                    mirror(r, w);
                }
                mirror(tabUnderlineRect, w);
                mirror(titleRect, w);
                for (RectF r : btnRects) {
                    mirror(r, w);
                }
                mirror(navRect, w);
                mirror(navPillRect, w);
                mirror(searchRect, w);
                sunCx = w - sunCx;
                for (int i = 0; i < dotCx.length; i++) {
                    dotCx[i] = w - dotCx[i];
                }
            }

            searchCx = Math.round(searchRect.centerX());
            searchCy = Math.round(searchRect.centerY());
            searchRadius = Dim.dp(2.6f);

            final float outerBtnR = btnRects[0].height() / 2f;
            final float innerBtnR = Dim.dp(1.5f);
            setCornerRadii(btnLeftRadii, rtl ? innerBtnR : outerBtnR, rtl ? outerBtnR : innerBtnR);
            setCornerRadii(btnMidRadii, innerBtnR, innerBtnR);
            setCornerRadii(btnRightRadii, rtl ? outerBtnR : innerBtnR, rtl ? innerBtnR : outerBtnR);
            btnLeftPath.rewind();
            btnLeftPath.addRoundRect(btnRects[0], btnLeftRadii, Path.Direction.CW);
            btnMidPath.rewind();
            btnMidPath.addRoundRect(btnRects[1], btnMidRadii, Path.Direction.CW);
            btnRightPath.rewind();
            btnRightPath.addRoundRect(btnRects[2], btnRightRadii, Path.Direction.CW);

            if (cardStyle == PostCardStyle.FULL) {
                fadeShader = new LinearGradient(
                        0, picRect.top + picRect.height() * 0.35f,
                        0, picRect.bottom,
                        Color.TRANSPARENT, 0xCC000000,
                        Shader.TileMode.CLAMP);
            } else if (cardStyle == PostCardStyle.FADE || cardStyle == PostCardStyle.MATCH) {
                fadeShader = new LinearGradient(
                        0, picRect.top + picRect.height() * 0.42f,
                        0, picRect.bottom,
                        ColorUtils.setAlphaComponent(cardFillColor, 0), cardFillColor,
                        Shader.TileMode.CLAMP);
            } else {
                fadeShader = null;
            }
            fadePaint.setShader(fadeShader);
        }

        private static void setCornerRadii(float[] out, float leftR, float rightR) {
            out[0] = leftR;
            out[1] = leftR;
            out[2] = rightR;
            out[3] = rightR;
            out[4] = rightR;
            out[5] = rightR;
            out[6] = leftR;
            out[7] = leftR;
        }

        private static void mirror(RectF rect, float width) {
            rect.set(width - rect.right, rect.top, width - rect.left, rect.bottom);
        }

        @Override
        protected void onDraw(@NonNull Canvas canvas) {
            final int w = getWidth();
            final int h = getHeight();
            if (w <= 0 || h <= 0) {
                return;
            }

            if (saveMineMode) {
                final float inset = unit;
                borderRect.set(inset, inset, w - inset, h - inset);
                dashPaint.setColor(defaultBorderColor);
                final float dashR = Math.max(0f, outerCorner - inset);
                canvas.drawRoundRect(borderRect, dashR, dashR, dashPaint);
                plusPaint.setColor(plusColor);
                canvas.drawLine(plusCx - plusArm, plusCy, plusCx + plusArm, plusCy, plusPaint);
                canvas.drawLine(plusCx, plusCy - plusArm, plusCx, plusCy + plusArm, plusPaint);
                return;
            }

            PreviewColors c = colors;
            if (c == null) {
                return;
            }

            final int saveCount = canvas.save();
            try {
                canvas.clipPath(clipPath);

                fillPaint.setColor(c.canvas());
                canvas.drawRect(outerRect, fillPaint);

                fillPaint.setColor(STOCK_LOGO_ORANGE);
                canvas.drawRoundRect(avatarRect, avatarRadius, avatarRadius, fillPaint);

                drawTabs(canvas, c);

                fillPaint.setColor(c.background());
                canvas.drawPath(sheetPath, fillPaint);

                fillPaint.setColor(cardFillColor);
                canvas.drawPath(cardPath, fillPaint);

                drawPicture(canvas);

                fillPaint.setColor(titleColor);
                final float titleR = titleRect.height() / 2f;
                canvas.drawRoundRect(titleRect, titleR, titleR, fillPaint);

                drawButtons(canvas, c);
                drawNavBar(canvas, c);
            } catch (Exception ex) {
                Logger.printException(() -> "onDraw failure", ex);
            } finally {
                canvas.restoreToCount(saveCount);
            }

            final float strokeWidth = selected ? selectedStroke : defaultStroke;
            final float inset = strokeWidth / 2f;
            borderRect.set(inset, inset, w - inset, h - inset);
            final float borderR = Math.max(0f, outerCorner - inset);
            strokePaint.setStrokeWidth(strokeWidth);
            strokePaint.setColor(selected ? selectedBorderColor : defaultBorderColor);
            canvas.drawRoundRect(borderRect, borderR, borderR, strokePaint);
        }

        private void drawTabs(Canvas canvas, PreviewColors c) {
            final float tabR = tabRects[0].height() / 2f;
            if (tabStyle.glass) {
                final float capR = tabCapsuleRect.height() / 2f;
                fillPaint.setColor(glassTabFillColor);
                canvas.drawRoundRect(tabCapsuleRect, capR, capR, fillPaint);
                strokePaint.setStrokeWidth(Dim.dp(0.75f));
                strokePaint.setColor(glassTabStrokeColor);
                canvas.drawRoundRect(tabCapsuleRect, capR, capR, strokePaint);

                fillPaint.setColor(tabStyle.filled ? c.accentContent() : glassTabSelectedColor);
                canvas.drawRoundRect(tabRects[0], tabR, tabR, fillPaint);
                fillPaint.setColor(unselectedTabColor);
                canvas.drawRoundRect(tabRects[1], tabR, tabR, fillPaint);
                canvas.drawRoundRect(tabRects[2], tabR, tabR, fillPaint);
            } else if (tabStyle.filled) {
                fillPaint.setColor(c.accentContent());
                canvas.drawRoundRect(tabRects[0], tabR, tabR, fillPaint);
                fillPaint.setColor(c.boxes());
                canvas.drawRoundRect(tabRects[1], tabR, tabR, fillPaint);
                canvas.drawRoundRect(tabRects[2], tabR, tabR, fillPaint);
            } else {
                fillPaint.setColor(tabLineColor);
                final float midY = tabCapsuleRect.centerY();
                final float lineH = Dim.dp(2.5f);
                for (int i = 0; i < 3; i++) {
                    canvas.drawRoundRect(
                            tabRects[i].left + unit,
                            midY - lineH / 2f,
                            tabRects[i].right - unit,
                            midY + lineH / 2f,
                            lineH / 2f, lineH / 2f, fillPaint);
                }
                fillPaint.setColor(c.accentContent());
                canvas.drawRect(tabUnderlineRect, fillPaint);
            }
        }

        private void drawPicture(Canvas canvas) {
            final int save = canvas.save();
            canvas.clipPath(picClipPath);
            fillPaint.setColor(skyColor);
            canvas.drawRect(picRect, fillPaint);
            fillPaint.setColor(sunColor);
            canvas.drawCircle(sunCx, sunCy, sunR, fillPaint);
            fillPaint.setColor(hillBackColor);
            canvas.drawPath(backHillPath, fillPaint);
            fillPaint.setColor(hillFrontColor);
            canvas.drawPath(frontHillPath, fillPaint);
            if (fadeShader != null) {
                canvas.drawRect(picRect, fadePaint);
            }
            canvas.restoreToCount(save);
        }

        private void drawButtons(Canvas canvas, PreviewColors c) {
            final int borderCol = cardStyle == PostCardStyle.FULL ? 0xAAFFFFFF : c.outline();
            if (buttonStyle == PostButtonStyle.REDDIT) {
                strokePaint.setStrokeWidth(Dim.dp(0.9f));
                strokePaint.setColor(borderCol);
                final float r = btnRects[0].height() / 2f;
                for (RectF rect : btnRects) {
                    if (cardStyle == PostCardStyle.FULL) {
                        fillPaint.setColor(0x55000000);
                        canvas.drawRoundRect(rect, r, r, fillPaint);
                    }
                    canvas.drawRoundRect(rect, r, r, strokePaint);
                }
                return;
            }
            if (buttonStyle == PostButtonStyle.JOINED_TONAL) {
                fillPaint.setColor(tonalButtonColor);
                canvas.drawPath(btnLeftPath, fillPaint);
                canvas.drawPath(btnMidPath, fillPaint);
                canvas.drawPath(btnRightPath, fillPaint);
            } else {
                if (cardStyle == PostCardStyle.FULL) {
                    fillPaint.setColor(0x55000000);
                    canvas.drawPath(btnLeftPath, fillPaint);
                    canvas.drawPath(btnMidPath, fillPaint);
                    canvas.drawPath(btnRightPath, fillPaint);
                }
                strokePaint.setStrokeWidth(Dim.dp(0.9f));
                strokePaint.setColor(borderCol);
                canvas.drawPath(btnLeftPath, strokePaint);
                canvas.drawPath(btnMidPath, strokePaint);
                canvas.drawPath(btnRightPath, strokePaint);
            }
        }

        private void drawNavBar(Canvas canvas, PreviewColors c) {
            if (floatingBar) {
                final float r = navRect.height() / 2f;
                fillPaint.setColor(navFillColor);
                canvas.drawRoundRect(navRect, r, r, fillPaint);
                strokePaint.setStrokeWidth(Dim.dp(0.9f));
                strokePaint.setColor(navEdgeColor);
                canvas.drawRoundRect(navRect, r, r, strokePaint);

                if (barSlidingPill) {
                    fillPaint.setColor(slidingPillColor);
                    final float pillR = navPillRect.height() / 2f;
                    canvas.drawRoundRect(navPillRect, pillR, pillR, fillPaint);
                }
                if (barSearch) {
                    final float sr = searchRect.height() / 2f;
                    fillPaint.setColor(navFillColor);
                    canvas.drawRoundRect(searchRect, sr, sr, fillPaint);
                    strokePaint.setStrokeWidth(Dim.dp(0.9f));
                    strokePaint.setColor(navEdgeColor);
                    canvas.drawRoundRect(searchRect, sr, sr, strokePaint);

                    strokePaint.setStrokeWidth(Dim.dp(1.1f));
                    strokePaint.setColor(c.foreground());
                    canvas.drawCircle(searchCx - Dim.dp(0.6f), searchCy - Dim.dp(0.6f), searchRadius, strokePaint);
                    canvas.drawLine(
                            searchCx + Dim.dp(1.2f), searchCy + Dim.dp(1.2f),
                            searchCx + Dim.dp(3.2f), searchCy + Dim.dp(3.2f),
                            strokePaint);
                }
            } else {
                fillPaint.setColor(navFillColor);
                canvas.drawRect(navRect, fillPaint);
                strokePaint.setStrokeWidth(Dim.dp(0.75f));
                strokePaint.setColor(c.outline());
                canvas.drawLine(navRect.left, navRect.top, navRect.right, navRect.top, strokePaint);
            }

            for (int i = 0; i < dotCx.length; i++) {
                fillPaint.setColor(i == 0 ? c.accentContent() : unselectedDotColor);
                canvas.drawCircle(dotCx[i], dotCy, dotR, fillPaint);
            }
        }
    }
}
