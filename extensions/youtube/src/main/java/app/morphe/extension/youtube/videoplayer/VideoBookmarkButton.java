package app.morphe.extension.youtube.videoplayer;

import android.app.AlertDialog;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Color;
import android.graphics.drawable.ColorDrawable;
import android.util.LruCache;
import android.net.Uri;
import android.text.Editable;
import android.text.InputType;
import android.text.TextWatcher;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ArrayAdapter;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.requests.Requester;
import app.morphe.extension.youtube.patches.LegacyPlayerControlsPatch;
import app.morphe.extension.youtube.patches.VideoInformation;

@SuppressWarnings("unused")
public final class VideoBookmarkButton {
    private static final String PREFS = "morphe_video_bookmarks";
    private static final String VIDEO_PREFIX = "video_";
    private static final long DUPLICATE_WINDOW_MS = 3000L;
    private static final int THUMBNAIL_CACHE_BYTES = 12 * 1024 * 1024;
    private static final int THUMBNAIL_TIMEOUT_MS = 5000;
    private static final LruCache<String, Bitmap> thumbnailCache = new LruCache<String, Bitmap>(THUMBNAIL_CACHE_BYTES) {
        @Override protected int sizeOf(String key, Bitmap value) { return value.getByteCount(); }
    };
    private static final java.util.Set<String> thumbnailsLoading = new java.util.HashSet<>();

    private VideoBookmarkButton() {}

    private static final class Bookmark {
        final String videoId;
        final long timeMs;
        final long createdAt;
        final String videoTitle;
        String label;

        Bookmark(String videoId, long timeMs, long createdAt, String videoTitle, String label) {
            this.videoId = videoId;
            this.timeMs = timeMs;
            this.createdAt = createdAt;
            this.videoTitle = videoTitle == null ? "" : videoTitle;
            this.label = label == null ? "" : label;
        }
    }

    private static final class LibraryRow {
        final String header;
        final String videoId;
        final Bookmark bookmark;

        private LibraryRow(String header, String videoId, Bookmark bookmark) {
            this.header = header;
            this.videoId = videoId;
            this.bookmark = bookmark;
        }

        static LibraryRow header(String title, String videoId) { return new LibraryRow(title, videoId, null); }
        static LibraryRow bookmark(Bookmark value) { return new LibraryRow(null, value.videoId, value); }
        boolean isHeader() { return bookmark == null; }

        @Override public String toString() {
            if (isHeader()) return header;
            String label = bookmark.label.trim().isEmpty() ? "Repère" : bookmark.label.trim();
            return "     •  " + label + "   ·   " + format(bookmark.timeMs);
        }
    }

    public static void initializeButton(View controlsView) {
        try {
            if (LegacyPlayerControlsPatch.RESTORE_OLD_PLAYER_BUTTONS) return;
            PlayerOverlayButton.addButton(controlsView, PlayerIcons.name("morphe_video_bookmark"),
                    view -> save(view.getContext()),
                    view -> { showList(view.getContext()); return true; });
            PlayerOverlayButton.addButton(controlsView, PlayerIcons.name("morphe_video_bookmark_library"),
                    view -> showAllBookmarks(view.getContext()),
                    null);
        } catch (Exception ex) {
            app.morphe.extension.shared.Logger.printException(() -> "Video bookmark button init failed", ex);
        }
    }

    public static void initializeLegacyButton(View controlsView) {
        try {
            if (!LegacyPlayerControlsPatch.RESTORE_OLD_PLAYER_BUTTONS) return;
            new LegacyPlayerControlButton(controlsView, "morphe_video_bookmarks_button", null,
                    PlayerIcons.name("morphe_video_bookmark"),
                    () -> LegacyPlayerControlButton.ButtonVisibility.ENABLED,
                    view -> save(view.getContext()),
                    view -> { showList(view.getContext()); return true; });
            new LegacyPlayerControlButton(controlsView, "morphe_video_bookmarks_library_button", null,
                    PlayerIcons.name("morphe_video_bookmark_library"),
                    () -> LegacyPlayerControlButton.ButtonVisibility.ENABLED,
                    view -> showAllBookmarks(view.getContext()),
                    null);
        } catch (Exception ex) {
            app.morphe.extension.shared.Logger.printException(() -> "Legacy video bookmark button init failed", ex);
        }
    }

