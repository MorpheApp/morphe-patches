/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7316
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.patches.components;

import androidx.annotation.Nullable;

import java.io.IOException;
import java.util.List;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.youtube.patches.utils.ProtoNode;

/**
 * The server adds Reply to the menu of the replies, but not to the menu of the comments they reply to.
 * The entity with the menu of a comment also has the command of its reply button, so the item is added
 * here with that command. It is a copy of another item of the same menu, as the template of the items
 * depends on a server experiment.
 */
final class CommentsReplyMenuItem {

    // Fields of the entity.
    private static final int REPLY_COMMAND_FIELD = 9;
    private static final int MENU_COMMAND_FIELD = 10;
    /** The menu that is used while a comment is being written. */
    private static final int DISCARD_DIALOG_MENU_COMMAND_FIELD = 14;
    private static final int DISCARD_DIALOG_COMMAND_FIELD = 15;

    // Commands.
    private static final int SHOW_ACTION_SHEET_COMMAND = 278463287;
    private static final int SHOW_COMPOSER_COMMAND = 427222820;
    private static final int SHOW_DIALOG_COMMAND = 183321338;
    private static final int SERIAL_COMMAND = 170382688;
    private static final int DISMISS_BOTTOM_SHEET_COMMAND = 225399221;
    private static final int INNERTUBE_COMMAND = 169495254;

    /**
     * Start of the ids of the pages with the replies of a comment, such as 'FEcomment_watch_replies_panel'.
     */
    private static final String REPLIES_PAGE_BROWSE_ID_PREFIX = "FEcomment";

    private static final int SHEET_ITEM_FIELD = 3;
    private static final int SERIAL_COMMAND_ITEM_FIELD = 1;
    private static final int DIALOG_CONFIRM_COMMAND_FIELD = 5;

    /** list_item.e */
    private static final int[] LIST_ITEM_PATH = {1, 168777401, 5, 413471385, 1, 489973921};
    private static final int[] LIST_ITEM_TITLE_PATH = {1};
    private static final int LIST_ITEM_LOGGING_FIELD = 997;
    /** bottom_sheet_list_option.e */
    private static final int[] SHEET_OPTION_PATH = {1, 168777401, 5, 277166700, 1};
    private static final int[] SHEET_OPTION_TITLE_PATH = {};
    private static final int TITLE_FIELD = 1;
    private static final int ICON_FIELD = 4;

    private static final String EXPERIMENTAL_ICON = "_experimental_";
    private static final String REPLY_ICON_EXPERIMENTAL = "yt_outline_experimental_text_bubble_black_24";
    private static final String REPLY_ICON = "yt_outline_message_bubble_right_black_24";

    private static final String ACCESSIBILITY_ID_PREFIX = "id.ui.";
    private static final String REPLY_ACCESSIBILITY_ID = "id.ui.comments.menu.reply.button";

    private CommentsReplyMenuItem() {
    }

    /**
     * @param payload The entity with the menu and the button commands of a comment.
     * @param label   The text of the item.
     * @return The changed entity, or null if nothing is changed.
     */
    @Nullable
    static byte[] add(byte[] payload, String label) throws IOException {
        List<ProtoNode> entity = ProtoNode.parse(payload);
        ProtoNode replyButton = ProtoNode.field(entity, REPLY_COMMAND_FIELD);
        // A comment that can not be replied to has no reply button, or its button has another command.
        if (replyButton == null || !isReplyCommand(replyButton)) {
            return null;
        }
        byte[] replyCommand = replyButton.getPayload();

        boolean changed = addToMenu(entity, MENU_COMMAND_FIELD, replyCommand, label);

        byte[] discardAndReplyCommand = getDiscardAndReplyCommand(entity, replyCommand);
        if (discardAndReplyCommand != null) {
            changed |= addToMenu(entity, DISCARD_DIALOG_MENU_COMMAND_FIELD, discardAndReplyCommand, label);
        }

        return changed ? ProtoNode.write(entity) : null;
    }

    /**
     * @return If the field has a command that opens the composer of a reply, or the replies page
     *         with the composer, which older app versions use.
     */
    private static boolean isReplyCommand(ProtoNode field) {
        if (field.children == null) {
            return false;
        }
        if (!ProtoNode.findMessages(field.children, SHOW_COMPOSER_COMMAND).isEmpty()) {
            return true;
        }
        for (String text : ProtoNode.texts(field.children)) {
            if (text.startsWith(REPLIES_PAGE_BROWSE_ID_PREFIX)) {
                return true;
            }
        }
        return false;
    }

