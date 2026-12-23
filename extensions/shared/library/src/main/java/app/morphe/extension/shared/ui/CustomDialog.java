/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * Original first edition code:
 * https://gitlab.com/ReVanced/revanced-patches/-/commit/584b00fd87f83504b8886e4f3f674f8c3943cd91
 * https://gitlab.com/ReVanced/revanced-patches/-/commit/2e9d6959c94df7588b9e34b18770e9f437e91926
 * https://gitlab.com/ReVanced/revanced-patches/-/commit/ece8076f7cefd752b97515014bc50fe4fd80171e
 * https://gitlab.com/ReVanced/revanced-patches/-/commit/2b62fc2224c42da024fd64602346ff30613517c0
 * https://gitlab.com/ReVanced/revanced-patches/-/commit/a426e2af5086367a2a1fee83abbbd2ea230bda06
 * https://gitlab.com/ReVanced/revanced-patches/-/commit/584b00fd87f83504b8886e4f3f674f8c3943cd91
 * https://gitlab.com/ReVanced/revanced-patches/-/commit/14a8f4fb96f5e2a4bc264a54115e0870b1a1ffa8
 * https://github.com/MorpheApp/morphe-patches/commit/f5371ca998c019609c2b5558b3408ab1fec065c8
 * https://github.com/MorpheApp/morphe-patches/pull/2638
 * https://github.com/MorpheApp/morphe-patches/pull/5751
 * https://github.com/MorpheApp/morphe-patches/pull/6374
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to Morphe contributions.
 */

package app.morphe.extension.shared.ui;

import static app.morphe.extension.shared.settings.preference.ColorPickerPreference.DISABLED_ALPHA;

import android.annotation.SuppressLint;
import android.app.Dialog;
import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.ShapeDrawable;
import android.graphics.drawable.shapes.OvalShape;
import android.graphics.drawable.shapes.RoundRectShape;
import android.os.Build;
import android.text.Spanned;
import android.text.TextUtils;
import android.text.method.LinkMovementMethod;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;
import android.widget.*;

import androidx.annotation.Nullable;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.ResourceType;
import app.morphe.extension.shared.ResourceUtils;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.settings.BaseSettings;
import app.morphe.extension.shared.theme.ThemeUtils;

/**
 * A dialog with a title, content, and up to three buttons (OK, Cancel, Neutral), built with {@link Builder}.
 * The dialog supports themed colors, rounded corners, and dynamic button layout based on screen width. It is dismissible by default.
 */
public final class CustomDialog {
    /**
     * Share of the portrait width of the screen the dialog takes up.
     */
    private static final int WINDOW_WIDTH_PERCENT = 90;

    /**
     * Corner radius of dialogs, in dp.
     */
    private static final int CORNER_RADIUS_DP = 28;

    private final Context context;
    private final Dialog dialog;
    private final LinearLayout mainLayout;
    private final LinearLayout buttonContainer;
    @Nullable
    private Button okButton;
    @Nullable
    private Button cancelButton;
    @Nullable
    private Button neutralButton;

    /**
     * Builds a custom dialog with a styled layout, including a title, content, and buttons.
     * The dialog's appearance adapts to the app's dark mode setting, with rounded corners and customizable button actions.
     * Buttons adjust dynamically to their text content and are arranged in a single row if they fit within the width
     * of the dialog, with the Neutral button aligned to the left and OK/Cancel buttons centered on the right.
     * If buttons do not fit, each is placed on a separate row, all aligned to the right.
     * Only the buttons that are set are shown.
     */
    public static final class Builder {
        private final Context context;
        @Nullable
        private CharSequence title;
        @Nullable
        private CharSequence message;
        private boolean messageSelectable;
        @Nullable
        private EditText editText;
        /**
         * Content in the order it is shown. A null view marks where the message and EditText go.
         */
        private final List<ContentView> content = new ArrayList<>();
        private boolean hasTextContent;
        @Nullable
        private CharSequence okButtonText;
        @Nullable
        private Runnable onOkClick;
        @Nullable
        private CharSequence cancelButtonText;
        @Nullable
        private Runnable onCancelClick;
        @Nullable
        private CharSequence neutralButtonText;
        @Nullable
        private Runnable onNeutralClick;
        private boolean dismissDialogOnNeutralClick = true;

