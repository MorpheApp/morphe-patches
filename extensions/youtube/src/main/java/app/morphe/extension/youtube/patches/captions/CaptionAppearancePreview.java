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
import android.util.TypedValue;
import android.view.accessibility.CaptioningManager;
import android.widget.FrameLayout;
import android.widget.LinearLayout;

import androidx.annotation.NonNull;

import app.morphe.extension.shared.ResourceType;
import app.morphe.extension.shared.ResourceUtils;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.ui.Dim;
import app.morphe.extension.youtube.patches.captions.CaptionViewportPolicy.Bounds;
import app.morphe.extension.youtube.patches.captions.CaptionViewportPolicy.VerticalBounds;
import app.morphe.extension.youtube.settings.Settings;

/** Sample uses the same paragraph views and placement limits as the player. */
public final class CaptionAppearancePreview extends FrameLayout {
    private static final int DEFAULT_SAFE_MARGIN_PERCENT = 15;
    private final LinearLayout captions;
    private final DualCaptionOverlay.Part primary;
    private final DualCaptionOverlay.Part secondary;
    private final CaptioningManager.CaptionStyle style;
    private final Paint backdrop = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint widthOutline = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final float density;
    private final boolean dark = Utils.isDarkModeEnabled();
    private final float fontScale;
    private final int windowPadding;
    private final int rowPadding;
    private final TextPaint paint = new TextPaint(Paint.ANTI_ALIAS_FLAG);
    private final String first = str("morphe_caption_preview_primary");
    private final String second = str("morphe_caption_preview_secondary");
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
    private Bounds videoBounds;
    private VerticalBounds safeBounds;

