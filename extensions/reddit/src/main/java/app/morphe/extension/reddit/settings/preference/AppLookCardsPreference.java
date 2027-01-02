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
import android.graphics.Paint;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.util.ArrayList;
import java.util.List;

import app.morphe.extension.reddit.patches.AppLook;
import app.morphe.extension.reddit.patches.AppLook.Id;
import app.morphe.extension.reddit.patches.AppLooks;
import app.morphe.extension.reddit.patches.ThemePatch;
import app.morphe.extension.reddit.patches.ThemePreview;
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
    private static final int REMOVE_BADGE_FILL = 0xCC1A1A1A;
    private static final int UPDATE_BUTTON_HEIGHT_DP = 30;

    private record CardEntry(Id id, CardRow.Card card, AppLookThumbnailView thumbnail) {
    }

    @Nullable
    private RestartBanner restartBanner;
    @Nullable
    private CardRow cardRow;
    private final List<CardEntry> cardEntries = new ArrayList<>();
    @Nullable
    private View removeBadge;
    @Nullable
    private View updateButton;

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
            root.addView(restartBanner);

            CardRow row = new CardRow(context, str("morphe_app_look_title"), currentLookName());
            cardRow = row;
            cardEntries.clear();

            for (Id id : Id.values()) {
                AppLookThumbnailView thumbnail = new AppLookThumbnailView(context);
                CardRow.Card card = row.addCard(
                        id == Id.MINE ? createMineThumbnail(context, thumbnail) : thumbnail, "");
                card.setOnClickListener(v -> onCardClick(id));
                cardEntries.add(new CardEntry(id, card, thumbnail));
            }
            root.addView(row, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        } catch (Exception ex) {
            Logger.printException(() -> "createView failure", ex);
        }

        return root;
    }

    /**
     * Adds the buttons to remove and to update the look.
     */
    private View createMineThumbnail(Context context, View thumbnail) {
        FrameLayout frame = new FrameLayout(context);
        frame.addView(thumbnail, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        removeBadge = new RemoveBadgeView(context);
        removeBadge.setContentDescription(str("morphe_app_look_remove_mine"));
        removeBadge.setAccessibilityDelegate(ThemePreviewPreference.BUTTON_DELEGATE);
        removeBadge.setOnClickListener(v -> onRemoveMine());
        frame.addView(removeBadge, new FrameLayout.LayoutParams(
                Dim.dp40, Dim.dp40, Gravity.TOP | Gravity.END));

        updateButton = createUpdateButton(context);
        FrameLayout.LayoutParams updateParams = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, Dim.dp(UPDATE_BUTTON_HEIGHT_DP), Gravity.BOTTOM);
        updateParams.setMargins(Dim.dp8, 0, Dim.dp8, Dim.dp8);
        frame.addView(updateButton, updateParams);
        return frame;
    }

    private TextView createUpdateButton(Context context) {
        final int textColor = RedditSettingsStyle.getSettingsTextColor();
        TextView button = new TextView(context);
        button.setText(str("morphe_app_look_update"));
        button.setTextSize(12);
        button.setTypeface(ThemePreviewPreference.MEDIUM_TYPEFACE);
        button.setTextColor(ThemePreview.getContentColor(textColor));
        button.setGravity(Gravity.CENTER);
        button.setSingleLine(true);
        button.setEllipsize(TextUtils.TruncateAt.END);
        button.setPadding(Dim.dp4, 0, Dim.dp4, 0);
        button.setBackground(CustomDialog.createRoundedBackground(15, textColor));
        button.setContentDescription(str("morphe_app_look_update_mine"));
        button.setAccessibilityDelegate(ThemePreviewPreference.BUTTON_DELEGATE);
        button.setClickable(true);
        button.setFocusable(true);
        button.setOnClickListener(v -> onUpdateMine());
        return button;
    }

    @Override
    protected void refresh() {
        try {
            AppLooks looks = AppLooks.get();
            AppLook current = looks.getCurrent();
            final boolean darkMode = Utils.isDarkModeEnabled();
            String currentName = currentLookName();
            setSummary(currentName);

            View selectedCard = null;
            for (CardEntry entry : cardEntries) {
                CardRow.Card card = entry.card;
                AppLook look = looks.getLook(entry.id);
                if (look == null) {
                    String saveMine = str("morphe_app_look_save_mine");
                    card.setLabel(saveMine);
                    card.setContentDescription(saveMine);
                    card.setAccessibilityDelegate(ThemePreviewPreference.BUTTON_DELEGATE);
                    card.setSelected(false);
                    entry.thumbnail.setEmpty();
                    continue;
                }

                final boolean selected = current != null && current.id == look.id;
                if (selected) {
                    selectedCard = card;
                }
                card.setLabel(look.getCardName());
                card.setContentDescription(look.id == Id.MINE
                        ? look.getName()
                        : str("morphe_app_look_card", look.getName()));
                card.setAccessibilityDelegate(ThemePreviewPreference.CHECKABLE_DELEGATE);
                card.setSelected(selected);
                entry.thumbnail.setLook(look, ThemePatch.getPreviewColors(look, darkMode), darkMode);
            }

            if (restartBanner != null) {
                restartBanner.update(looks.isRestartPending());
            }
            if (removeBadge != null) {
                removeBadge.setVisibility(looks.getMine() != null ? View.VISIBLE : View.GONE);
            }
            if (updateButton != null) {
                updateButton.setVisibility(looks.isUpdateAvailable() ? View.VISIBLE : View.GONE);
            }
            if (cardRow != null) {
                cardRow.setHint(currentName);
                cardRow.setSelectedCard(selectedCard);
            }
        } catch (Exception ex) {
            Logger.printException(() -> "refresh failure", ex);
        }
    }

    private void onCardClick(Id id) {
        try {
            AppLook look = AppLooks.get().getLook(id);
            if (look != null) {
                AppLookSheet.show(getContext(), look, this::refresh);
            } else {
                saveMine("morphe_app_look_saved_mine");
            }
        } catch (Exception ex) {
            Logger.printException(() -> "onCardClick failure", ex);
        }
    }

    private void saveMine(String toastKey) {
        try {
            AppLooks.get().saveMine();
            Utils.showToastShort(str(toastKey));
            refresh();
        } catch (Exception ex) {
            Logger.printException(() -> "saveMine failure", ex);
        }
    }

    private void onUpdateMine() {
        try {
            if (AppLooks.get().isMineChanged()) {
                saveMine("morphe_app_look_updated_mine");
                return;
            }
            new CustomDialog.Builder(getContext())
                    .setTitle(str("morphe_app_look_replace_mine_title"))
                    .setMessage(str("morphe_app_look_replace_mine_message"))
                    .setOkButton(str("morphe_app_look_replace_mine"),
                            () -> saveMine("morphe_app_look_updated_mine"))
                    .setCancelButton()
                    .show();
        } catch (Exception ex) {
            Logger.printException(() -> "onUpdateMine failure", ex);
        }
    }

    private void onRemoveMine() {
        try {
            if (!AppLooks.get().isMineInUse()) {
                removeMine();
                return;
            }
            new CustomDialog.Builder(getContext())
                    .setTitle(str("morphe_app_look_remove_mine_title"))
                    .setMessage(str("morphe_app_look_remove_mine_message"))
                    .setOkButton(str("morphe_app_look_remove_mine"), this::removeMine)
                    .setCancelButton()
                    .show();
        } catch (Exception ex) {
            Logger.printException(() -> "onRemoveMine failure", ex);
        }
    }

    private void removeMine() {
        try {
            AppLooks.get().removeMine();
            Utils.showToastShort(str("morphe_app_look_removed_mine"));
            refresh();
        } catch (Exception ex) {
            Logger.printException(() -> "removeMine failure", ex);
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
}
