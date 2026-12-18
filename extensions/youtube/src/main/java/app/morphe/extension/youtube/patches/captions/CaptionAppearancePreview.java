/*
 * Copyright 2026 Morphe.
 * Adapted from https://github.com/itolkien/morphe-universal-captions
 * https://github.com/MorpheApp/morphe-patches/pull/5788
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.patches.captions;

import static app.morphe.extension.shared.StringRef.str;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Shader;
import android.text.TextPaint;
import android.view.accessibility.AccessibilityNodeInfo;
import android.view.accessibility.CaptioningManager;
import android.widget.FrameLayout;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import app.morphe.extension.shared.ResourceType;
import app.morphe.extension.shared.ResourceUtils;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.youtube.patches.captions.CaptionViewportPolicy.Bounds;
import app.morphe.extension.youtube.patches.captions.CaptionViewportPolicy.VerticalBounds;
import app.morphe.extension.youtube.settings.Settings;

/** Sample uses the same paragraph views and placement limits as the player. */
public final class CaptionAppearancePreview extends FrameLayout {
    private static final int DEFAULT_SAFE_MARGIN_PERCENT = 15;
    private final DualCaptionOverlay captions;
    @Nullable private final CaptioningManager captioning;
    private final Paint backdrop = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint widthOutline = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final float density;
    private final boolean dark = Utils.isDarkModeEnabled();
    private final int windowPadding;
    private final int rowPadding;
    private final TextPaint paint = new TextPaint(Paint.ANTI_ALIAS_FLAG);
    private final String primaryText = str("morphe_caption_preview_primary");
    private final String companionText;
    private int size = 100;
    private int width = 100;
    private int position = Settings.CAPTION_POSITION.defaultValue;
    private boolean dual;
    private boolean automaticWidth;
    private CaptionAppearanceStyle appearance = CaptionAppearanceStyle.DEFAULT;
    private CaptionAppearanceStyle secondaryAppearance = CaptionAppearanceStyle.DEFAULT;
    private boolean primaryBelow;
    private int gap = -1;
    private boolean dirty = true;
    private boolean showWidthOutline;
    private int lastWidth = -1;
    @Nullable private Bounds videoBounds;
    private VerticalBounds safeBounds;