        public Builder(Context context) {
            this.context = context;
        }

        public Builder setTitle(@Nullable CharSequence title) {
            this.title = title;
            return this;
        }

        /**
         * @param message Supports Spanned for HTML. Shown above the EditText, if one is set.
         */
        public Builder setMessage(@Nullable CharSequence message) {
            this.message = message;
            addTextContent();
            return this;
        }

        /**
         * Lets the user select and copy any part of the message.
         */
        public Builder setMessageSelectable() {
            this.messageSelectable = true;
            return this;
        }

        /**
         * Shows an EditText styled to match the dialog.
         */
        public Builder setEditText(@Nullable EditText editText) {
            this.editText = editText;
            addTextContent();
            return this;
        }

        private void addTextContent() {
            if (!hasTextContent) {
                hasTextContent = true;
                content.add(new ContentView(null, null));
            }
        }

        /**
         * Adds a view below the content added before it, with the layout params it has,
         * or at the full width of the dialog if it has none.
         */
        public Builder addContent(View view) {
            return addContent(view, null);
        }

        /**
         * Adds a view below the content added before it.
         */
        public Builder addContent(View view, @Nullable LinearLayout.LayoutParams params) {
            content.add(new ContentView(view, params));
            return this;
        }

        /**
         * Adds a view that scrolls if the dialog does not fit on screen.
         */
        public Builder addScrollableContent(View view) {
            return addContent(createContentScrollView(context, view), scrollableParams());
        }

        /**
         * OK button with the localized "OK" text that only dismisses the dialog.
         */
        public Builder setOkButton() {
            return setOkButton((CharSequence) null);
        }

        /**
         * OK button that only dismisses the dialog.
         *
         * @param text Button text, or null for the localized "OK" text.
         */
        public Builder setOkButton(@Nullable CharSequence text) {
            return setOkButton(text, () -> {});
        }

        /**
         * OK button with the localized "OK" text.
         */
        public Builder setOkButton(@Nullable Runnable onClick) {
            return setOkButton(null, onClick);
        }

        /**
         * @param text Button text, or null for the localized "OK" text.
         */
        public Builder setOkButton(@Nullable CharSequence text, @Nullable Runnable onClick) {
            this.okButtonText = text;
            this.onOkClick = onClick;
            return this;
        }

        /**
         * Cancel button that only dismisses the dialog.
         */
        public Builder setCancelButton() {
            return setCancelButton(() -> {});
        }

        public Builder setCancelButton(@Nullable Runnable onClick) {
            return setCancelButton(null, onClick);
        }

        /**
         * @param text Button text, or null for the localized "Cancel" text. A dialog with a third
         *             action, such as Restore beside Backup and Close, takes its place.
         */
        public Builder setCancelButton(@Nullable CharSequence text, @Nullable Runnable onClick) {
            this.cancelButtonText = text;
            this.onCancelClick = onClick;
            return this;
        }

        public Builder setNeutralButton(@Nullable CharSequence text, @Nullable Runnable onClick) {
            this.neutralButtonText = text;
            this.onNeutralClick = onClick;
            return this;
        }

        /**
         * Keeps the dialog open when the Neutral button is clicked.
         */
        public Builder keepOpenOnNeutralClick() {
            this.dismissDialogOnNeutralClick = false;
            return this;
        }

        public CustomDialog build() {
            Logger.printDebug(() -> "Creating custom dialog with title: " + title);
            return new CustomDialog(this);
        }

        /**
         * Builds the dialog and shows it.
         */
        public CustomDialog show() {
            CustomDialog customDialog = build();
            customDialog.show();
            return customDialog;
        }
    }

    private record ContentView(@Nullable View view, @Nullable LinearLayout.LayoutParams params) {
    }

    /**
     * Creates an EditText styled like the one {@link Builder#setEditText} shows,
     * for dialogs that build their own content layout.
     */
    public static EditText createEditText(Context context) {
        EditText editText = new EditText(context);
        styleEditText(editText);
        return editText;
    }

