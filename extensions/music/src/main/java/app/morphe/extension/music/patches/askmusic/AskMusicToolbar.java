package app.morphe.extension.music.patches.askmusic;

import static app.morphe.extension.shared.StringRef.str;

import android.app.Activity;
import android.app.Dialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.ColorFilter;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PixelFormat;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.os.Handler;
import android.os.Looper;
import android.view.LayoutInflater;
import android.view.Menu;
import android.view.MenuItem;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.widget.Button;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.util.List;
import java.util.concurrent.Executors;

import app.morphe.extension.music.settings.Settings;
import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.ResourceUtils;
import app.morphe.extension.shared.Utils;

@SuppressWarnings("unused")
public final class AskMusicToolbar {

    private static final int ASK_MUSIC_MENU_ITEM_ID =
            ResourceUtils.getIdIdentifier("morphe_ask_music_menu_item");
    private static final int TOOLBAR_MENU_ITEM_ORDER = 1;

    private AskMusicToolbar() {}

    public static void showToolbarButton(Menu menu) {
        if (!Settings.ASK_MUSIC_ENABLED.get() || menu == null) {
            return;
        }

        try {
            MenuItem item = menu.findItem(ASK_MUSIC_MENU_ITEM_ID);
            if (item == null) {
                item = menu.add(
                        Menu.NONE,
                        ASK_MUSIC_MENU_ITEM_ID,
                        TOOLBAR_MENU_ITEM_ORDER,
                        str("morphe_music_ask_music_screen_title")
                );
                item.setShowAsAction(MenuItem.SHOW_AS_ACTION_IF_ROOM);
            }

            if (item.getActionView() == null) {
                Activity activity = Utils.getActivity();
                if (activity == null) return;
                item.setActionView(createToolbarButton(activity));
            }
            item.setVisible(true);
        } catch (Exception ex) {
            Logger.printException(() -> "showToolbarButton failure", ex);
        }
    }

    private static View createToolbarButton(Activity activity) {
        ImageView button = (ImageView) LayoutInflater.from(activity)
                .inflate(ResourceUtils.getLayoutIdentifier("search_button"), null);
        button.setId(ASK_MUSIC_MENU_ITEM_ID);
        button.setImageDrawable(new SparkleDrawable(activity));
        button.setContentDescription(str("morphe_music_ask_music_screen_title"));

        // Tap -> Open Ask Music Studio
        button.setOnClickListener(v -> AskMusicPatch.openStudio(v.getContext()));

        // Long-press -> View Saved Local Playlists & Sync to YouTube
        button.setOnLongClickListener(v -> {
            showSavedPlaylistsDialog(v.getContext());
            return true;
        });

        return button;
    }

