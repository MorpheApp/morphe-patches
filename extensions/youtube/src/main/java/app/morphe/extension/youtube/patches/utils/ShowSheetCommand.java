/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/6359
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.patches.utils;

import androidx.annotation.Nullable;

import java.nio.charset.StandardCharsets;
import java.util.List;

/**
 * Finds the commands of server responses that show a bottom sheet.
 */
public final class ShowSheetCommand {

    private static final int SHOW_SHEET_COMMAND_FIELD = 443434441;

    private ShowSheetCommand() {
    }

    /**
     * @param template Name of the template of the sheet content.
     * @return The innermost command that shows the sheet, as a command can also show
     *         a menu with the item that shows the sheet.
     */
    @Nullable
    public static ProtoNode find(List<ProtoNode> message, String template) {
        for (ProtoNode node : message) {
            if (node.children == null) {
                continue;
            }
            ProtoNode command = find(node.children, template);
            if (command != null) {
                return command;
            }
            if (showsSheet(node.children, template)) {
                return node;
            }
        }
        return null;
    }

    /**
     * @return If the command shows the sheet itself.
     */
    private static boolean showsSheet(List<ProtoNode> command, String template) {
        for (ProtoNode node : command) {
            if (node.children != null && node.getFieldNumber() == SHOW_SHEET_COMMAND_FIELD
                    && new String(node.getPayload(), StandardCharsets.ISO_8859_1).contains(template)) {
                return true;
            }
        }
        return false;
    }
}
