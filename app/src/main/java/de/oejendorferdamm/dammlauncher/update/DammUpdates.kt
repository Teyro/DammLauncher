/*
 * DammLauncher – Copyright (C) 2026 Teyro – GNU GPL v3 oder neuer, siehe LICENSE
 */
package de.oejendorferdamm.dammlauncher.update

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInfo
import android.content.pm.PackageInstaller
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import de.oejendorferdamm.dammlauncher.BuildConfig
import de.oejendorferdamm.dammlauncher.konfig.DammBrowser
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

/**
 * Updates für alle Damm-Apps auf diesem Board – gesammelt im DammLauncher, damit jede App nicht selbst sucht.
 *
 * Woher: Versionen und Dateien aus dem Damm-F-Droid-Repo (eine Anfrage für alle Apps, GitHub Pages, kein API-Limit –
 * wichtig, weil viele Boards hinter einer Schul-Adresse stehen). DammTable ist dort nicht drin: seine Version steht im
 * öffentlichen version.json, die entschlüsselte Datei gibt DammTable selbst über seinen geschützten Anschluss heraus
 * (der Schlüssel bleibt in DammTable).
 * Sicherheit: von selbst nur Apps, die schon installiert sind ([neu] nur auf Knopfdruck); die neue Datei muss dasselbe Paket,
 * eine höhere Version und dieselbe Signatur wie die installierte App haben – bei einer noch fehlenden App die des DammLaunchers
 * (alle Damm-Apps haben denselben Schlüssel) –, bei F-Droid zusätzlich die SHA-256 aus dem Index.
 * Installiert wird über den PackageInstaller, eine App nach der anderen. Bis Android 11 fragt Android je App „Installieren?“,
 * ab Android 12 geht es ohne Rückfrage, sobald der DammLauncher die App einmal selbst aktualisiert hat.
 */
object DammUpdates {
    data class App(val name: String, val paket: String)

    /** Reihenfolge = Reihenfolge der Installation (der Launcher selbst läuft über [Update], mit 7-Tage-Sperre) */
    val APPS = listOf(
        App("DammTable", "de.oejendorferdamm.dammtable"),
        App("DammBoard", "de.oejendorferdamm.dammboard"),
        App("DammZeit", "de.oejendorferdamm.dammzeit"),
        App("DammZahlen", "de.oejendorferdamm.dammzahlen"),
        App("DammBlitz", "de.oejendorferdamm.dammblitz"),
        App("DammKeyboard", "de.oejendorferdamm.dammkeyboard"),
        App("DammBrowser FF", DammBrowser.FF),
        App("DammBrowser WebView", DammBrowser.WEBVIEW),
    )

    private const val REPO = "https://teyro.github.io/damm-fdroid/repo/"
    private const val TABLE_VERSION = "https://raw.githubusercontent.com/Teyro/DammTable-Updates/main/version.json"
    private val TABLE_APK = Uri.parse("content://de.oejendorferdamm.dammtable.stundenplan/update.apk")
    private const val MAX_APK = 150L * 1024 * 1024
    private const val MAX_INDEX = 4 * 1024 * 1024

    /** Stand einer installierten App: [neu] = neuere Version (null = aktuell bzw. unbekannt) */
    data class Stand(val app: App, val installiert: String, val neu: String?, val apk: String = "", val sha256: String = "", val groesse: Long = 0)

    @Volatile var letzteStaende: List<Stand> = emptyList(); private set
    @Volatile var meldung = ""

    fun installiert(c: Context, paket: String): PackageInfo? = try { c.packageManager.getPackageInfo(paket, 0) } catch (_: Exception) { null }

    private fun index(): JSONObject? = try { JSONObject(text(REPO + "index-v1.json", MAX_INDEX)).optJSONObject("packages") } catch (_: Exception) { null }

