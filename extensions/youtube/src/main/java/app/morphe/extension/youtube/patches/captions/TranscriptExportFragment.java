/*
 * Copyright 2026 Morphe.
 * Adapted from https://github.com/itolkien/morphe-universal-captions
 * https://github.com/MorpheApp/morphe-patches/pull/5788
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.patches.captions;

import static android.view.ViewGroup.LayoutParams.WRAP_CONTENT;
import static app.morphe.extension.shared.StringRef.str;

import android.app.Activity;
import android.app.Dialog;
import android.app.Fragment;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.view.Gravity;
import android.widget.FrameLayout;
import android.widget.ProgressBar;

import androidx.annotation.Nullable;

import java.io.IOException;
import java.util.List;
import java.util.function.IntConsumer;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.innertube.utils.AuthUtils;
import app.morphe.extension.shared.settings.preference.CustomDialogListPreference;
import app.morphe.extension.shared.utils.ActivityUtils;

/**
 * One user-initiated export. Mounted installations keep the original manifest,
 * so the host activity owns the picker result through a framework fragment.
 */
@SuppressWarnings("deprecation")
public final class TranscriptExportFragment extends Fragment {
    private static final String TAG = "MorpheTranscriptExport";
    private static final int CREATE_DOCUMENT = 1;
    private static final String SOURCE_ERROR = "morphe_export_transcript_source_error";
    private static final String DESTINATION_ERROR = "morphe_export_transcript_destination_error";
    private static final String ERROR = "morphe_export_transcript_error";
    private static final String ACCOUNT_CHANGED = "Account changed during transcript export";

    // In-memory only. A failed destination may be retried without reusing a signed URL.
    private record Request(Object account, TranscriptExportSource source, TranscriptExportFormat format,
                           @Nullable List<CaptionTrackRequest.Line> lines) {
        boolean current() { return account == AuthUtils.getAccountEpoch(); }
    }

    private record Result(Request request, String message) {}

    private final Object account = AuthUtils.getAccountEpoch();
    @Nullable private String videoId;
    @Nullable private String preferred;
    @Nullable private Request picking;
    // Keep the choices across rotation, never the old window. Only start() authorizes a fresh lookup.
    // If Android creates a new instance after process death, it cannot safely repeat the action.
    @Nullable private Runnable prompt = () -> complete(ERROR);
    @Nullable private Dialog dialog;

    static void start(Context context, String videoId, @Nullable String language) {
        Activity host = Utils.findActivity(context);
        if (!ActivityUtils.isActive(host)) {
            Utils.showToastShort(str(ERROR));
            return;
        }
        try {
            var manager = host.getFragmentManager();
            if (manager.findFragmentByTag(TAG) != null) return;
            var panel = new TranscriptExportFragment();
            panel.videoId = videoId;
            panel.preferred = language;
            panel.prompt = panel::loadSources;
            panel.setRetainInstance(true);
            manager.beginTransaction().add(panel, TAG).commitNow();
        } catch (RuntimeException ex) {
            Logger.printInfo(() -> "Could not open transcript export", ex);
            Utils.showToastShort(str(ERROR));
        }
    }

