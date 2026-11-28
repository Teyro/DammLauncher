package de.oejendorferdamm.dammlauncher

import de.oejendorferdamm.dammlauncher.abgleich.SchulZugang
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SchulZugangTest {
    private fun json(klasse: String) = """{"klasse":"$klasse","nextcloud":{"server":"https://cloud.example","benutzer":"tafel",
        "haeuser":[{"jahrgaenge":[4],"passwort":"p4"},{"name":"Haus 2","jahrgaenge":[1,2],"passwort":"p12"},{"jahrgaenge":[0],"passwort":"p0"}]}}"""

    @Test
    fun hausNachJahrgangUndOrdner() {
        val z = SchulZugang.aus(json("2B"))!!
        assertEquals("p12", z.passwort)
        assertEquals("https://cloud.example/remote.php/dav/files/tafel", z.dav)
        assertEquals(listOf("DammLauncher/Klasse 2b", "DammLauncher/Jahrgang 2", "DammLauncher/Alle"), SchulZugang.ordner(z))
        val v = SchulZugang.aus(json("VSK 1"))!!
        assertEquals("p0", v.passwort) // Vorschule, nicht Jahrgang 1
        assertEquals("DammLauncher/Vorschule", SchulZugang.jahrgangOrdner(v.klasse))
        assertNull(SchulZugang.aus(json("3a"))) // kein Haus für Jahrgang 3
        assertNull(SchulZugang.aus("kaputt"))
    }

    @Test
    fun statistikOrdnerJeHaus() {
        val z = SchulZugang.aus(json("2B"))!!
        assertEquals("Haus 2", z.haus)
        assertEquals("Statistik/Haus 2/Board 2b", de.oejendorferdamm.dammlauncher.nutzung.StatistikServer.schulOrdner(z, "Board 2b"))
        // Haus ohne Namen: nach Jahrgang
        assertEquals("Statistik/Jahrgang 4/B", de.oejendorferdamm.dammlauncher.nutzung.StatistikServer.schulOrdner(SchulZugang.aus(json("4a"))!!, "B"))
    }
}
