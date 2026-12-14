/*
 * Copyright 2026 Morphe.
 * Adapted from https://github.com/itolkien/morphe-universal-captions
 * https://github.com/MorpheApp/morphe-patches/pull/5788
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.patches.captions;

import static app.morphe.extension.shared.StringRef.str;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.provider.DocumentsContract;

import androidx.annotation.Nullable;

import java.io.IOException;
import java.nio.charset.StandardCharsets;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;

/** Holds the document picker result and its temporary write grant for a single export. */
@SuppressWarnings("unused")
public final class TranscriptExportActivity extends Activity {
    private static final int CREATE_DOCUMENT = 1;
    private static final String VIDEO = "video";
    private static final String LANGUAGE = "language";
    private static final String REQUIRE_LANGUAGE = "requireLanguage";
    private static final String FORMAT = "format";
    private static final String SAVING = "saving";
    private static final String ERROR = "morphe_export_transcript_error";

    private boolean saving;

    static void start(Context context, String videoId, @Nullable String language, boolean requireLanguage,
                      TranscriptExportFormat format) {
        Intent intent = new Intent(context, TranscriptExportActivity.class)
                .putExtra(VIDEO, videoId)
                .putExtra(LANGUAGE, language)
                .putExtra(REQUIRE_LANGUAGE, requireLanguage)
                .putExtra(FORMAT, format.ordinal());
        try {
            context.startActivity(intent);
        } catch (RuntimeException ex) {
            Logger.printInfo(() -> "Could not open transcript export", ex);
            Utils.showToastShort(str(ERROR));
        }
    }

    @Override
    protected void onCreate(@Nullable Bundle state) {
        super.onCreate(state);
        if (state != null) {
            if (state.getBoolean(SAVING)) complete(ERROR);
            return;
        }

        Intent request = getIntent();
        String videoId = request.getStringExtra(VIDEO);
        TranscriptExportFormat format = getFormat(request);
        if (videoId == null || videoId.isEmpty() || format == null) {
            complete(ERROR);
            return;
        }
        Intent picker = new Intent(Intent.ACTION_CREATE_DOCUMENT)
                .addCategory(Intent.CATEGORY_OPENABLE)
                .setType(format.mimeType)
                .putExtra(Intent.EXTRA_TITLE, "transcript-" + videoId + "." + format.extension);
        try {
            startActivityForResult(picker, CREATE_DOCUMENT);
        } catch (RuntimeException ex) {
            Logger.printInfo(() -> "Could not open document picker", ex);
            complete(ERROR);
        }
    }

    @Override
    protected void onSaveInstanceState(Bundle state) {
        state.putBoolean(SAVING, saving);
        super.onSaveInstanceState(state);
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, @Nullable Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode != CREATE_DOCUMENT) return;
        if (resultCode != RESULT_OK) {
            finish();
            return;
        }
        Uri uri = data == null ? null : data.getData();
        Intent request = getIntent();
        String videoId = request.getStringExtra(VIDEO);
        TranscriptExportFormat format = getFormat(request);
        if (uri == null || !"content".equals(uri.getScheme()) || videoId == null || format == null) {
            complete(ERROR);
            return;
        }
        saving = true;
        String language = request.getStringExtra(LANGUAGE);
        boolean requireLanguage = request.getBooleanExtra(REQUIRE_LANGUAGE, false);
        Utils.runOnBackgroundThread(() -> save(uri, videoId, language, requireLanguage, format));
    }

    private void save(Uri uri, String videoId, @Nullable String language, boolean requireLanguage,
                      TranscriptExportFormat format) {
        String outcome;
        try {
            String text = format.format(CopyTranscriptPatch.fetchTranscriptForExport(videoId, language, requireLanguage));
            if (text.isEmpty()) {
                deleteIncomplete(uri);
                outcome = "morphe_copy_transcript_empty";
            } else {
                try (var output = getContentResolver().openOutputStream(uri, "wt")) {
                    if (output == null) throw new IOException("Document provider returned no stream");
                    output.write(text.getBytes(StandardCharsets.UTF_8));
                }
                outcome = "morphe_export_transcript_saved";
            }
        } catch (Exception ex) {
            Logger.printException(() -> "Transcript export failed (" + ex.getClass().getSimpleName() + ")");
            deleteIncomplete(uri);
            outcome = ERROR;
        }
        String message = outcome;
        Utils.runOnMainThread(() -> complete(message));
    }

    private void deleteIncomplete(Uri uri) {
        try {
            DocumentsContract.deleteDocument(getContentResolver(), uri);
        } catch (Exception ex) {
            Logger.printInfo(() -> "Could not delete incomplete transcript", ex);
            // Some providers do not allow deletion through the temporary grant.
        }
    }

    @Nullable
    private static TranscriptExportFormat getFormat(Intent request) {
        int index = request.getIntExtra(FORMAT, -1);
        var formats = TranscriptExportFormat.values();
        return index >= 0 && index < formats.length ? formats[index] : null;
    }

    private void complete(String message) {
        if (!isFinishing()) {
            Utils.showToastShort(str(message));
            finish();
        }
    }
}
