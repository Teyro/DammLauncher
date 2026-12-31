/*
 * DammLauncher – Copyright (C) 2026 Teyro – GNU GPL v3 oder neuer, siehe LICENSE
 */
package de.oejendorferdamm.dammlauncher.sperre

import android.content.Context
import android.content.SharedPreferences
import de.oejendorferdamm.dammlauncher.abgleich.SchulZugang
import de.oejendorferdamm.dammlauncher.abgleich.WebDav
import de.oejendorferdamm.dammlauncher.konfig.DammBrowser
import de.oejendorferdamm.dammlauncher.konfig.Zeitraum
import org.json.JSONArray
import org.json.JSONObject
import java.util.Calendar

/**
 * Apps zu festen Zeiten sperren (z. B. Spiele Mo–Fr 13:30–18:00 während der Lernzeit).
 * Eine Liste je Board; zentral über die Schul-Nextcloud: DammLauncher/<Klasse|Jahrgang|Alle>/sperren.json –
 * die neueste gewinnt (wie bei den Vorlagen). Abruf nach dem Start und stündlich.
 */
object AppSperren {
    /** [tage]: 1 = Montag … 7 = Sonntag */
    data class Regel(val paket: String, val name: String, val tage: Set<Int>, val zeit: Zeitraum) {
        fun gilt(wochentag: Int, minute: Int) = wochentag in tage && minute >= zeit.von && minute < zeit.bis
        fun tageText() = tageText(tage)
    }
    data class Liste(val stand: Long, val regeln: List<Regel>)

    const val DATEI = "sperren.json"
    private val TAGE = listOf("Mo", "Di", "Mi", "Do", "Fr", "Sa", "So")
    val MO_FR = setOf(1, 2, 3, 4, 5)

    fun tageText(tage: Set<Int>): String = when (tage) {
        MO_FR -> "Mo–Fr"
        (1..7).toSet() -> "täglich"
        else -> tage.sorted().joinToString(", ") { TAGE[it - 1] }
    }
    fun tagName(t: Int) = TAGE[t - 1]

    // ------------------------------------------------------------ Format (ohne Android – getestet)

    fun alsJson(l: Liste): String = JSONObject().put("format", 1).put("stand", l.stand).put("regeln", JSONArray().apply {
        l.regeln.forEach { r -> put(JSONObject().put("paket", r.paket).put("name", r.name).put("tage", JSONArray(r.tage.sorted())).put("von", Zeitraum.uhrzeit(r.zeit.von)).put("bis", Zeitraum.uhrzeit(r.zeit.bis))) }
    }).toString(1)

    /** Unsinnige Einträge (keine Tage, Ende vor Beginn) fallen weg; kaputte Datei → null */
    fun ausJson(t: String): Liste? = try {
        val o = JSONObject(t)
        val a = o.optJSONArray("regeln") ?: JSONArray()
        Liste(o.optLong("stand"), (0 until a.length()).mapNotNull { i ->
            val r = a.optJSONObject(i) ?: return@mapNotNull null
            val paket = r.optString("paket").trim()
            val tage = r.optJSONArray("tage")?.let { j -> (0 until j.length()).map { j.optInt(it) }.filter { it in 1..7 }.toSet() }.orEmpty()
            val zeit = Zeitraum.aus("${r.optString("von")}-${r.optString("bis")}")
            if (paket.isEmpty() || tage.isEmpty() || zeit == null) null else Regel(paket, r.optString("name").ifBlank { paket }, tage, zeit)
        })
    } catch (_: Exception) { null }

    /** Regel, die [paket] gerade sperrt (wochentag 1 = Mo); Sperren für Firefox gelten auch für seinen Nachfolger DammBrowser */
    fun sperrt(regeln: List<Regel>, paket: String, wochentag: Int, minute: Int): Regel? =
        regeln.firstOrNull { (it.paket == paket || paket in DammBrowser.PAKETE && it.paket in DammBrowser.FIREFOX) && it.gilt(wochentag, minute) }

    fun wochentag(k: Calendar) = (k.get(Calendar.DAY_OF_WEEK) + 5) % 7 + 1

    // ------------------------------------------------------------ Speicher

    private lateinit var p: SharedPreferences
    fun init(c: Context) { if (!::p.isInitialized) p = c.applicationContext.getSharedPreferences("sperren", Context.MODE_PRIVATE) }

