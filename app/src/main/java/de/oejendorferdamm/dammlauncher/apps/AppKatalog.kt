/*
 * DammLauncher – Copyright (C) 2026 Teyro – GNU GPL v3 oder neuer, siehe LICENSE
 */
package de.oejendorferdamm.dammlauncher.apps

import android.content.ComponentName
import android.content.Context
import android.content.pm.LauncherActivityInfo
import android.content.pm.LauncherApps
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.drawable.Drawable
import android.os.Handler
import android.os.Looper
import android.os.Process
import android.os.UserHandle
import android.util.LruCache
import de.oejendorferdamm.dammlauncher.konfig.KonfigSpeicher
import de.oejendorferdamm.dammlauncher.konfig.SymbolForm
import java.io.File
import java.text.Collator
import java.util.Locale
import java.util.concurrent.Executors

/** Eine startbare App: Name und Activity. */
data class AppInfo(val name: String, val komponente: ComponentName) {
    val paket get() = komponente.packageName
    val aktivitaet get() = komponente.className
}

/**
 * Alle Apps mit Startsymbol – über LauncherApps (für Launcher gedacht, braucht keine Rundum-
 * Berechtigung). Die Liste wird nur bei Paketänderungen neu geladen, Symbole werden in passender
 * Größe einmal gezeichnet und zwischengespeichert.
 */
object AppKatalog {
    private lateinit var la: LauncherApps
    private lateinit var kontext: Context
    private val haupt = Handler(Looper.getMainLooper())
    private val iconFaden = Executors.newSingleThreadExecutor { r -> Thread(r, "Icons").apply { priority = Thread.NORM_PRIORITY - 1 } }
    private val beobachter = ArrayList<(entfernt: String?) -> Unit>()
    private val wartend = HashMap<String, ArrayList<(Bitmap?) -> Unit>>()

    @Volatile
    var apps: List<AppInfo> = emptyList()
        private set
    private var nachKomponente: Map<ComponentName, AppInfo> = emptyMap()

    /** Symbole: Schlüssel = Komponente bzw. Datei + Größe; höchstens 40 MB bzw. ein Achtel des App-Speichers. */
    private val cache = object : LruCache<String, Bitmap>(minOf(40L * 1024 * 1024, Runtime.getRuntime().maxMemory() / 8).toInt()) {
        override fun sizeOf(key: String, value: Bitmap) = value.byteCount
    }

    fun init(context: Context) {
        if (::la.isInitialized) return
        kontext = context.applicationContext
        la = kontext.getSystemService(LauncherApps::class.java)
        laden()
        la.registerCallback(object : LauncherApps.Callback() {
            override fun onPackageRemoved(p: String, u: UserHandle) = geaendert(p, entfernt = true)
            override fun onPackageAdded(p: String, u: UserHandle) = geaendert(p, entfernt = false)
            override fun onPackageChanged(p: String, u: UserHandle) = geaendert(p, entfernt = false)
            override fun onPackagesAvailable(p: Array<out String>, u: UserHandle, r: Boolean) = geaendert(null, false)
            override fun onPackagesUnavailable(p: Array<out String>, u: UserHandle, r: Boolean) = geaendert(null, false)
        }, haupt)
    }

    private fun laden() {
        val liste = try {
            la.getActivityList(null, Process.myUserHandle())
        } catch (_: Exception) {
            emptyList<LauncherActivityInfo>()
        }
        val collator = Collator.getInstance(Locale.GERMAN)
        apps = liste.filter { it.componentName.packageName != kontext.packageName }
            .map { AppInfo(it.label?.toString()?.trim().orEmpty().ifEmpty { it.componentName.packageName }, it.componentName) }
            .sortedWith { a, b -> collator.compare(a.name, b.name) }
        nachKomponente = apps.associateBy { it.komponente }
    }