    /** Neueste Datei, die auf diesen Prozessor passt – DammBrowser FF hat je Prozessor-Art eine; die beste Art ([abis] vorne) gewinnt */
    fun passende(dateien: JSONArray?, abis: List<String>): JSONObject? {
        fun rang(o: JSONObject): Int {
            val arten = o.optJSONArray("nativecode") ?: return 0
            return (0 until arten.length()).map { abis.indexOf(arten.optString(it)) }.filter { it >= 0 }.minOrNull() ?: -1
        }
        return (0 until (dateien?.length() ?: 0)).mapNotNull { dateien!!.optJSONObject(it) }.filter { rang(it) >= 0 }
            .sortedWith(compareByDescending<JSONObject> { it.optLong("versionCode") }.thenBy { rang(it) }).firstOrNull()
    }
    private val abis get() = Build.SUPPORTED_ABIS.toList()

    /** Alle installierten Damm-Apps mit verfügbarer Version (im Hintergrund aufrufen); wirft nie */
    fun pruefen(c: Context): List<Stand> {
        val index = index() ?: return emptyList<Stand>().also { letzteStaende = it; meldung = "Damm-Apps: Update-Verzeichnis nicht erreichbar." }
        val staende = APPS.mapNotNull { app ->
            val info = installiert(c, app.paket) ?: return@mapNotNull null
            val drin = info.versionName ?: ""
            if (app.name == "DammTable") {
                val v = try { JSONObject(text(TABLE_VERSION, 64 * 1024)).optString("version") } catch (_: Exception) { "" }
                Stand(app, drin, v.takeIf { it.isNotBlank() && Update.istNeuer(it, drin) })
            } else {
                val neueste = passende(index.optJSONArray(app.paket), abis)
                val v = neueste?.optString("versionName").orEmpty()
                if (neueste != null && v.isNotBlank() && Update.istNeuer(v, drin))
                    Stand(app, drin, v, neueste.optString("apkName"), neueste.optString("hash"), neueste.optLong("size"))
                else Stand(app, drin, null)
            }
        }
        letzteStaende = staende
        return staende
    }

    /** Noch nicht installierte App laden (im Hintergrund aufrufen); null = bereit zum Installieren, sonst der Fehler */
    fun neu(c: Context, app: App): String? = synchronized(ladeSperre) {
        val index = index() ?: return@synchronized "Update-Verzeichnis nicht erreichbar."
        val o = passende(index.optJSONArray(app.paket), abis) ?: return@synchronized "${app.name} gibt es für dieses Board nicht."
        laden(c, Stand(app, "", o.optString("versionName"), o.optString("apkName"), o.optString("hash"), o.optLong("size")))
    }

    fun datei(c: Context, paket: String) = File(File(c.cacheDir, "damm").apply { mkdirs() }, "$paket.apk")

    /** Neue Version laden und prüfen; null = bereit zum Installieren, sonst der Fehler */
    fun laden(c: Context, s: Stand): String? {
        val ziel = datei(c, s.app.paket)
        return try {
            if (s.app.name == "DammTable") {
                // DammTable lädt und entschlüsselt selbst (dauert etwas) – wir lesen nur die fertige Datei
                (c.contentResolver.openInputStream(TABLE_APK) ?: throw IOException("DammTable gibt kein Update heraus")).use { ein ->
                    ziel.outputStream().use { aus -> kopieren(ein, aus) }
                }
            } else {
                if (!Regex("[A-Za-z0-9._-]+\\.apk").matches(s.apk)) throw IOException("Ungültiger Dateiname im Index")
                herunterladen(REPO + s.apk, ziel)
                if (s.groesse > 0 && ziel.length() != s.groesse) throw IOException("Download unvollständig")
                if (s.sha256.isNotBlank() && sha256(ziel) != s.sha256.lowercase()) throw IOException("Prüfsumme stimmt nicht")
            }
            if (!signaturPasst(c, ziel, s.app.paket)) throw IOException("Signatur oder Version passt nicht")
            null
        } catch (e: Exception) {
            ziel.delete()
            "${s.app.name}: ${e.message ?: "Laden fehlgeschlagen"}"
        }
    }

    /** Fertig geladene, noch neuere Versionen (Pakete) */
    fun bereit(c: Context): List<String> = APPS.map { it.paket }.filter { p ->
        val f = datei(c, p)
        f.exists() && signaturPasst(c, f, p).also { if (!it) f.delete() }
    }

    private val ladeSperre = Any()