    @Volatile private var zwischen: Liste? = null
    fun liste(): Liste = zwischen ?: (ausJson(p.getString("liste", "") ?: "") ?: Liste(0, emptyList())).also { zwischen = it }
    fun setze(l: Liste) { zwischen = l; p.edit().putString("liste", alsJson(l)).apply() }
    /** Änderung am Board: neuer Stand, damit sie nicht von einer älteren Datei der Schule überschrieben wird */
    fun aendere(regeln: List<Regel>) = setze(Liste(System.currentTimeMillis(), regeln))

    var herkunft: String
        get() = p.getString("herkunft", "") ?: ""
        private set(v) = p.edit().putString("herkunft", v).apply()
    var meldung: String
        get() = p.getString("meldung", "") ?: ""
        private set(v) = p.edit().putString("meldung", v).apply()

    /** Gerade gesperrt? (null = frei) */
    fun gesperrt(c: Context, paket: String): Regel? {
        init(c)
        val k = Calendar.getInstance()
        return sperrt(liste().regeln, paket, wochentag(k), k.get(Calendar.HOUR_OF_DAY) * 60 + k.get(Calendar.MINUTE))
    }

    /** Für alle Startwege: ist die App gesperrt, Hinweis zeigen und true zurückgeben */
    fun blockiert(c: Context, paket: String): Boolean {
        val r = gesperrt(c, paket) ?: return false
        android.widget.Toast.makeText(c.applicationContext, "🔒 ${r.name} ist ${r.tageText()} von ${Zeitraum.uhrzeit(r.zeit.von)} bis ${Zeitraum.uhrzeit(r.zeit.bis)} Uhr gesperrt.", android.widget.Toast.LENGTH_LONG).show()
        return true
    }

    // ------------------------------------------------------------ Schul-Nextcloud

    @Volatile private var letzterAbruf = 0L
    /** Nach dem Start und dann stündlich (vorgemerkt, damit der 30-s-Takt nicht doppelt abruft) */
    @Synchronized
    fun faellig(c: Context): Boolean {
        init(c)
        val jetzt = System.currentTimeMillis()
        if (jetzt - letzterAbruf < 60 * 60_000L) return false
        letzterAbruf = jetzt
        return true
    }

    /** Neueste sperren.json aus Klasse, Jahrgang oder Alle übernehmen, wenn sie neuer als die eigene Liste ist. Wirft nie. */
    fun abrufen(c: Context): String {
        init(c)
        letzterAbruf = System.currentTimeMillis()
        val z = SchulZugang.lese(c) ?: return "Keine Schul-Nextcloud (DammTable fehlt)."
        return try {
            val dav = WebDav(z.dav, z.benutzer, z.passwort)
            val funde = SchulZugang.ordner(z).mapNotNull { o ->
                val a = dav.get("$o/$DATEI", max = 512 * 1024)
                if (a.code == 404 || a.daten == null) null else ausJson(String(a.daten, Charsets.UTF_8))?.let { o to it }
            }
            val (ordner, neu) = funde.maxByOrNull { it.second.stand } ?: return "In der Schul-Nextcloud liegen noch keine Sperren.".also { meldung = it }
            val wo = ordner.removePrefix(SchulZugang.WURZEL + "/")
            if (neu.stand <= liste().stand) return "Sperren aktuell (aus „$wo“ bzw. am Board geändert).".also { meldung = it }
            setze(neu)
            herkunft = wo
            "Sperren aus „$wo“ übernommen (${neu.regeln.size} Apps).".also { meldung = it }
        } catch (e: Exception) {
            "Sperren abrufen fehlgeschlagen: ${e.message}".also { meldung = it }
        }
    }

    /** Liste dieses Boards nach DammLauncher/<ordner>/sperren.json (Boss-Modus) */
    fun hochladen(c: Context, ordner: String): String {
        init(c)
        val z = SchulZugang.lese(c) ?: return "Keine Schul-Nextcloud (DammTable fehlt)."
        return try {
            val dav = WebDav(z.dav, z.benutzer, z.passwort)
            dav.ordner(ordner)
            // frischer Stand: so übernehmen alle Boards die Liste, auch wenn sie dort zuletzt selbst etwas geändert haben
            val l = liste().copy(stand = System.currentTimeMillis())
            dav.putAtomar("$ordner/$DATEI", alsJson(l).toByteArray(Charsets.UTF_8), "application/json")
            setze(l) // erst jetzt: nach einem Fehler gälte sonst nur hier der neue Stand
            herkunft = ordner.removePrefix(SchulZugang.WURZEL + "/")
            "Sperren nach „$herkunft“ hochgeladen – die Boards holen sie innerhalb einer Stunde.".also { meldung = it }
        } catch (e: Exception) {
            "Hochladen fehlgeschlagen: ${e.message}".also { meldung = it }
        }
    }
}