    private fun geaendert(paket: String?, entfernt: Boolean) {
        laden()
        // Symbole dieses Pakets neu zeichnen lassen
        cache.snapshot().keys.filter { paket == null || it.startsWith("$paket/") }.forEach { cache.remove(it) }
        val liste = synchronized(beobachter) { beobachter.toList() }
        liste.forEach { it(if (entfernt) paket else null) }
    }

    fun beobachte(b: (String?) -> Unit) = synchronized(beobachter) { beobachter.add(b) }
    fun vergiss(b: (String?) -> Unit) = synchronized(beobachter) { beobachter.remove(b) }

    fun finde(paket: String, aktivitaet: String): AppInfo? = nachKomponente[ComponentName(paket, aktivitaet)]
    fun istDa(paket: String, aktivitaet: String) = finde(paket, aktivitaet) != null

    fun starte(app: ComponentName, quelle: android.graphics.Rect?): Boolean = if (de.oejendorferdamm.dammlauncher.sperre.AppSperren.blockiert(kontext, app.packageName)) true else try {
        // Ohne Animationen startet die App sofort (kein Aufzoomen – spart auf älteren Boards spürbar Zeit)
        val optionen = if (de.oejendorferdamm.dammlauncher.ui.Leistung.animationen) null else android.app.ActivityOptions.makeCustomAnimation(kontext, 0, 0).toBundle()
        try {
            la.startMainActivity(app, Process.myUserHandle(), quelle, optionen)
        } catch (_: Exception) {
            // Kein Startsymbol (z. B. das Quellen-Fenster des Boards): direkt als Aktivität öffnen
            kontext.startActivity(android.content.Intent().setComponent(app).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK), optionen)
        }
        try { de.oejendorferdamm.dammlauncher.konfig.Geraet.merkeStart(schluessel(app)) } catch (_: Exception) {}
        de.oejendorferdamm.dammlauncher.nutzung.Nutzung.appStart(app.packageName)
        true
    } catch (_: Exception) {
        false
    }

    fun schluessel(app: ComponentName) = "${app.packageName}/${app.className}"

    /** Die am häufigsten gestarteten (sichtbaren) Apps, höchstens [anzahl]. */
    fun haeufig(anzahl: Int, sichtbar: (AppInfo) -> Boolean): List<AppInfo> =
        de.oejendorferdamm.dammlauncher.konfig.Geraet.starts().entries.sortedByDescending { it.value }
            .mapNotNull { (k, _) -> ComponentName.unflattenFromString(k)?.let { nachKomponente[it] } }
            .filter(sichtbar).take(anzahl)

    fun zeigeAppInfo(app: ComponentName) = try {
        la.startAppDetailsActivity(app, Process.myUserHandle(), null, null)
    } catch (_: Exception) {
    }

    /** Originalsymbol einer App als Drawable (im Hintergrund aufrufen). */
    fun originalIcon(app: ComponentName): Drawable? = try {
        val dpi = kontext.resources.displayMetrics.densityDpi
        la.resolveActivity(android.content.Intent().setComponent(app), Process.myUserHandle())?.getIcon(dpi)
    } catch (_: Exception) {
        null
    }

    /**
     * Symbol in [groesse] px liefern. Steht es im Zwischenspeicher, sofort; sonst wird es im
     * Hintergrund gezeichnet und [fertig] auf dem Haupt-Faden aufgerufen. [eigenes] = eigene Symboldatei.
     */
    /**
     * Form der Symbole ([SymbolForm]) – wird beim Zeichnen angewandt. Geändert: Zwischenspeicher
     * leeren, die Zellen laden dann neu (ihr Schlüssel enthält die Form).
     */
    @Volatile
    var form: String = SymbolForm.ORIGINAL
        set(v) {
            if (field == v) return
            field = v
            cache.evictAll()
        }

    fun icon(app: ComponentName, eigenes: String?, groesse: Int, fertig: (Bitmap?) -> Unit): Bitmap? {
        val g = groesse.coerceIn(16, 512)
        val f = form
        val schluessel = (eigenes ?: "${app.packageName}/${app.className}") + "@" + g + if (eigenes == null) "#$f" else ""
        cache.get(schluessel)?.let { return it }
        // Wird dasselbe Symbol schon gezeichnet (z. B. viele gleich große Zellen), nur mitwarten
        synchronized(wartend) {
            wartend[schluessel]?.let { it.add(fertig); return null }
            wartend[schluessel] = arrayListOf(fertig)
        }
        iconFaden.execute {
            val b = try {
                if (eigenes != null) ladeDatei(File(KonfigSpeicher.iconOrdner, eigenes), g) else originalIcon(app)?.let { zeichne(it, g, f) }
            } catch (_: Throwable) {
                null
            }
            if (b != null) cache.put(schluessel, b)
            val alle = synchronized(wartend) { wartend.remove(schluessel) }.orEmpty()
            haupt.post { alle.forEach { it(b) } }
        }
        return null
    }

    fun zeichne(d: Drawable, g: Int, form: String = SymbolForm.ORIGINAL): Bitmap {
        val b = Bitmap.createBitmap(g, g, Bitmap.Config.ARGB_8888)
        val c = Canvas(b)
        if (form == SymbolForm.ORIGINAL) {
            d.setBounds(0, 0, g, g)
            d.draw(c)
            return b
        }
        // Einheitliche Form wie bei Android 15: Kreis oder abgerundetes Quadrat
        val pfad = android.graphics.Path().apply {
            val f = android.graphics.RectF(0f, 0f, g.toFloat(), g.toFloat())
            if (form == SymbolForm.KREIS) addOval(f, android.graphics.Path.Direction.CW) else addRoundRect(f, g * 0.3f, g * 0.3f, android.graphics.Path.Direction.CW)
        }
        c.clipPath(pfad)
        if (d is android.graphics.drawable.AdaptiveIconDrawable) {
            // Ebenen sind 108 Einheiten groß, sichtbar sind 72: also ein Viertel über den Rand hinaus
            val rand = g / 4
            d.background?.let { it.setBounds(-rand, -rand, g + rand, g + rand); it.draw(c) }
            d.foreground?.let { it.setBounds(-rand, -rand, g + rand, g + rand); it.draw(c) }
        } else {
            // Altes Symbol: auf eine helle Fläche, etwas kleiner
            c.drawColor(0xFFF5F7FA.toInt())
            val innen = (g * 0.16f).toInt()
            d.setBounds(innen, innen, g - innen, g - innen)
            d.draw(c)
        }
        return b
    }

    private fun ladeDatei(f: File, g: Int): Bitmap? {
        if (!f.exists()) return null
        // nur so groß laden wie nötig (ein Symbol kann ein großes Foto sein)
        val masse = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(f.absolutePath, masse)
        if (masse.outWidth <= 0 || masse.outHeight <= 0) return null
        var probe = 1
        while (masse.outWidth / (probe * 2) >= g && masse.outHeight / (probe * 2) >= g) probe *= 2
        val roh = BitmapFactory.decodeFile(f.absolutePath, BitmapFactory.Options().apply { inSampleSize = probe }) ?: return null
        if (roh.width == g && roh.height == g) return roh
        // Seitenverhältnis bleibt, in ein Quadrat eingepasst
        val b = Bitmap.createBitmap(g, g, Bitmap.Config.ARGB_8888)
        val k = minOf(g.toFloat() / roh.width, g.toFloat() / roh.height)
        val w = roh.width * k
        val h = roh.height * k
        Canvas(b).drawBitmap(roh, null, android.graphics.RectF((g - w) / 2, (g - h) / 2, (g + w) / 2, (g + h) / 2), android.graphics.Paint(android.graphics.Paint.FILTER_BITMAP_FLAG))
        roh.recycle()
        return b
    }

    fun cacheLeeren() = cache.evictAll()
}
