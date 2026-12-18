package de.oejendorferdamm.dammlauncher

import de.oejendorferdamm.dammlauncher.ui.GluecksradAnsicht
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class GluecksradTest {
    @Test fun gewinnerStehtUnterDemZeiger() {
        for (n in listOf(2, 3, 7, 12, 25)) for (g in 0 until n) for (start in listOf(0f, 123.4f, 1000f)) for (v in listOf(-1f, 0f, 1f)) {
            val ziel = GluecksradAnsicht.zielWinkel(start, g, n, 5, v)
            assertEquals("n=$n g=$g", g, GluecksradAnsicht.feldBei(ziel, n))
            assertTrue(ziel >= start + 5 * 360f)
        }
    }

    @Test fun namenAufteilen() {
        assertEquals(listOf("Ali", "Mia", "Ben"), GluecksradAnsicht.Einstellung.aufteilen("Ali\n Mia, Ben;\n\nAli"))
    }

    @Test fun nieUndImmer() {
        val n = listOf("Ali", "Mia", "Ben")
        repeat(200) { assertTrue(GluecksradAnsicht.Einstellung.ziehe(n, listOf("ali", "Ben"), "") == 1) }
        assertEquals(2, GluecksradAnsicht.Einstellung.ziehe(n, emptyList(), "ben"))
        assertEquals(0, GluecksradAnsicht.Einstellung.ziehe(listOf("Ali"), listOf("Ali"), ""))   // alle „nie“ → doch aus allen
        repeat(50) { assertTrue(GluecksradAnsicht.Einstellung.ziehe(n, emptyList(), "Zoe") in 0..2) }   // „immer“ nicht im Rad → Zufall
    }

    @Test fun auslaufen() {
        assertEquals(0f, GluecksradAnsicht.auslauf(0f), 1e-6f)
        assertEquals(1f, GluecksradAnsicht.auslauf(1f), 1e-6f)
    }
}
