/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/2625
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.settings.preference;

import static app.morphe.extension.shared.StringRef.str;

import android.annotation.SuppressLint;
import android.app.Activity;
import android.app.Dialog;
import android.content.ClipData;
import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Point;
import android.preference.Preference;
import android.preference.PreferenceManager;
import android.text.TextUtils;
import android.util.AttributeSet;
import android.util.TypedValue;
import android.view.DragEvent;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.CompoundButton;
import android.widget.LinearLayout;
import android.widget.RadioButton;
import android.widget.RadioGroup;
import android.widget.ScrollView;
import android.widget.Switch;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

import androidx.annotation.Nullable;

import app.morphe.extension.music.patches.lyrics.derive.OpenAIClient;
import app.morphe.extension.music.patches.lyrics.derive.ProcessingProviders;
import app.morphe.extension.music.patches.lyrics.romanizers.RimeDictionaryStore;
import app.morphe.extension.music.settings.Settings;
import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.settings.StringSetting;
import app.morphe.extension.shared.theme.ThemeUtils;
import app.morphe.extension.shared.ui.CustomDialog;
import app.morphe.extension.shared.ui.Dim;

/**
 * Settings row that shows providers in priority order, with a switch for each one. Dragging
 * reorders them. The same row serves lyrics sources, translation and romanization providers.
 * The value is a comma separated id list; a leading {@code -} disables a provider.
 */
@SuppressWarnings({"unused", "deprecation"})
public final class LyricsOrderedListPreference extends Preference {

    private static final String KEY_TRANSLATION_PROVIDER =
            "morphe_music_lyrics_translation_provider";
    private static final String KEY_ROMANIZATION_PROVIDER =
            "morphe_music_lyrics_romanization_provider";

    private static final String QUICKLRC = "QuickLRC";

    private static final int GRIP_COLUMN = Dim.dp24;

    private static final List<String> SOURCE_PROVIDER_ORDER = Arrays.asList(
            "Apple", "LyricsPlus", "LrcRed", "bLyrics", "Lyricify", "Unison",
            "PetitLyrics", "AMLL", "QQ", "SimpMusic", "KuGou", "Musixmatch",
            "YTMusic", "LRCLIB", "NetEase", "Luna", "Kuwo", "LunaBeat",
            "Captions", "Spotify", "Deezer", "RMM", "Genius");

    private static final Map<String, String> PROVIDER_LABELS = new HashMap<>();
    static {
        PROVIDER_LABELS.put("YTMusic", "YouTube Music");
        PROVIDER_LABELS.put("Captions", "YouTube Captions (Auto) *");
        PROVIDER_LABELS.put("Apple", "Apple Music");
        PROVIDER_LABELS.put("RMM", "RMM Revival");
        PROVIDER_LABELS.put("Luna", "Soda (Luna)");
        PROVIDER_LABELS.put("bLyrics", "BetterLyrics (bLyrics)");
        PROVIDER_LABELS.put("LyricsPlus", "LyricsPlus");
        PROVIDER_LABELS.put("Musixmatch", "Musixmatch");
        PROVIDER_LABELS.put("Spotify", "Spotify *");
        PROVIDER_LABELS.put("Deezer", "Deezer *");
        PROVIDER_LABELS.put("Genius", "Genius");
        PROVIDER_LABELS.put("LrcRed", "lrc.red (LrcRed)");
        PROVIDER_LABELS.put(QUICKLRC, "QuickLRC *");
    }

    private static final Map<String, String> PROVIDER_URLS = new HashMap<>();
    static {
        PROVIDER_URLS.put("LRCLIB", "https://lrclib.net/");
        PROVIDER_URLS.put("QQ", "https://y.qq.com/");
        PROVIDER_URLS.put("NetEase", "https://music.163.com/");
        PROVIDER_URLS.put("KuGou", "https://www.kugou.com/");
        PROVIDER_URLS.put("Kuwo", "https://www.kuwo.cn/");
        PROVIDER_URLS.put("Luna", "https://www.qishui.com/");
        PROVIDER_URLS.put("PetitLyrics", "https://petitlyrics.com/");
        PROVIDER_URLS.put("bLyrics", "https://betterlyrics.org/");
        PROVIDER_URLS.put("LyricsPlus", "https://lyricsplus.prjktla.my.id/");
        PROVIDER_URLS.put("Unison", "https://unison.boidu.dev/");
        PROVIDER_URLS.put("SimpMusic", "https://lyrics.simpmusic.org/");
        PROVIDER_URLS.put("AMLL", "https://amlldb.bikonoo.com/");
        PROVIDER_URLS.put("LunaBeat", "https://2755337087.github.io/ttml-hub/");
        PROVIDER_URLS.put("Lyricify", "https://lyricify.app/");
        PROVIDER_URLS.put("RMM", "https://rmmreviv.al/");
        PROVIDER_URLS.put("Genius", "https://genius.com/");
        PROVIDER_URLS.put("LrcRed", "https://lrc.red/");
    }

    private static String sourceProviderLabel(String id) {
        String label = PROVIDER_LABELS.get(id);
        return label != null ? label : id;
    }

    private enum Kind {
        SOURCE, TRANSLATION, ROMANIZATION
    }

    private static final class Item {
        final String id;
        boolean enabled;

        Item(String id, boolean enabled) {
            this.id = id;
            this.enabled = enabled;
        }
    }

    private static int withAlpha(int color, int alpha) {
        return (alpha << 24) | (color & 0x00FFFFFF);
    }