    public static void showSavedPlaylistsDialog(Context context) {
        try {
            LocalPlaylistAdapter adapter = new LocalPlaylistAdapter(context.getFilesDir());
            List<PlaylistPlan> playlists = adapter.loadAllPlaylists();

            Dialog dialog = new Dialog(context);
            dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);

            ScrollView scroll = new ScrollView(context);
            scroll.setBackgroundColor(Color.parseColor("#121216"));

            LinearLayout root = new LinearLayout(context);
            root.setOrientation(LinearLayout.VERTICAL);
            int pad = dp(context, 18);
            root.setPadding(pad, pad, pad, pad);
            scroll.addView(root);

            TextView title = new TextView(context);
            title.setText("Saved Ask Music Playlists");
            title.setTextColor(Color.WHITE);
            title.setTextSize(18);
            title.setTypeface(Typeface.DEFAULT_BOLD);
            root.addView(title);

            if (playlists.isEmpty()) {
                TextView empty = new TextView(context);
                empty.setText("No saved local playlists yet. Tap the sparkle icon to create one!");
                empty.setTextColor(Color.parseColor("#A1A1AA"));
                empty.setTextSize(13);
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                lp.topMargin = dp(context, 12);
                root.addView(empty, lp);
            } else {
                for (int i = playlists.size() - 1; i >= 0; i--) {
                    PlaylistPlan plan = playlists.get(i);
                    LinearLayout card = new LinearLayout(context);
                    card.setOrientation(LinearLayout.VERTICAL);
                    card.setPadding(dp(context, 12), dp(context, 10), dp(context, 12), dp(context, 10));
                    card.setBackground(roundedBg(context, "#1B1B22", 10, plan.getAccentColorHex()));

                    TextView pTitle = new TextView(context);
                    pTitle.setText(plan.getTitle() + " (" + plan.getTracks().size() + " tracks)");
                    pTitle.setTextColor(Color.WHITE);
                    pTitle.setTextSize(14);
                    pTitle.setTypeface(Typeface.DEFAULT_BOLD);
                    card.addView(pTitle);

                    LinearLayout btnRow = new LinearLayout(context);
                    btnRow.setOrientation(LinearLayout.HORIZONTAL);

                    Button copyM3u = new Button(context);
                    copyM3u.setText("Copy M3U");
                    copyM3u.setAllCaps(false);
                    copyM3u.setTextColor(Color.WHITE);
                    copyM3u.setBackground(roundedBg(context, "#065F46", 8, null));
                    copyM3u.setOnClickListener(v -> {
                        ClipboardManager cm = (ClipboardManager) context.getSystemService(Context.CLIPBOARD_SERVICE);
                        if (cm != null) {
                            cm.setPrimaryClip(ClipData.newPlainText("Ask Music M3U", adapter.exportAsM3U(plan)));
                            Toast.makeText(context, "M3U copied!", Toast.LENGTH_SHORT).show();
                        }
                    });

                    Button syncYt = new Button(context);
                    syncYt.setText("Sync to YouTube");
                    syncYt.setAllCaps(false);
                    syncYt.setTextColor(Color.WHITE);
                    syncYt.setBackground(roundedBg(context, "#B91C1C", 8, null));
                    syncYt.setOnClickListener(v -> {
                        Toast.makeText(context, "Syncing to YouTube...", Toast.LENGTH_SHORT).show();
                        Handler main = new Handler(Looper.getMainLooper());
                        Executors.newSingleThreadExecutor().execute(() -> {
                            try {
                                YouTubeDataApiAdapter yt = new YouTubeDataApiAdapter(
                                        Settings.ASK_MUSIC_YT_API_KEY.get(),
                                        Settings.ASK_MUSIC_YT_OAUTH_TOKEN.get(),
                                        Settings.ASK_MUSIC_YT_PRIVACY.get()
                                );
                                String ytId = yt.savePlaylist(plan);
                                main.post(() -> Toast.makeText(context,
                                        "Synced! YouTube Playlist ID: " + ytId, Toast.LENGTH_LONG).show());
                            } catch (Exception ex) {
                                main.post(() -> Toast.makeText(context,
                                        "Sync failed: " + ex.getMessage(), Toast.LENGTH_LONG).show());
                            }
                        });
                    });

                    LinearLayout.LayoutParams lp1 = new LinearLayout.LayoutParams(
                            0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
                    lp1.rightMargin = dp(context, 6);
                    LinearLayout.LayoutParams lp2 = new LinearLayout.LayoutParams(
                            0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);

                    btnRow.addView(copyM3u, lp1);
                    btnRow.addView(syncYt, lp2);

                    LinearLayout.LayoutParams rowLp = new LinearLayout.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                    rowLp.topMargin = dp(context, 8);
                    card.addView(btnRow, rowLp);

                    LinearLayout.LayoutParams cardLp = new LinearLayout.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                    cardLp.topMargin = dp(context, 10);
                    root.addView(card, cardLp);
                }
            }

            dialog.setContentView(scroll);
            if (dialog.getWindow() != null) {
                dialog.getWindow().setLayout(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            }
            dialog.show();
        } catch (Exception ex) {
            Logger.printException(() -> "showSavedPlaylistsDialog failure", ex);
        }
    }

    private static GradientDrawable roundedBg(Context ctx, String fillHex, int radiusDp, @Nullable String strokeHex) {
        GradientDrawable gd = new GradientDrawable();
        gd.setColor(Color.parseColor(fillHex));
        gd.setCornerRadius(dp(ctx, radiusDp));
        if (strokeHex != null) {
            gd.setStroke(dp(ctx, 1), Color.parseColor(strokeHex));
        }
        return gd;
    }

    private static int dp(Context ctx, int value) {
        return Math.round(value * ctx.getResources().getDisplayMetrics().density);
    }

    private static final class SparkleDrawable extends Drawable {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final int sizePx;

        SparkleDrawable(Context context) {
            paint.setColor(Color.WHITE);
            paint.setStyle(Paint.Style.FILL);
            sizePx = dp(context, 24);
        }

        @Override
        public int getIntrinsicWidth() { return sizePx; }

        @Override
        public int getIntrinsicHeight() { return sizePx; }

        @Override
        public void draw(@NonNull Canvas canvas) {
            int w = getBounds().width();
            int h = getBounds().height();
            float cx = w * 0.45f;
            float cy = h * 0.55f;
            float r = Math.min(w, h) * 0.34f;
            drawStar(canvas, cx, cy, r);
            drawStar(canvas, w * 0.78f, h * 0.24f, r * 0.42f);
        }

        private void drawStar(Canvas canvas, float cx, float cy, float r) {
            float inner = r * 0.24f;
            Path p = new Path();
            p.moveTo(cx, cy - r);
            p.quadTo(cx + inner, cy - inner, cx + r, cy);
            p.quadTo(cx + inner, cy + inner, cx, cy + r);
            p.quadTo(cx - inner, cy + inner, cx - r, cy);
            p.quadTo(cx - inner, cy - inner, cx, cy - r);
            p.close();
            canvas.drawPath(p, paint);
        }

        @Override public void setAlpha(int alpha) { paint.setAlpha(alpha); }
        @Override public void setColorFilter(@Nullable ColorFilter colorFilter) { paint.setColorFilter(colorFilter); }
        @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
    }
}
