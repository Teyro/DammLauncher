/*
 * DammLauncher – Copyright (C) 2026 Teyro – GNU GPL v3 oder neuer, siehe LICENSE
 */
package de.oejendorferdamm.dammlauncher.abgleich

import android.content.Context
import org.json.JSONObject

/**
 * Nextcloud-Zugang der Schule aus DammTable (verschlüsselt über dessen Update-Kanal verteilt, nur für Apps mit
 * demselben Signaturschlüssel lesbar). Die Vorlagen liegen dann nach Jahrgängen sortiert:
 * DammLauncher/Alle, DammLauncher/Vorschule, DammLauncher/Jahrgang 1 … 4, DammLauncher/Klasse 2b.
 */
object SchulZugang {
    /**
     * [haus] = Name des Hauses („Haus 2“), dessen Zugang zur Klasse passt. [wurzel] = gemeinsamer Datenordner
     * („NAS/cleverTouch/App Daten“); er steckt schon in [dav], alle Pfade darunter bleiben gleich. Leer = alte Ablage im Hauptordner.
     */
    data class Zugang(val dav: String, val benutzer: String, val passwort: String, val klasse: String, val haus: String = "", val wurzel: String = "")

    const val WURZEL = "DammLauncher"
    const val ALLE = "$WURZEL/Alle"

    /** Jahrgang aus der Klasse: „VSK a“ → 0, „2b“ → 2, sonst null */
    fun stufe(klasse: String): Int? = if (klasse.trim().lowercase().startsWith("vs")) 0 else klasse.firstOrNull { it.isDigit() }?.digitToInt()

    fun jahrgangName(stufe: Int) = if (stufe == 0) "Vorschule" else "Jahrgang $stufe"
    fun jahrgangOrdner(klasse: String): String? = stufe(klasse)?.let { "$WURZEL/${jahrgangName(it)}" }
    fun klassenOrdner(klasse: String): String? = klasse.trim().ifBlank { null }?.let { "$WURZEL/Klasse ${it.replace('/', '-')}" }

    /** Wo dieses Board nach Vorlagen schaut: eigene Klasse, Jahrgang, Alle – die neueste gewinnt */
    fun ordner(z: Zugang): List<String> = listOfNotNull(klassenOrdner(z.klasse), jahrgangOrdner(z.klasse), ALLE)

    fun davAdresse(server: String, benutzer: String): String {
        var s = server.trim().trimEnd('/')
        if (!s.startsWith("http")) s = "https://$s"
        if (s.contains("/remote.php/")) return s
        s = s.substringBefore("/index.php").substringBefore("/s/")
        return "$s/remote.php/dav/files/" + kodiere(benutzer.trim())
    }

    private fun kodiere(teil: String) = java.net.URLEncoder.encode(teil, "UTF-8").replace("+", "%20")

    /** WebDAV-Adresse [dav] plus Datenordner [wurzel], jeder Pfadteil einzeln kodiert (Leerzeichen, Umlaute) */
    fun mitWurzel(dav: String, wurzel: String): String =
        (listOf(dav.trimEnd('/')) + wurzel.split('/').map { it.trim() }.filter { it.isNotEmpty() }.map(::kodiere)).joinToString("/")

    /**
     * Antwort von DammTable (/zugaenge) → Zugang; Passwort des Hauses nach Jahrgang der Klasse.
     * Ohne Klasse (in DammTable nicht gewählt) gilt die Klasse des Launchers [ersatzKlasse]; passt kein Haus,
     * nimmt das Board den ersten Haus-Zugang – Statistik und Online-Meldung laufen so auf jedem Board ohne Eintragen.
     * Optional in „nextcloud“: „wurzel“ (Datenordner) und „benutzerId“ – bei Schuldock steht im WebDAV-Pfad eine
     * interne ID, angemeldet wird trotzdem mit „benutzer“ (E-Mail). Fehlen beide, gilt die alte Ablage.
     */
    fun aus(json: String, ersatzKlasse: String = ""): Zugang? = try {
        val o = JSONObject(json)
        val nc = o.optJSONObject("nextcloud")
        val klasse = o.optString("klasse").trim().lowercase().ifBlank { ersatzKlasse.trim().lowercase() }
        val stufe = stufe(klasse)
        val haeuser = nc?.optJSONArray("haeuser")
        val alle = (0 until (haeuser?.length() ?: 0)).map { haeuser!!.getJSONObject(it) }.filter { it.optString("passwort").isNotBlank() }
        val passend = alle.firstOrNull { h ->
            val j = h.optJSONArray("jahrgaenge"); stufe != null && (0 until (j?.length() ?: 0)).any { j!!.optInt(it, -1) == stufe }
        }
        val haus = passend ?: alle.firstOrNull()
        val passwort = haus?.optString("passwort").orEmpty()
        val server = nc?.optString("server").orEmpty()
        val benutzer = nc?.optString("benutzer").orEmpty()
        val id = nc?.optString("benutzerId").orEmpty().ifBlank { benutzer }
        val wurzel = nc?.optString("wurzel").orEmpty().trim().trim('/')
        if (server.isBlank() || benutzer.isBlank() || passwort.isBlank()) null
        else Zugang(mitWurzel(davAdresse(server, id), wurzel), benutzer, passwort, klasse, passend?.optString("name").orEmpty(), wurzel)   // fremdes Haus: Name leer → Statistik „Ohne Haus“
    } catch (_: Exception) { null }

    /** Rohe Antwort von DammTable; null = DammTable fehlt, ist zu alt oder anders signiert */
    private fun roh(context: Context): String? = try {
        context.contentResolver.query(android.net.Uri.parse("content://de.oejendorferdamm.dammtable.stundenplan/zugaenge"), null, null, null, null)?.use { c ->
            if (c.moveToFirst()) c.getString(0) else null
        }
    } catch (_: Exception) { null }

    fun lese(context: Context): Zugang? = roh(context)?.let { aus(it, de.oejendorferdamm.dammlauncher.konfig.Geraet.klasse) }

    /** Klasse und Schul-Ordner-Passwort aus der Antwort von DammTable (leer = nicht gesetzt) */
    fun automatikWerte(json: String): Pair<String, String> = try {
        JSONObject(json).let { it.optString("klasse").trim().take(20) to it.optString("schulOrdner").trim() }
    } catch (_: Exception) { "" to "" }

    @Volatile private var letzteAutomatik = 0L

    /**
     * Wie DammBoard: alles von DammTable übernehmen, nichts am Board eintragen – Klasse (DammTable ist maßgeblich),
     * Haus ergibt sich daraus ([aus]), Schul-Ordner-Passwort für Vorlagen und Fotos. Höchstens alle 30 Minuten.
     * Gibt true zurück, wenn sich die Klasse geändert hat (Kacheln neu zeichnen).
     */
    fun automatik(context: Context): Boolean {
        val jetzt = System.currentTimeMillis()
        if (jetzt - letzteAutomatik < 30 * 60_000L) return false
        letzteAutomatik = jetzt
        val (klasse, ordner) = automatikWerte(roh(context) ?: return false)
        val g = de.oejendorferdamm.dammlauncher.konfig.Geraet
        if (ordner.isNotEmpty() && de.oejendorferdamm.dammlauncher.sicherheit.Tresor.entschluessle(g.schulPasswortVerschluesselt) != ordner)
            de.oejendorferdamm.dammlauncher.sicherheit.Tresor.verschluessle(ordner)?.let { g.schulPasswortVerschluesselt = it }
        if (klasse.isEmpty() || klasse.equals(g.klasse, ignoreCase = true)) return false
        g.klasse = klasse
        return true
    }
}