    /**
     * Creates the field below a list, for a value that is not in the list.
     *
     * @param isCustom       If the value is not in the list, so it can be edited.
     * @param onValueChanged Called with the trimmed text after each change.
     */
    public static EditText createCustomValueEditText(Context context, String hint, String value, boolean isCustom,
                                                     Consumer<String> onValueChanged) {
        EditText editText = createEditText(context);
        editText.setText(value);
        editText.setSelection(value.length());
        editText.setHint(hint);
        editText.setSingleLine(true);
        editText.setEnabled(isCustom);
        editText.addTextChangedListener((AfterTextChanged) text -> onValueChanged.accept(text.toString().trim()));
        return editText;
    }

    /**
     * Styles a subclass of EditText like {@link #createEditText} does.
     */
    public static void styleEditText(EditText editText) {
        editText.setTextSize(16);
        setEditTextColors(editText);
        styleCard(editText);
    }

    /**
     * The default gray of a hint is hard to read on some themes, so it follows the text color.
     */
    private static void setEditTextColors(EditText editText) {
        final int textColor = ThemeUtils.getDialogTextColor();
        editText.setTextColor(textColor);
        editText.setHintTextColor(Utils.withAlpha(textColor, 0x99));
    }

    /**
     * Gives a view the background and the padding of a text field, such as a row of a list
     * or a layout of a field and the unit of its value.
     */
    public static void styleCard(View view) {
        view.setPadding(Dim.dp12, Dim.dp8, Dim.dp12, Dim.dp8);
        view.setBackground(createCardBackground());
        view.setClipToOutline(true);
    }

    private CustomDialog(Builder builder) {
        this.context = builder.context;
        this.dialog = new Dialog(context);
        this.dialog.requestWindowFeature(Window.FEATURE_NO_TITLE); // Remove default title bar.

        // Create main layout.
        mainLayout = createMainLayout();
        LanguageDirection.apply(mainLayout);
        addTitle(builder.title);
        for (ContentView item : builder.content) {
            if (item.view() == null) {
                addTextContent(builder.message, builder.messageSelectable, builder.editText);
            } else {
                addContentAt(mainLayout.getChildCount(), item.view(), item.params());
            }
        }
        buttonContainer = createButtonContainer(builder);
        mainLayout.addView(buttonContainer);

        // Set dialog content and window attributes.
        dialog.setContentView(mainLayout);
        Window window = dialog.getWindow();
        if (window != null) {
            Utils.setDialogWindowParameters(window, Gravity.CENTER, 0, WINDOW_WIDTH_PERCENT, false);
            window.setWindowAnimations(android.R.style.Animation_Dialog);
        }
    }

    public Dialog getDialog() {
        return dialog;
    }

    public Context getContext() {
        return context;
    }

    public void show() {
        dialog.show();
    }

    public void dismiss() {
        dialog.dismiss();
    }

