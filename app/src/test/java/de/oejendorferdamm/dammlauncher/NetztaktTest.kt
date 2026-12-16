package de.oejendorferdamm.dammlauncher

import de.oejendorferdamm.dammlauncher.abgleich.Netztakt
import de.oejendorferdamm.dammlauncher.mitteilung.Mitteilungen
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

class NetztaktTest {
    @Test fun ruhigZwischen30und45Minuten() {
        val r = Random(1)
        repeat(500) { assertTrue(Netztakt.ruhig(r) in 30 * 60_000L..45 * 60_000L) }
    }

    @Test fun sofortNachDemStartDannErstSpaeter() {
        val t = 3_000_000_000_000L
        assertTrue(Netztakt.faellig(t))           // gleich nach dem Start
        assertFalse(Netztakt.faellig(t + 60_000))  // nicht im nächsten Minutentakt
        assertFalse(Netztakt.faellig(t + 29 * 60_000L))
        assertTrue(Netztakt.faellig(t + 46 * 60_000L))
    }

    @Test fun schnellmodusZiehtDieNaechsteRundeVor() {
        val t = 2_000_000_000_000L
        Netztakt.faellig(t)
        Netztakt.schnell(t + 60 * 60_000L, t)
        assertEquals(Netztakt.SCHNELL, Netztakt.abstand(t + 1))
        assertTrue(Netztakt.faellig(t + 5 * 60_000L))
        Netztakt.schnell(0, t)
    }

    @Test fun schnellNurFuerPassendeZiele() {
        val json = """{"format":1,"meldungen":[],"schnell":[{"ziel":"haus:Haus 2","bis":500},{"ziel":"board:Haus 1/abc","bis":900},{"ziel":"alle","bis":100}]}"""
        assertEquals(900L, Mitteilungen.schnellBis(json, "Haus 1", setOf("Haus 1/abc")))
        assertEquals(500L, Mitteilungen.schnellBis(json, "Haus 2", setOf("Haus 2/x")))
        assertEquals(100L, Mitteilungen.schnellBis(json, "Haus 3", setOf("Haus 3/y")))
        assertEquals(0L, Mitteilungen.schnellBis("""{"meldungen":[]}""", "Haus 1", emptySet()))
    }
}
