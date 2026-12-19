package app.morphe.extension.youtube.patches.captions;

import org.junit.Test;

import app.morphe.extension.youtube.innertube.NextResponseOuterClass.*;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.assertThrows;

public class CaptionSheetTest {
    private static NewElement element(ViewModel model) {
        return NewElement.newBuilder().setType(Type.newBuilder().setComponentType(ComponentType.newBuilder()
                .setModel(Model.newBuilder().setYoutubeModel(YoutubeModel.newBuilder().setViewModel(model)))))
                .build();
    }

    private static byte[] row(NewElement element) {
        return ElementRenderer.newBuilder().setNewElement(element).build().toByteArray();
    }

    @Test public void qualifiesOnlyTheCaptionBodyOfTheBoundRenderer() throws Exception {
        var caption = element(ViewModel.newBuilder().setCaptionsSheetContentViewModel(
                CaptionsSheetContentViewModel.getDefaultInstance()).build());
        var quality = element(ViewModel.newBuilder().setQuickQualitySheetContentViewModel(
                QuickQualitySheetContentViewModel.getDefaultInstance()).build());
        assertTrue(CaptionMenu.isCaptionSheet(row(caption)));
        assertFalse(CaptionMenu.isCaptionSheet(row(quality)));
        assertFalse(CaptionMenu.isCaptionSheet(row(quality.toBuilder().addChildElements(caption).build())));
        assertFalse(CaptionMenu.isCaptionSheet(caption.toByteArray()));
    }

    @Test public void brokenRendererIsReportedToTheInjectionPoint() {
        assertThrows(com.google.protobuf.InvalidProtocolBufferException.class,
                () -> CaptionMenu.isCaptionSheet(new byte[]{(byte) 0x80}));
    }

    @Test public void pausedReadingOmitsHiddenOrReplacedLanes() {
        var bound = new UploadedCaptionPair.Frame("a", "b", 10, 14);
        var swapped = new UploadedCaptionPair.Frame("b", "a", 10, 14);
        var changed = new UploadedCaptionPair.Frame("a", "b", 12, 14);
        assertNull(DualCaptionOverlay.Reading.visible(bound, bound, false, false));
        assertNull(DualCaptionOverlay.Reading.visible(bound, swapped, true, true));
        assertEquals("", DualCaptionOverlay.Reading.visible(bound, bound, true, false).secondary());
        assertEquals("", DualCaptionOverlay.Reading.visible(bound, changed, true, true).primary());
        assertEquals("b", DualCaptionOverlay.Reading.visible(bound, changed, true, true).secondary());
    }
}
