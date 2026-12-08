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
        // kein Haus für Jahrgang 3 bzw. gar keine Klasse: trotzdem ein Zugang (erster Haus-Zugang), Statistik ohne Hausnamen
        assertEquals("p4", SchulZugang.aus(json("3a"))!!.passwort)
        val ohne = SchulZugang.aus(json(""))!!
        assertEquals("", ohne.haus)
        assertEquals(listOf("DammLauncher/Alle"), SchulZugang.ordner(ohne))
        assertEquals("Statistik/Ohne Haus/B", de.oejendorferdamm.dammlauncher.nutzung.StatistikServer.schulOrdner(ohne, "B"))
        assertEquals("p12", SchulZugang.aus(json(""), ersatzKlasse = "1c")!!.passwort)   // Klasse aus dem Launcher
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

    @Test
    fun automatikWerte() {
        assertEquals("2b" to "geheim", SchulZugang.automatikWerte("""{"klasse":" 2b ","nextcloud":{},"schulOrdner":"geheim"}"""))
        assertEquals("" to "", SchulZugang.automatikWerte("kaputt"))
    }
}
