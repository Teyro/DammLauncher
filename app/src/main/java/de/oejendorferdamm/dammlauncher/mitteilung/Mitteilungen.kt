/*
 * DammLauncher – Copyright (C) 2026 Teyro – GNU GPL v3 oder neuer, siehe LICENSE
 */
package de.oejendorferdamm.dammlauncher.mitteilung

import android.content.Context
import android.content.SharedPreferences
import de.oejendorferdamm.dammlauncher.abgleich.SchulZugang
import de.oejendorferdamm.dammlauncher.abgleich.WebDav
import de.oejendorferdamm.dammlauncher.nutzung.StatistikServer
import org.json.JSONArray
import org.json.JSONObject

/**
 * Mitteilungen aus dem DammDashboard: DammLauncher/meldungen.json in der Schul-Nextcloud. Je Mitteilung Zeitraum,
 * Ziele („alle“, „haus:Haus 1“, „board:Haus 1/Board 1a“ = Ordner der Statistik) und Rich-Text (vom Dashboard gesäubert).
 * Das Board schaut in jeder Netzrunde nach (Netztakt) und zeigt passende Mitteilungen über allem (MitteilungDienst).
 */
object Mitteilungen {
    /** [fenster] = großes Fenster über allem; sonst Systembenachrichtigung (Standard) – ohne Benachrichtigungen doch das Fenster */
    data class Mitteilung(val id: String, val titel: String, val html: String, val von: Long, val bis: Long, val ziele: List<String>, val wichtig: Boolean, val autor: String, val fenster: Boolean = false)

    const val DATEI = "meldungen.json"

    // ------------------------------------------------------------ Format (ohne Android – getestet)

    fun ausJson(t: String): List<Mitteilung>? = try {
        val a = JSONObject(t).optJSONArray("meldungen") ?: JSONArray()
        (0 until a.length()).mapNotNull { i ->
            val o = a.optJSONObject(i) ?: return@mapNotNull null
            val z = o.optJSONArray("ziele")
            val m = Mitteilung(o.optString("id"), o.optString("titel"), o.optString("html"), o.optLong("von"), o.optLong("bis"),
                (0 until (z?.length() ?: 0)).map { z!!.optString(it) }, o.optBoolean("wichtig", true), o.optString("autor"), o.optString("art") == "fenster")
            m.takeIf { it.id.isNotBlank() && it.html.isNotBlank() && it.bis > it.von }
        }
    } catch (_: Exception) { null }

    /** Gilt die Mitteilung für dieses Board? [haus] = „Haus 1“, [ordner] = alle Namen des Boards: „Haus 1/<Kennung>“ und „Haus 1/Board 1a“ */
    fun passt(m: Mitteilung, haus: String, ordner: Set<String>): Boolean = m.ziele.any { z ->
        z == "alle" || (haus.isNotBlank() && z == "haus:$haus") || ordner.any { it.isNotBlank() && z == "board:$it" }
    }

    /** Was jetzt zu zeigen ist: aktiv, passend, nicht weggeklickt (wichtige lassen sich nicht wegklicken) – neueste zuerst */
    fun aktiv(alle: List<Mitteilung>, jetzt: Long, haus: String, ordner: Set<String>, quittiert: Set<String>): List<Mitteilung> =
        alle.filter { it.von <= jetzt && jetzt < it.bis && passt(it, haus, ordner) && (it.wichtig || it.id !in quittiert) }
            .sortedWith(compareByDescending<Mitteilung> { it.wichtig }.thenByDescending { it.von })

    /** Wann sich als Nächstes etwas ändert (Beginn oder Ende einer passenden Mitteilung) – für den Takt */
    fun naechsteAenderung(alle: List<Mitteilung>, jetzt: Long, haus: String, ordner: Set<String>): Long? =
        alle.filter { passt(it, haus, ordner) }.flatMap { listOf(it.von, it.bis) }.filter { it > jetzt }.minOrNull()

    // ------------------------------------------------------------ Speicher

    private lateinit var p: SharedPreferences
    fun init(c: Context) { if (!::p.isInitialized) p = c.applicationContext.getSharedPreferences("mitteilungen", Context.MODE_PRIVATE) }

    @Volatile private var zwischen: List<Mitteilung>? = null
    fun liste(): List<Mitteilung> = zwischen ?: (ausJson(p.getString("roh", "") ?: "") ?: emptyList()).also { zwischen = it }

    val haus: String get() = p.getString("haus", "") ?: ""
    /** Wie dieses Board als Ziel heißen kann: Ordner der Statistik und – nach dem Umzug in den Datenordner – weiter sein Name */
    val ordner: Set<String> get() = setOfNotNull(p.getString("ordner", null), p.getString("ordnerName", null))
    var meldung: String
        get() = p.getString("meldung", "") ?: ""
        private set(v) = p.edit().putString("meldung", v).apply()

