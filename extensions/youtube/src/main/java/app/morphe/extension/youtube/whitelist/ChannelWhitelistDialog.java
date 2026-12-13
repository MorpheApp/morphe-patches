/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/2334
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.whitelist;

import static app.morphe.extension.shared.StringRef.str;

import android.content.Context;
import android.view.Gravity;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.util.Map;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.ui.CustomDialog;
import app.morphe.extension.shared.ui.Dim;
import app.morphe.extension.shared.ui.SheetBottomDialog;
import app.morphe.extension.youtube.patches.VideoInformation;

/**
 * Shows and edits the channels of a {@link WhitelistType}.
 */
@SuppressWarnings("unused")
public final class ChannelWhitelistDialog {

    /**
     * Share of the screen height the list of channels takes up at most.
     */
    private static final int LIST_MAX_HEIGHT_PERCENT = 40;

    public static void show(Context context, WhitelistType type) {
        try {
            Utils.verifyOnMainThread();

            LinearLayout mainLayout = SheetBottomDialog.createMainLayout(context, type.getTitle());

            LinearLayout dynamicContainer = new LinearLayout(context);
            dynamicContainer.setOrientation(LinearLayout.VERTICAL);
            mainLayout.addView(dynamicContainer);

            buildContent(context, type, dynamicContainer);

            SheetBottomDialog.SlideDialog dialog =
                    SheetBottomDialog.createSlideDialog(context, mainLayout);
            dialog.show();
        } catch (Exception ex) {
            Logger.printException(() -> "show failure", ex);
        }
    }

    private static void buildContent(Context context, WhitelistType type, LinearLayout container) {
        container.removeAllViews();

        String currentChannelId = VideoInformation.getChannelId();
        if (!currentChannelId.isEmpty()) {
            container.addView(CustomDialog.createSectionTitle(
                    context, str("morphe_channel_whitelist_current_channel")));

            String currentChannelName = VideoInformation.getChannelName();
            final boolean isWhitelisted = ChannelWhitelist.isChannelWhitelisted(type, currentChannelId);

            LinearLayout currentRow = createChannelRow(
                    context,
                    currentChannelName.isEmpty() ? currentChannelId : currentChannelName,
                    isWhitelisted
                            ? str("morphe_settings_remove")
                            : str("morphe_channel_whitelist_add"),
                    !isWhitelisted,
                    () -> {
                        ChannelWhitelist.toggleChannel(type, currentChannelId, currentChannelName);
                        buildContent(context, type, container);
                    }
            );
            container.addView(currentRow);

            container.addView(SheetBottomDialog.createDivider(context));
        }

        container.addView(CustomDialog.createSectionTitle(context, str("morphe_channel_whitelist_channels_header")));

        Map<String, String> channels = ChannelWhitelist.getWhitelistedChannels(type);

        if (channels.isEmpty()) {
            TextView emptyView = CustomDialog.createSecondaryText(
                    context, str("morphe_channel_whitelist_empty"), 14);
            emptyView.setGravity(Gravity.CENTER_HORIZONTAL);
            emptyView.setPadding(0, Dim.dp8, 0, Dim.dp8);
            container.addView(emptyView);
        } else {
            container.addView(createChannelList(context, type, container, channels));
        }
    }

    private static ScrollView createChannelList(Context context, WhitelistType type,
                                                LinearLayout container, Map<String, String> channels) {
        LinearLayout listContainer = new LinearLayout(context);
        listContainer.setOrientation(LinearLayout.VERTICAL);

        for (Map.Entry<String, String> entry : channels.entrySet()) {
            String channelId = entry.getKey();
            String channelName = entry.getValue();
            listContainer.addView(createChannelRow(
                    context,
                    channelName.isEmpty() ? channelId : channelName,
                    str("morphe_settings_remove"),
                    false,
                    () -> {
                        ChannelWhitelist.removeChannel(type, channelId);
                        Utils.showSnackbarShort(str("morphe_channel_whitelist_channel_removed"));
                        buildContent(context, type, container);
                    }
            ));
        }

        ScrollView scrollView = SheetBottomDialog.createCappedScrollView(context, LIST_MAX_HEIGHT_PERCENT);
        scrollView.addView(listContainer);

        return scrollView;
    }

    private static LinearLayout createChannelRow(Context context, String displayName,
                                                 String buttonText, boolean isButtonPrimary,
                                                 Runnable onButtonClick) {
        LinearLayout row = new LinearLayout(context);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams rowParams = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        rowParams.bottomMargin = Dim.dp8;
        row.setLayoutParams(rowParams);

        TextView nameText = CustomDialog.toSingleLine(CustomDialog.createText(context, displayName, 14));
        nameText.setLayoutParams(new LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        row.addView(nameText);

        Button button = isButtonPrimary
                ? CustomDialog.createAccentButton(context, buttonText, onButtonClick)
                : CustomDialog.createButton(context, buttonText, onButtonClick);
        LinearLayout.LayoutParams buttonParams = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, Dim.dp36);
        buttonParams.leftMargin = Dim.dp8;
        button.setLayoutParams(buttonParams);
        row.addView(button);

        return row;
    }
}
