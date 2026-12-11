package app.morphe.extension.music.patches;

import static app.morphe.extension.shared.innertube.IconOuterClass.YTIconType.OFFLINE_DOWNLOAD_COMPLETE_FILL_VALUE;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertSame;

import app.morphe.extension.shared.innertube.Menu.MenuIcon;
import app.morphe.extension.shared.innertube.Menu.MenuItem;
import app.morphe.extension.shared.innertube.Menu.MenuNavigationItemRenderer;

import com.google.protobuf.ByteString;

import org.junit.Test;

import java.util.List;

public class PlaybackSpeedMenuPlacementTest {
    private static final MenuItem SPEED = MenuItem.newBuilder()
            .setMenuNavigationItemRenderer(MenuNavigationItemRenderer.newBuilder().setMorphePlaybackSpeed(true))
            .build();

    @Test
    public void insertsAfterNativeDownloadedRowAndDeduplicates() {
        Object beginning = new Object();
        Object end = new Object();
        MenuItem downloaded = MenuItem.newBuilder().setMenuNavigationItemRenderer(
                MenuNavigationItemRenderer.newBuilder().setIcon(
                        MenuIcon.newBuilder().setIconType(OFFLINE_DOWNLOAD_COMPLETE_FILL_VALUE))).build();
        var expected = List.of(beginning, downloaded, SPEED, end);
        assertEquals(expected, PlaybackSpeedMenuPatch.placeSpeedItem(List.of(beginning, downloaded, end), SPEED));
        assertEquals(expected, PlaybackSpeedMenuPatch.placeSpeedItem(List.of(SPEED, beginning, downloaded, end, SPEED), null));
        assertSame(expected, PlaybackSpeedMenuPatch.placeSpeedItem(expected, null));
    }

    @Test
    public void insertsAfterElementsDownloadAndKeepsMenusWithoutADownloadAnchorUntouched() {
        MenuItem download = MenuItem.newBuilder()
                .setLithoMenuItemRenderer(ByteString.copyFromUtf8("yt_outline_download"))
                .build();
        Object end = new Object();
        assertEquals(List.of(download, SPEED, end), PlaybackSpeedMenuPatch.placeSpeedItem(List.of(download, end), SPEED));
        var unchanged = List.of(end);
        assertSame(unchanged, PlaybackSpeedMenuPatch.placeSpeedItem(unchanged, SPEED));
        assertEquals(unchanged, PlaybackSpeedMenuPatch.placeSpeedItem(List.of(end, SPEED), null));
    }
}
