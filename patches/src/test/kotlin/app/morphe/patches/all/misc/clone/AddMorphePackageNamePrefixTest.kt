package app.morphe.patches.all.misc.clone

import kotlin.test.Test
import kotlin.test.assertEquals

class AddMorphePackageNamePrefixTest {
    private val youtube = "com.google.android.youtube"
    private val music = "com.google.android.apps.youtube.music"

    @Test
    fun prefixIsAdded() {
        assertEquals("app.morphe.whatever.clone", addMorphePackageNamePrefix("whatever.clone", youtube))
        assertEquals("app.morphe.whatever.clone", addMorphePackageNamePrefix("whatever.clone", music))
        assertEquals("app.morphe.app.revanced.android.youtube", addMorphePackageNamePrefix("app.revanced.android.youtube", youtube))
    }

    @Test
    fun prefixMustEndWithDot() {
        assertEquals("app.morphe.app.morphed.clone", addMorphePackageNamePrefix("app.morphed.clone", youtube))
        assertEquals("app.morphe.app.morphe", addMorphePackageNamePrefix("app.morphe", youtube))
    }

    @Test
    fun prefixIsNotAddedTwice() {
        assertEquals("app.morphe.android.youtube", addMorphePackageNamePrefix("app.morphe.android.youtube", youtube))
        val prefixed = addMorphePackageNamePrefix("whatever.clone", youtube)
        assertEquals(prefixed, addMorphePackageNamePrefix(prefixed, youtube))
    }

    @Test
    fun rootInstallIsUnchanged() {
        assertEquals(youtube, addMorphePackageNamePrefix(youtube, youtube))
        assertEquals(music, addMorphePackageNamePrefix(music, music))
    }

    @Test
    fun otherAppsAreUnchanged() {
        assertEquals("whatever.clone", addMorphePackageNamePrefix("whatever.clone", "com.reddit.frontpage"))
    }
}
