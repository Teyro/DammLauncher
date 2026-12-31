/*
 * DammLauncher – Copyright (C) 2026 Teyro – GNU GPL v3 oder neuer, siehe LICENSE
 */
package de.oejendorferdamm.dammlauncher.nutzung

import android.content.Context
import android.content.SharedPreferences
import de.oejendorferdamm.dammlauncher.BuildConfig
import de.oejendorferdamm.dammlauncher.abgleich.SchulZugang
import de.oejendorferdamm.dammlauncher.abgleich.WebDav
import de.oejendorferdamm.dammlauncher.konfig.Geraet
import de.oejendorferdamm.dammlauncher.sicherheit.Tresor
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Nutzungsstatistik auf einen eigenen Webserver (WebDAV, z. B. Nextcloud oder IServ):
 * je Board ein Ordner mit dem Bericht als .odt, den Rohdaten als .csv (zum Einlesen in Tabellen)
 * und einer Zusammenfassung als .json (für ein Dashboard). Zugang verschlüsselt, nur https.
 */
object StatistikServer {
    private lateinit var p: SharedPreferences
    fun init(c: Context) { if (!::p.isInitialized) p = c.applicationContext.getSharedPreferences("statistik", Context.MODE_PRIVATE) }

    var adresse: String
        get() = p.getString("adresse", "") ?: ""
        set(v) = p.edit().putString("adresse", v.trim().trimEnd('/')).apply()
    /** Ohne eigenen Webserver: stündlich und nach jedem Start in die Schul-Nextcloud (Zugang aus DammTable), Ordner Statistik/<Haus>/<Board> */
    var schulNextcloud: Boolean
        get() = p.getBoolean("schule", true)
        set(v) = p.edit().putBoolean("schule", v).apply()
    var automatisch: Boolean
        get() = p.getBoolean("auto", false)
        set(v) = p.edit().putBoolean("auto", v).apply()
    var meldung: String
        get() = p.getString("meldung", "") ?: ""
        private set(v) = p.edit().putString("meldung", v).apply()
    private var letzterTag: String
        get() = p.getString("tag", "") ?: ""
        set(v) = p.edit().putString("tag", v).apply()

    fun zugang(): Pair<String, String>? = Tresor.entschluessle(p.getString("zugang", "") ?: "")?.let { t ->
        try { JSONObject(t).let { it.getString("b") to it.getString("p") } } catch (_: Exception) { null }
    }
    fun speichereZugang(benutzer: String, passwort: String): Boolean {
        val v = Tresor.verschluessle(JSONObject().put("b", benutzer).put("p", passwort).toString()) ?: return false
        p.edit().putString("zugang", v).apply(); return true
    }
    fun eingerichtet() = adresse.startsWith("https://") && zugang() != null

    private fun heute() = SimpleDateFormat("yyyy-MM-dd", Locale.GERMAN).format(Date())
    /** Letzter Versuch in diesem Prozess – 0 nach dem Start des Launchers, damit gleich hochgeladen wird */
    @Volatile private var letzterVersuch = 0L
    /** Stündlich und nach dem Start (Takt des Startbildschirms, TagesJob), wenn eingeschaltet. Auch nach Fehlern erst in einer Stunde wieder. */
    @Synchronized
    fun faellig(c: Context): Boolean {
        init(c)
        val jetzt = System.currentTimeMillis()
        if (jetzt - letzterVersuch < STUNDE) return false
        // gleich vormerken – auch wenn nichts eingerichtet ist: der Takt fragt alle 30 s, und SchulZugang.lese ist eine Abfrage bei DammTable
        letzterVersuch = jetzt
        return automatisch && eingerichtet() || schulNextcloud && SchulZugang.lese(c) != null
    }
    private const val STUNDE = 60 * 60_000L

    /**
     * Ordner in der Schul-Nextcloud: Statistik/<Haus oder Jahrgang>/<Board>. Im gemeinsamen Datenordner heißt das Board
     * nach seiner Kennung (bleibt beim Umbenennen gleich – sonst zählt es doppelt), in der alten Ablage nach seinem Namen.
     */
    fun schulOrdner(z: SchulZugang.Zugang, board: String = if (z.wurzel.isNotBlank()) Geraet.kennung else boardOrdner()): String {
        val haus = z.haus.ifBlank { SchulZugang.stufe(z.klasse)?.let(SchulZugang::jahrgangName) ?: "Ohne Haus" }.replace("/", "-")
        return "$SCHUL_WURZEL/$haus/$board"
    }
    const val SCHUL_WURZEL = "Statistik"
    /** Unterordner der Tagesberichte (.odt) im gemeinsamen Datenordner */
    const val BERICHTE = "Berichte"

    /** Ordnername des Boards auf dem Server */
    fun boardOrdner() = Geraet.name.ifBlank { Geraet.kennung }.replace(Regex("[^A-Za-z0-9ÄÖÜäöüß _-]+"), "_").trim().take(40).ifBlank { "Board" }

