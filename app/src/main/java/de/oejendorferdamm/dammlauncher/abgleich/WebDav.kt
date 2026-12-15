/*
 * DammLauncher – Copyright (C) 2026 Teyro – GNU GPL v3 oder neuer, siehe LICENSE
 */
package de.oejendorferdamm.dammlauncher.abgleich

import android.util.Base64
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

/**
 * Schlanker WebDAV-Zugriff (IServ & Co.) über HttpURLConnection: GET, PUT, MKCOL, MOVE, PROPFIND.
 * Nur HTTPS, die Zertifikatsprüfung des Systems bleibt immer an, Weiterleitungen werden nicht
 * verfolgt (Zugangsdaten sollen nie bei einer anderen Adresse landen).
 */
class WebDav(basis: String, benutzer: String, passwort: String) {
    private val basis: String = basis.trim().trimEnd('/')
    private val auth = "Basic " + Base64.encodeToString("$benutzer:$passwort".toByteArray(Charsets.UTF_8), Base64.NO_WRAP)

    init {
        // Nur im Testbuild: http zum eigenen Gerät (Test-Server im Emulator). Die Release-Version kennt nur https.
        val testLokal = de.oejendorferdamm.dammlauncher.BuildConfig.DEBUG && this.basis.startsWith("http://127.0.0.1:")
        if (!this.basis.startsWith("https://") && !testLokal) throw IOException("Nur sichere Adressen (https://) sind erlaubt.")
    }

    class Antwort(val code: Int, val daten: ByteArray?, val etag: String?)

    fun url(pfad: String): String = basis + "/" + pfad.split('/').filter { it.isNotEmpty() }.joinToString("/") {
        URLEncoder.encode(it, "UTF-8").replace("+", "%20")
    }

    private fun oeffne(pfad: String, methode: String): HttpURLConnection {
        val c = URL(url(pfad)).openConnection() as HttpURLConnection
        if (methode == "PROPFIND" || methode == "MKCOL" || methode == "MOVE") {
            // HttpURLConnection kennt diese Methoden nicht – über die Methode-Feld setzen
            try {
                val feld = HttpURLConnection::class.java.getDeclaredField("method")
                feld.isAccessible = true
                feld.set(c, methode)
            } catch (_: Exception) {
                c.requestMethod = "POST"
                c.setRequestProperty("X-HTTP-Method-Override", methode)
            }
        } else c.requestMethod = methode
        c.instanceFollowRedirects = false
        c.connectTimeout = 15_000
        c.readTimeout = 30_000
        c.useCaches = false
        c.setRequestProperty("Authorization", auth)
        c.setRequestProperty("User-Agent", "DammLauncher")
        return c
    }

    private fun pruefeCode(c: HttpURLConnection): Int {
        val code = c.responseCode
        when {
            code in 300..399 -> throw IOException("Server leitet weiter – Adresse prüfen (HTTP $code).")
            code == 401 -> throw IOException("Anmeldung abgelehnt – Benutzername/Passwort prüfen.")
            code == 403 -> throw IOException("Keine Berechtigung für diesen Ordner.")
        }
        return code
    }

    /**
     * Große Datei (Video) direkt in [ziel] streamen – nicht in den Speicher. Bei [etag] und unverändert: 304, nichts geladen.
     * Rückgabe: (HTTP-Code, neuer ETag). Erst fertig geladen wird die Datei umbenannt – nie ein halbes Video.
     */
    fun ladeDatei(pfad: String, ziel: java.io.File, etag: String? = null, max: Long = 200L * 1024 * 1024): Pair<Int, String?> {
        val c = oeffne(pfad, "GET")
        c.readTimeout = 60_000
        try {
            etag?.let { c.setRequestProperty("If-None-Match", it) }
            val code = pruefeCode(c)
            if (code != 200) return code to null
            val tmp = java.io.File(ziel.parentFile, ziel.name + ".tmp")
            var summe = 0L
            c.inputStream.use { ein -> tmp.outputStream().use { aus ->
                val puffer = ByteArray(64 * 1024)
                while (true) { val n = ein.read(puffer); if (n < 0) break; summe += n; if (summe > max) throw IOException("Datei ist zu groß"); aus.write(puffer, 0, n) }
            } }
            if (!tmp.renameTo(ziel)) { ziel.delete(); tmp.renameTo(ziel) }
            return 200 to c.getHeaderField("ETag")
        } finally {
            c.disconnect()
        }
    }