    public CaptionAppearancePreview(Context context, boolean androidStyle) {
        super(context);
        captioning = androidStyle ? context.getSystemService(CaptioningManager.class) : null;
        setWillNotDraw(false);
        setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_YES);
        // Keep the localized sample and show the same thought in a longer second language.
        final boolean english = "en".equals(getResources().getConfiguration().getLocales().get(0).getLanguage());
        companionText = str(english ? "morphe_caption_preview_spanish" : "morphe_caption_preview_english");
        density = getResources().getDisplayMetrics().density;
        widthOutline.setStyle(Paint.Style.STROKE);
        int windowPaddingId = ResourceUtils.getIdentifier(context, ResourceType.DIMEN, "subtitles_overlay_padding");
        windowPadding = windowPaddingId == 0 ? 0 : getResources().getDimensionPixelSize(windowPaddingId);
        int rowPaddingId = ResourceUtils.getIdentifier(context, ResourceType.DIMEN, "subtitle_window_padding");
        rowPadding = rowPaddingId == 0 ? 0 : (int) getResources().getDimension(rowPaddingId);
        captions = new DualCaptionOverlay(context);
        // This preview already describes the visible roles as one accessibility node.
        captions.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
        addView(captions, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT));
    }

    @Override protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        refresh();
    }

    @Override public void onWindowFocusChanged(boolean hasWindowFocus) {
        super.onWindowFocusChanged(hasWindowFocus);
        // Android settings can change while this editor stays open.
        if (hasWindowFocus && captioning != null) refresh();
    }

    private void refresh() {
        dirty = true;
        requestLayout();
        invalidate();
    }

    @Override public void onInitializeAccessibilityNodeInfo(@NonNull AccessibilityNodeInfo info) {
        super.onInitializeAccessibilityNodeInfo(info);
        String description = str("morphe_caption_primary_rendition", primaryText);
        if (dual) description += "\n" + (captions.companionHiddenForSpace()
                ? str("morphe_caption_companion_hidden_for_space")
                : str("morphe_caption_companion_rendition", companionText));
        info.setContentDescription(description);
    }

    public boolean companionHiddenForSpace() {
        return dual && captions.companionHiddenForSpace();
    }

    public void showWidthOutline(boolean show) {
        if (showWidthOutline == show) return;
        showWidthOutline = show;
        invalidate();
    }

    public void update(int size, int width, int position, boolean automaticWidth, boolean dual, CaptionAppearanceStyle appearance,
                       CaptionAppearanceStyle secondaryAppearance, boolean primaryBelow, int gap) {
        if (this.size == size && this.width == width && this.position == position && this.dual == dual
                && this.appearance.equals(appearance) && this.secondaryAppearance.equals(secondaryAppearance)
                && this.primaryBelow == primaryBelow && this.gap == gap && this.automaticWidth == automaticWidth) return;
        this.appearance = appearance;
        this.secondaryAppearance = secondaryAppearance;
        this.size = size;
        this.width = width;
        this.automaticWidth = automaticWidth;
        this.position = position;
        this.dual = dual;
        this.primaryBelow = primaryBelow;
        this.gap = gap;
        refresh();
    }

    @Override
    protected void onMeasure(int widthSpec, int heightSpec) {
        int totalWidth = MeasureSpec.getSize(widthSpec);
        final int frameHeight = resolveSize(Math.round(totalWidth * 9f / 16), heightSpec);
        // Model the centered cue and padded native row. The bilingual renderer
        // adds its own paragraph padding to the native text area.
        int nativeWidth = (totalWidth / 2) * 2;
        int padding = (windowPadding + rowPadding) * 2;
        Bounds video = CaptionViewportPolicy.fit(totalWidth, frameHeight, 16d / 9);
        int reference = video == null ? 0 : video.pixelWidth();
        int windowWidth = CaptionViewportPolicy.limitWindowWidth(nativeWidth, reference, padding, automaticWidth ? 100 : width);
        int panelWidth = Math.max(1, CaptionViewportPolicy.overlayWidth(windowWidth - padding,
                windowWidth - windowPadding * 2, CaptionTextRow.PADDING * 2));
        var metrics = getResources().getDisplayMetrics();
        final float textSize = captioning == null
                ? CaptionBaseStyle.fontPixels(metrics, totalWidth, frameHeight, size)
                : CaptionBaseStyle.androidFontPixels(metrics, captioning.getFontScale());
        if (dirty || panelWidth != lastWidth || textSize != paint.getTextSize()
                || frameHeight != getMeasuredHeight()) {
            dirty = false;
            lastWidth = panelWidth;
            // Preview the selected style even before the playback process restarts.
            var style = captioning == null ? null : captioning.getUserStyle();
            paint.setTextSize(textSize);
            paint.setTypeface(style == null ? CaptionBaseStyle.typeface() : style.getTypeface());
            captions.useBalancedPrimary(automaticWidth || dual || Settings.STABLE_CAPTION_BLOCKS.get());
            // Preview has no native caption window behind the rows.
            captions.setBackgroundColor(style == null
                    ? appearance.windowColor(CaptionBaseStyle.windowColor()) : style.windowColor);
            captions.bind(primaryText, dual ? companionText : "", paint, appearance, secondaryAppearance,
                    style == null ? Color.WHITE : style.foregroundColor,
                    style == null ? CaptionBaseStyle.backgroundColor() : style.backgroundColor, true, true);
            captions.arrange(dual && primaryBelow, gap, textSize);
            captions.forceLayout();
        }
        final int height = safeHeight(frameHeight) - windowPadding * 2;
        final int sampleWidth = automaticWidth && !dual ? captions.singlePreviewWidth(panelWidth, height)
                : captions.groupWidth(panelWidth, automaticWidth, true, reference);
        captions.measureLanes(sampleWidth, height);
        setMeasuredDimension(resolveSize(totalWidth, widthSpec), resolveSize(frameHeight, heightSpec));
    }

    private static int safeHeight(int height) {
        return height * (100 - DEFAULT_SAFE_MARGIN_PERCENT) / 100;
    }

    @Override
    protected void onLayout(boolean changed, int left, int top, int right, int bottom) {
        int frameWidth = right - left, frameHeight = bottom - top;
        // The player uses the viewport's live insets. The sample uses YouTube's defaults.
        final int nativeSize = safeHeight(frameHeight);
        int nativeTop = frameHeight * DEFAULT_SAFE_MARGIN_PERCENT / 100 / 2;
        safeBounds = CaptionViewportPolicy.verticalBounds(frameHeight, 0, 0, nativeTop, nativeSize);
        int textHeight = captions.getMeasuredHeight();
        final int groupHeight = textHeight + windowPadding * 2;
        int base = Math.max(nativeTop, nativeTop + nativeSize * 95 / 100 - groupHeight);
        int y = base + windowPadding + Math.round(CaptionViewportPolicy.positionOffset(position, base,
                base + groupHeight, safeBounds.top(), safeBounds.bottom()));
        int x = CaptionViewportPolicy.centeredWindowLeft(videoBounds,
                (frameWidth - captions.getMeasuredWidth()) / 2, captions.getMeasuredWidth());
        captions.layout(x, y, x + captions.getMeasuredWidth(), y + textHeight);
    }

    @Override
    protected void onSizeChanged(int width, int height, int oldWidth, int oldHeight) {
        super.onSizeChanged(width, height, oldWidth, oldHeight);
        videoBounds = CaptionViewportPolicy.fit(width, height, 16d / 9);
        if (videoBounds == null) return;
        float videoWidth = videoBounds.width(), videoHeight = videoBounds.height();
        backdrop.setShader(new LinearGradient(0, 0, videoWidth, videoHeight,
                dark ? 0xFF3B5361 : 0xFFC3D6DE, dark ? 0xFF202D37 : 0xFF678894, Shader.TileMode.CLAMP));
    }

    @Override
    protected void onDraw(@NonNull Canvas canvas) {
        super.onDraw(canvas);
        if (videoBounds != null) {
            canvas.drawColor(Color.BLACK);
            canvas.save();
            canvas.translate(videoBounds.left(), videoBounds.top());
            canvas.drawRect(0, 0, videoBounds.width(), videoBounds.height(), backdrop);
            canvas.restore();
        }
    }

    private float outlineWidth(float clearance) {
        if (!automaticWidth) return captions.getWidth() - 2 * CaptionTextRow.PADDING;

        // A centered paragraph can use only a fraction of its layout width.
        float widest = 0;
        for (int i = 0; i < captions.getChildCount(); i++) {
            if (!(captions.getChildAt(i) instanceof CaptionTextRow row)
                    || row.getVisibility() != VISIBLE || row.layout == null) continue;
            for (int line = 0; line < row.layout.getLineCount(); line++) {
                widest = Math.max(widest, row.layout.getLineMax(line));
            }
        }
        return widest + 2 * (CaptionTextRow.PADDING + clearance);
    }

    @Override
    protected void dispatchDraw(Canvas canvas) {
        super.dispatchDraw(canvas);
        if (!showWidthOutline || videoBounds == null) return;

        final float center = captions.getLeft() + captions.getWidth() / 2f;
        final float clearance = 4 * density;
        final float halfWidth = Math.max(.5f, outlineWidth(clearance) / 2f) * captions.getScaleX();
        float left = Math.max(videoBounds.left() + 2 * density, center - halfWidth);
        float right = Math.min(videoBounds.right() - 2 * density, center + halfWidth);
        final float top = Math.max(videoBounds.top() + 2 * density, captions.getTop() - clearance);
        float bottom = Math.min(videoBounds.bottom() - 2 * density,
                captions.getTop() + captions.getHeight() * captions.getScaleY() + clearance);
        if (right <= left || bottom <= top) return;

        // A thin dark underlay keeps the outline visible against the preview background.
        float radius = 6 * density;
        widthOutline.setStrokeWidth(3 * density);
        widthOutline.setColor(0x80000000);
        canvas.drawRoundRect(left, top, right, bottom, radius, radius, widthOutline);
        widthOutline.setStrokeWidth(density);
        widthOutline.setColor(0xD9FFFFFF);
        canvas.drawRoundRect(left, top, right, bottom, radius, radius, widthOutline);
    }
}
