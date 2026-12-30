package com.prakhar.calmlauncher

import org.junit.Assert.assertEquals
import org.junit.Test

class KeyRenameTest {
    private val old = "com.food/.SplashActivity#0"
    private val new = "com.food/.FestiveIcon#0"

    @Test fun anAppThatChangedItsLauncherActivityIsARenameNotANewApp() {
        val saved = setOf(old, "com.mail/.Main#0")
        val present = setOf(new, "com.mail/.Main#0")
        assertEquals(mapOf(old to new), KeyRename.plan(saved, present))
    }

    @Test fun aRealUninstallAndAnUnrelatedInstallAreNotARename() {
        assertEquals(emptyMap<String, String>(), KeyRename.plan(setOf(old), setOf("com.other/.Main#0")))
    }

    @Test fun anAppMissingForAMomentDuringAnUpdateIsNotARename() {
        assertEquals(emptyMap<String, String>(), KeyRename.plan(setOf(old), emptySet()))
    }

    @Test fun theSameAppInTheWorkProfileIsKeptApart() {
        val plan = KeyRename.plan(setOf(old, "com.food/.SplashActivity#10"), setOf(new, "com.food/.SplashActivity#10"))
        assertEquals(mapOf(old to new), plan)
    }

    @Test fun severalLauncherActivitiesChangingAtOnceAreLeftAlone() {
        val saved = setOf("com.x/.A#0", "com.x/.B#0")
        val present = setOf("com.x/.C#0", "com.x/.D#0")
        assertEquals(emptyMap<String, String>(), KeyRename.plan(saved, present))
    }

    @Test fun savedSettingsFollowTheRenameInEveryFormat() {
        val m = mapOf(old to new)
        assertEquals("$new\ncom.mail/.Main#0", KeyRename.inText("$old\ncom.mail/.Main#0", m))
        assertEquals("app:$new", KeyRename.inText("app:$old", m))
        assertEquals("""[{"k":"$new","x":1}]""", KeyRename.inText("""[{"k":"$old","x":1}]""", m))
        assertEquals("""{"$new":"Food"}""", KeyRename.inText("""{"$old":"Food"}""", m))
        assertEquals(setOf(new), KeyRename.inSet(setOf(old), m))
    }

    @Test fun aKeyIsNeverMatchedInsideALongerKey() {
        val m = mapOf("com.a/.Main#1" to "com.a/.Other#1")
        assertEquals("com.a/.Main#10", KeyRename.inText("com.a/.Main#10", m))
        assertEquals("xcom.a/.Main#1", KeyRename.inText("xcom.a/.Main#1", m))
    }
}
