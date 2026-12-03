/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/5776
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.patches;

import android.graphics.ComposeShader;
import android.graphics.PorterDuff;
import android.graphics.Shader;

@SuppressWarnings("unused")
public final class FixImageGradientEdgesPatch {

    /**
     * Injection point.
     * Litho draws an image with a gradient over it, such as the blurred avatar background at the bottom of
     * the feed cards, as two drawings with the shape of the image, each with its own anti-aliased edge.
     * At the rounded corners, the image shows through the partly transparent edge of the gradient as a light arc.
     * The gradient is drawn over the image in one shader, so the shape is drawn once.
     *
     * @param image    Shader of the image.
     * @param gradient Gradient over the image.
     * @return The shader that draws the image and the gradient over it.
     */
    public static Shader getImageShader(Shader image, Shader gradient) {
        return new ComposeShader(image, gradient, PorterDuff.Mode.SRC_OVER);
    }
}