    private static void styleCheckBox(CompoundButton box, int fg) {
        box.setTextColor(fg);
        final int[][] states = {{android.R.attr.state_checked}, {}};
        box.setButtonTintList(new ColorStateList(states, new int[]{fg, withAlpha(fg, 0x66)}));
    }

    private Kind kind() {
        final String key = getKey();
        if (KEY_TRANSLATION_PROVIDER.equals(key)) {
            return Kind.TRANSLATION;
        }
        if (KEY_ROMANIZATION_PROVIDER.equals(key)) {
            return Kind.ROMANIZATION;
        }
        return Kind.SOURCE;
    }

    private List<String> providerOrder() {
        return switch (kind()) {
            case SOURCE -> SOURCE_PROVIDER_ORDER;
            case TRANSLATION -> ProcessingProviders.TRANSLATION_ORDER;
            case ROMANIZATION -> ProcessingProviders.ROMANIZATION_ORDER;
        };
    }

    private StringSetting providerSetting() {
        return switch (kind()) {
            case SOURCE -> Settings.LYRICS_SOURCE;
            case TRANSLATION -> Settings.LYRICS_TRANSLATION_PROVIDERS;
            case ROMANIZATION -> Settings.LYRICS_ROMANIZATION_PROVIDERS;
        };
    }

    private String providerLabel(String id) {
        final String label = switch (kind()) {
            case SOURCE -> sourceProviderLabel(id);
            case TRANSLATION -> switch (id) {
                case ProcessingProviders.EMBEDDED -> ProcessingProviders.EMBEDDED_LABEL;
                case ProcessingProviders.GOOGLE -> ProcessingProviders.GOOGLE_LABEL;
                case ProcessingProviders.OPENAI_COMPATIBLE -> ProcessingProviders.DUAL_ENGINE_LABEL;
                case ProcessingProviders.DEEPL -> ProcessingProviders.DEEPL_LABEL;
                default -> id;
            };
            case ROMANIZATION -> switch (id) {
                case ProcessingProviders.EMBEDDED -> ProcessingProviders.EMBEDDED_LABEL;
                case ProcessingProviders.GOOGLE -> ProcessingProviders.GOOGLE_LABEL;
                case ProcessingProviders.OPENAI_COMPATIBLE -> ProcessingProviders.DUAL_ENGINE_LABEL;
                default -> str("morphe_music_lyrics_romanization_provider_" + id);
            };
        };
        return opensSettingsDialog(id) ? label + " *" : label;
    }

    private boolean isLyricsSource() {
        return kind() == Kind.SOURCE;
    }

    private static boolean isLocalProvider(String id) {
        return ProcessingProviders.LOCAL.equals(id);
    }

    private boolean isRimeProvider(String id) {
        return kind() == Kind.ROMANIZATION && ProcessingProviders.RIME.equals(id);
    }

    private static boolean isQuickLrcKeyMissing() {
        final String key = Settings.LYRICS_TRANSCRIBE_KEY.get();
        return key.trim().isEmpty();
    }

    private boolean hasConfigDialog(String id) {
        if (isLyricsSource()) {
            return false;
        }
        return switch (id) {
            case ProcessingProviders.OPENAI_COMPATIBLE -> true;
            case ProcessingProviders.DEEPL -> kind() == Kind.TRANSLATION;
            default -> false;
        };
    }

    private boolean opensSettingsDialog(String id) {
        return hasConfigDialog(id) || isLocalProvider(id) || isRimeProvider(id);
    }

    private void showConfigDialog(String id) {
        if (!(getContext() instanceof Activity activity)
                || activity.isFinishing() || activity.isDestroyed()) {
            return;
        }
        final StringSetting rubyPrompt = kind() == Kind.ROMANIZATION
                ? Settings.LYRICS_AI_RUBY_PROMPT : null;
        LyricsProviderConfigDialog.show(activity, id, promptSettingFor(kind()), rubyPrompt,
                () -> {
                    updateSummary();
                    rebuildRows();
                });
    }

    @Nullable
    private static StringSetting promptSettingFor(Kind kind) {
        return switch (kind) {
            case TRANSLATION -> Settings.LYRICS_AI_TRANSLATION_PROMPT;
            case ROMANIZATION -> Settings.LYRICS_AI_ROMANIZATION_PROMPT;
            case SOURCE -> null;
        };
    }

    private void enableAfterValidation(Item item, Switch switchV, TextView name,
                                       @Nullable TextView desc) {
        final int fg = ThemeUtils.getAppForegroundColor();
        Utils.showToastShort(str("morphe_music_lyrics_ai_config_status_validating"));
        LyricsProviderConfigDialog.validate(item.id, valid -> {
            if (!isEnabled()) {
                return;
            }
            if (!valid) {
                switchV.setChecked(false);
            }
            item.enabled = valid;
            name.setTextColor(valid ? fg : withAlpha(fg, 0x66));
            if (desc != null) {
                desc.setTextColor(withAlpha(fg, valid ? 0x99 : 0x55));
            }
            saveItems();
            updateSummary();
            if (!valid) {
                Utils.showToastShort(str("morphe_music_lyrics_ai_config_status_invalid"));
            }
        });
    }

