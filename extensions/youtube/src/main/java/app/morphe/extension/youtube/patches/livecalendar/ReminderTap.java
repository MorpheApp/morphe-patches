/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/6970
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.patches.livecalendar;

import androidx.annotation.Nullable;

import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.List;

import app.morphe.extension.youtube.patches.utils.ProtoNode;

/**
 * A tap that turns the reminder of a video on or off.
 */
record ReminderTap(String videoId, boolean isAdd) {

    private static final int ADD_COMMAND_FIELD = 123790168;
    private static final int REMOVE_COMMAND_FIELD = 124510444;
    private static final int COMMAND_PARAMS_FIELD = 1;
    private static final int PARAMS_VIDEO_ID_FIELD = 1;

    /**
     * Only the command itself is checked and not the commands nested in it, because the 'Set reminder'
     * snackbar shown after turning a reminder off has the command that turns it on again.
     *
     * @return The tap, or null if the command is not of a reminder.
     */
    @Nullable
    static ReminderTap parse(byte[] command) {
        List<ProtoNode> fields = ProtoNode.parseShallow(command);
        ProtoNode reminder = ProtoNode.field(fields, ADD_COMMAND_FIELD);
        final boolean isAdd = reminder != null;
        if (!isAdd) {
            reminder = ProtoNode.field(fields, REMOVE_COMMAND_FIELD);
        }
        if (reminder == null) return null;

        ProtoNode params = ProtoNode.field(reminder.parseChildren(), COMMAND_PARAMS_FIELD);
        if (params == null) return null;

        // The padding is URL encoded.
        String base64 = new String(params.getPayload(), StandardCharsets.UTF_8)
                .replace("%3D", "").replace("=", "");
        ProtoNode videoId = ProtoNode.field(
                ProtoNode.parseShallow(Base64.getUrlDecoder().decode(base64)), PARAMS_VIDEO_ID_FIELD);
        return videoId == null
                ? null
                : new ReminderTap(new String(videoId.getPayload(), StandardCharsets.UTF_8), isAdd);
    }
}