    private static SharedPreferences prefs() {
        return Utils.getContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    private static String videoId() {
        String id = VideoInformation.getVideoId();
        return id == null ? "" : id;
    }

    private static String key(String id) { return VIDEO_PREFIX + id; }

    private static List<Bookmark> read(String id) {
        List<Bookmark> result = new ArrayList<>();
        if (id == null || id.isEmpty()) return result;
        try {
            JSONArray array = new JSONArray(prefs().getString(key(id), "[]"));
            for (int i = 0; i < array.length(); i++) {
                JSONObject item = array.optJSONObject(i);
                if (item == null) continue;
                long time = item.optLong("time", -1);
                if (time >= 0) {
                    // Older entries without createdAt remain visible; they are sorted after dated entries.
                    result.add(new Bookmark(id, time, item.optLong("createdAt", 0L),
                            item.optString("title", ""), item.optString("label", "")));
                }
            }
        } catch (JSONException ex) {
            app.morphe.extension.shared.Logger.printException(() -> "Could not read video bookmarks for " + id, ex);
        }
        Collections.sort(result, Comparator.comparingLong(b -> b.timeMs));
        return result;
    }

    private static void write(String id, List<Bookmark> bookmarks) {
        JSONArray array = new JSONArray();
        for (Bookmark b : bookmarks) {
            JSONObject item = new JSONObject();
            try {
                item.put("time", b.timeMs);
                item.put("createdAt", b.createdAt);
                item.put("title", b.videoTitle);
                item.put("label", b.label);
                array.put(item);
            } catch (JSONException ex) {
                app.morphe.extension.shared.Logger.printException(() -> "Could not serialize video bookmark", ex);
            }
        }
        prefs().edit().putString(key(id), array.toString()).apply();
    }

    private static List<Bookmark> readAll() {
        List<Bookmark> result = new ArrayList<>();
        try {
            Map<String, ?> all = prefs().getAll();
            for (String storedKey : all.keySet()) {
                if (!storedKey.startsWith(VIDEO_PREFIX)) continue;
                String id = storedKey.substring(VIDEO_PREFIX.length());
                if (!id.isEmpty()) result.addAll(read(id));
            }
        } catch (Exception ex) {
            app.morphe.extension.shared.Logger.printException(() -> "Could not read all bookmarks", ex);
        }
        Collections.sort(result, (a, b) -> {
            int byDate = Long.compare(b.createdAt, a.createdAt);
            if (byDate != 0) return byDate;
            int byTitle = a.videoTitle.compareToIgnoreCase(b.videoTitle);
            return byTitle != 0 ? byTitle : Long.compare(a.timeMs, b.timeMs);
        });
        return result;
    }

    private static void save(Context context) {
        try {
            String id = videoId();
            long time = VideoInformation.getVideoTime();
            if (id.isEmpty() || time < 0) {
                Toast.makeText(context, "Aucune vidéo en cours", Toast.LENGTH_SHORT).show();
                return;
            }
            List<Bookmark> bookmarks = read(id);
            for (Bookmark b : bookmarks) {
                if (Math.abs(b.timeMs - time) <= DUPLICATE_WINDOW_MS) {
                    Toast.makeText(context, "Repère déjà présent à " + format(b.timeMs), Toast.LENGTH_SHORT).show();
                    return;
                }
            }
            bookmarks.add(new Bookmark(id, time, System.currentTimeMillis(),
                    VideoInformation.getVideoTitle(), ""));
            write(id, bookmarks);
            Toast.makeText(context, "Repère enregistré à " + format(time), Toast.LENGTH_SHORT).show();
        } catch (Exception ex) {
            app.morphe.extension.shared.Logger.printException(() -> "Could not save bookmark", ex);
        }
    }

    private static void showList(Context context) {
        try {
            String id = videoId();
            if (id.isEmpty()) return;
            List<Bookmark> bookmarks = read(id);
            if (bookmarks.isEmpty()) {
                Toast.makeText(context, "Aucun repère pour cette vidéo", Toast.LENGTH_SHORT).show();
                return;
            }
            List<String> rows = new ArrayList<>();
            for (Bookmark b : bookmarks) rows.add((b.label.trim().isEmpty() ? "Repère" : b.label.trim()) + "   ·   " + format(b.timeMs));
            ListView list = new ListView(context);
            list.setAdapter(new ArrayAdapter<>(context, android.R.layout.simple_list_item_1, rows));
            AlertDialog dialog = new AlertDialog.Builder(context)
                    .setTitle("Repères de la vidéo").setView(list)
                    .setNegativeButton("Fermer", null).create();
            list.setOnItemClickListener((parent, view, position, itemId) -> {
                if (position >= 0 && position < bookmarks.size()) {
                    VideoInformation.seekTo(bookmarks.get(position).timeMs);
                    dialog.dismiss();
                }
            });
            list.setOnItemLongClickListener((parent, view, position, itemId) -> {
                if (position >= 0 && position < bookmarks.size())
                    actions(context, id, bookmarks.get(position), () -> showList(context));
                return true;
            });
            dialog.show();
        } catch (Exception ex) {
            app.morphe.extension.shared.Logger.printException(() -> "Could not show bookmarks", ex);
        }
    }

    /** Opens the complete local bookmark library, including entries saved by older patch versions. */
    public static void showAllBookmarks(Context context) {
        try {
            List<Bookmark> all = readAll();
            if (all.isEmpty()) {
                Toast.makeText(context, "Aucun repère enregistré", Toast.LENGTH_SHORT).show();
                return;
            }

            LinearLayout content = new LinearLayout(context);
            content.setOrientation(LinearLayout.VERTICAL);
            int pad = (int) (16 * context.getResources().getDisplayMetrics().density);
            content.setPadding(pad, pad / 2, pad, 0);

            EditText search = new EditText(context);
            search.setSingleLine(true);
            search.setInputType(InputType.TYPE_CLASS_TEXT);
            search.setHint("Rechercher une vidéo ou un repère");
            content.addView(search, new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));

            TextView count = new TextView(context);
            count.setPadding(0, pad / 2, 0, pad / 2);
            content.addView(count);

            ListView list = new ListView(context);
            content.addView(list, new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, (int) (360 * context.getResources().getDisplayMetrics().density)));

            List<LibraryRow> visibleRows = new ArrayList<>();
            ArrayAdapter<LibraryRow> adapter = new ArrayAdapter<LibraryRow>(
                    context, android.R.layout.simple_list_item_1, visibleRows) {
                // Headers use a LinearLayout with a thumbnail, while bookmark rows use a TextView.
                // Keep them in separate recycling pools so ArrayAdapter never receives a header
                // LinearLayout as the convertView for a simple_list_item_1 row.
                @Override public int getViewTypeCount() { return 2; }
                @Override public int getItemViewType(int position) {
                    LibraryRow item = getItem(position);
                    return item != null && item.isHeader() ? 0 : 1;
                }
                @Override public boolean areAllItemsEnabled() { return false; }
                @Override public boolean isEnabled(int position) {
                    LibraryRow item = getItem(position);
                    return item != null && !item.isHeader();
                }
                @Override public View getView(int position, View convertView, ViewGroup parent) {
                    LibraryRow item = getItem(position);
                    if (item != null && item.isHeader()) {
                        LinearLayout row = new LinearLayout(context);
                        row.setGravity(android.view.Gravity.CENTER_VERTICAL);
                        row.setPadding(pad / 2, pad / 2, pad / 2, pad / 3);
                        ImageView thumbnail = new ImageView(context);
                        thumbnail.setScaleType(ImageView.ScaleType.CENTER_CROP);
                        thumbnail.setBackground(new ColorDrawable(Color.rgb(38, 38, 38)));
                        LinearLayout.LayoutParams imageParams = new LinearLayout.LayoutParams(
                                (int) (112 * context.getResources().getDisplayMetrics().density),
                                (int) (63 * context.getResources().getDisplayMetrics().density));
                        imageParams.rightMargin = pad;
                        row.addView(thumbnail, imageParams);
                        TextView title = new TextView(context);
                        title.setText(item.header);
                        title.setTypeface(null, android.graphics.Typeface.BOLD);
                        title.setTextSize(14);
                        title.setMaxLines(2);
                        title.setEllipsize(android.text.TextUtils.TruncateAt.END);
                        row.addView(title, new LinearLayout.LayoutParams(0,
                                LinearLayout.LayoutParams.WRAP_CONTENT, 1));
                        loadThumbnail(thumbnail, item.videoId);
                        return row;
                    }

                    TextView row = (TextView) super.getView(position, convertView, parent);
                    row.setTypeface(null, android.graphics.Typeface.NORMAL);
                    row.setTextSize(14);
                    row.setPadding(pad / 2, pad / 3, pad / 2, pad / 3);
                    return row;
                }
            };
            list.setAdapter(adapter);

            AlertDialog dialog = new AlertDialog.Builder(context)
                    .setTitle("Tous mes repères")
                    .setView(content)
                    .setNegativeButton("Fermer", null)
                    .create();

            Runnable refresh = () -> {
                String query = search.getText().toString().trim().toLowerCase(Locale.ROOT);
                Map<String, List<Bookmark>> groups = new LinkedHashMap<>();
                for (Bookmark b : all) {
                    String title = b.videoTitle.trim().isEmpty() ? "Vidéo YouTube" : b.videoTitle.trim();
                    String haystack = (title + " " + b.label + " " + format(b.timeMs)).toLowerCase(Locale.ROOT);
                    if (query.isEmpty() || haystack.contains(query)) {
                        List<Bookmark> group = groups.get(b.videoId);
                        if (group == null) {
                            group = new ArrayList<>();
                            groups.put(b.videoId, group);
                        }
                        group.add(b);
                    }
                }

                visibleRows.clear();
                int visibleCount = 0;
                for (List<Bookmark> group : groups.values()) {
                    if (group.isEmpty()) continue;
                    Bookmark first = group.get(0);
                    String title = first.videoTitle.trim().isEmpty() ? "Vidéo YouTube" : first.videoTitle.trim();
                    visibleRows.add(LibraryRow.header(title + "  ·  " + group.size(), first.videoId));
                    for (Bookmark b : group) {
                        visibleRows.add(LibraryRow.bookmark(b));
                        visibleCount++;
                    }
                }
                count.setText(visibleCount + " repère(s) · " + all.size() + " au total");
                adapter.notifyDataSetChanged();
            };
            refresh.run();

            search.addTextChangedListener(new TextWatcher() {
                @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
                @Override public void onTextChanged(CharSequence s, int start, int before, int count) { refresh.run(); }
                @Override public void afterTextChanged(Editable s) {}
            });

            list.setOnItemClickListener((parent, view, position, itemId) -> {
                if (position < 0 || position >= visibleRows.size()) return;
                LibraryRow row = visibleRows.get(position);
                if (row.isHeader()) return;
                Bookmark selected = row.bookmark;
                if (selected.videoId.equals(videoId())) {
                    VideoInformation.seekTo(selected.timeMs);
                } else {
                    try {
                        long seconds = selected.timeMs / 1000L;
                        Uri uri = Uri.parse("https://www.youtube.com/watch?v=" + Uri.encode(selected.videoId)
                                + "&t=" + seconds + "s");
                        Intent intent = new Intent(Intent.ACTION_VIEW, uri);
                        intent.setPackage(context.getPackageName());
                        context.startActivity(intent);
                    } catch (Exception ex) {
                        Toast.makeText(context, "Impossible d'ouvrir cette vidéo", Toast.LENGTH_SHORT).show();
                    }
                }
                dialog.dismiss();
            });

            list.setOnItemLongClickListener((parent, view, position, itemId) -> {
                if (position < 0 || position >= visibleRows.size()) return true;
                LibraryRow row = visibleRows.get(position);
                if (!row.isHeader()) {
                    Bookmark selected = row.bookmark;
                    actions(context, selected.videoId, selected, () -> showAllBookmarks(context));
                    dialog.dismiss();
                }
                return true;
            });
            dialog.show();
        } catch (Exception ex) {
            app.morphe.extension.shared.Logger.printException(() -> "Could not show all bookmarks", ex);
        }
    }

    private static void loadThumbnail(ImageView view, String videoId) {
        view.setTag(videoId);
        Bitmap cached = thumbnailCache.get(videoId);
        if (cached != null) {
            view.setImageBitmap(cached);
            return;
        }
        view.setImageDrawable(new ColorDrawable(Color.rgb(38, 38, 38)));
        synchronized (thumbnailsLoading) {
            if (!thumbnailsLoading.add(videoId)) return;
        }
        Utils.runOnBackgroundThread(() -> {
            Bitmap bitmap = null;
            try {
                if (VideoInformation.isVideoId(videoId)) {
                    java.net.HttpURLConnection connection = Requester.openConnection(
                            "https://i.ytimg.com/vi/" + videoId + "/mqdefault.jpg");
                    connection.setConnectTimeout(THUMBNAIL_TIMEOUT_MS);
                    connection.setReadTimeout(THUMBNAIL_TIMEOUT_MS);
                    try {
                        if (connection.getResponseCode() == Requester.HTTP_STATUS_CODE_SUCCESS) {
                            try (java.io.InputStream stream = connection.getInputStream()) {
                                BitmapFactory.Options options = new BitmapFactory.Options();
                                options.inSampleSize = 2;
                                options.inPreferredConfig = Bitmap.Config.RGB_565;
                                bitmap = BitmapFactory.decodeStream(stream, null, options);
                            }
                        }
                    } finally {
                        connection.disconnect();
                    }
                }
            } catch (Exception ex) {
                app.morphe.extension.shared.Logger.printDebug(() -> "Could not load bookmark thumbnail: " + videoId, ex);
            }
            final Bitmap result = bitmap;
            Utils.runOnMainThread(() -> {
                synchronized (thumbnailsLoading) { thumbnailsLoading.remove(videoId); }
                if (result != null) {
                    thumbnailCache.put(videoId, result);
                    if (videoId.equals(view.getTag())) view.setImageBitmap(result);
                }
            });
        });
    }

    private static void actions(Context context, String id, Bookmark target, Runnable onChanged) {
        new AlertDialog.Builder(context).setTitle(format(target.timeMs))
                .setItems(new String[]{"Renommer", "Supprimer"}, (dialog, which) -> {
                    if (which == 0) rename(context, id, target, onChanged);
                    else if (which == 1) delete(context, id, target, onChanged);
                }).setNegativeButton("Annuler", null).show();
    }

    private static void rename(Context context, String id, Bookmark target, Runnable onChanged) {
        EditText input = new EditText(context);
        input.setSingleLine(true);
        input.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_SENTENCES);
        input.setHint("Nom du repère");
        input.setText(target.label);
        input.setSelection(input.length());
        new AlertDialog.Builder(context).setTitle("Renommer le repère").setView(input)
                .setPositiveButton("Enregistrer", (dialog, which) -> {
                    List<Bookmark> list = read(id);
                    for (Bookmark b : list) if (b.timeMs == target.timeMs) {
                        b.label = input.getText().toString().trim();
                        break;
                    }
                    write(id, list);
                    onChanged.run();
                }).setNegativeButton("Annuler", null).show();
    }

    private static void delete(Context context, String id, Bookmark target, Runnable onChanged) {
        List<Bookmark> list = read(id);
        for (int i = 0; i < list.size(); i++) if (list.get(i).timeMs == target.timeMs) {
            list.remove(i);
            break;
        }
        write(id, list);
        Toast.makeText(context, "Repère supprimé", Toast.LENGTH_SHORT).show();
        onChanged.run();
    }

    private static String format(long ms) {
        long seconds = Math.max(0, ms / 1000);
        long hours = seconds / 3600, minutes = (seconds % 3600) / 60, secs = seconds % 60;
        return hours > 0 ? String.format(Locale.ROOT, "%d:%02d:%02d", hours, minutes, secs)
                : String.format(Locale.ROOT, "%02d:%02d", minutes, secs);
    }
}
