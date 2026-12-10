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
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to Morphe contributions.
 */

package app.morphe.extension.shared.ui;

import android.annotation.SuppressLint;
import android.app.Dialog;
import android.content.Context;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.ShapeDrawable;
import android.graphics.drawable.shapes.RoundRectShape;
import android.os.Build;
import android.text.Editable;
import android.text.Spanned;
import android.text.TextUtils;
import android.text.TextWatcher;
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
     * Buttons adjust dynamically to their text content and are arranged in a single row if they fit within 80% of the
     * screen width, with the Neutral button aligned to the left and OK/Cancel buttons centered on the right.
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
        private boolean accentOkButton = true;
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
         * @param accented If the OK button uses the accent background, which is the default.
         */
        public Builder setOkButtonAccented(boolean accented) {
            this.accentOkButton = accented;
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
        editText.setTextSize(16);
        editText.setTextColor(ThemeUtils.getDialogTextColor());

        editText.setPadding(Dim.dp8, Dim.dp8, Dim.dp8, Dim.dp8);
        editText.setBackground(createRoundedBackground(10, ThemeUtils.getEditTextBackground()));
        editText.setClipToOutline(true);

        return editText;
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
        buttonContainer = createButtonContainer(builder.okButtonText, builder.onOkClick,
                builder.cancelButtonText, builder.onCancelClick, builder.neutralButtonText, builder.onNeutralClick, builder.dismissDialogOnNeutralClick,
                builder.accentOkButton);
        mainLayout.addView(buttonContainer);

        // Set dialog content and window attributes.
        dialog.setContentView(mainLayout);
        Window window = dialog.getWindow();
        if (window != null) {
            Utils.setDialogWindowParameters(window, Gravity.CENTER, 0, 90, false);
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

    /**
     * Creates the main layout for the dialog with vertical orientation and rounded corners.
     *
     * @return The configured LinearLayout for the dialog.
     */
    private LinearLayout createMainLayout() {
        LinearLayout layout = new LinearLayout(context);
        layout.setOrientation(LinearLayout.VERTICAL);
        layout.setPadding(Dim.dp24, Dim.dp16, Dim.dp24, Dim.dp24);
        layout.setBackground(createRoundedBackground(28, ThemeUtils.getDialogBackgroundColor()));

        return layout;
    }

    /**
     * Adds a title to the dialog if provided.
     *
     * @param title The title text to display.
     */
    private void addTitle(CharSequence title) {
        if (Utils.isEmpty(title)) return;

        TextView titleView = new TextView(context);
        titleView.setText(title);
        titleView.setTypeface(Typeface.DEFAULT_BOLD);
        titleView.setTextSize(18);
        titleView.setTextColor(ThemeUtils.getDialogTitleColor());
        titleView.setGravity(Gravity.CENTER);

        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        params.setMargins(0, 0, 0, Dim.dp16);
        titleView.setLayoutParams(params);

        mainLayout.addView(titleView);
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

        ScrollView scrollView = new ScrollView(context);
        // Disable the vertical scrollbar.
        scrollView.setVerticalScrollBarEnabled(false);
        scrollView.setOverScrollMode(View.OVER_SCROLL_NEVER);

        LinearLayout contentContainer = new LinearLayout(context);
        contentContainer.setOrientation(LinearLayout.VERTICAL);
        scrollView.addView(contentContainer);

        // EditText (if provided).
        if (editText != null) {
            if (message != null) {
                // Above the field, outside its background.
                LinearLayout.LayoutParams messageParams = fullWidthParams();
                messageParams.setMargins(0, 0, 0, Dim.dp16);
                mainLayout.addView(createMessageView(message, messageSelectable), messageParams);
            }

            scrollView.setBackground(createRoundedBackground(10, ThemeUtils.getEditTextBackground()));
            scrollView.setPadding(Dim.dp8, Dim.dp8, Dim.dp8, Dim.dp8);
            scrollView.setClipToOutline(true);

            // Remove EditText from its current parent, if any.
            ViewGroup parent = (ViewGroup) editText.getParent();
            if (parent != null) parent.removeView(editText);
            // Style the EditText to match the dialog theme.
            editText.setTextColor(ThemeUtils.getDialogTextColor());
            editText.setBackgroundColor(Color.TRANSPARENT);
            editText.setPadding(0, 0, 0, 0);
            contentContainer.addView(editText, fullWidthParams());
            // Message (if there is no EditText).
        } else {
            contentContainer.addView(createMessageView(message, messageSelectable), fullWidthParams());
        }

        // Weight to take available space.
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                0,
                1.0f);
        // Add ScrollView to main layout only if content exist.
        mainLayout.addView(scrollView, params);
    }

    private TextView createMessageView(CharSequence message, boolean selectable) {
        TextView messageView = new TextView(context);
        // Supports Spanned (HTML).
        messageView.setText(message);
        messageView.setTextSize(16);
        messageView.setTextColor(ThemeUtils.getDialogTextColor());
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
     * @param okButtonText                OK button text, or null to use the default "OK" string.
     * @param onOkClick                   Action for the OK button click.
     * @param cancelButtonText            Cancel button text, or null to use the default "Cancel" string.
     * @param onCancelClick               Action for the Cancel button click, or null if no Cancel button.
     * @param neutralButtonText           Neutral button text, or null if no Neutral button.
     * @param onNeutralClick              Action for the Neutral button click, or null if no Neutral button.
     * @param dismissDialogOnNeutralClick If the dialog should dismiss on Neutral button click.
     */
    private LinearLayout createButtonContainer(CharSequence okButtonText, Runnable onOkClick,
                                               @Nullable CharSequence cancelButtonText,
                                               Runnable onCancelClick, @Nullable CharSequence neutralButtonText,
                                               @Nullable Runnable onNeutralClick, boolean dismissDialogOnNeutralClick,
                                               boolean accentOkButton) {
        LinearLayout container = new LinearLayout(context);
        container.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams containerParams = fullWidthParams();
        containerParams.setMargins(0, Dim.dp16, 0, 0);
        container.setLayoutParams(containerParams);

        List<Button> buttons = new ArrayList<>();

        // Create buttons in order: Neutral, Cancel, OK.
        if (neutralButtonText != null && onNeutralClick != null) {
            neutralButton = createButton(context, dialog, neutralButtonText,
                    onNeutralClick, false, dismissDialogOnNeutralClick);
            buttons.add(neutralButton);
        }
        if (onCancelClick != null) {
            CharSequence localizedCancelString = cancelButtonText != null ? cancelButtonText
                    : ResourceUtils.getSystemStringByLocale("cancel", BaseSettings.MORPHE_LANGUAGE.get().getLocale());
            cancelButton = createButton(context, dialog, localizedCancelString,
                    onCancelClick, false, true);
            buttons.add(cancelButton);
        }
        if (onOkClick != null) {
            CharSequence localizedOkString = okButtonText != null ? okButtonText
                    : ResourceUtils.getSystemStringByLocale("ok",
                    BaseSettings.MORPHE_LANGUAGE.get().getLocale());
            okButton = createButton(context, dialog, localizedOkString,
                    onOkClick, accentOkButton, true);
            buttons.add(okButton);
        }

        // Handle button layout.
        layoutButtons(container, buttons);
        return container;
    }

    /**
     * Creates a button styled like the secondary buttons of the dialog,
     * for dialogs that add buttons of their own.
     *
     * @param onClick The action to perform on button click, or null for no action.
     */
    public static Button createButton(Context context, CharSequence text, @Nullable Runnable onClick) {
        return createButton(context, null, text, onClick, false, false);
    }

    /**
     * Creates a button styled like the OK button of the dialog, with the accent background,
     * for dialogs that add buttons of their own.
     *
     * @param onClick The action to perform on button click, or null for no action.
     */
    public static Button createAccentButton(Context context, CharSequence text, @Nullable Runnable onClick) {
        return createButton(context, null, text, onClick, true, false);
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
     * Creates a row of two equally sized buttons, to add to a dialog layout
     * in addition to the dialog buttons.
     *
     * @param context Context used to create the row.
     * @param first   Button shown on the left.
     * @param second  Button shown on the right.
     * @return The created row.
     */
    public static LinearLayout createButtonRow(Context context, Button first, Button second) {
        LinearLayout.LayoutParams firstParams = new LinearLayout.LayoutParams(0, Dim.dp36, 1.0f);
        firstParams.setMargins(0, 0, Dim.dp4, 0);
        first.setLayoutParams(firstParams);

        LinearLayout.LayoutParams secondParams = new LinearLayout.LayoutParams(0, Dim.dp36, 1.0f);
        secondParams.setMargins(Dim.dp4, 0, 0, 0);
        second.setLayoutParams(secondParams);

        LinearLayout row = new LinearLayout(context);
        row.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams rowParams = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        rowParams.setMargins(0, Dim.dp16, 0, 0);
        row.setLayoutParams(rowParams);
        row.addView(first);
        row.addView(second);

        return row;
    }

    /**
     * Returns the usable pixel width available for buttons inside the dialog.
     * Dialog window = 90% of screen width; mainLayout horizontal padding = dp24 * 2.
     */
    private int buttonAreaWidth() {
        return (int) (Dim.getScreenWidth() * 0.9f) - Dim.dp24 * 2;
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
        searchBar.setTextColor(ThemeUtils.getDialogTextColor());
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

        searchBar.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) {
                searchBar.setCompoundDrawables(searchIcon, null,
                        Utils.isEmpty(s) ? null : clearIcon, null);
                if (onQueryChanged != null) {
                    onQueryChanged.accept(s.toString());
                }
            }
            @Override public void afterTextChanged(Editable s) {}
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
     * Creates the dimmed title of a section of the dialog content, such as above a {@link ChoiceGroup}.
     */
    public static TextView createSectionTitle(Context context, CharSequence text) {
        TextView title = new TextView(context);
        title.setText(text);
        title.setTextSize(14);
        title.setTextColor(ThemeUtils.getDialogTextColor());
        title.setAlpha(0.7f);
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
}