    private void enableLocal(Switch switchV, TextView name,
                             Runnable onEnabled, Runnable onRefused) {
        final boolean[] chosen = LyricsLocalRomanizationDownloads.chosen();
        if (!anyChosen(chosen) && LyricsLocalRomanizationDownloads.hasChoice()) {
            enableRow(switchV, name);
            onEnabled.run();
            return;
        }
        if (anyChosen(chosen) && LyricsLocalRomanizationDownloads.isReady()) {
            enableRow(switchV, name);
            onEnabled.run();
            LyricsLocalRomanizationDownloads.ensure();
            return;
        }

        final Context context = getContext();
        if (!(context instanceof Activity activity)
                || activity.isFinishing() || activity.isDestroyed()) {
            onRefused.run();
            return;
        }
        showDictionaryDialog(context, switchV, name, chosen, onEnabled, onRefused);
    }

    private static boolean anyChosen(boolean[] chosen) {
        for (boolean picked : chosen) {
            if (picked) {
                return true;
            }
        }
        return false;
    }

    private void showLocalSettings() {
        final Context context = getContext();
        if (!(context instanceof Activity activity)
                || activity.isFinishing() || activity.isDestroyed()) {
            return;
        }
        showDictionaryDialog(context, null, null, LyricsLocalRomanizationDownloads.chosen(),
                () -> { }, () -> { });
    }

    private void showRimeSettings() {
        final Context context = getContext();
        if (!(context instanceof Activity activity)
                || activity.isFinishing() || activity.isDestroyed()) {
            return;
        }
        LyricsRimeDictionaryDialog.show(context, () -> {
            turnOnRimeIfTable();
            turnOffRimeWithoutTable();
            updateSummary();
        }, null);
    }

    private void turnOnRimeIfTable() {
        for (Item item : items) {
            if (isRimeProvider(item.id) && !item.enabled && RimeDictionaryStore.isActive()) {
                item.enabled = true;
                saveItems();
                rebuildRows();
                return;
            }
        }
    }

    private void turnOffRimeWithoutTable() {
        for (Item item : items) {
            if (isRimeProvider(item.id) && item.enabled && !RimeDictionaryStore.isActive()) {
                item.enabled = false;
                saveItems();
                rebuildRows();
                Utils.showToastShort(str("morphe_music_lyrics_rime_dict_no_table"));
                return;
            }
        }
    }

    private void enableRime(Switch switchV, TextView name, Runnable onEnabled, Runnable onRefused) {
        if (!RimeDictionaryStore.isActive()) {
            final Context context = getContext();
            if (!(context instanceof Activity activity)
                    || activity.isFinishing() || activity.isDestroyed()) {
                onRefused.run();
                return;
            }
            final boolean[] turnedOn = {false};
            LyricsRimeDictionaryDialog.show(context, () -> {
                if (turnedOn[0] || !RimeDictionaryStore.isActive()) {
                    return;
                }
                turnedOn[0] = true;
                enableRow(switchV, name);
                onEnabled.run();
            }, () -> {
                if (turnedOn[0]) {
                    return;
                }
                onRefused.run();
                Utils.showToastShort(str("morphe_music_lyrics_rime_dict_no_table"));
            });
            return;
        }
        enableRow(switchV, name);
        onEnabled.run();
        Utils.runOnBackgroundThread(
                () -> RimeDictionaryStore.ensureForProvider(RimeDictionaryStore.SILENT));
    }

    private static void enableRow(Switch switchV, TextView name) {
        switchV.setChecked(true);
        name.setTextColor(ThemeUtils.getAppForegroundColor());
    }