    public CaptionAppearancePreview(Context context) {
        super(context);
        setWillNotDraw(false);
        density = getResources().getDisplayMetrics().density;
        widthOutline.setStyle(Paint.Style.STROKE);
        CaptioningManager manager = (CaptioningManager) context.getSystemService(Context.CAPTIONING_SERVICE);
        style = manager.getUserStyle();
        fontScale = manager.getFontScale();
        int windowPaddingId = ResourceUtils.getIdentifier(context, ResourceType.DIMEN, "subtitles_overlay_padding");
        windowPadding = windowPaddingId == 0 ? 0 : getResources().getDimensionPixelSize(windowPaddingId);
        int rowPaddingId = ResourceUtils.getIdentifier(context, ResourceType.DIMEN, "subtitle_window_padding");
        rowPadding = rowPaddingId == 0 ? 0 : (int) getResources().getDimension(rowPaddingId);
        captions = new LinearLayout(context);
        captions.setOrientation(LinearLayout.VERTICAL);
        captions.setBackgroundColor(style.hasWindowColor() ? style.windowColor : Color.TRANSPARENT);
        primary = new DualCaptionOverlay.Part(context, true);
        secondary = new DualCaptionOverlay.Part(context, false);
        captions.addView(primary, new LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT));
        captions.addView(secondary, new LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT));
        addView(captions, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT));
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
        dirty = true;
        requestLayout();
        invalidate();
    }

    @Override
    protected void onMeasure(int widthSpec, int heightSpec) {
        int totalWidth = MeasureSpec.getSize(widthSpec);
        int frameHeight = Math.round(totalWidth * 9f / 16);
        // Model the centered cue and padded native row. The bilingual renderer
        // adds its own paragraph padding to the native text area.
        int nativeWidth = (totalWidth / 2) * 2;
        int padding = (windowPadding + rowPadding) * 2;
        Bounds video = CaptionViewportPolicy.fit(totalWidth, frameHeight, 16d / 9);
        int reference = video == null ? 0 : video.pixelWidth();
        int windowWidth = CaptionViewportPolicy.limitWindowWidth(nativeWidth, reference, padding, automaticWidth ? 100 : width);
        int panelWidth = Math.max(1, CaptionViewportPolicy.overlayWidth(windowWidth - padding,
                windowWidth - windowPadding * 2, DualCaptionOverlay.PART_PADDING * 2));
        float minimumTextSize = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, 13,
                getResources().getDisplayMetrics());
        float nativeTextSize = Math.max(minimumTextSize, Math.min(totalWidth, frameHeight) / 16f) * fontScale;
        float textSize = CaptionViewportPolicy.scaleFontSize(nativeTextSize, size);
        if (dirty || panelWidth != lastWidth || textSize != paint.getTextSize()) {
            dirty = false;
            lastWidth = panelWidth;
            paint.setTextSize(textSize);
            paint.setTypeface(style.getTypeface());
            Context context = getContext();
            CaptionAppearanceStyle resolved = appearance.accessible(context);
            int background = resolved.overlayLineColor(context,
                    style.hasBackgroundColor() ? style.backgroundColor : Color.BLACK);
            captions.setBackgroundColor(resolved.overlayWindowColor(context,
                    style.hasWindowColor() ? style.windowColor : Color.TRANSPARENT));
            primary.useBalancedWrapping(automaticWidth || dual || Settings.STABLE_CAPTION_BLOCKS.get());
            primary.configure(first, paint, style, resolved, background, true, false);
            CaptionAppearanceStyle secondStyle = secondaryAppearance.accessible(context);
            secondary.configure(second, paint, style, secondStyle, secondStyle.overlayLineColor(context,
                    style.hasBackgroundColor() ? style.backgroundColor : Color.BLACK), true, false);
            secondary.setVisibility(dual ? VISIBLE : GONE);
            int autoGap = Math.max(Dim.dp4, Math.round(textSize * DualCaptionOverlay.LANGUAGE_MARGIN_TEXT_SIZE));
            DualCaptionOverlay.arrange(captions, primary, secondary, dual && primaryBelow, dual
                    ? BilingualCaptionAppearance.gapPixels(gap, getResources().getDisplayMetrics().density, autoGap)
                    : 0);
            // A size-only change keeps the same parent measure specs. Invalidate its cache as well.
            captions.forceLayout();
            primary.invalidate();
            secondary.invalidate();
        }
        int sampleWidth = DualCaptionOverlay.automaticGroupWidth(primary, secondary, panelWidth, automaticWidth, true);
        captions.measure(MeasureSpec.makeMeasureSpec(sampleWidth, MeasureSpec.EXACTLY),
                MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED));
        setMeasuredDimension(resolveSize(totalWidth, widthSpec), resolveSize(frameHeight, heightSpec));
    }

    @Override
    protected void onLayout(boolean changed, int left, int top, int right, int bottom) {
        int frameWidth = right - left, frameHeight = bottom - top;
        // The player uses the viewport's live insets. The sample uses YouTube's defaults.
        int nativeSize = frameHeight * (100 - DEFAULT_SAFE_MARGIN_PERCENT) / 100;
        int nativeTop = frameHeight * DEFAULT_SAFE_MARGIN_PERCENT / 100 / 2;
        safeBounds = CaptionViewportPolicy.verticalBounds(frameHeight, 0, 0, nativeTop, nativeSize);
        int textHeight = captions.getMeasuredHeight();
        int available = Math.max(1, nativeSize - windowPadding * 2);
        float scale = Math.min(1f, available / (float) Math.max(1, textHeight));
        captions.setPivotX(captions.getMeasuredWidth() / 2f);
        captions.setPivotY(0);
        captions.setScaleX(scale);
        captions.setScaleY(scale);
        int groupHeight = Math.round(textHeight * scale) + windowPadding * 2;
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

    @Override
    protected void dispatchDraw(Canvas canvas) {
        super.dispatchDraw(canvas);
        if (!showWidthOutline || videoBounds == null) return;

        // Use the actual paragraph line width, including any scaling to fit the preview.
        float scale = captions.getScaleX();
        float center = captions.getLeft() + captions.getWidth() / 2f;
        float halfWidth = Math.max(.5f, captions.getWidth() / 2f - DualCaptionOverlay.PART_PADDING) * scale;
        float left = Math.max(videoBounds.left() + 2 * density, center - halfWidth);
        float right = Math.min(videoBounds.right() - 2 * density, center + halfWidth);
        float top = Math.max(videoBounds.top() + 2 * density, captions.getTop() - 4 * density);
        float bottom = Math.min(videoBounds.bottom() - 2 * density,
                captions.getTop() + captions.getHeight() * captions.getScaleY() + 4 * density);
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
