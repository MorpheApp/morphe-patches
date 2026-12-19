package app.morphe.extension.music.patches;

import android.annotation.SuppressLint;
import android.app.Dialog;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.graphics.drawable.ClipDrawable;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.InsetDrawable;
import android.graphics.drawable.LayerDrawable;
import android.graphics.drawable.StateListDrawable;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.HapticFeedbackConstants;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.Switch;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

public final class SoundFxDialog {

    private static final int ACCENT_ORANGE = Color.parseColor("#FF7A1A");
    private static final String[] PRESETS = {
            "Flat", "Beat blast", "Panoramic 360°", "Hi-Fi Live", "Clear Vocal", "Mega Bass",
            "Bass boost", "DJ Club", "Vinyl", "Jazz", "Pop", "Rock", "CRL",
            "Slowed + reverb", "Nightcore", "8D"
    };

    private final Context context;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private SoundFxEngine.Profile profile;
    private Dialog dialog;

    private Switch masterSwitch;
    private final List<TextView> presetChips = new ArrayList<>();

    // Vivo DeepField Sound Lab Controls
    private Switch panoSwitch;
    private SeekBar panoWidthSeek, megaBassSeek, vocalClaritySeek, beatBlastSeek;
    private TextView panoWidthVal, megaBassVal, vocalClarityVal, beatBlastVal;

    // 10-Band EQ & Tone
    private final VerticalEqSlider[] eqBars = new VerticalEqSlider[10];
    private SeekBar bassSeek, reverbSeek, driveSeek;
    private TextView bassVal, reverbVal, driveVal;

    // Speed & 8D
    private SeekBar speedPitchSeek, tempoSeek;
    private TextView speedPitchVal, tempoVal;
    private Switch eightDSwitch, bassCenterSwitch, reverseSwitch;
    private TextView modeRoundBtn, modeEarBtn;
    private SeekBar amtSeek, turnsSeek, heightSeek, roomSeek;
    private TextView amtVal, turnsVal, heightVal, roomVal;
    private EightDRadarView radarView;

    private boolean syncingUi = false;
    private Runnable radarTicker;

    private SoundFxDialog(Context context) {
        this.context = context;
        this.profile = SoundFxEngine.getProfile();
    }

    public static void show(Context context) {
        if (context == null) return;
        new SoundFxDialog(context).open();
    }

    private void open() {
        dialog = new Dialog(context);
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);

        LinearLayout root = new LinearLayout(context);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackground(liquidGlassSheetBg());
        root.setPadding(dp(16), dp(10), dp(16), dp(16));

        // Drag pill + Header (Reset | Sound | Done)
        View pill = new View(context);
        pill.setBackground(pillBg("#55FFFFFF", 4, null));
        LinearLayout.LayoutParams pLp = new LinearLayout.LayoutParams(dp(38), dp(4));
        pLp.gravity = Gravity.CENTER_HORIZONTAL;
        pLp.bottomMargin = dp(10);
        root.addView(pill, pLp);