    private void showDictionaryDialog(Context context, @Nullable Switch switchV,
                                      @Nullable TextView name, boolean[] chosen,
                                      Runnable onEnabled, Runnable onRefused) {
        final int fg = ThemeUtils.getAppForegroundColor();

        final TextView hint = new TextView(context);
        hint.setTextSize(14);
        hint.setTextColor(fg);
        hint.setText(str("morphe_music_lyrics_local_romanization_summary"));
        hint.setPadding(0, 0, 0, Dim.dp12);

        final CheckBox jaParent = new CheckBox(context);
        jaParent.setText(str("morphe_music_lyrics_local_romanization_dict_ja_parent"));
        jaParent.setChecked(chosen[LyricsLocalRomanizationDownloads.KUROMOJI]
                || chosen[LyricsLocalRomanizationDownloads.SUDACHI]);
        styleCheckBox(jaParent, fg);

        final LinearLayout jaOptionsBox = new LinearLayout(context);
        jaOptionsBox.setOrientation(LinearLayout.VERTICAL);
        jaOptionsBox.setPadding(Dim.dp24, 0, 0, Dim.dp4);

        final CheckBox kuromoji = new CheckBox(context);
        kuromoji.setText(str("morphe_music_lyrics_local_romanization_dict_kuromoji"));
        kuromoji.setChecked(chosen[LyricsLocalRomanizationDownloads.KUROMOJI]);
        styleCheckBox(kuromoji, fg);
        jaOptionsBox.addView(kuromoji);

        final CheckBox japanese = new CheckBox(context);
        japanese.setText(str("morphe_music_lyrics_local_romanization_dict_japanese"));
        japanese.setChecked(chosen[LyricsLocalRomanizationDownloads.SUDACHI]);
        styleCheckBox(japanese, fg);
        jaOptionsBox.addView(japanese);

        final LinearLayout jaEngineBox = new LinearLayout(context);
        jaEngineBox.setOrientation(LinearLayout.VERTICAL);
        jaEngineBox.setPadding(Dim.dp20, Dim.dp4, 0, Dim.dp6);

        final TextView jaEngineLabel = new TextView(context);
        jaEngineLabel.setText(str("morphe_music_lyrics_japanese_dict_engine_title"));
        jaEngineLabel.setTextSize(13);
        jaEngineLabel.setTextColor(withAlpha(fg, 0xBB));
        jaEngineBox.addView(jaEngineLabel);

        final RadioGroup jaEngineGroup = new RadioGroup(context);
        jaEngineGroup.setOrientation(RadioGroup.VERTICAL);
        final RadioButton useKuromojiRadio = new RadioButton(context);
        useKuromojiRadio.setId(View.generateViewId());
        useKuromojiRadio.setText(str("morphe_music_lyrics_japanese_engine_kuromoji_first"));
        styleCheckBox(useKuromojiRadio, fg);
        final RadioButton useSudachiRadio = new RadioButton(context);
        useSudachiRadio.setId(View.generateViewId());
        useSudachiRadio.setText(str("morphe_music_lyrics_japanese_engine_sudachi_first"));
        styleCheckBox(useSudachiRadio, fg);
        jaEngineGroup.addView(useKuromojiRadio);
        jaEngineGroup.addView(useSudachiRadio);
        final boolean preferSudachi = "sudachi".equalsIgnoreCase(
                Settings.LYRICS_JAPANESE_DICT_ENGINE.get());
        jaEngineGroup.check(preferSudachi ? useSudachiRadio.getId() : useKuromojiRadio.getId());
        jaEngineBox.addView(jaEngineGroup);
        jaOptionsBox.addView(jaEngineBox);

        final Runnable updateJaVisibility = () -> {
            final boolean jaOn = jaParent.isChecked();
            jaOptionsBox.setVisibility(jaOn ? View.VISIBLE : View.GONE);
            jaEngineBox.setVisibility(
                    jaOn && kuromoji.isChecked() && japanese.isChecked() ? View.VISIBLE : View.GONE);
        };
        updateJaVisibility.run();
        jaParent.setOnCheckedChangeListener((b, checked) -> {
            if (checked && !kuromoji.isChecked() && !japanese.isChecked()) {
                kuromoji.setChecked(true);
            }
            updateJaVisibility.run();
        });
        kuromoji.setOnCheckedChangeListener((b, c) -> updateJaVisibility.run());
        japanese.setOnCheckedChangeListener((b, c) -> updateJaVisibility.run());

        final CheckBox zhParent = new CheckBox(context);
        zhParent.setText(str("morphe_music_lyrics_local_romanization_dict_zh_parent"));
        zhParent.setChecked(chosen[LyricsLocalRomanizationDownloads.UNIDICT]
                || chosen[LyricsLocalRomanizationDownloads.PINYIN]
                || chosen[LyricsLocalRomanizationDownloads.JIEBA]);
        styleCheckBox(zhParent, fg);

        final LinearLayout zhOptionsBox = new LinearLayout(context);
        zhOptionsBox.setOrientation(LinearLayout.VERTICAL);
        zhOptionsBox.setPadding(Dim.dp24, 0, 0, Dim.dp4);

        final CheckBox unidict = new CheckBox(context);
        unidict.setText(str("morphe_music_lyrics_local_romanization_dict_unidict"));
        unidict.setChecked(chosen[LyricsLocalRomanizationDownloads.UNIDICT]);
        styleCheckBox(unidict, fg);
        zhOptionsBox.addView(unidict);

        final CheckBox chinese = new CheckBox(context);
        chinese.setText(str("morphe_music_lyrics_local_romanization_dict_chinese"));
        chinese.setChecked(chosen[LyricsLocalRomanizationDownloads.PINYIN]);
        styleCheckBox(chinese, fg);
        zhOptionsBox.addView(chinese);

        final CheckBox jieba = new CheckBox(context);
        jieba.setText(str("morphe_music_lyrics_local_romanization_dict_jieba"));
        jieba.setChecked(chosen[LyricsLocalRomanizationDownloads.JIEBA]);
        styleCheckBox(jieba, fg);
        zhOptionsBox.addView(jieba);

        final Runnable updateZhVisibility = () ->
                zhOptionsBox.setVisibility(zhParent.isChecked() ? View.VISIBLE : View.GONE);
        updateZhVisibility.run();
        zhParent.setOnCheckedChangeListener((b, checked) -> {
            if (checked && !unidict.isChecked() && !chinese.isChecked() && !jieba.isChecked()) {
                unidict.setChecked(true);
            }
            updateZhVisibility.run();
        });
        unidict.setOnCheckedChangeListener((button, checked) -> {
            if (!checked) {
                chinese.setChecked(false);
            }
        });
        chinese.setOnCheckedChangeListener((button, checked) -> {
            if (checked) {
                unidict.setChecked(true);
            } else {
                jieba.setChecked(false);
            }
        });
        jieba.setOnCheckedChangeListener((button, checked) -> {
            if (checked) {
                chinese.setChecked(true);
            }
        });

        final CheckBox cldr = new CheckBox(context);
        cldr.setText(str("morphe_music_lyrics_local_romanization_dict_cldr"));
        cldr.setChecked(chosen[LyricsLocalRomanizationDownloads.CLDR]);
        styleCheckBox(cldr, fg);

        final CheckBox stopwordsIso = new CheckBox(context);
        stopwordsIso.setText(str("morphe_music_lyrics_local_romanization_dict_stopwords_iso"));
        stopwordsIso.setChecked(chosen[LyricsLocalRomanizationDownloads.STOPWORDS_ISO]);
        styleCheckBox(stopwordsIso, fg);

        final CheckBox properNouns = new CheckBox(context);
        properNouns.setText(str("morphe_music_lyrics_local_romanization_dict_proper_nouns"));
        properNouns.setChecked(chosen[LyricsLocalRomanizationDownloads.PROPER_NOUNS]);
        styleCheckBox(properNouns, fg);

        final LinearLayout content = new LinearLayout(context);
        content.setOrientation(LinearLayout.VERTICAL);
        content.addView(hint);
        content.addView(jaParent);
        content.addView(jaOptionsBox);
        content.addView(zhParent);
        content.addView(zhOptionsBox);
        content.addView(cldr);
        content.addView(stopwordsIso);
        content.addView(properNouns);

        final LyricsLocalRomanizationDownloads.ProgressSink sink = hint::setText;
        final boolean[] accepted = {false};

        final CustomDialog customDialog = new CustomDialog.Builder(context)
                .setTitle(str("morphe_music_lyrics_romanization_provider_local"))
                .setOkButton(str("morphe_settings_save"))
                .setCancelButton()
                .build();

        final Dialog dialog = customDialog.getDialog();
        final ScrollView scrollView = new ScrollView(context);
        scrollView.addView(content, new ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        LinearLayout.LayoutParams scrollParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1.0f);
        scrollParams.bottomMargin = Dim.dp12;
        customDialog.addContent(scrollView, scrollParams);

        final Button ok = Objects.requireNonNull(customDialog.getOkButton());
        ok.setOnClickListener(v -> {
            final boolean saveKuromoji = jaParent.isChecked() && kuromoji.isChecked();
            final boolean saveSudachi = jaParent.isChecked() && japanese.isChecked();
            if (saveKuromoji && saveSudachi) {
                Settings.LYRICS_JAPANESE_DICT_ENGINE.save(
                        jaEngineGroup.getCheckedRadioButtonId() == useSudachiRadio.getId()
                                ? "sudachi" : "kuromoji");
            } else if (saveSudachi) {
                Settings.LYRICS_JAPANESE_DICT_ENGINE.save("sudachi");
            } else if (saveKuromoji) {
                Settings.LYRICS_JAPANESE_DICT_ENGINE.save("kuromoji");
            }
            final boolean zhOn = zhParent.isChecked();
            LyricsLocalRomanizationDownloads.saveChoice(
                    saveKuromoji, saveSudachi, zhOn && unidict.isChecked(),
                    zhOn && chinese.isChecked(), cldr.isChecked(), zhOn && jieba.isChecked(),
                    stopwordsIso.isChecked(), properNouns.isChecked());
            accepted[0] = true;
            if (switchV == null) {
                dialog.dismiss();
                if (isLocalEnabled()) {
                    LyricsLocalRomanizationDownloads.resetForUserDownload();
                    LyricsLocalRomanizationDownloads.ensure();
                }
                return;
            }
            dialog.dismiss();
            LyricsLocalRomanizationDownloads.resetForUserDownload();
            enableRow(switchV, Objects.requireNonNull(name));
            LyricsLocalRomanizationDownloads.ensure();
            onEnabled.run();
        });

        dialog.setOnDismissListener(d -> {
            LyricsLocalRomanizationDownloads.detach(sink);
            if (!accepted[0]) {
                onRefused.run();
            }
        });

        LyricsLocalRomanizationDownloads.attach(sink);
        dialog.show();
        final CharSequence running = LyricsLocalRomanizationDownloads.progressHint();
        if (running != null) {
            hint.setText(running);
        }
    }

