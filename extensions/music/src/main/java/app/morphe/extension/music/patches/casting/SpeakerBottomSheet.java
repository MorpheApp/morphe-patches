/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/4891
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches.casting;

import static app.morphe.extension.shared.StringRef.str;

import android.app.Activity;
import android.content.Context;
import android.content.pm.PackageManager;
import android.graphics.drawable.Drawable;
import android.os.Build;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.SeekBar;
import android.widget.TextView;

import androidx.annotation.Nullable;

import java.util.ArrayList;
import java.util.List;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.ResourceUtils;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.cast.CastDeviceFinder;
import app.morphe.extension.shared.theme.ThemeUtils;
import app.morphe.extension.shared.ui.CustomDialog;
import app.morphe.extension.shared.ui.Dim;
import app.morphe.extension.shared.ui.SheetBottomDialog;

/**
 * Bottom sheet that lists the speakers, and controls the connected one.
 */
final class SpeakerBottomSheet {

    private static final int MAX_LIST_HEIGHT_PERCENT = 40;
    private static final int MAX_VOLUME = 100;

    private static final String ICON_SPEAKER = "yt_outline_speaker_vd_theme_24";
    private static final String ICON_VOLUME = "yt_outline_volume_on_vd_theme_24";
    private static final String ICON_CAST = "yt_outline_chromecast_vd_theme_24";
    private static final String ICON_CHEVRON = "yt_outline_chevron_right_vd_theme_24";

    /**
     * Android 17, where apps that target it need a permission to reach devices on the local network.
     */
    private static final int ANDROID_17 = 37;
    private static final String ACCESS_LOCAL_NETWORK = "android.permission.ACCESS_LOCAL_NETWORK";
    private static final int LOCAL_NETWORK_REQUEST_CODE = 0x534F;

    private final Context context;
    private final SheetBottomDialog.SlideDialog dialog;
    private final TextView statusView;
    private final LinearLayout deviceList;
    @Nullable
    private SeekBar volumeSeekBar;
    @Nullable
    private TextView volumeLabel;
    private boolean awaitingPermission;
    @Nullable
    private CastDeviceFinder castDeviceFinder;

    static void show(View castButton) {
        new SpeakerBottomSheet(castButton).open();
    }

    private SpeakerBottomSheet(View castButton) {
        context = castButton.getContext();

        LinearLayout sheet = SheetBottomDialog.createMainLayout(context, str("morphe_music_casting_sheet_title"));
        dialog = SheetBottomDialog.createSlideDialog(context, sheet);
        dialog.setOnDismissListener(d -> {
            SonosDiscovery.setListener(null);
            SonosDiscovery.stopSearch();
            if (castDeviceFinder != null) {
                castDeviceFinder.stop();
                castDeviceFinder = null;
            }
            SpeakerManager.setVolumeListener(null);
        });

        statusView = CustomDialog.createSecondaryText(context, "", 14);
        statusView.setGravity(Gravity.CENTER_HORIZONTAL);
        sheet.addView(statusView, withMargins(0, Dim.dp12));

        Speaker activeDevice = SpeakerManager.getActiveDevice();
        if (activeDevice != null) {
            sheet.addView(activeDeviceCard(activeDevice));
        }

        sheet.addView(CustomDialog.createSectionTitle(context,
                str("morphe_music_casting_speakers_header")));

        deviceList = new LinearLayout(context);
        deviceList.setOrientation(LinearLayout.VERTICAL);
        SheetBottomDialog.addScrollableContent(sheet, deviceList, MAX_LIST_HEIGHT_PERCENT);

        View googleCastRow = row(ICON_CAST, str("morphe_music_casting_google_cast"),
                str("morphe_music_casting_google_cast_summary"), chevron());
        googleCastRow.setOnClickListener(v -> {
            dialog.dismiss();
            SpeakerManager.disconnect();
            castButton.post(() -> CastingPatch.openCastDialog(castButton));
        });
        sheet.addView(googleCastRow, withMargins(Dim.dp8, 0));
    }

