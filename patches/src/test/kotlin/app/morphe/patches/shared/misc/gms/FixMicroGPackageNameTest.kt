package app.morphe.patches.shared.misc.gms

import kotlin.test.Test
import kotlin.test.assertEquals

class FixMicroGPackageNameTest {
    private val youtube = "com.google.android.youtube"
    private val music = "com.google.android.apps.youtube.music"

    @Test
    fun prefixIsAdded() {
        assertEquals("app.morphe.whatever.clone", fixMicroGPackageName("whatever.clone", youtube))
        assertEquals("app.morphe.whatever.clone", fixMicroGPackageName("whatever.clone", music))
        assertEquals("app.morphe.app.revanced.android.youtube", fixMicroGPackageName("app.revanced.android.youtube", youtube))
    }

    @Test
    fun prefixMustEndWithDot() {
        assertEquals("app.morphe.app.morphed.clone", fixMicroGPackageName("app.morphed.clone", youtube))
        assertEquals("app.morphe.app.morphe", fixMicroGPackageName("app.morphe", youtube))
    }

    @Test
    fun prefixIsNotAddedTwice() {
        assertEquals("app.morphe.android.youtube", fixMicroGPackageName("app.morphe.android.youtube", youtube))
        val prefixed = fixMicroGPackageName("whatever.clone", youtube)
        assertEquals(prefixed, fixMicroGPackageName(prefixed, youtube))
    }

    @Test
    fun originalPackageNameIsUnchanged() {
        assertEquals(youtube, fixMicroGPackageName(youtube, youtube))
        assertEquals(music, fixMicroGPackageName(music, music))
    }

    @Test
    fun packageNamesOfRomFeaturesAreUnchanged() {
        listOf("com.spotify.music", "com.netflix.mediaclient").forEach { packageName ->
            assertEquals(packageName, fixMicroGPackageName(packageName, youtube))
            assertEquals(packageName, fixMicroGPackageName(packageName, music))
        }
        assertEquals("app.morphe.com.spotify.music.clone", fixMicroGPackageName("com.spotify.music.clone", music))
    }

    @Test
    fun prefixIsAddedToTheOriginalPackageNameOfAnotherApp() {
        assertEquals("app.morphe.$music", fixMicroGPackageName(music, youtube))
        assertEquals("app.morphe.$youtube", fixMicroGPackageName(youtube, music))
    }
}
