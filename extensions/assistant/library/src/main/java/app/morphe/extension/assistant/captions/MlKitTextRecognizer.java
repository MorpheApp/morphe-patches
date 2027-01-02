/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/6988
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.assistant.captions;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Rect;

import com.google.mlkit.common.MlKitException;
import com.google.mlkit.vision.common.InputImage;
import com.google.mlkit.vision.text.Text;
import com.google.mlkit.vision.text.TextRecognition;
import com.google.mlkit.vision.text.TextRecognizer;
import com.google.mlkit.vision.text.latin.TextRecognizerOptions;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.Executor;
import java.util.concurrent.atomic.AtomicBoolean;

import app.morphe.extension.assistant.MlKitInit;
import app.morphe.extension.shared.Logger;

final class MlKitTextRecognizer implements CaptionTextRecognizer {

    private TextRecognizer recognizer;

    @Override
    public void process(Context context, Bitmap bitmap, Executor executor, Callback callback) {
        AtomicBoolean delivered = new AtomicBoolean(false);
        try {
            TextRecognizer client = ensureRecognizer(context);
            final int frameW = bitmap.getWidth();
            final int frameH = bitmap.getHeight();
            InputImage image = InputImage.fromBitmap(bitmap, 0);
            client.process(image)
                    .addOnSuccessListener(executor, result -> {
                        if (delivered.compareAndSet(false, true)) {
                            callback.onResult(extractLines(result, frameW, frameH));
                        }
                    })
                    .addOnFailureListener(executor, error -> {
                        if (delivered.compareAndSet(false, true)) {
                            callback.onFailure(classifyFailure(error));
                        }
                    });
        } catch (Throwable t) {
            Logger.printDebug(() -> "CaptionTextRecognizer process failed: " + t);
            if (delivered.compareAndSet(false, true)) {
                callback.onFailure(classifyFailure(t));
            }
        }
    }

    @Override
    public void close() {
        TextRecognizer client = recognizer;
        recognizer = null;
        if (client != null) {
            try {
                client.close();
            } catch (Throwable t) {
                Logger.printDebug(() -> "CaptionTextRecognizer close failed: " + t);
            }
        }
    }

    private TextRecognizer ensureRecognizer(Context context) {
        if (recognizer == null) {
            MlKitInit.ensure(context);
            recognizer = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS);
        }
        return recognizer;
    }

    private static List<TextLine> extractLines(Text result, int frameW, int frameH) {
        List<TextLine> lines = new ArrayList<>();
        if (result != null && frameW > 0 && frameH > 0) {
            List<Text.TextBlock> blocks = result.getTextBlocks();
            for (int b = 0; b < blocks.size(); b++) {
                List<Text.Line> textLines = blocks.get(b).getLines();
                for (int l = 0; l < textLines.size(); l++) {
                    Text.Line line = textLines.get(l);
                    Rect box = line.getBoundingBox();
                    if (box == null) {
                        continue;
                    }
                    lines.add(new TextLine(
                            line.getText(),
                            box.exactCenterX() / frameW,
                            box.exactCenterY() / frameH,
                            box.height() / (float) frameH));
                }
            }
        }
        return lines;
    }

    private static Failure classifyFailure(Throwable error) {
        if (error instanceof MlKitException mlKitError
                && mlKitError.getErrorCode() == MlKitException.UNAVAILABLE) {
            return Failure.MODEL_UNAVAILABLE;
        }
        if (isMissingPlayServices(error)) {
            return Failure.NO_PLAY_SERVICES;
        }
        return Failure.OTHER;
    }

    private static boolean isMissingPlayServices(Throwable error) {
        if (error instanceof NoClassDefFoundError
                || error instanceof ClassNotFoundException
                || error instanceof UnsupportedOperationException) {
            return true;
        }
        String msg = error != null ? error.getMessage() : null;
        if (msg == null) {
            return false;
        }
        String lower = msg.toLowerCase(Locale.ROOT);
        return lower.contains("play services")
                || lower.contains("service_missing")
                || lower.contains("service_disabled")
                || lower.contains("service_invalid");
    }
}