        LinearLayout header = new LinearLayout(context);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);

        TextView resetBtn = makeGlassPillBtn("Reset", Color.parseColor("#E2E8F0"));
        resetBtn.setOnClickListener(v -> {
            v.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP);
            SoundFxEngine.resetToFlat(profile);
            profile.enabled = false;
            SoundFxEngine.applyAndSave(profile);
            syncUiFromProfile();
        });
        header.addView(resetBtn);

        TextView titleTv = new TextView(context);
        titleTv.setText("Sound Lab");
        titleTv.setTextColor(Color.WHITE);
        titleTv.setTextSize(17);
        titleTv.setTypeface(Typeface.DEFAULT_BOLD);
        titleTv.setGravity(Gravity.CENTER);
        header.addView(titleTv, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        TextView doneBtn = makeGlassPillBtn("Done", ACCENT_ORANGE);
        doneBtn.setOnClickListener(v -> dialog.dismiss());
        header.addView(doneBtn);
        root.addView(header);

        ScrollView scroll = new ScrollView(context);
        scroll.setVerticalScrollBarEnabled(false);
        LinearLayout body = new LinearLayout(context);
        body.setOrientation(LinearLayout.VERTICAL);
        scroll.addView(body);
        LinearLayout.LayoutParams scLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f);
        scLp.topMargin = dp(10);
        root.addView(scroll, scLp);

        // Master Switch
        LinearLayout masterRow = new LinearLayout(context);
        masterRow.setOrientation(LinearLayout.HORIZONTAL);
        masterRow.setGravity(Gravity.CENTER_VERTICAL);
        masterRow.setPadding(dp(4), dp(4), dp(4), dp(10));

        LinearLayout masterText = new LinearLayout(context);
        masterText.setOrientation(LinearLayout.VERTICAL);
        TextView mTitle = new TextView(context);
        mTitle.setText("Sound effects");
        mTitle.setTextColor(Color.WHITE);
        mTitle.setTextSize(15.5f);
        mTitle.setTypeface(Typeface.DEFAULT_BOLD);
        masterText.addView(mTitle);
        TextView mSub = new TextView(context);
        mSub.setText("Your settings stay when this is off.");
        mSub.setTextColor(Color.parseColor("#A1A1AA"));
        mSub.setTextSize(11.5f);
        masterText.addView(mSub);
        masterRow.addView(masterText, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        masterSwitch = makeOrangeSwitch();
        masterSwitch.setOnCheckedChangeListener((b, checked) -> {
            if (syncingUi) return;
            profile.enabled = checked;
            saveLive();
            refreshPresetChipStyles();
        });
        masterRow.addView(masterSwitch);
        body.addView(masterRow);

        // Preset Chips (8D works concurrently with any selected preset!)
        HorizontalScrollView presetScroll = new HorizontalScrollView(context);
        presetScroll.setHorizontalScrollBarEnabled(false);
        LinearLayout presetRow = new LinearLayout(context);
        presetRow.setOrientation(LinearLayout.HORIZONTAL);
        for (String name : PRESETS) {
            TextView chip = new TextView(context);
            chip.setText(name);
            chip.setTextSize(12.5f);
            chip.setTypeface(Typeface.DEFAULT_BOLD);
            chip.setPadding(dp(14), dp(8), dp(14), dp(8));
            chip.setOnClickListener(v -> {
                v.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP);
                if ("8D".equals(name)) {
                    if (profile.enabled && profile.eightDEnabled) {
                        profile.eightDEnabled = false;
                        if ("8D".equals(profile.preset)) {
                            profile.preset = "Flat";
                        }
                    } else {
                        SoundFxEngine.applyPreset(profile, "8D");
                    }
                } else {
                    SoundFxEngine.applyPreset(profile, name);
                }
                SoundFxEngine.applyAndSave(profile);
                syncUiFromProfile();
            });
            presetChips.add(chip);
            LinearLayout.LayoutParams cLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            cLp.rightMargin = dp(8);
            presetRow.addView(chip, cLp);
        }
        presetScroll.addView(presetRow);
        LinearLayout.LayoutParams psLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        psLp.bottomMargin = dp(12);
        body.addView(presetScroll, psLp);

        // Dedicated DeepField Sound Lab Card
        body.addView(makeSectionTitle("DeepField Spatial Lab"));
        LinearLayout deepFieldCard = makeGlassCard();
        panoSwitch = addToggleRow(deepFieldCard, "360° Panoramic Surround", checked -> {
            if (syncingUi) return;
            if (checked) enableCustomMaster();
            profile.panoramic360 = checked;
            saveLive();
        });
        panoWidthVal = addSliderRow(deepFieldCard, "Soundstage Width", 0, 100, v -> {
            panoWidthVal.setText(v + "%");
            if (!syncingUi) {
                enableCustomMaster();
                profile.panoramic360 = true;
                syncPanoSwitchQuietly(true);
                profile.panoramicWidthPct = v;
                saveLive();
            }
        }, sb -> panoWidthSeek = sb);

        megaBassVal = addSliderRow(deepFieldCard, "Mega Bass (Sub-Punch)", 0, 100, v -> {
            megaBassVal.setText(v + "%");
            if (!syncingUi) {
                enableCustomMaster();
                profile.megaBassPct = v;
                saveLive();
            }
        }, sb -> megaBassSeek = sb);

        beatBlastVal = addSliderRow(deepFieldCard, "Beat Blast (Beat > Voice)", 0, 100, v -> {
            beatBlastVal.setText(v + "%");
            if (!syncingUi) {
                enableCustomMaster();
                profile.beatBlastPct = v;
                saveLive();
            }
        }, sb -> beatBlastSeek = sb);

        vocalClarityVal = addSliderRow(deepFieldCard, "Clear Vocal Presence", 0, 100, v -> {
            vocalClarityVal.setText(v + "%");
            if (!syncingUi) {
                enableCustomMaster();
                profile.vocalClarityPct = v;
                saveLive();
            }
        }, sb -> vocalClaritySeek = sb);
        body.addView(deepFieldCard);

        // Equalizer Card (10-Band Vertical Bars)
        body.addView(makeSectionTitle("10-Band Equalizer"));
        LinearLayout eqCard = makeGlassCard();
        LinearLayout eqRow = new LinearLayout(context);
        eqRow.setOrientation(LinearLayout.HORIZONTAL);
        eqRow.setGravity(Gravity.CENTER_VERTICAL);
        for (int i = 0; i < 10; i++) {
            final int bandIdx = i;
            VerticalEqSlider bar = new VerticalEqSlider(context, SoundFxEngine.BAND_LABELS[i], db -> {
                if (syncingUi) return;
                enableCustomMaster();
                profile.eqDb[bandIdx] = db;
                saveLive();
            });
            eqBars[i] = bar;
            eqRow.addView(bar, new LinearLayout.LayoutParams(0, dp(165), 1f));
        }
        eqCard.addView(eqRow);
        body.addView(eqCard);

        // Tone Card (Bass, Reverb, Drive)
        body.addView(makeSectionTitle("Tone"));
        LinearLayout toneCard = makeGlassCard();
        bassVal = addSliderRow(toneCard, "Sub-Bass (<70Hz)", 0, 24, v -> {
            float db = v / 2f;
            bassVal.setText(String.format(Locale.US, "+%.0f dB", db));
            if (!syncingUi) {
                enableCustomMaster();
                profile.bassDb = db;
                saveLive();
            }
        }, sb -> bassSeek = sb);

        reverbVal = addSliderRow(toneCard, "Reverb", 0, 100, v -> {
            reverbVal.setText(v + "%");
            if (!syncingUi) {
                enableCustomMaster();
                profile.reverbPct = v;
                saveLive();
            }
        }, sb -> reverbSeek = sb);

        driveVal = addSliderRow(toneCard, "Warm Drive", 0, 100, v -> {
            driveVal.setText(v + "%");
            if (!syncingUi) {
                enableCustomMaster();
                profile.drivePct = v;
                saveLive();
            }
        }, sb -> driveSeek = sb);
        body.addView(toneCard);

        // Speed Card (Pitch Follows vs Tempo Pitch Kept)
        body.addView(makeSectionTitle("Speed"));
        LinearLayout speedCard = makeGlassCard();
        speedPitchVal = addSliderRow(speedCard, "Slowed or sped up (pitch follows)", 0, 110, v -> {
            float sp = 0.50f + v / 100f;
            speedPitchVal.setText(String.format(Locale.US, "%.2fx", sp));
            if (!syncingUi) {
                enableCustomMaster();
                profile.speed = sp;
                profile.pitchFollows = true;
                syncSpeedSliders();
                saveLive();
            }
        }, sb -> speedPitchSeek = sb);

        tempoVal = addSliderRow(speedCard, "Tempo (pitch kept)", 0, 110, v -> {
            float sp = 0.50f + v / 100f;
            tempoVal.setText(String.format(Locale.US, "%.2fx", sp));
            if (!syncingUi) {
                enableCustomMaster();
                profile.speed = sp;
                profile.pitchFollows = false;
                syncSpeedSliders();
                saveLive();
            }
        }, sb -> tempoSeek = sb);
        body.addView(speedCard);

        // 8D Audio Card with Live Orbiting Radar (Independent spatial toggle!)
        LinearLayout eightDHeader = new LinearLayout(context);
        eightDHeader.setOrientation(LinearLayout.HORIZONTAL);
        eightDHeader.setGravity(Gravity.CENTER_VERTICAL);
        TextView eightDTitle = makeSectionTitle("8D Audio");
        eightDHeader.addView(eightDTitle, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        eightDSwitch = makeOrangeSwitch();
        eightDSwitch.setOnCheckedChangeListener((b, checked) -> {
            if (syncingUi) return;
            if (checked) {
                enableMasterKeepPreset();
            } else if ("8D".equals(profile.preset)) {
                profile.preset = "Flat";
            }
            profile.eightDEnabled = checked;
            saveLive();
            syncUiFromProfile();
        });
        eightDHeader.addView(eightDSwitch);
        body.addView(eightDHeader);

        LinearLayout eightDCard = makeGlassCard();
        LinearLayout radarRow = new LinearLayout(context);
        radarRow.setOrientation(LinearLayout.HORIZONTAL);
        radarRow.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams rrLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        rrLp.bottomMargin = dp(10);

        radarView = new EightDRadarView(context);
        radarRow.addView(radarView, new LinearLayout.LayoutParams(dp(74), dp(74)));

        LinearLayout radarRight = new LinearLayout(context);
        radarRight.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams rRightLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        rRightLp.leftMargin = dp(12);

        TextView eightDHint = new TextView(context);
        eightDHint.setText("The song goes round your head. Best with headphones.");
        eightDHint.setTextColor(Color.parseColor("#CBD5E1"));
        eightDHint.setTextSize(11.5f);
        radarRight.addView(eightDHint);

        LinearLayout modeSeg = new LinearLayout(context);
        modeSeg.setOrientation(LinearLayout.HORIZONTAL);
        modeSeg.setBackground(pillBg("#1EFFFFFF", 16, "#33FFFFFF"));
        modeSeg.setPadding(dp(3), dp(3), dp(3), dp(3));
        LinearLayout.LayoutParams msLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        msLp.topMargin = dp(8);

        modeRoundBtn = makeModeSegment("Round the head");
        modeEarBtn = makeModeSegment("Ear to ear");
        modeRoundBtn.setOnClickListener(v -> {
            profile.eightDMode = 0;
            saveLive();
            refreshModeSeg();
        });
        modeEarBtn.setOnClickListener(v -> {
            profile.eightDMode = 1;
            saveLive();
            refreshModeSeg();
        });
        modeSeg.addView(modeRoundBtn, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        modeSeg.addView(modeEarBtn, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        radarRight.addView(modeSeg, msLp);
        radarRow.addView(radarRight, rRightLp);
        eightDCard.addView(radarRow, rrLp);

        amtVal = addSliderRow(eightDCard, "Amount", 0, 100, v -> {
            amtVal.setText(v + "%");
            if (!syncingUi) {
                profile.eightDAmountPct = v;
                saveLive();
            }
        }, sb -> amtSeek = sb);

        turnsVal = addSliderRow(eightDCard, "Turns a minute", 10, 200, v -> {
            float tpm = Math.max(1.0f, v / 10f);
            turnsVal.setText(String.format(Locale.US, "%.1f", tpm));
            if (!syncingUi) {
                profile.eightDTurnsPerMin = tpm;
                saveLive();
            }
        }, sb -> turnsSeek = sb);

        heightVal = addSliderRow(eightDCard, "Height", 0, 100, v -> {
            heightVal.setText(v + "%");
            if (!syncingUi) {
                profile.eightDHeightPct = v;
                saveLive();
            }
        }, sb -> heightSeek = sb);

        roomVal = addSliderRow(eightDCard, "Room", 0, 100, v -> {
            roomVal.setText(v + "%");
            if (!syncingUi) {
                profile.roomPct = v;
                saveLive();
            }
        }, sb -> roomSeek = sb);

        bassCenterSwitch = addToggleRow(eightDCard, "Bass stays in the middle", checked -> {
            if (!syncingUi) {
                profile.eightDBassCenter = checked;
                saveLive();
            }
        });
        reverseSwitch = addToggleRow(eightDCard, "Turn the other way", checked -> {
            if (!syncingUi) {
                profile.eightDReverse = checked;
                saveLive();
            }
        });
        body.addView(eightDCard);

        syncUiFromProfile();

        dialog.setContentView(root);
        dialog.setOnDismissListener(d -> {
            if (radarTicker != null) handler.removeCallbacks(radarTicker);
        });
        if (dialog.getWindow() != null) {
            dialog.getWindow().setBackgroundDrawableResource(android.R.color.transparent);
            int maxH = (int) (context.getResources().getDisplayMetrics().heightPixels * 0.86f);
            int maxW = Math.min(dp(420), (int) (context.getResources().getDisplayMetrics().widthPixels * 0.96f));
            dialog.getWindow().setLayout(maxW, maxH);
        }
        dialog.show();
        startRadarTicker();
    }

    private void enableCustomMaster() {
        profile.enabled = true;
        profile.preset = "Custom";
        boolean prev = syncingUi;
        syncingUi = true;
        masterSwitch.setChecked(true);
        syncingUi = prev;
        refreshPresetChipStyles();
    }

    private void enableMasterKeepPreset() {
        profile.enabled = true;
        boolean prev = syncingUi;
        syncingUi = true;
        masterSwitch.setChecked(true);
        syncingUi = prev;
    }

    private void syncPanoSwitchQuietly(boolean checked) {
        boolean prev = syncingUi;
        syncingUi = true;
        panoSwitch.setChecked(checked);
        syncingUi = prev;
    }

    private void startRadarTicker() {
        radarTicker = new Runnable() {
            @Override
            public void run() {
                if (dialog == null || !dialog.isShowing()) return;
                if (radarView != null) {
                    radarView.setAngle(SoundFxEngine.getLiveEightDAngleRad(),
                            profile.enabled && profile.eightDEnabled, profile.eightDMode == 1);
                }
                handler.postDelayed(this, 33L);
            }
        };
        handler.post(radarTicker);
    }

    private void saveLive() {
        SoundFxEngine.applyAndSave(profile);
    }

    private void syncUiFromProfile() {
        syncingUi = true;
        masterSwitch.setChecked(profile.enabled);
        refreshPresetChipStyles();

        panoSwitch.setChecked(profile.panoramic360);
        panoWidthSeek.setProgress(profile.panoramicWidthPct);
        panoWidthVal.setText(profile.panoramicWidthPct + "%");
        megaBassSeek.setProgress(profile.megaBassPct);
        megaBassVal.setText(profile.megaBassPct + "%");
        beatBlastSeek.setProgress(profile.beatBlastPct);
        beatBlastVal.setText(profile.beatBlastPct + "%");
        vocalClaritySeek.setProgress(profile.vocalClarityPct);
        vocalClarityVal.setText(profile.vocalClarityPct + "%");

        for (int i = 0; i < 10; i++) {
            eqBars[i].setDb(profile.eqDb[i]);
        }

        bassSeek.setProgress(Math.round(profile.bassDb * 2f));
        bassVal.setText(String.format(Locale.US, "+%.0f dB", profile.bassDb));
        reverbSeek.setProgress(profile.reverbPct);
        reverbVal.setText(profile.reverbPct + "%");
        driveSeek.setProgress(profile.drivePct);
        driveVal.setText(profile.drivePct + "%");

        syncSpeedSliders();

        eightDSwitch.setChecked(profile.eightDEnabled);
        refreshModeSeg();
        amtSeek.setProgress(profile.eightDAmountPct);
        amtVal.setText(profile.eightDAmountPct + "%");
        turnsSeek.setProgress(Math.max(0, Math.min(190, Math.round(profile.eightDTurnsPerMin * 10f) - 10)));
        turnsVal.setText(String.format(Locale.US, "%.1f", profile.eightDTurnsPerMin));
        heightSeek.setProgress(profile.eightDHeightPct);
        heightVal.setText(profile.eightDHeightPct + "%");
        roomSeek.setProgress(profile.roomPct);
        roomVal.setText(profile.roomPct + "%");
        bassCenterSwitch.setChecked(profile.eightDBassCenter);
        reverseSwitch.setChecked(profile.eightDReverse);
        syncingUi = false;
    }

    private void syncSpeedSliders() {
        boolean prev = syncingUi;
        syncingUi = true;
        int spIdx = Math.max(0, Math.min(110, Math.round((profile.speed - 0.50f) * 100f)));
        int defIdx = 50;
        if (profile.pitchFollows) {
            speedPitchSeek.setProgress(spIdx);
            speedPitchVal.setText(String.format(Locale.US, "%.2fx", profile.speed));
            tempoSeek.setProgress(defIdx);
            tempoVal.setText("1.00x");
        } else {
            tempoSeek.setProgress(spIdx);
            tempoVal.setText(String.format(Locale.US, "%.2fx", profile.speed));
            speedPitchSeek.setProgress(defIdx);
            speedPitchVal.setText("1.00x");
        }
        syncingUi = prev;
    }

    private void refreshPresetChipStyles() {
        for (TextView chip : presetChips) {
            String name = chip.getText().toString();
            boolean sel;
            if ("8D".equals(name)) {
                sel = profile.enabled && profile.eightDEnabled;
            } else if ("Flat".equals(name)) {
                sel = profile.enabled && "Flat".equals(profile.preset) && !profile.eightDEnabled;
            } else {
                sel = profile.enabled && name.equals(profile.preset);
            }
            chip.setTextColor(sel ? Color.WHITE : Color.parseColor("#D4D4D8"));
            chip.setBackground(pillBg(sel ? "#44FF7A1A" : "#1CFFFFFF", 18,
                    sel ? "#FF7A1A" : "#33FFFFFF"));
        }
    }

    private void refreshModeSeg() {
        boolean round = profile.eightDMode == 0;
        modeRoundBtn.setTextColor(round ? Color.WHITE : Color.parseColor("#A1A1AA"));
        modeRoundBtn.setBackground(round ? pillBg("#3BFFFFFF", 14, "#55FFFFFF") : null);
        modeEarBtn.setTextColor(!round ? Color.WHITE : Color.parseColor("#A1A1AA"));
        modeEarBtn.setBackground(!round ? pillBg("#3BFFFFFF", 14, "#55FFFFFF") : null);
    }

    private interface IntConsumer { void accept(int value); }
    private interface SeekRef { void set(SeekBar sb); }
    private interface BoolConsumer { void accept(boolean value); }

    private TextView addSliderRow(LinearLayout parent, String label, int min, int max,
                                  IntConsumer onChange, SeekRef ref) {
        LinearLayout row = new LinearLayout(context);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams rLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        rLp.topMargin = dp(4);

        TextView lbl = new TextView(context);
        lbl.setText(label);
        lbl.setTextColor(Color.WHITE);
        lbl.setTextSize(13.5f);
        row.addView(lbl, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        TextView val = new TextView(context);
        val.setTextColor(Color.parseColor("#D4D4D8"));
        val.setTextSize(12.5f);
        row.addView(val);
        parent.addView(row, rLp);

        SeekBar sb = new SeekBar(context);
        sb.setMax(max - min);
        sb.setSplitTrack(false);
        sb.setPadding(dp(14), dp(6), dp(14), dp(6));

        GradientDrawable thumb = new GradientDrawable();
        thumb.setColor(Color.WHITE);
        thumb.setSize(dp(28), dp(18));
        thumb.setCornerRadius(dp(9));
        sb.setThumb(thumb);
        sb.setThumbOffset(dp(14));

        GradientDrawable trackBg = pillBg("#38FFFFFF", 3, null);
        ClipDrawable trackProg = new ClipDrawable(pillBg("#FF7A1A", 3, null),
                Gravity.START, ClipDrawable.HORIZONTAL);
        LayerDrawable layers = new LayerDrawable(new Drawable[]{trackBg, trackProg});
        layers.setId(0, android.R.id.background);
        layers.setId(1, android.R.id.progress);
        layers.setLayerHeight(0, dp(5));
        layers.setLayerHeight(1, dp(5));
        layers.setLayerGravity(0, Gravity.CENTER_VERTICAL);
        layers.setLayerGravity(1, Gravity.CENTER_VERTICAL);
        sb.setProgressDrawable(layers);

        sb.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(SeekBar bar, int p, boolean fromUser) {
                onChange.accept(min + p);
            }
            @Override public void onStartTrackingTouch(SeekBar bar) {}
            @Override public void onStopTrackingTouch(SeekBar bar) {}
        });
        LinearLayout.LayoutParams sLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        sLp.bottomMargin = dp(6);
        parent.addView(sb, sLp);
        ref.set(sb);
        return val;
    }

    private Switch addToggleRow(LinearLayout parent, String label, BoolConsumer onToggle) {
        LinearLayout row = new LinearLayout(context);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(0, dp(4), 0, dp(6));

        TextView tv = new TextView(context);
        tv.setText(label);
        tv.setTextColor(Color.WHITE);
        tv.setTextSize(13.5f);
        row.addView(tv, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        Switch sw = makeOrangeSwitch();
        sw.setOnCheckedChangeListener((b, checked) -> onToggle.accept(checked));
        row.addView(sw);
        parent.addView(row);
        return sw;
    }

    private Switch makeOrangeSwitch() {
        Switch sw = new Switch(context);
        sw.setShowText(false);
        sw.setSwitchMinWidth(dp(50));

        GradientDrawable onTrack = pillBg("#FF7A1A", 14, null);
        onTrack.setSize(dp(50), dp(28));
        GradientDrawable offTrack = pillBg("#3DFFFFFF", 14, null);
        offTrack.setSize(dp(50), dp(28));
        StateListDrawable track = new StateListDrawable();
        track.addState(new int[]{android.R.attr.state_checked}, onTrack);
        track.addState(new int[]{}, offTrack);
        sw.setTrackDrawable(track);

        GradientDrawable pillThumb = new GradientDrawable();
        pillThumb.setColor(Color.WHITE);
        pillThumb.setSize(dp(26), dp(22));
        pillThumb.setCornerRadius(dp(11));
        sw.setThumbDrawable(new InsetDrawable(pillThumb, dp(3), dp(3), dp(3), dp(3)));
        return sw;
    }

    private TextView makeSectionTitle(String text) {
        TextView tv = new TextView(context);
        tv.setText(text);
        tv.setTextColor(Color.WHITE);
        tv.setTextSize(15.5f);
        tv.setTypeface(Typeface.DEFAULT_BOLD);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(6);
        lp.bottomMargin = dp(6);
        tv.setLayoutParams(lp);
        return tv;
    }

    private LinearLayout makeGlassCard() {
        LinearLayout card = new LinearLayout(context);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setPadding(dp(14), dp(12), dp(14), dp(12));
        card.setBackground(liquidGlassCardBg());
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.bottomMargin = dp(12);
        card.setLayoutParams(lp);
        return card;
    }

    private TextView makeGlassPillBtn(String text, int color) {
        TextView tv = new TextView(context);
        tv.setText(text);
        tv.setTextColor(color);
        tv.setTextSize(13.5f);
        tv.setTypeface(Typeface.DEFAULT_BOLD);
        tv.setPadding(dp(16), dp(7), dp(16), dp(7));
        tv.setBackground(pillBg("#24FFFFFF", 20, "#44FFFFFF"));
        return tv;
    }

    private TextView makeModeSegment(String text) {
        TextView tv = new TextView(context);
        tv.setText(text);
        tv.setTextSize(11.5f);
        tv.setTypeface(Typeface.DEFAULT_BOLD);
        tv.setGravity(Gravity.CENTER);
        tv.setPadding(dp(6), dp(6), dp(6), dp(6));
        return tv;
    }

    private GradientDrawable liquidGlassSheetBg() {
        GradientDrawable gd = new GradientDrawable(
                GradientDrawable.Orientation.TL_BR,
                new int[]{Color.parseColor("#EC141418"), Color.parseColor("#F20B0B0F")});
        gd.setCornerRadius(dp(26));
        gd.setStroke(dp(1), Color.parseColor("#3DFFFFFF"));
        return gd;
    }

    private GradientDrawable liquidGlassCardBg() {
        GradientDrawable gd = new GradientDrawable(
                GradientDrawable.Orientation.TL_BR,
                new int[]{Color.parseColor("#24FFFFFF"), Color.parseColor("#12FFFFFF")});
        gd.setCornerRadius(dp(18));
        gd.setStroke(dp(1), Color.parseColor("#36FFFFFF"));
        return gd;
    }

    private GradientDrawable pillBg(String fillHex, int radiusDp, String strokeHex) {
        GradientDrawable gd = new GradientDrawable();
        gd.setColor(Color.parseColor(fillHex));
        gd.setCornerRadius(dp(radiusDp));
        if (strokeHex != null) gd.setStroke(dp(1), Color.parseColor(strokeHex));
        return gd;
    }

    private int dp(float v) {
        return Math.round(v * context.getResources().getDisplayMetrics().density);
    }

    @SuppressLint("ViewConstructor")
    private static final class VerticalEqSlider extends View {
        interface OnChange { void onDbChanged(float db); }

        private final String freqLabel;
        private final OnChange onChange;
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private float db = 0f;

        VerticalEqSlider(Context context, String freqLabel, OnChange onChange) {
            super(context);
            this.freqLabel = freqLabel;
            this.onChange = onChange;
        }

        void setDb(float db) {
            this.db = Math.max(-12f, Math.min(12f, db));
            invalidate();
        }

        @Override
        protected void onDraw(Canvas canvas) {
            float w = getWidth(), h = getHeight();
            float cx = w / 2f;
            float d = getResources().getDisplayMetrics().density;

            paint.setColor(Math.abs(db) >= 0.5f ? Color.WHITE : Color.parseColor("#A1A1AA"));
            paint.setTextSize(10.5f * d);
            paint.setTextAlign(Paint.Align.CENTER);
            paint.setTypeface(Typeface.DEFAULT_BOLD);
            int disp = Math.round(db);
            canvas.drawText((disp >= 0 ? "+" : "") + disp, cx, 13f * d, paint);

            float topY = 24f * d;
            float botY = h - 22f * d;
            float trackH = Math.max(20f, botY - topY);
            float midY = topY + trackH / 2f;
            float trackW = 3f * d;

            paint.setColor(Color.parseColor("#33FFFFFF"));
            canvas.drawRoundRect(new RectF(cx - trackW / 2f, topY, cx + trackW / 2f, botY),
                    trackW / 2f, trackW / 2f, paint);

            float norm = (12f - db) / 24f;
            float thumbY = topY + norm * trackH;

            paint.setColor(ACCENT_ORANGE);
            float fTop = Math.min(midY, thumbY);
            float fBot = Math.max(midY, thumbY);
            canvas.drawRoundRect(new RectF(cx - trackW / 2f, fTop, cx + trackW / 2f, fBot),
                    trackW / 2f, trackW / 2f, paint);

            paint.setColor(Color.WHITE);
            canvas.drawCircle(cx, thumbY, 6.5f * d, paint);

            paint.setColor(Color.parseColor("#CBD5E1"));
            paint.setTextSize(10f * d);
            paint.setTypeface(Typeface.DEFAULT);
            canvas.drawText(freqLabel, cx, h - 5f * d, paint);
        }

        @SuppressLint("ClickableViewAccessibility")
        @Override
        public boolean onTouchEvent(MotionEvent event) {
            float d = getResources().getDisplayMetrics().density;
            float topY = 24f * d;
            float botY = getHeight() - 22f * d;
            float trackH = Math.max(20f, botY - topY);

            switch (event.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    if (getParent() != null) getParent().requestDisallowInterceptTouchEvent(true);
                case MotionEvent.ACTION_MOVE:
                    float clamped = Math.max(topY, Math.min(botY, event.getY()));
                    float rawDb = 12f - ((clamped - topY) / trackH) * 24f;
                    float snapped = Math.round(rawDb * 2f) / 2f;
                    if (Math.abs(snapped - db) >= 0.4f) {
                        db = snapped;
                        invalidate();
                        onChange.onDbChanged(db);
                    }
                    return true;
                case MotionEvent.ACTION_UP:
                case MotionEvent.ACTION_CANCEL:
                    if (getParent() != null) getParent().requestDisallowInterceptTouchEvent(false);
                    return true;
            }
            return false;
        }
    }

    private static final class EightDRadarView extends View {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private double angleRad = 0.0;
        private boolean active = false;
        private boolean earToEar = false;

        EightDRadarView(Context context) {
            super(context);
        }

        void setAngle(double angleRad, boolean active, boolean earToEar) {
            this.angleRad = angleRad;
            this.active = active;
            this.earToEar = earToEar;
            invalidate();
        }

        @Override
        protected void onDraw(Canvas canvas) {
            float cx = getWidth() / 2f, cy = getHeight() / 2f;
            float r = Math.min(cx, cy) - 4f;
            float d = getResources().getDisplayMetrics().density;

            paint.setStyle(Paint.Style.FILL);
            paint.setColor(Color.parseColor("#18FFFFFF"));
            canvas.drawCircle(cx, cy, r, paint);

            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(1.2f * d);
            paint.setColor(Color.parseColor("#55FFFFFF"));
            canvas.drawCircle(cx, cy, r, paint);

            paint.setStyle(Paint.Style.FILL);
            paint.setColor(Color.parseColor("#44FFFFFF"));
            canvas.drawCircle(cx, cy, r * 0.25f, paint);

            float orbitR = r * 0.72f;
            float dotX = active ? cx + (float) Math.sin(angleRad) * orbitR : cx - orbitR;
            float dotY = (active && !earToEar) ? cy - (float) Math.cos(angleRad) * orbitR : cy;

            paint.setColor(active ? ACCENT_ORANGE : Color.parseColor("#71717A"));
            canvas.drawCircle(dotX, dotY, 4.5f * d, paint);
        }
    }
}