    private void loadSources() {
        setPrompt(() -> {
            var context = getActivity();
            var progress = new ProgressBar(context);
            progress.setContentDescription(str("morphe_export_transcript_loading"));
            var loading = new FrameLayout(context);
            loading.addView(progress, new FrameLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT, Gravity.CENTER));
            var spinner = new Dialog(context, android.R.style.Theme_Translucent_NoTitleBar);
            spinner.setContentView(loading);
            showDialog(spinner);
        });
        Utils.runOnBackgroundThread(() -> {
            var sources = fetchSources();
            Utils.runOnMainThread(() -> {
                // Android posts onDismiss. A cancelled spinner may already be gone before that callback.
                if (prompt == null || (dialog != null && !dialog.isShowing())) return;
                setPrompt(() -> chooseSource(sources));
            });
        });
    }

    @Nullable
    private List<TranscriptExportSource> fetchSources() {
        if (account != AuthUtils.getAccountEpoch()) return null;
        try {
            var catalog = CaptionTrackRequest.fetchCaptions(videoId, true);
            return TranscriptExportSource.choices(videoId, catalog, preferred);
        } catch (Exception ex) {
            Logger.printInfo(() -> "Transcript source lookup failed: " + ex.getClass().getSimpleName());
            return null;
        }
    }

    private void chooseSource(@Nullable List<TranscriptExportSource> sources) {
        if (sources == null) {
            retry(SOURCE_ERROR, this::loadSources);
            return;
        }
        if (sources.isEmpty()) {
            complete("morphe_copy_transcript_empty");
            return;
        }
        if (sources.size() == 1) {
            chooseFormat(sources.get(0));
            return;
        }
        String[] names = new String[sources.size()];
        for (int i = 0; i < names.length; i++) names[i] = sources.get(i).label();
        choose(str("morphe_export_transcript_source"), names,
                index -> setPrompt(() -> chooseFormat(sources.get(index))));
    }

    private void chooseFormat(TranscriptExportSource source) {
        choose(str("morphe_export_transcript_format", source.label()), new String[]{"TXT", "SRT", "WebVTT"},
                index -> openPicker(new Request(account, source, TranscriptExportFormat.values()[index], null)));
    }

    private void choose(String title, String[] choices, IntConsumer selected) {
        showDialog(CustomDialogListPreference.createActionListDialog(getActivity(), title, choices, index -> {
            prompt = null;
            dialog = null;
            if (account == AuthUtils.getAccountEpoch()) selected.accept(index);
            else finish();
        }));
    }

    private void setPrompt(Runnable content) {
        dismiss();
        prompt = content;
        if (isResumed()) presentPrompt();
    }

    @Override
    public void onResume() {
        super.onResume();
        presentPrompt();
    }

    private void presentPrompt() {
        if (account != AuthUtils.getAccountEpoch() || getActivity().isFinishing()) {
            finish();
            return;
        }
        if (prompt != null && dialog == null) prompt.run();
    }

    private void showDialog(Dialog next) {
        dialog = next;
        next.setOnDismissListener(ignored -> { if (next == dialog) finish(); });
        next.show();
    }

    private void dismiss() {
        Dialog old = dialog;
        dialog = null;
        if (old != null) old.dismiss();
    }

    @Override
    public void onDestroyView() {
        dismiss();
        super.onDestroyView();
    }

    private void finish() {
        prompt = null;
        dismiss();
        if (isAdded()) getFragmentManager().beginTransaction().remove(this).commitAllowingStateLoss();
    }

    private void openPicker(Request request) {
        TranscriptExportFormat format = request.format;
        Intent picker = new Intent(Intent.ACTION_CREATE_DOCUMENT)
                .addCategory(Intent.CATEGORY_OPENABLE)
                .setType(format.mimeType)
                .putExtra(Intent.EXTRA_TITLE, "transcript-" + videoId + "." + format.extension);
        try {
            picking = request;
            startActivityForResult(picker, CREATE_DOCUMENT);
        } catch (RuntimeException ex) {
            Logger.printInfo(() -> "Could not open document picker", ex);
            complete(ERROR);
        }
    }

    @Override
    public void onActivityResult(int requestCode, int resultCode, @Nullable Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode != CREATE_DOCUMENT) return;
        if (resultCode != Activity.RESULT_OK) {
            finish();
            return;
        }
        Request request = picking;
        if (request == null) return;
        picking = null;
        Uri uri = data == null ? null : data.getData();
        if (uri == null || !"content".equals(uri.getScheme()) || !request.current()) {
            complete(ERROR);
            return;
        }
        Context context = getActivity().getApplicationContext();
        Utils.runOnBackgroundThread(() -> {
            Result result = save(context, uri, request);
            Utils.runOnMainThread(() -> setPrompt(() -> onSaved(result)));
        });
    }

    private static Result save(Context context, Uri uri, Request request) {
        List<CaptionTrackRequest.Line> lines = request.lines;
        try {
            if (!request.current()) throw new IOException(ACCOUNT_CHANGED);
            if (lines == null) lines = CaptionTrackRequest.fetchLines(request.source.url(), true);
            final boolean written = request.format.save(context.getCacheDir(), lines, () -> {
                if (!request.current()) throw new IOException(ACCOUNT_CHANGED);
                var stream = context.getContentResolver().openOutputStream(uri, "wt");
                // Opening a remote document can block through an account switch.
                if (stream == null || request.current()) return stream;
                stream.close();
                throw new IOException(ACCOUNT_CHANGED);
            });
            if (written) return new Result(request, "morphe_export_transcript_saved");
            if (lines.isEmpty()) return new Result(request, "morphe_copy_transcript_empty");
            return new Result(new Request(request.account, request.source, TranscriptExportFormat.TXT, lines),
                    "morphe_export_transcript_incomplete");
        } catch (TranscriptExportFormat.DestinationFailure ex) {
            Logger.printInfo(() -> "Could not write transcript", ex);
            return new Result(new Request(request.account, request.source, request.format, lines), DESTINATION_ERROR);
        } catch (Exception ex) {
            Logger.printInfo(() -> "Transcript export failed: " + ex.getClass().getSimpleName());
            return new Result(request, lines == null ? SOURCE_ERROR : "morphe_export_transcript_prepare_error");
        }
    }

    private void onSaved(Result result) {
        Request request = result.request;
        if ("morphe_export_transcript_incomplete".equals(result.message)) {
            choose(str(result.message), new String[]{"TXT", getString(android.R.string.cancel)},
                    index -> { if (index == 0) openPicker(request); else finish(); });
        } else if (DESTINATION_ERROR.equals(result.message)) {
            retry(DESTINATION_ERROR, () -> openPicker(request));
        } else if (!SOURCE_ERROR.equals(result.message)) {
            complete(result.message);
        } else {
            // Renew the catalog and require a new confirmation. Never substitute another edition.
            retry(SOURCE_ERROR, this::loadSources);
        }
    }

    private void retry(String message, Runnable retryAction) {
        choose(str(message), new String[]{str("morphe_export_transcript_retry"), getString(android.R.string.cancel)},
                index -> { if (index == 0) retryAction.run(); else finish(); });
    }

    private void complete(String message) {
        if (isAdded() && account == AuthUtils.getAccountEpoch()) Utils.showToastShort(str(message));
        finish();
    }
}