    /** Datei holen; bei [etag] und unverändert kommt Code 304 ohne Daten. 404 → Code 404. */
    fun get(pfad: String, etag: String? = null, max: Int = 30 * 1024 * 1024): Antwort {
        val c = oeffne(pfad, "GET")
        try {
            etag?.let { c.setRequestProperty("If-None-Match", it) }
            val code = pruefeCode(c)
            if (code == 304 || code == 404) return Antwort(code, null, null)
            if (code !in 200..299) throw IOException("Server antwortet mit Fehler $code.")
            val aus = ByteArrayOutputStream()
            c.inputStream.use { ein ->
                val puffer = ByteArray(32 * 1024)
                while (true) {
                    val n = ein.read(puffer)
                    if (n < 0) break
                    aus.write(puffer, 0, n)
                    if (aus.size() > max) throw IOException("Datei ist zu groß.")
                }
            }
            return Antwort(code, aus.toByteArray(), c.getHeaderField("ETag"))
        } finally {
            c.disconnect()
        }
    }

    fun put(pfad: String, daten: ByteArray, typ: String) {
        val c = oeffne(pfad, "PUT")
        try {
            c.doOutput = true
            c.setFixedLengthStreamingMode(daten.size)
            c.setRequestProperty("Content-Type", typ)
            c.outputStream.use { it.write(daten) }
            val code = pruefeCode(c)
            if (code !in 200..299) throw IOException("Hochladen fehlgeschlagen (HTTP $code).")
        } finally {
            c.disconnect()
        }
    }

    /** Ordner anlegen (auch verschachtelt); „gibt es schon“ ist kein Fehler. */
    fun ordner(pfad: String) {
        var bisher = ""
        for (teil in pfad.split('/').filter { it.isNotEmpty() }) {
            bisher = if (bisher.isEmpty()) teil else "$bisher/$teil"
            val code = roh("MKCOL", "$bisher/").first
            if (code !in 200..299 && code != 405 && code != 301) throw IOException("Ordner „$bisher“ lässt sich nicht anlegen (HTTP $code).")
        }
    }

    /** Umbenennen auf dem Server (ersetzt das Ziel) – macht das Hochladen atomar. */
    fun verschiebe(von: String, nach: String) {
        val code = roh("MOVE", von, mapOf("Destination" to url(nach), "Overwrite" to "T")).first
        if (code !in 200..299) throw IOException("Umbenennen fehlgeschlagen (HTTP $code).")
    }

    /** Hochladen erst als .tmp, dann umbenennen: andere Geräte sehen nie eine halbe Datei. */
    fun putAtomar(pfad: String, daten: ByteArray, typ: String) {
        val tmp = "$pfad.tmp"
        put(tmp, daten, typ)
        try { verschiebe(tmp, pfad) } catch (e: Exception) {
            // keine verwaiste .tmp liegen lassen; gemeldet wird der eigentliche Fehler
            try { roh("DELETE", tmp) } catch (_: Exception) {}
            throw e
        }
    }

    /** Gibt es den Pfad? */
    fun gibtEs(pfad: String): Boolean {
        val code = roh("PROPFIND", pfad, mapOf("Depth" to "0")).first
        return code == 207 || code in 200..299
    }

    /** Dateinamen in einem Ordner (PROPFIND, Tiefe 1); fehlt der Ordner, eine leere Liste. */
    fun liste(pfad: String): List<String> {
        val (code, daten) = roh("PROPFIND", pfad.trimEnd('/') + "/", mapOf("Depth" to "1"))
        if (code == 404) return emptyList()
        if (code != 207 && code !in 200..299) throw IOException("Ordner lässt sich nicht lesen (HTTP $code).")
        return namenAus(String(daten, Charsets.UTF_8))
    }