    /** Prüfen und alle neuen Versionen schon laden (im Hintergrund); gibt eine kurze Meldung zurück.
     *  Eigene Sperre: das Installieren (Hauptfaden) darf nie auf einen laufenden Download warten. */
    fun vorladen(c: Context): String = synchronized(ladeSperre) {
        val alle = pruefen(c)
        if (alle.isEmpty()) return@synchronized meldung.ifEmpty { "Keine weitere Damm-App installiert." }
        val neu = alle.filter { it.neu != null }
        if (neu.isEmpty()) return@synchronized "Alle Damm-Apps sind aktuell.".also { meldung = it }
        val fehler = neu.mapNotNull { s -> if (datei(c, s.app.paket).exists() && signaturPasst(c, datei(c, s.app.paket), s.app.paket)) null else laden(c, s) }
        (if (fehler.isEmpty()) "Bereit: " + neu.joinToString { "${it.app.name} ${it.neu}" } else fehler.joinToString("\n")).also { meldung = it }
    }

    // ---- Installieren: eine App nach der anderen (InstallErgebnis meldet, dann kommt die nächste)

    private val warteschlange = ArrayDeque<String>()
    @Volatile private var laeuft = false
    private var begonnen = 0L

    /** Prüfen und Kopieren dauert bei großen Dateien (DammBrowser FF: 90 MB) Sekunden – nie auf dem Haupt-Faden */
    private val arbeiter = java.util.concurrent.Executors.newSingleThreadExecutor()

    /** Alles Bereite installieren */
    fun installieren(c: Context) = arbeiter.execute {
        // Android meldet nichts, wenn jemand die Rückfrage mit „Home“ verlässt – nach 10 Minuten gilt sie als erledigt
        if (laeuft && android.os.SystemClock.elapsedRealtime() - begonnen < 10 * 60_000L) return@execute
        warteschlange.clear()
        warteschlange.addAll(bereit(c))
        weiter(c)
    }

    private fun weiter(c: Context) {
        while (true) {
            val paket = warteschlange.removeFirstOrNull() ?: run { laeuft = false; return }
            try {
                laeuft = true
                begonnen = android.os.SystemClock.elapsedRealtime()
                einspielen(c, paket)
                return
            } catch (e: Exception) {
                meldung = "Installation nicht möglich: ${e.message}"
                datei(c, paket).delete()
            }
        }
    }

    /** Antwort des PackageInstallers zu einer Damm-App: Datei weg, nächste App */
    fun fertig(c: Context, paket: String, erfolg: Boolean, text: String?) = arbeiter.execute {
        datei(c, paket).delete()
        if (!erfolg) meldung = "${APPS.firstOrNull { it.paket == paket }?.name ?: paket}: ${text ?: "nicht installiert"}"
        laeuft = false
        weiter(c)
    }

