package de.oejendorferdamm.dammlauncher

import de.oejendorferdamm.dammlauncher.konfig.Zeitraum
import de.oejendorferdamm.dammlauncher.sperre.AppSperren
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test
import java.util.Calendar

class AppSperrenTest {
    private val spiel = AppSperren.Regel("de.spiel", "Spiel", AppSperren.MO_FR, Zeitraum(13 * 60 + 30, 18 * 60))

    @Test fun sperrtNurInDerZeitUndAnDenTagen() {
        val r = listOf(spiel)
        assertNotNull(AppSperren.sperrt(r, "de.spiel", 1, 13 * 60 + 30)) // Mo 13:30 – Beginn gehört dazu
        assertNotNull(AppSperren.sperrt(r, "de.spiel", 5, 17 * 60 + 59))
        assertNull(AppSperren.sperrt(r, "de.spiel", 5, 18 * 60))         // Ende gehört nicht dazu
        assertNull(AppSperren.sperrt(r, "de.spiel", 1, 13 * 60 + 29))
        assertNull(AppSperren.sperrt(r, "de.spiel", 6, 14 * 60))         // Samstag frei
        assertNull(AppSperren.sperrt(r, "de.andere", 1, 14 * 60))
    }

    @Test fun jsonHinUndZurueck() {
        val l = AppSperren.Liste(123L, listOf(spiel, spiel.copy(paket = "de.b", name = "B", tage = setOf(3))))
        assertEquals(l, AppSperren.ausJson(AppSperren.alsJson(l)))
    }

    @Test fun unsinnFaelltWeg() {
        val l = AppSperren.ausJson("""{"stand":5,"regeln":[{"paket":"a","tage":[1],"von":"18:00","bis":"13:00"},{"paket":"b","tage":[],"von":"8:00","bis":"9:00"},{"paket":"c","tage":[2,9],"von":"8:00","bis":"9:00"}]}""")!!
        assertEquals(listOf("c"), l.regeln.map { it.paket })
        assertEquals(setOf(2), l.regeln[0].tage)
        assertEquals("c", l.regeln[0].name)
        assertNull(AppSperren.ausJson("kaputt"))
    }

    @Test fun wochentagMontagIstEins() {
        val k = Calendar.getInstance().apply { set(2026, Calendar.DECEMBER, 7) } // Montag
        assertEquals(1, AppSperren.wochentag(k))
        k.set(2026, Calendar.DECEMBER, 6) // Sonntag
        assertEquals(7, AppSperren.wochentag(k))
        assertEquals("Mo–Fr", AppSperren.tageText(AppSperren.MO_FR))
    }
}