    private void open() {
        showDevices();
        SonosDiscovery.setListener(devices -> Utils.runOnMainThread(this::showDevices));
        SpeakerManager.setVolumeListener(this::showVolume);

        awaitingPermission = requestLocalNetworkPermission();
        if (awaitingPermission) {
            final Window window = dialog.getWindow();
            if (window != null) {
                // Search again once the permission dialog closes.
                window.getDecorView().getViewTreeObserver().addOnWindowFocusChangeListener(
                        hasFocus -> {
                            if (hasFocus && awaitingPermission) {
                                awaitingPermission = false;
                                SonosDiscovery.startSearch();
                                startCastDeviceSearch();
                            }
                        });
            }
        }

        SonosDiscovery.startSearch();
        startCastDeviceSearch();
        dialog.show();
    }

    /**
     * @return If the permission was requested.
     */
    private boolean requestLocalNetworkPermission() {
        if (Build.VERSION.SDK_INT < ANDROID_17
                || context.getApplicationInfo().targetSdkVersion < ANDROID_17
                || context.checkSelfPermission(ACCESS_LOCAL_NETWORK) == PackageManager.PERMISSION_GRANTED) {
            return false;
        }

        Activity activity = Utils.getActivity();
        if (activity == null) {
            Logger.printException(() -> "No activity to request the local network permission");
            return false;
        }
        activity.requestPermissions(new String[]{ACCESS_LOCAL_NETWORK}, LOCAL_NETWORK_REQUEST_CODE);
        return true;
    }

    /**
     * Cast devices play the stream without ads, as the Default Media Receiver plays only the audio of the phone.
     */
    private void startCastDeviceSearch() {
        if (castDeviceFinder != null) {
            castDeviceFinder.stop();
        }
        castDeviceFinder = new CastDeviceFinder(context, true, device -> {
            CastSpeaker.onFound(device);
            showDevices();
        });
        castDeviceFinder.start();
    }

    private void showDevices() {
        List<Speaker> devices = new ArrayList<>(SonosDiscovery.getDevices());
        devices.addAll(CastSpeaker.getFound());
        Speaker activeDevice = SpeakerManager.getActiveDevice();
        if (activeDevice != null) {
            statusView.setText(str("morphe_music_casting_to", activeDevice.name()));
        } else {
            statusView.setText(str(devices.isEmpty()
                    ? "morphe_music_casting_searching"
                    : "morphe_music_casting_choose_speaker"));
        }

        deviceList.removeAllViews();
        for (Speaker device : devices) {
            final boolean isActive = activeDevice != null && activeDevice.id().equals(device.id());
            String subtitle = device.description();
            View trailing = isActive
                    ? CustomDialog.createText(context, str("morphe_music_casting_active"), 14)
                    : chevron();
            View row = row(iconName(device), device.name(), subtitle, trailing);
            if (!isActive) {
                row.setOnClickListener(v -> {
                    dialog.dismiss();
                    SpeakerManager.connect(device);
                });
            }
            deviceList.addView(row, withMargins(0, Dim.dp8));
        }
    }

