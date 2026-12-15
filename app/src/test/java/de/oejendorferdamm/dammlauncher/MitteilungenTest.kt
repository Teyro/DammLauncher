package de.oejendorferdamm.dammlauncher

import de.oejendorferdamm.dammlauncher.mitteilung.Mitteilungen
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MitteilungenTest {
    private val json = """{"format":1,"meldungen":[
        {"id":"a","titel":"Alle","html":"<b>x</b>","von":100,"bis":200,"ziele":["alle"],"wichtig":false,"art":"fenster"},
        {"id":"b","html":"Haus 1","von":150,"bis":300,"ziele":["haus:Haus 1"],"wichtig":true},
        {"id":"c","html":"Board 2a","von":100,"bis":400,"ziele":["board:Haus 2/Board 2a"],"wichtig":false},
        {"id":"","html":"ohne id","von":1,"bis":2,"ziele":["alle"]},
        {"id":"d","html":"falsch herum","von":5,"bis":4,"ziele":["alle"]}]}"""

    @Test fun lesen() {
        val l = Mitteilungen.ausJson(json)!!
        assertEquals(listOf("a", "b", "c"), l.map { it.id })
        assertTrue(l[1].wichtig)
        assertTrue(l[0].fenster)
        assertFalse(l[1].fenster) // ohne „art“: Systembenachrichtigung
        assertTrue(Mitteilungen.ausJson("""{"meldungen":[{"id":"x","html":"y","von":1,"bis":2,"ziele":["alle"]}]}""")!![0].wichtig) // Standard: wichtig
        assertNull(Mitteilungen.ausJson("kaputt"))
        assertEquals(0, Mitteilungen.ausJson("{}")!!.size)
    }

    @Test fun zieleUndZeit() {
        val l = Mitteilungen.ausJson(json)!!
        assertEquals(listOf("b", "a"), Mitteilungen.aktiv(l, 160, "Haus 1", setOf("Haus 1/Board 1a"), emptySet()).map { it.id })
        assertEquals(listOf("a", "c"), Mitteilungen.aktiv(l, 160, "Haus 2", setOf("Haus 2/Board 2a"), emptySet()).map { it.id })
        assertEquals(listOf("c"), Mitteilungen.aktiv(l, 250, "Haus 2", setOf("Haus 2/Board 2a"), emptySet()).map { it.id })
        assertEquals(emptyList<String>(), Mitteilungen.aktiv(l, 99, "Haus 1", emptySet(), emptySet()).map { it.id })
        // weggeklickt: normale weg, wichtige bleibt
        assertEquals(listOf("b"), Mitteilungen.aktiv(l, 160, "Haus 1", emptySet(), setOf("a", "b")).map { it.id })
        assertFalse(Mitteilungen.passt(l[2], "", setOf("")))
        // nach dem Umzug: Kennung und Name gelten beide
        assertTrue(Mitteilungen.passt(l[2], "Haus 2", setOf("Haus 2/3812c10300f9", "Haus 2/Board 2a")))
        assertEquals(150L, Mitteilungen.naechsteAenderung(l, 120, "Haus 1", emptySet()))
    }
}