    private fun einspielen(c: Context, paket: String) {
        val apk = datei(c, paket)
        if (!signaturPasst(c, apk, paket)) throw IOException("Datei fehlt oder ist nicht korrekt signiert")
        val installer = c.packageManager.packageInstaller
        val p = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply {
            setAppPackageName(paket)
            if (Build.VERSION.SDK_INT >= 31) setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED)
        }
        val id = installer.createSession(p)
        try {
            installer.openSession(id).use { sitzung ->
                sitzung.openWrite("$paket.apk", 0, apk.length()).use { aus ->
                    apk.inputStream().use { it.copyTo(aus) }
                    sitzung.fsync(aus)
                }
                val flags = PendingIntent.FLAG_UPDATE_CURRENT or (if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0)
                val antwort = PendingIntent.getBroadcast(c, id, Intent(c, InstallErgebnis::class.java).putExtra(InstallErgebnis.PAKET, paket), flags)
                sitzung.commit(antwort.intentSender)
            }
        } catch (e: Exception) {
            try { installer.abandonSession(id) } catch (_: Exception) {}
            throw e
        }
    }

    // ---- Hilfen

    /** Gleiches Paket, höhere Version, gleiche Signatur wie die installierte App; fehlt sie noch: die Signatur des DammLaunchers */
    @Suppress("DEPRECATION")
    fun signaturPasst(c: Context, apk: File, paket: String): Boolean = try {
        val pm = c.packageManager
        val flags = if (Build.VERSION.SDK_INT >= 28) PackageManager.GET_SIGNING_CERTIFICATES else PackageManager.GET_SIGNATURES
        val neu = pm.getPackageArchiveInfo(apk.absolutePath, flags)
        val alt = try { pm.getPackageInfo(paket, flags) } catch (_: PackageManager.NameNotFoundException) { null }
        val muster = abdruecke(alt ?: pm.getPackageInfo(c.packageName, flags))
        neu != null && neu.packageName == paket && (alt == null || code(neu) > code(alt)) && muster.isNotEmpty() &&
            // Testversionen haben einen anderen Schlüssel als die veröffentlichten Apps
            (abdruecke(neu) == muster || BuildConfig.DEBUG && alt == null)
    } catch (_: Exception) {
        false
    }

    @Suppress("DEPRECATION")
    private fun code(p: PackageInfo): Long = if (Build.VERSION.SDK_INT >= 28) p.longVersionCode else p.versionCode.toLong()

    @Suppress("DEPRECATION")
    private fun abdruecke(p: PackageInfo): Set<String> {
        val sig = if (Build.VERSION.SDK_INT >= 28) p.signingInfo?.let { if (it.hasMultipleSigners()) it.apkContentsSigners else it.signingCertificateHistory } else p.signatures
        return sig.orEmpty().map { s -> MessageDigest.getInstance("SHA-256").digest(s.toByteArray()).joinToString("") { "%02x".format(it) } }.toSet()
    }

    private fun sha256(f: File): String {
        val md = MessageDigest.getInstance("SHA-256")
        f.inputStream().use { ein -> val b = ByteArray(64 * 1024); while (true) { val n = ein.read(b); if (n < 0) break; md.update(b, 0, n) } }
        return md.digest().joinToString("") { "%02x".format(it) }
    }

    private fun kopieren(ein: java.io.InputStream, aus: java.io.OutputStream) {
        val b = ByteArray(64 * 1024)
        var gelesen = 0L
        while (true) {
            val n = ein.read(b)
            if (n < 0) break
            gelesen += n
            if (gelesen > MAX_APK) throw IOException("Datei ist unerwartet groß")
            aus.write(b, 0, n)
        }
    }

    /** Nur https, nur GitHub (Pages, raw) – Weiterleitungen ebenso */
    private fun verbinden(adresse: String): HttpURLConnection {
        var url = URL(adresse)
        repeat(5) {
            if (url.protocol != "https" || !(url.host == "teyro.github.io" || url.host == "raw.githubusercontent.com")) throw IOException("Unerwartete Adresse")
            val c = url.openConnection() as HttpURLConnection
            c.instanceFollowRedirects = false
            c.connectTimeout = 15_000
            c.readTimeout = 30_000
            c.setRequestProperty("User-Agent", "DammLauncher")
            c.setRequestProperty("Cache-Control", "no-cache")
            val code = c.responseCode
            if (code in 300..399) {
                url = URL(url, c.getHeaderField("Location") ?: throw IOException("Weiterleitung ohne Ziel"))
                c.disconnect()
                return@repeat
            }
            if (code != 200) { c.disconnect(); throw IOException("HTTP $code") }
            return c
        }
        throw IOException("Zu viele Weiterleitungen")
    }

    private fun text(adresse: String, max: Int): String {
        val c = verbinden(adresse)
        try {
            val aus = java.io.ByteArrayOutputStream()
            c.inputStream.use { ein -> val b = ByteArray(16 * 1024); while (true) { val n = ein.read(b); if (n < 0) break; aus.write(b, 0, n); if (aus.size() > max) throw IOException("Antwort zu groß") } }
            return aus.toString("UTF-8")
        } finally {
            c.disconnect()
        }
    }

    private fun herunterladen(adresse: String, ziel: File) {
        val c = verbinden(adresse)
        try {
            c.inputStream.use { ein -> ziel.outputStream().use { aus -> kopieren(ein, aus) } }
        } finally {
            c.disconnect()
        }
    }
}