    private View activeDeviceCard(Speaker device) {
        LinearLayout card = new LinearLayout(context);
        card.setOrientation(LinearLayout.VERTICAL);
        CustomDialog.styleCard(card);

        Button disconnect = CustomDialog.createButton(context, str("morphe_music_casting_disconnect"), () -> {
            dialog.dismiss();
            SpeakerManager.disconnect();
        });

        card.addView(rowContent(iconName(device), device.name(),
                str("morphe_music_casting_connected"), disconnect));

        LinearLayout volumeRow = new LinearLayout(context);
        volumeRow.setGravity(Gravity.CENTER_VERTICAL);
        volumeRow.addView(icon(ICON_VOLUME, ThemeUtils.getDialogSecondaryTextColor()),
                new LinearLayout.LayoutParams(Dim.dp20, Dim.dp20));

        final int volume = Math.max(0, SpeakerManager.getSpeakerVolume());
        SeekBar seekBar = SheetBottomDialog.createSlider(context);
        seekBar.setMax(MAX_VOLUME);
        seekBar.setProgress(volume);
        volumeRow.addView(seekBar);

        TextView label = CustomDialog.createText(context, volumeText(volume), 14);
        label.setMinWidth(Dim.dp36);
        label.setGravity(Gravity.END);
        volumeRow.addView(label);

        seekBar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(SeekBar bar, int progress, boolean fromUser) {
                if (fromUser) {
                    label.setText(volumeText(progress));
                    SpeakerManager.setSpeakerVolume(progress);
                }
            }

            @Override
            public void onStartTrackingTouch(SeekBar bar) {
            }

            @Override
            public void onStopTrackingTouch(SeekBar bar) {
            }
        });
        volumeSeekBar = seekBar;
        volumeLabel = label;
        card.addView(volumeRow, withMargins(Dim.dp10, 0));
        return card;
    }

    private void showVolume(int volume) {
        if (volumeSeekBar != null && volumeLabel != null) {
            volumeSeekBar.setProgress(volume);
            volumeLabel.setText(volumeText(volume));
        }
    }

    private static String volumeText(int volume) {
        return volume + "%";
    }

    private static String iconName(Speaker device) {
        return device instanceof CastSpeaker ? ICON_CAST : ICON_SPEAKER;
    }

    private View row(String iconName, String title, String subtitle, View trailing) {
        LinearLayout row = rowContent(iconName, title, subtitle, trailing);
        CustomDialog.styleCard(row);
        return row;
    }

    private LinearLayout rowContent(String iconName, String title, String subtitle, View trailing) {
        LinearLayout row = new LinearLayout(context);
        row.setGravity(Gravity.CENTER_VERTICAL);

        FrameLayout iconCircle = new FrameLayout(context);
        iconCircle.setBackground(CustomDialog.createCircleBackground(ThemeUtils.getDialogFaintColor()));
        iconCircle.addView(icon(iconName, ThemeUtils.getDialogTextColor()),
                new FrameLayout.LayoutParams(Dim.dp20, Dim.dp20, Gravity.CENTER));
        row.addView(iconCircle, new LinearLayout.LayoutParams(Dim.dp36, Dim.dp36));

        LinearLayout texts = new LinearLayout(context);
        texts.setOrientation(LinearLayout.VERTICAL);
        texts.addView(CustomDialog.toSingleLine(CustomDialog.createText(context, title, 16)));
        texts.addView(CustomDialog.toSingleLine(CustomDialog.createSecondaryText(context, subtitle, 12)));
        LinearLayout.LayoutParams textsParams = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1);
        textsParams.setMarginStart(Dim.dp12);
        textsParams.setMarginEnd(Dim.dp8);
        row.addView(texts, textsParams);

        row.addView(trailing);
        return row;
    }

    private View chevron() {
        View chevron = icon(ICON_CHEVRON, ThemeUtils.getDialogSecondaryTextColor());
        chevron.setLayoutParams(new LinearLayout.LayoutParams(Dim.dp20, Dim.dp20));
        return chevron;
    }

    private ImageView icon(String drawableName, int color) {
        Drawable drawable = ResourceUtils.getDrawableOrThrow(drawableName).mutate();
        drawable.setTint(color);
        ImageView view = new ImageView(context);
        view.setImageDrawable(drawable);
        return view;
    }

    private static LinearLayout.LayoutParams matchWidth() {
        return new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
    }

    private static LinearLayout.LayoutParams withMargins(int top, int bottom) {
        LinearLayout.LayoutParams params = matchWidth();
        params.topMargin = top;
        params.bottomMargin = bottom;
        return params;
    }
}