    private final List<Item> items = new ArrayList<>();
    private LinearLayout rowsContainer;
    private int dragIndex = -1;
    private boolean dragReordered = false;

    public LyricsOrderedListPreference(Context context, AttributeSet attrs, int defStyleAttr, int defStyleRes) {
        super(context, attrs, defStyleAttr, defStyleRes);
        init();
    }

    public LyricsOrderedListPreference(Context context, AttributeSet attrs, int defStyleAttr) {
        super(context, attrs, defStyleAttr);
        init();
    }

    public LyricsOrderedListPreference(Context context, AttributeSet attrs) {
        super(context, attrs);
        init();
    }

    public LyricsOrderedListPreference(Context context) {
        super(context);
        init();
    }

    private void init() {
        setSelectable(true);
        setPersistent(false);
    }

    @Override
    protected void onClick() {
        if (!isEnabled()) {
            return;
        }
        try {
            new CustomDialog.Builder(getContext())
                    .setTitle(str("morphe_music_lyrics_source_reset_title"))
                    .setMessage(str("morphe_music_lyrics_source_reset_message"))
                    .setOkButton(() -> {
                        providerSetting().resetToDefault();
                        if (isLyricsSource()) {
                            Settings.LYRICS_QUICKLRC_ENABLED.resetToDefault();
                        }
                        loadItems();
                        updateSummary();
                        rebuildRows();
                    })
                    .setCancelButton()
                    .show();
        } catch (WindowManager.BadTokenException ex) {
            Logger.printException(() -> "Could not show the reset dialog", ex);
        }
    }

    @Override
    protected void onAttachedToHierarchy(PreferenceManager preferenceManager) {
        super.onAttachedToHierarchy(preferenceManager);
        try {
            loadItems();
            updateSummary();
        } catch (Exception ex) {
            Logger.printDebug(() -> "onAttachedToHierarchy failure", ex);
        }
    }