    /**
     * Shows the dialog with the keyboard open, so the text can be edited right away.
     *
     * @param editText A text field of the dialog.
     */
    public void showWithKeyboard(EditText editText) {
        Window window = dialog.getWindow();
        if (window != null) {
            window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE);
        }
        editText.requestFocus();
        dialog.show();
    }

    /**
     * Shows the dialog as tall as the screen, for content that scrolls on its own, with the
     * buttons kept above the keyboard.
     *
     * @param keyboardHidden If the keyboard stays closed until a text field is tapped.
     */
    // A dialog window is not drawn edge to edge, so resizing for the keyboard still applies to it.
    @SuppressWarnings("deprecation")
    public void showFullHeight(boolean keyboardHidden) {
        dialog.show();
        Window window = dialog.getWindow();
        if (window == null) return;

        WindowManager.LayoutParams params = window.getAttributes();
        params.height = WindowManager.LayoutParams.MATCH_PARENT;
        window.setAttributes(params);
        window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE
                | (keyboardHidden ? WindowManager.LayoutParams.SOFT_INPUT_STATE_HIDDEN : 0));
    }

    /**
     * Adds a view below the content, above the buttons, with the layout params it has,
     * or at the full width of the dialog if it has none.
     */
    public void addContent(View view) {
        addContent(view, null);
    }

    /**
     * Adds a view below the content, above the buttons.
     */
    public void addContent(View view, @Nullable LinearLayout.LayoutParams params) {
        addContentAt(mainLayout.indexOfChild(buttonContainer), view, params);
    }

    /**
     * Adds a view below the content, above the buttons, that scrolls if the dialog does not fit on screen.
     */
    public void addScrollableContent(View view) {
        addContent(createContentScrollView(context, view), scrollableParams());
    }

    private void addContentAt(int index, View view, @Nullable LinearLayout.LayoutParams params) {
        if (params == null) {
            // Keeps the layout params the view already has.
            mainLayout.addView(view, index);
        } else {
            mainLayout.addView(view, index, params);
        }
    }

    /**
     * @return The OK button, or null if the dialog has none.
     */
    @Nullable
    public Button getOkButton() {
        return okButton;
    }

    /**
     * @return The Cancel button, or null if the dialog has none.
     */
    @Nullable
    public Button getCancelButton() {
        return cancelButton;
    }

    /**
     * @return The Neutral button, or null if the dialog has none.
     */
    @Nullable
    public Button getNeutralButton() {
        return neutralButton;
    }

    private static LinearLayout.LayoutParams fullWidthParams() {
        return new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
    }

    private static ScrollView createContentScrollView(Context context, View content) {
        ScrollView scrollView = new ScrollView(context);
        // Disable the vertical scrollbar.
        scrollView.setVerticalScrollBarEnabled(false);
        scrollView.setOverScrollMode(View.OVER_SCROLL_NEVER);
        scrollView.addView(content);
        return scrollView;
    }

    /**
     * Weighted, so the content shrinks before the buttons are pushed off a short screen.
     */
    private static LinearLayout.LayoutParams scrollableParams() {
        return new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1.0f);
    }

    /**
     * Creates the main layout for the dialog with vertical orientation and rounded corners.
     *
     * @return The configured LinearLayout for the dialog.
     */
    private LinearLayout createMainLayout() {
        LinearLayout layout = new LinearLayout(context);
        layout.setOrientation(LinearLayout.VERTICAL);
        layout.setPadding(Dim.dp24, Dim.dp16, Dim.dp24, Dim.dp24);
        layout.setBackground(createRoundedBackground(CORNER_RADIUS_DP, ThemeUtils.getDialogBackgroundColor()));

        return layout;
    }

    /**
     * Adds a title to the dialog if provided.
     *
     * @param title The title text to display.
     */
    private void addTitle(CharSequence title) {
        if (Utils.isEmpty(title)) return;

        LinearLayout.LayoutParams params = fullWidthParams();
        params.setMargins(0, 0, 0, Dim.dp16);
        mainLayout.addView(createTitle(context, title), params);
    }

    /**
     * Adds a message or EditText to the dialog within a ScrollView.
     *
     * @param message           The message text to display (supports Spanned for HTML), or null if there is none.
     * @param messageSelectable If the user can select and copy any part of the message.
     * @param editText          The EditText to include, or null if no EditText is needed.
     */
    private void addTextContent(CharSequence message, boolean messageSelectable, @Nullable EditText editText) {
        // Create content container (message/EditText) inside a ScrollView only if message or editText is provided.
        if (message == null && editText == null) return;

        LinearLayout contentContainer = new LinearLayout(context);
        contentContainer.setOrientation(LinearLayout.VERTICAL);
        ScrollView scrollView = createContentScrollView(context, contentContainer);

        // EditText (if provided).
        if (editText != null) {
            if (message != null) {
                // Above the field, outside its background.
                LinearLayout.LayoutParams messageParams = fullWidthParams();
                messageParams.setMargins(0, 0, 0, Dim.dp16);
                mainLayout.addView(createMessageView(message, messageSelectable), messageParams);
            }

            styleCard(scrollView);

            // Remove EditText from its current parent, if any.
            ViewGroup parent = (ViewGroup) editText.getParent();
            if (parent != null) parent.removeView(editText);
            // Style the EditText to match the dialog theme.
            setEditTextColors(editText);
            editText.setBackgroundColor(Color.TRANSPARENT);
            editText.setPadding(0, 0, 0, 0);
            contentContainer.addView(editText, fullWidthParams());
            // Message (if there is no EditText).
        } else {
            contentContainer.addView(createMessageView(message, messageSelectable), fullWidthParams());
        }

        // Add ScrollView to main layout only if content exist.
        mainLayout.addView(scrollView, scrollableParams());
    }

    private TextView createMessageView(CharSequence message, boolean selectable) {
        // Supports Spanned (HTML).
        TextView messageView = createText(context, message, 16);
        // Enable HTML link clicking if the message contains links.
        if (message instanceof Spanned) {
            messageView.setMovementMethod(LinkMovementMethod.getInstance());
        }
        if (selectable) {
            messageView.setTextIsSelectable(true);
        }
        return messageView;
    }

    /**
     * Creates the buttons of the dialog, arranging them dynamically based on their widths.
     *
     * @param builder The text and the action of each button. A button without an action is not shown.
     */
    private LinearLayout createButtonContainer(Builder builder) {
        LinearLayout container = new LinearLayout(context);
        container.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams containerParams = fullWidthParams();
        containerParams.setMargins(0, Dim.dp16, 0, 0);
        container.setLayoutParams(containerParams);

        List<Button> buttons = new ArrayList<>();

        // Create buttons in order: Neutral, Cancel, OK.
        if (builder.neutralButtonText != null && builder.onNeutralClick != null) {
            neutralButton = createButton(context, dialog, builder.neutralButtonText,
                    builder.onNeutralClick, false, builder.dismissDialogOnNeutralClick);
            buttons.add(neutralButton);
        }
        if (builder.onCancelClick != null) {
            cancelButton = createButton(context, dialog, textOrSystemString(builder.cancelButtonText, "cancel"),
                    builder.onCancelClick, false, true);
            buttons.add(cancelButton);
        }
        if (builder.onOkClick != null) {
            okButton = createButton(context, dialog, textOrSystemString(builder.okButtonText, "ok"),
                    builder.onOkClick, true, true);
            buttons.add(okButton);
        }

        // Handle button layout.
        layoutButtons(container, buttons);
        return container;
    }

    private static CharSequence textOrSystemString(@Nullable CharSequence text, String systemString) {
        return text != null ? text : ResourceUtils.getSystemStringByLocale(
                systemString, BaseSettings.MORPHE_LANGUAGE.get().getLocale());
    }

    /**
     * Creates a button styled like the secondary buttons of the dialog,
     * for dialogs that add buttons of their own. It is as wide as its text, unless it is added
     * with other layout params.
     *
     * @param onClick The action to perform on button click, or null for no action.
     */
    public static Button createButton(Context context, CharSequence text, @Nullable Runnable onClick) {
        return createStandaloneButton(context, text, onClick, false);
    }

    /**
     * Creates a button styled like the OK button of the dialog, with the accent background,
     * for dialogs that add buttons of their own.
     *
     * @param onClick The action to perform on button click, or null for no action.
     */
    public static Button createAccentButton(Context context, CharSequence text, @Nullable Runnable onClick) {
        return createStandaloneButton(context, text, onClick, true);
    }

    private static Button createStandaloneButton(Context context, CharSequence text,
                                                 @Nullable Runnable onClick, boolean accent) {
        Button button = createButton(context, null, text, onClick, accent, false);
        button.setPadding(Dim.dp12, 0, Dim.dp12, 0);
        button.setMinHeight(Dim.dp36);
        button.setLayoutParams(new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, Dim.dp36));
        return button;
    }

    /**
     * @param dialog        The dialog to dismiss on click, or null if no dismissal is needed.
     * @param isOkButton    If true, uses the OK button style (accent background); otherwise uses the secondary style.
     * @param dismissDialog If true, dismisses the dialog when the button is clicked.
     */
    private static Button createButton(Context context, @Nullable Dialog dialog,
                                       CharSequence text, @Nullable Runnable onClick,
                                       boolean isOkButton, boolean dismissDialog) {
        Button button = new Button(context, null, 0);
        button.setText(text);
        button.setTextSize(14);
        button.setAllCaps(false);
        button.setSingleLine(true);
        button.setEllipsize(TextUtils.TruncateAt.END);
        button.setGravity(Gravity.CENTER);
        // Set internal padding.
        button.setPadding(Dim.dp8, 0, Dim.dp8, 0);
        // Clear theme-imposed minimum width so text is never clipped with ellipsis.
        button.setMinWidth(0);
        button.setMinimumWidth(0);
        setButtonColors(button, isOkButton);

        ViewAnimations.applyPressEffect(button);

        button.setOnClickListener(v -> {
            if (onClick != null) onClick.run();
            if (dismissDialog && dialog != null) dialog.dismiss();
        });

        return button;
    }

    /**
     * Creates a row of equally sized buttons, to add to a dialog or a sheet below its content.
     */
    public static LinearLayout createButtonRow(Context context, Button... buttons) {
        LinearLayout row = new LinearLayout(context);
        row.setOrientation(LinearLayout.HORIZONTAL);
        for (int i = 0; i < buttons.length; i++) {
            LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(0, Dim.dp36, 1.0f);
            if (i > 0) params.setMarginStart(Dim.dp8);
            // The text is centered, so this only leaves more of it visible in a narrow button.
            buttons[i].setPadding(Dim.dp4, 0, Dim.dp4, 0);
            row.addView(buttons[i], params);
        }

        LinearLayout.LayoutParams rowParams = fullWidthParams();
        rowParams.setMargins(0, Dim.dp16, 0, 0);
        row.setLayoutParams(rowParams);
        return row;
    }

    /**
     * Returns the usable pixel width available for buttons inside the dialog.
     * The dialog window is as wide in landscape as in portrait; mainLayout horizontal padding = dp24 * 2.
     */
    private int buttonAreaWidth() {
        return Dim.pctPortraitWidth(WINDOW_WIDTH_PERCENT) - Dim.dp24 * 2;
    }

    /**
     * Measures the intrinsic width of a button, capped at the available button area.
     */
    private int measureButtonWidth(Button button) {
        int widthSpec = View.MeasureSpec.makeMeasureSpec(buttonAreaWidth(), View.MeasureSpec.AT_MOST);
        int heightSpec = View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED);
        button.measure(widthSpec, heightSpec);
        return button.getMeasuredWidth();
    }

    /**
     * Arranges buttons in the dialog, either in a single row or multiple rows based on their total width.
     *
     * @param buttonContainer The container for the buttons.
     * @param buttons         The buttons to arrange, ordered Neutral, Cancel, OK.
     */
    private void layoutButtons(LinearLayout buttonContainer, List<Button> buttons) {
        if (buttons.isEmpty()) return;

        // Single button: stretch to full width.
        if (buttons.size() == 1) {
            buttonContainer.addView(buttons.get(0), new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, Dim.dp36));
            return;
        }

        // Check if buttons fit in one row, with the gaps between them.
        int[] buttonWidths = new int[buttons.size()];
        int totalWidth = (buttons.size() - 1) * Dim.dp8;
        for (int i = 0; i < buttons.size(); i++) {
            buttonWidths[i] = measureButtonWidth(buttons.get(i));
            totalWidth += buttonWidths[i];
        }

        if (totalWidth <= buttonAreaWidth()) {
            // Single row: Neutral, Cancel, OK.
            layoutButtonsInRow(buttonContainer, buttons, buttonWidths);
        } else {
            // Multiple rows: OK, Cancel, Neutral.
            layoutButtonsInColumns(buttonContainer, buttons);
        }
    }

    /**
     * Arranges buttons in a single horizontal row with widths proportional to their text.
     *
     * @param buttonContainer The container for the buttons.
     * @param buttons         The list of buttons to arrange.
     * @param buttonWidths    The measured widths of the buttons.
     */
    private void layoutButtonsInRow(LinearLayout buttonContainer, List<Button> buttons, int[] buttonWidths) {
        LinearLayout rowContainer = new LinearLayout(context);
        rowContainer.setOrientation(LinearLayout.HORIZONTAL);
        rowContainer.setGravity(Gravity.CENTER);

        int last = buttons.size() - 1;
        for (int i = 0; i <= last; i++) {
            LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(0, Dim.dp36, buttonWidths[i]);
            params.setMargins(i == 0 ? 0 : Dim.dp4, 0, i == last ? 0 : Dim.dp4, 0);
            rowContainer.addView(buttons.get(i), params);
        }

        buttonContainer.addView(rowContainer, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT));
    }

    /**
     * Arranges buttons in separate rows, ordered OK, Cancel, Neutral.
     *
     * @param buttonContainer The container for the buttons.
     * @param buttons         The list of buttons to arrange.
     */
    private void layoutButtonsInColumns(LinearLayout buttonContainer, List<Button> buttons) {
        for (int i = buttons.size() - 1; i >= 0; i--) {
            LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, Dim.dp36);
            // Gap below every button but the last one.
            params.setMargins(0, 0, 0, i == 0 ? 0 : Dim.dp8);
            buttonContainer.addView(buttons.get(i), params);
        }
    }

    /**
     * Creates a styled modern search bar with a functional clear button.
     *
     * @param context Context used to create the EditText.
     * @param hint The placeholder text to display.
     * @param onQueryChanged Callback triggered when the text changes.
     * @return The configured EditText search bar.
     */
    @SuppressLint("ClickableViewAccessibility")
    public static EditText createSearchBar(Context context, String hint, Consumer<String> onQueryChanged) {
        EditText searchBar = new EditText(context);
        searchBar.setTextSize(16);
        searchBar.setHint(hint);
        searchBar.setSingleLine(true);
        setEditTextColors(searchBar);
        searchBar.setHapticFeedbackEnabled(false);
        searchBar.setPadding(Dim.dp12, Dim.dp8, Dim.dp12, Dim.dp8);
        searchBar.setCompoundDrawablePadding(Dim.dp8);
        searchBar.setBackground(createRoundedBackground(20, ThemeUtils.getEditTextBackground()));

        int searchIconResId = ResourceUtils.getIdentifierOrThrow(
                ResourceType.DRAWABLE, "morphe_settings_search_icon_bold");
        int clearIconResId = ResourceUtils.getIdentifierOrThrow(
                ResourceType.DRAWABLE, "morphe_settings_search_remove_bold");

        Drawable searchIcon = context.getDrawable(searchIconResId);
        if (searchIcon != null) {
            searchIcon.setBounds(0, 0, Dim.dp20, Dim.dp20);
            searchIcon.setTint(ThemeUtils.getDialogTextColor());
        }

        Drawable clearIcon = context.getDrawable(clearIconResId);
        if (clearIcon != null) {
            clearIcon.setBounds(0, 0, Dim.dp20, Dim.dp20);
            clearIcon.setTint(ThemeUtils.getDialogTextColor());
        }

        searchBar.setCompoundDrawables(searchIcon, null, null, null);

        searchBar.addTextChangedListener((AfterTextChanged) s -> {
            searchBar.setCompoundDrawables(searchIcon, null,
                    Utils.isEmpty(s) ? null : clearIcon, null);
            if (onQueryChanged != null) {
                onQueryChanged.accept(s.toString());
            }
        });

        searchBar.setOnTouchListener((v, event) -> {
            if (event.getAction() == MotionEvent.ACTION_UP) {
                Drawable[] drawables = searchBar.getCompoundDrawables();
                if (drawables[2] != null && event.getX() >=
                        (searchBar.getWidth() - drawables[2].getBounds().width() - searchBar.getPaddingRight())) {
                    searchBar.setText("");
                    return true;
                }
            }
            return false;
        });

        return searchBar;
    }

    /**
     * Colors a button or a chip like the OK button, with the inverted accent background,
     * or like the Cancel and Neutral buttons.
     */
    public static void setButtonColors(TextView button, boolean accent) {
        button.setBackground(createRoundedBackground(20, accent
                ? ThemeUtils.getOkButtonBackgroundColor()
                : ThemeUtils.getCancelOrNeutralButtonBackgroundColor()));
        button.setTextColor(accent
                ? ThemeUtils.getOkButtonTextColor()
                : ThemeUtils.getCancelOrNeutralButtonTextColor());
    }

    /**
     * Creates the centered title of a dialog or a sheet.
     */
    static TextView createTitle(Context context, CharSequence text) {
        TextView view = createBoldText(context, text, 18);
        view.setTextColor(ThemeUtils.getDialogTitleColor());
        view.setGravity(Gravity.CENTER);
        return view;
    }

    /**
     * Creates text in the color of the dialog.
     */
    public static TextView createText(Context context, CharSequence text, float sizeSp) {
        TextView view = new TextView(context);
        view.setText(text);
        view.setTextSize(sizeSp);
        view.setTextColor(ThemeUtils.getDialogTextColor());
        return view;
    }

    /**
     * Creates bold text in the color of the dialog, such as the title of a card.
     */
    public static TextView createBoldText(Context context, CharSequence text, float sizeSp) {
        TextView view = createText(context, text, sizeSp);
        view.setTypeface(Typeface.DEFAULT_BOLD);
        return view;
    }

    /**
     * Creates dimmed text, such as the summary of a row.
     */
    public static TextView createSecondaryText(Context context, CharSequence text, float sizeSp) {
        TextView view = createText(context, text, sizeSp);
        view.setTextColor(ThemeUtils.getDialogSecondaryTextColor());
        return view;
    }

    /**
     * Creates the centered dimmed text shown in place of a list, such as while it is empty or loads.
     */
    public static TextView createEmptyText(Context context, CharSequence text) {
        TextView view = createSecondaryText(context, text, 14);
        view.setGravity(Gravity.CENTER);
        view.setPadding(Dim.dp12, Dim.dp24, Dim.dp12, Dim.dp24);
        return view;
    }

    /**
     * Enables or disables a view that keeps its look when disabled, such as a button, and fades it to show it.
     */
    public static void setEnabled(View view, boolean enabled) {
        view.setEnabled(enabled);
        view.setAlpha(enabled ? 1f : DISABLED_ALPHA);
    }

    /**
     * Cuts text to one line, such as the title of a row.
     */
    public static TextView toSingleLine(TextView view) {
        view.setSingleLine(true);
        view.setEllipsize(TextUtils.TruncateAt.END);
        return view;
    }

    /**
     * Creates a row as wide as the dialog with a text and a switch.
     */
    public static Switch createSwitch(Context context, CharSequence text, boolean checked) {
        Switch view = new Switch(context);
        view.setText(text);
        view.setTextSize(16);
        view.setTextColor(ThemeUtils.getDialogTextColor());
        view.setMinHeight(Dim.dp48);
        view.setSwitchPadding(Dim.dp8);
        view.setChecked(checked);
        return view;
    }

    /**
     * Creates a checkbox in the color of the dialog. The default colors come from the theme
     * of the app, which can be unreadable on a dark dialog.
     */
    public static CheckBox createCheckBox(Context context, CharSequence text, boolean checked) {
        final int color = ThemeUtils.getDialogTextColor();
        CheckBox view = new CheckBox(context);
        view.setText(text);
        view.setTextSize(14);
        view.setTextColor(color);
        view.setButtonTintList(new ColorStateList(
                new int[][]{{android.R.attr.state_checked}, {}},
                new int[]{color, Utils.withAlpha(color, 0x66)}));
        view.setChecked(checked);
        return view;
    }

    /**
     * Creates the dimmed title of a section of the dialog content, such as above a {@link ChoiceGroup}.
     */
    public static TextView createSectionTitle(Context context, CharSequence text) {
        TextView title = createSecondaryText(context, text, 14);
        title.setPadding(0, Dim.dp12, 0, Dim.dp8);
        title.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            title.setAccessibilityHeading(true);
        }
        return title;
    }

    /**
     * Creates a rounded solid color background drawable.
     *
     * @param radiusDp The corner radius in dp.
     * @param color The solid color for the background.
     * @return The configured ShapeDrawable.
     */
    public static ShapeDrawable createRoundedBackground(int radiusDp, int color) {
        ShapeDrawable background = new ShapeDrawable(new RoundRectShape(
                Dim.roundedCorners(radiusDp), null, null));
        background.getPaint().setColor(color);
        return background;
    }

    /**
     * Creates the background of a text field, a card or a list.
     */
    public static ShapeDrawable createCardBackground() {
        return createRoundedBackground(10, ThemeUtils.getEditTextBackground());
    }

    /**
     * Creates a solid color circle, such as behind an icon.
     */
    public static ShapeDrawable createCircleBackground(int color) {
        ShapeDrawable background = new ShapeDrawable(new OvalShape());
        background.getPaint().setColor(color);
        return background;
    }
}