    fun quittiert(): Set<String> = p.getStringSet("quittiert", emptySet()) ?: emptySet()
    fun quittieren(id: String) {
        // nur IDs behalten, die es noch gibt – sonst wächst die Liste ewig
        val noch = liste().map { it.id }.toSet()
        p.edit().putStringSet("quittiert", (quittiert().filter { it in noch } + id).toSet()).apply()
    }

    // ------------------------------------------------------------ Schul-Nextcloud

    /** Schnellmodus aus dem Dashboard: „schnell“: [{"ziel": "alle" | "haus:…" | "board:…", "bis": ms}] – spätestes passendes Ende, 0 = keiner */
    fun schnellBis(t: String, haus: String, ordner: Set<String>): Long = try {
        val a = JSONObject(t).optJSONArray("schnell") ?: JSONArray()
        (0 until a.length()).mapNotNull { a.optJSONObject(it) }
            .filter { o -> passt(Mitteilung("s", "", "x", 0, 1, listOf(o.optString("ziel")), false, ""), haus, ordner) }
            .maxOfOrNull { it.optLong("bis") } ?: 0L
    } catch (_: Exception) { 0L }

    /** meldungen.json holen (mit ETag – unverändert kostet kaum etwas). true = Liste hat sich geändert. Wirft nie. */
    fun abrufen(c: Context): Boolean {
        init(c)
        val z = SchulZugang.lese(c) ?: run { meldung = "Keine Schul-Nextcloud (DammTable fehlt)."; return false }
        // So heißt dieses Board in der Statistik – genau das wählt das Dashboard als Ziel
        val o = StatistikServer.schulOrdner(z).removePrefix(StatistikServer.SCHUL_WURZEL + "/")
        val name = StatistikServer.schulOrdner(z, StatistikServer.boardOrdner()).removePrefix(StatistikServer.SCHUL_WURZEL + "/")
        p.edit().putString("haus", o.substringBefore('/')).putString("ordner", o).putString("ordnerName", name).apply()
        return try {
            val a = WebDav(z.dav, z.benutzer, z.passwort).get("${SchulZugang.WURZEL}/$DATEI", p.getString("etag", null), max = 1024 * 1024)
            when {
                a.code == 304 -> false
                a.code == 404 || a.daten == null -> setze("", null)
                else -> {
                    val t = String(a.daten, Charsets.UTF_8)
                    if (ausJson(t) == null) { meldung = "meldungen.json ist kaputt."; false } else setze(t, a.etag)
                }
            }.also { de.oejendorferdamm.dammlauncher.abgleich.Netztakt.schnell(schnellBis(p.getString("roh", "") ?: "", haus, ordner)) }
                .also { meldung = "Mitteilungen geprüft ${java.text.SimpleDateFormat("HH:mm", java.util.Locale.GERMAN).format(java.util.Date())} (${liste().size} in der Datei)." }
        } catch (e: Exception) {
            meldung = "Mitteilungen abrufen fehlgeschlagen: ${e.message}"
            false
        }
    }

    /** Nur Testversion (Bildschirmfotos): eine Beispiel-Mitteilung für alle, [sekunden] lang */
    fun testSetzen(c: Context, wichtig: Boolean, sekunden: Int, fenster: Boolean = true) {
        init(c)
        val jetzt = System.currentTimeMillis()
        val m = org.json.JSONObject().put("id", "test-$jetzt").put("titel", if (wichtig) "Feueralarm-Probe um 10:15" else "Heute Sportfest!")
            .put("html", if (wichtig) "<b>Bitte</b> beim Alarm ruhig zum <font color=\"#e01e3c\">Sammelplatz Schulhof</font> gehen." else "<h2>Treffen um 9:00 auf dem Sportplatz</h2><p>Bitte <b>Sportzeug</b> und <font color=\"#1e6fd9\">Trinkflasche</font> mitnehmen.</p><ul><li>Haus 1 und 2: Staffellauf</li><li>Haus 3 und 4: Weitsprung</li></ul>")
            .put("von", jetzt - 1000).put("bis", jetzt + sekunden * 1000L).put("ziele", JSONArray().put("alle")).put("wichtig", wichtig).put("autor", "Schulleitung").put("art", if (fenster) "fenster" else "benachrichtigung")
        setze(org.json.JSONObject().put("format", 1).put("meldungen", JSONArray().put(m)).toString(), null)
    }

    private fun setze(roh: String, etag: String?): Boolean {
        val alt = p.getString("roh", "")
        p.edit().putString("roh", roh).putString("etag", etag).apply()
        zwischen = null
        return alt != roh
    }
}