    /**
     * WebDAV-Methoden (MKCOL, MOVE, PROPFIND) direkt über TLS: Androids HttpURLConnection schickt sie trotz des
     * Reflection-Kniffs als GET (die Methode landet nur in der Hülle, nicht in der eigentlichen Verbindung) –
     * MKCOL gab so 404, MOVE tat nichts. Zertifikat und Rechnername prüft das System wie sonst auch.
     */
    private fun roh(methode: String, pfad: String, kopf: Map<String, String> = emptyMap(), max: Int = 2 * 1024 * 1024): Pair<Int, ByteArray> {
        val u = URL(url(pfad))
        val port = if (u.port > 0) u.port else u.defaultPort
        val roh = java.net.Socket().apply { connect(java.net.InetSocketAddress(u.host, port), 15_000); soTimeout = 30_000 }
        val s: java.net.Socket = if (u.protocol == "https") {
            val t = (javax.net.ssl.SSLSocketFactory.getDefault() as javax.net.ssl.SSLSocketFactory).createSocket(roh, u.host, port, true) as javax.net.ssl.SSLSocket
            t.startHandshake()
            if (!javax.net.ssl.HttpsURLConnection.getDefaultHostnameVerifier().verify(u.host, t.session)) { t.close(); throw IOException("Zertifikat passt nicht zu ${u.host}.") }
            t
        } else roh
        s.use {
            val anfrage = StringBuilder("$methode ${u.file} HTTP/1.1\r\n")
                .append("Host: ${u.host}${if (u.port > 0) ":${u.port}" else ""}\r\n").append("Authorization: $auth\r\n")
                .append("User-Agent: DammLauncher\r\nContent-Length: 0\r\nConnection: close\r\n")
            kopf.forEach { (k, v) -> anfrage.append("$k: $v\r\n") }
            it.getOutputStream().apply { write(anfrage.append("\r\n").toString().toByteArray(Charsets.UTF_8)); flush() }
            val aus = ByteArrayOutputStream()
            val puffer = ByteArray(16 * 1024)
            it.getInputStream().let { ein -> while (true) { val n = ein.read(puffer); if (n < 0) break; aus.write(puffer, 0, n); if (aus.size() > max) throw IOException("Antwort zu groß.") } }
            val (code, daten) = antwortLesen(aus.toByteArray())
            when {
                code in 300..399 -> throw IOException("Server leitet weiter – Adresse prüfen (HTTP $code).")
                code == 401 -> throw IOException("Anmeldung abgelehnt – Benutzername/Passwort prüfen.")
                code == 403 -> throw IOException("Keine Berechtigung für diesen Ordner.")
            }
            return code to daten
        }
    }

    companion object {
        /** HTTP/1.1-Antwort → (Code, Inhalt); versteht „Transfer-Encoding: chunked“ */
        fun antwortLesen(b: ByteArray): Pair<Int, ByteArray> {
            val text = String(b, Charsets.ISO_8859_1)
            val ende = text.indexOf("\r\n\r\n").takeIf { it >= 0 } ?: throw IOException("Antwort unvollständig.")
            val kopf = text.substring(0, ende)
            val code = kopf.substringBefore("\r\n").split(' ').getOrNull(1)?.toIntOrNull() ?: throw IOException("Antwort unverständlich.")
            var rest = text.substring(ende + 4)
            if (Regex("(?im)^transfer-encoding:\\s*chunked").containsMatchIn(kopf)) {
                val aus = StringBuilder()
                while (true) {
                    val zeile = rest.substringBefore("\r\n")
                    val n = zeile.substringBefore(';').trim().toIntOrNull(16) ?: break
                    if (n == 0) break
                    rest = rest.substring(zeile.length + 2)
                    aus.append(rest, 0, minOf(n, rest.length))
                    rest = if (rest.length >= n + 2) rest.substring(n + 2) else ""
                }
                rest = aus.toString()
            }
            return code to rest.toByteArray(Charsets.ISO_8859_1)
        }

        /** Dateinamen aus einer PROPFIND-Antwort (Ordner selbst und Unterordner nicht). */
        fun namenAus(xml: String): List<String> = Regex("<(?:[A-Za-z0-9]+:)?href>([^<]+)</(?:[A-Za-z0-9]+:)?href>", RegexOption.IGNORE_CASE)
            .findAll(xml).map { it.groupValues[1].trim() }
            .filter { !it.endsWith("/") }
            .map { java.net.URLDecoder.decode(it.substringAfterLast('/').replace("+", "%2B"), "UTF-8") }
            .filter { it.isNotEmpty() }
            .distinct().toList()
    }
}