    /**
     * @return The command that asks to discard the comment that is being written and then runs
     *         the reply command, as Reply does in the menu of the replies.
     */
    @Nullable
    private static byte[] getDiscardAndReplyCommand(List<ProtoNode> entity, byte[] replyCommand) throws IOException {
        ProtoNode discardDialog = ProtoNode.field(entity, DISCARD_DIALOG_COMMAND_FIELD);
        if (discardDialog == null) {
            return null;
        }

        // Changed in a copy, as the entity keeps its own dialog.
        List<ProtoNode> command = ProtoNode.parse(discardDialog.getPayload());
        if (command == null) {
            return null;
        }
        List<ProtoNode> confirmCommands = ProtoNode.message(command,
                SHOW_DIALOG_COMMAND, DIALOG_CONFIRM_COMMAND_FIELD, SERIAL_COMMAND);
        for (ProtoNode confirmCommand : confirmCommands) {
            // The dialog closes and the text is cleared, and then the replies page of the comment is opened.
            if (ProtoNode.field(confirmCommand.children, INNERTUBE_COMMAND) != null) {
                confirmCommand.setPayload(replyCommand);
                return ProtoNode.write(command);
            }
        }
        return null;
    }

    private static boolean addToMenu(List<ProtoNode> entity, int menuField, byte[] command, String label)
            throws IOException {
        ProtoNode sheet = ProtoNode.field(ProtoNode.message(entity, menuField), SHOW_ACTION_SHEET_COMMAND);
        ProtoNode firstItem = sheet == null ? null : ProtoNode.field(sheet.children, SHEET_ITEM_FIELD);
        if (firstItem == null) {
            return false;
        }

        for (ProtoNode item : sheet.children) {
            if (item.getFieldNumber() == SHEET_ITEM_FIELD && isReplyCommand(item)) {
                // The menu of a reply.
                return false;
            }
        }

        byte[] replyItem = createItem(firstItem.getPayload(), command, label);
        if (replyItem == null) {
            Logger.printDebug(() -> "Reply not added to the comment menu, unknown menu item");
            return false;
        }

        // First, as in the menu of the replies. The order of the other fields does not matter.
        sheet.setPayload(ProtoNode.concat(
                ProtoNode.encodeMessage(SHEET_ITEM_FIELD, replyItem),
                sheet.getPayload()
        ));
        return true;
    }

    /**
     * @return The item with the text, the icon and the command of Reply, or null if the item is not known.
     */
    @Nullable
    private static byte[] createItem(byte[] item, byte[] command, String label) throws IOException {
        List<ProtoNode> element = ProtoNode.parse(item);
        if (element == null) {
            return null;
        }

        List<ProtoNode> model = ProtoNode.message(element, LIST_ITEM_PATH);
        List<ProtoNode> titleMessage;
        if (!model.isEmpty()) {
            titleMessage = ProtoNode.message(model, LIST_ITEM_TITLE_PATH);
            // The logging of the item that is copied.
            ProtoNode.removeFields(ProtoNode.message(model, LIST_ITEM_LOGGING_FIELD), 1);
        } else {
            model = ProtoNode.message(element, SHEET_OPTION_PATH);
            titleMessage = ProtoNode.message(model, SHEET_OPTION_TITLE_PATH);
        }
        ProtoNode title = ProtoNode.field(titleMessage, TITLE_FIELD);
        List<ProtoNode> icons = ProtoNode.textNodes(ProtoNode.message(model, ICON_FIELD));
        List<ProtoNode> tapCommands = ProtoNode.findMessages(element, SERIAL_COMMAND);
        if (title == null || !title.isText() || icons.isEmpty() || tapCommands.isEmpty()) {
            return null;
        }

        ProtoNode tapCommand = tapCommands.get(0);
        byte[] dismissCommand = null;
        for (ProtoNode child : tapCommand.children) {
            if (ProtoNode.field(child.children, DISMISS_BOTTOM_SHEET_COMMAND) != null) {
                dismissCommand = child.getPayload();
                break;
            }
        }
        if (dismissCommand == null) {
            return null;
        }
        tapCommand.setPayload(ProtoNode.concat(
                ProtoNode.encodeMessage(SERIAL_COMMAND_ITEM_FIELD, dismissCommand),
                ProtoNode.encodeMessage(SERIAL_COMMAND_ITEM_FIELD, command)
        ));

        ProtoNode icon = icons.get(0);
        icon.setText(icon.getText().contains(EXPERIMENTAL_ICON) ? REPLY_ICON_EXPERIMENTAL : REPLY_ICON);

        // The title is also the accessibility label.
        String originalTitle = title.getText();
        for (ProtoNode text : ProtoNode.textNodes(model)) {
            if (text.getText().equals(originalTitle)) {
                text.setText(label);
            } else if (text.getText().startsWith(ACCESSIBILITY_ID_PREFIX)) {
                text.setText(REPLY_ACCESSIBILITY_ID);
            }
        }

        return ProtoNode.write(element);
    }
}