    @Override
    public View getView(View convertView, ViewGroup parent) {
        try {
            return buildView(convertView, parent);
        } catch (Throwable ignored) {
            LinearLayout fallback = new LinearLayout(getContext());
            fallback.setOrientation(LinearLayout.VERTICAL);
            fallback.setLayoutParams(new ViewGroup.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            return fallback;
        }
    }

    private View buildView(View convertView, ViewGroup parent) {
        loadItems();
        updateSummary();
        Context context = getContext();

        LinearLayout root = new LinearLayout(context);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setLayoutParams(new ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        root.setOnClickListener(v -> {
            if (isEnabled()) {
                onClick();
            }
        });

        root.addView(super.getView(null, root));

        rowsContainer = new LinearLayout(context);
        rowsContainer.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams rowsParams = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        rowsParams.setMarginStart(Dim.dp20);
        rowsParams.setMarginEnd(Dim.dp20);
        root.addView(rowsContainer, rowsParams);

        rebuildRows();

        return root;
    }

    private int enabledCount() {
        int count = 0;
        for (Item item : items) {
            if (item.enabled) {
                count++;
            }
        }
        return count;
    }

    private void keepOneEnabled() {
        if (isLyricsSource() || enabledCount() > 0) {
            return;
        }
        for (Item item : items) {
            if (!isUnconfigured(item.id)) {
                item.enabled = true;
                return;
            }
        }
        if (!items.isEmpty()) {
            items.get(0).enabled = true;
        }
    }

    private boolean isUnconfigured(String id) {
        if (kind() == Kind.TRANSLATION && ProcessingProviders.DEEPL.equals(id)) {
            return Settings.LYRICS_DEEPL_API_KEY.get().isBlank();
        }
        if (ProcessingProviders.OPENAI_COMPATIBLE.equals(id)) {
            if (OpenAIClient.isGeminiMode()) {
                return Settings.LYRICS_AI_GEMINI_API_TOKEN.get().isBlank()
                        || Settings.LYRICS_AI_GEMINI_MODEL.get().isBlank();
            }
            return Settings.LYRICS_AI_BASE_URL.get().isBlank()
                    || Settings.LYRICS_AI_MODEL.get().isBlank();
        }
        return false;
    }

    private static boolean isTokenRequired(String id) {
        StringSetting setting = switch (id) {
            case "Captions" -> Settings.LYRICS_CAPTION_COOKIES;
            case "Spotify" -> Settings.SPOTIFY_TOKEN;
            case "Deezer" -> Settings.DEEZER_ARL;
            default -> null;
        };
        return setting != null && setting.get().isBlank();
    }

    private static boolean hasTokenDialog(String id) {
        return switch (id) {
            case "Captions", "Apple", "Spotify", "Deezer", "Musixmatch" -> true;
            default -> false;
        };
    }

    private void showTokenDialogFor(String id, Runnable onTokenSaved) {
        Context context = getContext();
        LyricsTokenDialogPreference pref;
        switch (id) {
            case "Captions":    pref = LyricsTokenDialogPreference.youtube(context); break;
            case "Apple":       pref = LyricsTokenDialogPreference.apple(context); break;
            case "Spotify":     pref = LyricsTokenDialogPreference.spotify(context); break;
            case "Deezer":      pref = LyricsTokenDialogPreference.deezer(context); break;
            case "Musixmatch":  pref = LyricsTokenDialogPreference.musixmatch(context); break;
            default: return;
        }
        pref.showDialog(onTokenSaved);
    }

    private void openUrl(String url) {
        ThemedInput.openInBrowser(getContext(), url, "Provider site button");
    }

    private void rebuildRows() {
        if (rowsContainer == null) {
            return;
        }
        rowsContainer.removeAllViews();
        for (int i = 0; i < items.size(); i++) {
            rowsContainer.addView(createRow(items.get(i), i));
        }
        if (isLyricsSource()) {
            rowsContainer.addView(createQuickLrcRow());
        }
    }

    private View createQuickLrcRow() {
        Context context = getContext();
        final int fg = ThemeUtils.getAppForegroundColor();
        final boolean locked = !isEnabled();
        final boolean enabled = Settings.LYRICS_QUICKLRC_ENABLED.get();

        LinearLayout row = new LinearLayout(context);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(0, Dim.dp8, 0, Dim.dp8);

        row.addView(createGripSpacer(context));

        TextView name = new TextView(context);
        name.setText(providerLabel(QUICKLRC));
        name.setTextSize(16);
        name.setTextColor(locked ? withAlpha(fg, 0x44) : (enabled ? fg : withAlpha(fg, 0x66)));
        name.setLayoutParams(new LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        if (!locked) {
            name.setClickable(true);
            name.setOnClickListener(v -> LyricsTranscribeKeyPreference.showKeyDialog(
                    context, this::rebuildRows));
        }

        Switch switchV = new Switch(context);
        switchV.setChecked(enabled);
        switchV.setEnabled(!locked);
        switchV.setPadding(Dim.dp8, 0, 0, 0);
        if (!locked) {
            switchV.setOnCheckedChangeListener((v, checked) -> {
                if (!checked) {
                    Settings.LYRICS_QUICKLRC_ENABLED.save(false);
                    name.setTextColor(withAlpha(fg, 0x66));
                    return;
                }
                if (isQuickLrcKeyMissing()) {
                    switchV.setChecked(false);
                    LyricsTranscribeKeyPreference.showKeyDialog(context, () -> {
                        if (isQuickLrcKeyMissing()) {
                            return;
                        }
                        Settings.LYRICS_QUICKLRC_ENABLED.save(true);
                        rebuildRows();
                    });
                    return;
                }
                Settings.LYRICS_QUICKLRC_ENABLED.save(true);
                name.setTextColor(fg);
            });
        }

        row.addView(name);
        row.addView(switchV);
        return row;
    }

    private static View createGripSpacer(Context context) {
        View spacer = new View(context);
        spacer.setLayoutParams(new LinearLayout.LayoutParams(GRIP_COLUMN, 1));
        return spacer;
    }

    private static View createGrip(Context context, int fg) {
        TextView handle = new TextView(context);
        handle.setText("⠿");
        handle.setTextSize(TypedValue.COMPLEX_UNIT_PX, Dim.dp20);
        handle.setGravity(Gravity.CENTER);
        handle.setTextColor(withAlpha(fg, 0xAA));
        handle.setLayoutParams(new LinearLayout.LayoutParams(
                GRIP_COLUMN, LinearLayout.LayoutParams.WRAP_CONTENT));
        return handle;
    }

    @SuppressLint("ClickableViewAccessibility")
    private View createRow(Item item, int itemsIndex) {
        Context context = getContext();
        final int fg = ThemeUtils.getAppForegroundColor();
        final boolean locked = !isEnabled();

        LinearLayout row = new LinearLayout(context);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(0, Dim.dp8, 0, Dim.dp8);
        final boolean draggable = !locked && !isPinnedRow(itemsIndex);
        row.setLongClickable(draggable);
        row.setTag(itemsIndex);

        final View grip = draggable ? createGrip(context, fg) : createGripSpacer(context);

        TextView name = new TextView(context);
        name.setText(providerLabel(item.id));
        name.setTextSize(16);
        name.setTextColor(locked ? withAlpha(fg, 0x44) : (item.enabled ? fg : withAlpha(fg, 0x66)));

        final boolean showDualDesc = !isLyricsSource()
                && ProcessingProviders.OPENAI_COMPATIBLE.equals(item.id);
        final TextView desc;
        final View labelView;
        if (showDualDesc) {
            LinearLayout column = new LinearLayout(context);
            column.setOrientation(LinearLayout.VERTICAL);
            column.setLayoutParams(new LinearLayout.LayoutParams(
                    0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
            column.addView(name);

            desc = new TextView(context);
            desc.setText(ProcessingProviders.DUAL_ENGINE_DESC);
            desc.setTextSize(12);
            desc.setTextColor(withAlpha(fg, locked ? 0x33 : (item.enabled ? 0x99 : 0x55)));
            desc.setPadding(0, Dim.dp4, 0, 0);
            column.addView(desc);

            labelView = column;
        } else {
            desc = null;
            name.setLayoutParams(new LinearLayout.LayoutParams(
                    0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
            labelView = name;
        }

        if (!locked && isLyricsSource() && hasTokenDialog(item.id)) {
            labelView.setClickable(true);
            labelView.setOnClickListener(v -> showTokenDialogFor(item.id, null));
        } else if (!locked && isLyricsSource() && PROVIDER_URLS.containsKey(item.id)) {
            final String url = PROVIDER_URLS.get(item.id);
            labelView.setClickable(true);
            labelView.setOnClickListener(v -> openUrl(url));
        } else if (!locked && isLocalProvider(item.id)) {
            labelView.setClickable(true);
            labelView.setOnClickListener(v -> showLocalSettings());
        } else if (!locked && isRimeProvider(item.id)) {
            labelView.setClickable(true);
            labelView.setOnClickListener(v -> showRimeSettings());
        } else if (!locked && hasConfigDialog(item.id)) {
            labelView.setClickable(true);
            labelView.setOnClickListener(v -> showConfigDialog(item.id));
        }

        Switch switchV = new Switch(context);
        switchV.setChecked(item.enabled);
        switchV.setEnabled(!locked);
        switchV.setPadding(Dim.dp8, 0, 0, 0);
        if (!locked) {
            switchV.setOnCheckedChangeListener((v, checked) -> {
                if (checked && isLyricsSource() && isTokenRequired(item.id)) {
                    switchV.setChecked(false);
                    showTokenDialogFor(item.id, () -> {
                        if (isTokenRequired(item.id)) {
                            item.enabled = false;
                            switchV.setChecked(false);
                            name.setTextColor(withAlpha(fg, 0x66));
                        } else {
                            item.enabled = true;
                            switchV.setChecked(true);
                            name.setTextColor(fg);
                        }
                        saveItems();
                        updateSummary();
                    });
                    return;
                }
                if (checked && hasConfigDialog(item.id)) {
                    item.enabled = true;
                    name.setTextColor(fg);
                    if (desc != null) {
                        desc.setTextColor(withAlpha(fg, 0x99));
                    }
                    enableAfterValidation(item, switchV, name, desc);
                    return;
                }
                if (checked && isLocalProvider(item.id)) {
                    enableLocal(switchV, name, () -> {
                        item.enabled = true;
                        saveItems();
                        updateSummary();
                    }, () -> {
                        item.enabled = false;
                        saveItems();
                        updateSummary();
                        switchV.setChecked(false);
                    });
                    return;
                }
                if (checked && isRimeProvider(item.id)) {
                    enableRime(switchV, name, () -> {
                        item.enabled = true;
                        saveItems();
                        updateSummary();
                    }, () -> {
                        item.enabled = false;
                        saveItems();
                        updateSummary();
                        switchV.setChecked(false);
                    });
                    return;
                }
                if (!checked && item.enabled && !isLyricsSource() && enabledCount() <= 1) {
                    switchV.setChecked(true);
                    Utils.showToastShort(str("morphe_music_lyrics_providers_keep_one"));
                    return;
                }
                item.enabled = checked;
                name.setTextColor(checked ? fg : withAlpha(fg, 0x66));
                if (desc != null) {
                    desc.setTextColor(withAlpha(fg, checked ? 0x99 : 0x55));
                }
                saveItems();
                updateSummary();
            });
        }

        row.addView(grip);
        row.addView(labelView);
        row.addView(switchV);

        if (draggable) {
            final Point touch = new Point();
            row.setOnTouchListener((v, event) -> {
                if (event.getActionMasked() == MotionEvent.ACTION_DOWN) {
                    touch.set((int) event.getX(), (int) event.getY());
                }
                return false;
            });
            row.setOnLongClickListener(v -> {
                dragIndex = (int) v.getTag();
                dragReordered = false;
                v.setAlpha(0.4f);
                v.startDragAndDrop(ClipData.newPlainText("", ""),
                        new View.DragShadowBuilder(v) {
                            @Override
                            public void onProvideShadowMetrics(Point size, Point touchPoint) {
                                super.onProvideShadowMetrics(size, touchPoint);
                                touchPoint.set(touch.x, touch.y);
                            }
                        }, null, 0);
                return true;
            });
            row.setOnDragListener((v, event) -> {
                switch (event.getAction()) {
                    case DragEvent.ACTION_DRAG_STARTED:
                        return true;
                    case DragEvent.ACTION_DRAG_LOCATION: {
                        final int target = (int) v.getTag();
                        if (target != dragIndex && target >= 0) {
                            final int from = dragIndex;
                            reorder(from, target);
                            moveRow(from, target);
                            dragIndex = target;
                        }
                        return true;
                    }
                    case DragEvent.ACTION_DRAG_ENDED:
                        for (int i = 0, n = rowsContainer.getChildCount(); i < n; i++) {
                            rowsContainer.getChildAt(i).setAlpha(1f);
                        }
                        if (dragReordered) {
                            saveItems();
                            dragReordered = false;
                            updateSummary();
                        }
                        dragIndex = -1;
                        return true;
                    default:
                        return false;
                }
            });
        }

        return row;
    }

    private void moveRow(int from, int to) {
        final int expected = items.size() + (isLyricsSource() ? 1 : 0);
        if (rowsContainer == null || rowsContainer.getChildCount() != expected) {
            rebuildRows();
            return;
        }
        if (from == to || from < 0 || from >= rowsContainer.getChildCount()) {
            return;
        }
        View row = rowsContainer.getChildAt(from);
        rowsContainer.removeViewAt(from);
        rowsContainer.addView(row, Math.max(0, Math.min(to, rowsContainer.getChildCount())));
        for (int i = 0; i < rowsContainer.getChildCount(); i++) {
            rowsContainer.getChildAt(i).setTag(i);
        }
    }

    private boolean isPinnedRow(int index) {
        return index == 0 && !isLyricsSource();
    }

    private void reorder(int from, int to) {
        if (from == to || from < 0 || to < 0
                || from >= items.size() || to >= items.size()) {
            return;
        }
        if (isPinnedRow(from) || isPinnedRow(to)) {
            return;
        }
        Item moved = items.remove(from);
        items.add(to, moved);
        dragReordered = true;
    }

    private void loadItems() {
        items.clear();
        String stored = providerSetting().get();
        if (isLyricsSource() && !stored.contains(",")) {
            stored = Settings.DEFAULT_LYRICS_ORDER;
        }
        for (ProcessingProviders.ProviderEntry entry : ProcessingProviders.parseOrder(stored, providerOrder())) {
            items.add(new Item(entry.id(), entry.enabled()));
        }

        final boolean turnedOff = disableTokenlessItems();
        if (turnedOff || (!isLyricsSource() && enabledCount() == 0)) {
            saveItems();
        }
    }

    private boolean isLocalEnabled() {
        for (Item item : items) {
            if (isLocalProvider(item.id) && item.enabled) {
                return true;
            }
        }
        return false;
    }

    private boolean disableTokenlessItems() {
        boolean changed = false;
        for (Item item : items) {
            if (!item.enabled) {
                continue;
            }
            if (isLyricsSource() ? isTokenRequired(item.id) : isUnconfigured(item.id)) {
                item.enabled = false;
                changed = true;
                continue;
            }
            if (isLocalProvider(item.id) && !LyricsLocalRomanizationDownloads.isReady()
                    && !LyricsLocalRomanizationDownloads.isDownloading()) {
                item.enabled = false;
                changed = true;
                continue;
            }
            if (isRimeProvider(item.id) && !RimeDictionaryStore.isActive()) {
                item.enabled = false;
                changed = true;
            }
        }
        return changed;
    }

    private void saveItems() {
        disableTokenlessItems();
        keepOneEnabled();
        List<ProcessingProviders.ProviderEntry> entries = new ArrayList<>(items.size());
        for (Item item : items) {
            entries.add(new ProcessingProviders.ProviderEntry(item.id, item.enabled));
        }
        providerSetting().save(ProcessingProviders.serializeOrder(entries));
    }

    private void updateSummary() {
        List<String> enabled = new ArrayList<>();
        for (Item item : items) {
            if (item.enabled && !(isLyricsSource() && isTokenRequired(item.id))) {
                enabled.add(providerLabel(item.id));
            }
        }
        if (isLyricsSource() && Settings.LYRICS_QUICKLRC_ENABLED.get()) {
            enabled.add(providerLabel(QUICKLRC));
        }
        if (enabled.isEmpty()) {
            setSummary(str("morphe_music_lyrics_source_all_disabled"));
        } else {
            setSummary(TextUtils.join(" > ", enabled));
        }
    }
}
