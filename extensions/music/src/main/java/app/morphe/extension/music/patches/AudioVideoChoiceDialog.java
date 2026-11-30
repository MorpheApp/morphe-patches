/*
 * Copyright 2026 Morphe.
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches;

import android.app.Activity;
import android.app.AlertDialog;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.text.InputFilter;
import android.view.ViewGroup;
import android.widget.ArrayAdapter;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.TextView;

import androidx.annotation.Nullable;

import java.io.InputStream;
import java.net.HttpURLConnection;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.Consumer;
import java.util.concurrent.atomic.AtomicBoolean;

import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.requests.Requester;
import static app.morphe.extension.shared.StringRef.str;

final class AudioVideoChoiceDialog {
    private static final String PREFIX = "morphe_music_audio_video_choice_";
    @Nullable private static volatile AlertDialog active;
    private static final AtomicBoolean recheckPosted = new AtomicBoolean();
    @Nullable private static EnableAudioVideoSwitchPatch.Condition stillCurrent;

    private AudioVideoChoiceDialog() {}

    static void scheduleRecheck() {
        if (active == null || !recheckPosted.compareAndSet(false, true)) return;
        Utils.runOnMainThread(() -> {
            recheckPosted.set(false);
            dismissStale();
        });
    }

    private static void dismissStale() {
        if (active != null && stillCurrent != null && !stillCurrent.ok()) active.dismiss();
    }

    static void show(List<AudioVideoSearch.Recording> options, @Nullable String query,
                     EnableAudioVideoSwitchPatch.Condition current, Consumer<AudioVideoSearch.Recording> choose,
                     Consumer<String> retry, Runnable cancel) {
        Activity activity = Utils.getActivity();
        if (activity == null || activity.isFinishing() || activity.isDestroyed() || !current.ok()) {
            cancel.run();
            return;
        }
        if (active != null) active.dismiss();
        int padding = (int) (16 * activity.getResources().getDisplayMetrics().density);
        LinearLayout content = new LinearLayout(activity);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setPaddingRelative(padding, 0, padding, 0);

        EditText keywords = new EditText(activity);
        keywords.setSingleLine();
        keywords.setFilters(new InputFilter[]{new InputFilter.LengthFilter(200)});
        keywords.setHint(str(PREFIX + "query"));
        if (query != null) keywords.setText(query);
        content.addView(keywords);

        Map<String, Bitmap> thumbnails = new HashMap<>();
        ArrayAdapter<AudioVideoSearch.Recording> adapter = new ArrayAdapter<>(activity, android.R.layout.simple_list_item_1, options) {
            @Override public android.view.View getView(int position, android.view.View recycled, ViewGroup parent) {
                AudioVideoSearch.Recording item = getItem(position);
                LinearLayout row;
                ImageView artwork;
                TextView label;
                if (recycled instanceof LinearLayout layout) {
                    row = layout;
                    artwork = (ImageView) row.getChildAt(0);
                    label = (TextView) row.getChildAt(1);
                } else {
                    row = new LinearLayout(activity);
                    row.setGravity(android.view.Gravity.CENTER_VERTICAL);
                    row.setPaddingRelative(0, padding / 2, 0, padding / 2);
                    artwork = new ImageView(activity);
                    artwork.setScaleType(ImageView.ScaleType.FIT_CENTER);
                    row.addView(artwork, new LinearLayout.LayoutParams(4 * padding, 3 * padding));
                    label = new TextView(activity);
                    label.setPaddingRelative(padding / 2, 0, 0, 0);
                    row.addView(label, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
                }
                Bitmap thumbnail = thumbnails.get(item.id());
                if (thumbnail == null) artwork.setImageResource(android.R.drawable.ic_media_play);
                else artwork.setImageBitmap(thumbnail);
                String artist = item.artists().stream().map(AudioVideoSearch.Artist::name)
                        .collect(java.util.stream.Collectors.joining(", "));
                long seconds = item.durationMs() / 1000;
                String length = seconds > 0 ? String.format(Locale.ROOT, "%d:%02d", seconds / 60, seconds % 60) : "—";
                label.setText((item.title().isEmpty() ? item.id() : item.title())
                        + "\n" + str(PREFIX + "artist", artist.isEmpty() ? "—" : artist)
                        + "\n" + str(PREFIX + "channel", item.channel().isEmpty() ? "—" : item.channel())
                        + " · " + length);
                return row;
            }
        };
        ListView list = new ListView(activity);
        list.setAdapter(adapter);
        if (!options.isEmpty()) {
            int height = Math.min(options.size() * 73, 280);
            content.addView(list, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                    (int) (height * activity.getResources().getDisplayMetrics().density)));
        }

        AlertDialog.Builder builder = new AlertDialog.Builder(activity).setTitle(str(PREFIX + "title"))
                .setView(content).setNegativeButton(android.R.string.cancel, null);
        builder.setPositiveButton(str(PREFIX + "retry"), null);
        AlertDialog dialog = builder.create();
        boolean[] submitted = {false};
        AtomicBoolean token = new AtomicBoolean(true);
        dialog.setOnDismissListener(ignored -> {
            token.set(false);
            thumbnails.clear();
            list.setAdapter(null);
            if (active == dialog) {
                active = null;
                stillCurrent = null;
            }
            if (!submitted[0]) cancel.run();
        });
        active = dialog;
        stillCurrent = current;
        try {
            dialog.show();
        } catch (RuntimeException ex) {
            active = null;
            stillCurrent = null;
            cancel.run();
            return;
        }
        Consumer<Runnable> submit = action -> {
            submitted[0] = current.ok();
            dialog.dismiss();
            if (submitted[0]) {
                try {
                    action.run();
                } catch (RuntimeException ex) {
                    cancel.run();
                }
            }
        };
        list.setOnItemClickListener((parent, view, position, id) ->
                submit.accept(() -> choose.accept(options.get(position))));
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(view ->
                submit.accept(() -> retry.accept(keywords.getText().toString().trim())));

        if (options.isEmpty()) return;
        Utils.runOnBackgroundThread(() -> {
            long started = android.os.SystemClock.elapsedRealtime();
            var requested = new java.util.HashSet<String>();
            for (AudioVideoSearch.Recording item : options) {
                if (!requested.add(item.id())) continue;
                if (android.os.SystemClock.elapsedRealtime() - started > 4_000) return;
                if (!token.get() || !current.ok()) return;
                Bitmap thumbnail = loadThumbnail(item.id(), token);
                if (thumbnail != null && token.get()) Utils.runOnMainThread(() -> {
                    if (active != dialog || !current.ok()) return;
                    thumbnails.put(item.id(), thumbnail);
                    adapter.notifyDataSetChanged();
                });
            }
        });
    }

    @Nullable
    private static Bitmap loadThumbnail(String id, AtomicBoolean current) {
        if (!app.morphe.extension.music.shared.VideoInformation.isVideoId(id)) return null;
        HttpURLConnection connection = null;
        try {
            connection = Requester.openConnection("https://i.ytimg.com/vi/" + id + "/default.jpg");
            connection.setConnectTimeout(1_200);
            connection.setReadTimeout(1_200);
            connection.setInstanceFollowRedirects(false);
            if (connection.getResponseCode() != HttpURLConnection.HTTP_OK) return null;
            try (InputStream stream = connection.getInputStream();
                 java.io.ByteArrayOutputStream data = new java.io.ByteArrayOutputStream()) {
                byte[] chunk = new byte[4096];
                long start = android.os.SystemClock.elapsedRealtime();
                for (int count; (count = stream.read(chunk)) != -1;) {
                    if (!current.get() || android.os.SystemClock.elapsedRealtime() - start > 1_200) return null;
                    if (data.size() + count > 128 * 1024) return null;
                    data.write(chunk, 0, count);
                }
                byte[] bytes = data.toByteArray();
                BitmapFactory.Options bounds = new BitmapFactory.Options();
                bounds.inJustDecodeBounds = true;
                BitmapFactory.decodeByteArray(bytes, 0, bytes.length, bounds);
                if (bounds.outWidth <= 0 || bounds.outHeight <= 0 || bounds.outWidth > 320 || bounds.outHeight > 240) return null;
                return BitmapFactory.decodeByteArray(bytes, 0, bytes.length);
            }
        } catch (java.io.IOException | RuntimeException ex) {
            EnableAudioVideoSwitchPatch.debug(0, () -> "THUMBNAIL_FAILED " + ex.getClass().getSimpleName());
            return null;
        } finally {
            if (connection != null) connection.disconnect();
        }
    }
}