    /** Rohdaten der letzten [tage] Tage als CSV (Semikolon, wie es Calc/Excel auf Deutsch erwartet) */
    fun csv(c: Context, tage: Int): String {
        val von = System.currentTimeMillis() - tage * 24 * 60 * 60_000L
        val f = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.GERMAN)
        val namen = HashMap<String, String>()
        fun feld(s: String) = "\"" + s.replace("\"", "\"\"") + "\""
        return buildString {
            append("board;kennung;art;start;ende;minuten;paket;app\n")
            for (s in Nutzung.sitzungen(von)) {
                val app = if (s.paket.isEmpty()) "" else namen.getOrPut(s.paket) { appName(c, s.paket) }
                append(listOf(feld(Geraet.name), Geraet.kennung, if (s.typ == Sitzung.BILDSCHIRM) "bildschirm" else "app", f.format(Date(s.start)), f.format(Date(s.ende)),
                    "%.1f".format(Locale.GERMAN, s.dauer / 60_000.0), s.paket, feld(app)).joinToString(";")).append('\n')
            }
        }
    }

    /** Zusammenfassung je Tag als JSON */
    fun json(c: Context, tage: Int): JSONObject {
        val jetzt = System.currentTimeMillis()
        val liste = Auswertung.tage(Nutzung.sitzungen(jetzt - (tage + 1) * 24 * 60 * 60_000L), jetzt, tage)
        val f = SimpleDateFormat("yyyy-MM-dd", Locale.GERMAN)
        val schule = SchulZugang.lese(c)
        return JSONObject().put("format", 2).put("board", Geraet.name).put("kennung", Geraet.kennung).put("version", BuildConfig.VERSION_NAME).put("erstellt", jetzt)
            .put("haus", schule?.haus.orEmpty()).put("klasse", schule?.klasse ?: Geraet.klasse)
            .put("dammApps", dammApps(c))
            .put("tage", JSONArray().apply {
                for (t in liste) put(JSONObject().put("datum", f.format(Date(t.beginn))).put("anMinuten", t.anMs / 60_000).put("appMinuten", t.appMs / 60_000)
                    .put("erstesAn", t.erstesAn ?: JSONObject.NULL).put("letztesAus", t.letztesAus ?: JSONObject.NULL)
                    .put("apps", JSONObject().apply { t.apps.groupBy { it.paket }.forEach { (pk, s) -> put(appName(c, pk), s.sumOf { it.dauer } / 60_000) } })
                    // je App: Paket, Name, Minuten und wie oft geöffnet – fürs Dashboard (meistgenutzte Apps, Häufigkeit)
                    .put("appListe", JSONArray().apply { t.apps.groupBy { it.paket }.forEach { (pk, s) -> put(JSONObject().put("paket", pk).put("name", appName(c, pk)).put("minuten", s.sumOf { it.dauer } / 60_000).put("starts", s.size)) } }))
            })
    }

    /** Installierte Damm-Apps mit Version – fürs Dashboard (Seite „Versionen“). Sichtbar über <queries> im Manifest. */
    val DAMM_APPS = listOf("dammlauncher", "dammboard", "dammtable", "dammzeit", "dammzahlen", "dammblitz", "dammkeyboard", "dammapp", "dammbrowser", "dammbrowser.webview").map { "de.oejendorferdamm.$it" }
    fun dammApps(c: Context): JSONArray = JSONArray().apply {
        val pm = c.packageManager
        for (paket in DAMM_APPS) {
            val info = try { pm.getPackageInfo(paket, 0) } catch (_: Exception) { continue }
            val code = if (android.os.Build.VERSION.SDK_INT >= 28) info.longVersionCode else @Suppress("DEPRECATION") info.versionCode.toLong()
            put(JSONObject().put("paket", paket).put("name", appName(c, paket)).put("version", info.versionName ?: "").put("code", code))
        }
    }

    /** Alles hochladen; gibt eine Meldung zurück (wirft nie) */
    fun hochladen(c: Context, tage: Int = 14): String {
        init(c)
        letzterVersuch = System.currentTimeMillis()
        val z = zugang()
        val schule = if (z == null || !eingerichtet()) SchulZugang.lese(c)?.takeIf { schulNextcloud } else null
        if ((z == null || !eingerichtet()) && schule == null) return "Kein Webserver eingetragen und keine Schul-Nextcloud (DammTable).".also { meldung = it }
        return try {
            val dav = if (schule != null) WebDav(schule.dav, schule.benutzer, schule.passwort) else WebDav(adresse, z!!.first, z.second)
            val ordner = if (schule != null) schulOrdner(schule) else boardOrdner()
            hochladenNach(c, dav, ordner, tage, mitBericht = letzterTag != heute(), berichtOrdner = if (schule?.wurzel.isNullOrBlank()) ordner else "$ordner/$BERICHTE")
            letzterTag = heute()
            "Hochgeladen ${SimpleDateFormat("dd.MM. HH:mm", Locale.GERMAN).format(Date())} nach „$ordner“ (.csv, .json; .odt täglich).".also { meldung = it }
        } catch (e: Exception) {
            "Hochladen fehlgeschlagen: ${e.message}".also { meldung = it }
        }
    }

    /** Die drei Dateien in [ordner] legen (auch für den Test mit echtem Zugang); [mitBericht] = .odt dazu, nach [berichtOrdner] */
    fun hochladenNach(c: Context, dav: WebDav, ordner: String, tage: Int = 14, mitBericht: Boolean = true, berichtOrdner: String = ordner) {
        dav.ordner(ordner)
        // Bericht (.odt) nur einmal am Tag – stündlich reichen Rohdaten und Zusammenfassung für den Viewer
        if (mitBericht) {
            if (berichtOrdner != ordner) dav.ordner(berichtOrdner)
            dav.putAtomar("$berichtOrdner/${nutzungDateiname()}", c.nutzungBericht(tage), OdtBericht.MIME)
        }
        dav.putAtomar("$ordner/nutzung.csv", csv(c, tage).toByteArray(Charsets.UTF_8), "text/csv")
        dav.putAtomar("$ordner/nutzung.json", json(c, tage).toString(1).toByteArray(Charsets.UTF_8), "application/json")
    }
}
