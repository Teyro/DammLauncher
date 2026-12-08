/*
 * DammLauncher – Copyright (C) 2026 Teyro – GNU GPL v3 oder neuer, siehe LICENSE
 */
package de.oejendorferdamm.dammlauncher.mitteilung

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.provider.Settings
import android.text.Html
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors

/**
 * Zeigt Mitteilungen aus dem Dashboard über allem, was gerade läuft (Fenster „über anderen Apps“).
 * Normale Mitteilung: mittig, Bildschirm abgedunkelt, mit „OK“ wegklicken. Wichtige: roter Rahmen oben,
 * nicht wegklickbar, das Board bleibt darunter bedienbar. Schaut alle 2 Minuten in der Nextcloud nach.
 */
class MitteilungDienst : Service() {
    private val haupt = Handler(Looper.getMainLooper())
    private val netz = Executors.newSingleThreadExecutor()
    private var fenster: View? = null
    private var gezeigt: String? = null
    private val wm get() = getSystemService(WindowManager::class.java)

    private val takt = object : Runnable {
        override fun run() {
            if (Mitteilungen.faellig()) netz.execute { if (Mitteilungen.abrufen(applicationContext)) haupt.post { pruefen() } }
            pruefen()
            haupt.postDelayed(this, 15_000L)
        }
    }

    private val genau = Runnable { pruefen() }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        try {
            startForeground(2, hinweis())
        } catch (_: Exception) {
            stopSelf(); return START_NOT_STICKY
        }
        Mitteilungen.init(this)
        laufend = true
        dienst = this
        haupt.removeCallbacks(takt)
        haupt.post(takt)
        return START_STICKY
    }

    override fun onDestroy() {
        haupt.removeCallbacks(takt)
        haupt.removeCallbacks(genau)
        weg()
        getSystemService(NotificationManager::class.java)?.let { nm -> gemeldet.values.forEach(nm::cancel) }
        netz.shutdownNow()
        laufend = false
        if (dienst === this) dienst = null
        super.onDestroy()
    }

    private fun hinweis(): Notification {
        getSystemService(NotificationManager::class.java)?.createNotificationChannel(NotificationChannel(KANAL, "Mitteilungen der Schule", NotificationManager.IMPORTANCE_MIN).apply { setShowBadge(false) })
        return Notification.Builder(this, KANAL).setSmallIcon(android.R.drawable.ic_dialog_info)
            .setContentTitle("Mitteilungen der Schule").setContentText("Zeigt Mitteilungen aus dem DammDashboard an.").setOngoing(true).build()
    }

    /** Systembenachrichtigungen erlaubt? (ab Android 13 nur mit Erlaubnis; Kanal nicht abgeschaltet) */
    private fun benachrichtigenErlaubt(wichtig: Boolean): Boolean {
        val nm = getSystemService(NotificationManager::class.java) ?: return false
        if (!nm.areNotificationsEnabled()) return false
        kanaele(nm)
        return (nm.getNotificationChannel(if (wichtig) KANAL_WICHTIG else KANAL_NORMAL)?.importance ?: 0) != NotificationManager.IMPORTANCE_NONE
    }

    private fun kanaele(nm: NotificationManager) {
        nm.createNotificationChannel(NotificationChannel(KANAL_WICHTIG, "Mitteilung – wichtig", NotificationManager.IMPORTANCE_HIGH).apply { description = "Wichtige Mitteilungen aus dem DammDashboard (mit Ton, oben eingeblendet)" })
        nm.createNotificationChannel(NotificationChannel(KANAL_NORMAL, "Mitteilung – normal", NotificationManager.IMPORTANCE_DEFAULT).apply { description = "Mitteilungen aus dem DammDashboard" })
    }

    /** Als Benachrichtigung gezeigte Mitteilungen (id → Benachrichtigungs-Nummer) */
    private val gemeldet = HashMap<String, Int>()

    private fun melden(m: Mitteilungen.Mitteilung) {
        val nm = getSystemService(NotificationManager::class.java) ?: return
        val text = Html.fromHtml(m.html, Html.FROM_HTML_MODE_LEGACY)
        val nr = 1000 + (m.id.hashCode() and 0xFFFF)
        val b = Notification.Builder(this, if (m.wichtig) KANAL_WICHTIG else KANAL_NORMAL)
            .setSmallIcon(android.R.drawable.ic_dialog_info)
            .setContentTitle(m.titel.ifBlank { if (m.wichtig) "Wichtige Mitteilung" else "Mitteilung" })
            .setContentText(text)
            .setStyle(Notification.BigTextStyle().bigText(text))
            .setSubText(m.autor.ifBlank { null })
            .setCategory(if (m.wichtig) Notification.CATEGORY_ALARM else Notification.CATEGORY_MESSAGE)
            .setOngoing(m.wichtig) // wichtig: nicht wegwischbar, verschwindet am Ende von selbst
            .setTimeoutAfter(maxOf(1_000L, m.bis - System.currentTimeMillis()))
        if (m.wichtig) b.setColor(android.graphics.Color.parseColor("#E01E3C"))
        try { nm.notify(nr, b.build()); gemeldet[m.id] = nr } catch (_: Exception) { /* dann beim nächsten Takt das Fenster */ }
    }

    /** Passende Mitteilungen zeigen (Benachrichtigung, sonst Fenster), beendete wegnehmen */
    private fun pruefen() {
        val alle = Mitteilungen.aktiv(Mitteilungen.liste(), System.currentTimeMillis(), Mitteilungen.haus, Mitteilungen.ordner, Mitteilungen.quittiert())
        // Benachrichtigungen: neue melden, beendete/gelöschte zurücknehmen
        val nm = getSystemService(NotificationManager::class.java)
        val alsMeldung = alle.filter { !it.fenster && benachrichtigenErlaubt(it.wichtig) }
        for ((id, nr) in gemeldet.toMap()) if (alsMeldung.none { it.id == id }) { nm?.cancel(nr); gemeldet.remove(id) }
        alsMeldung.filter { it.id !in gemeldet }.forEach(::melden)
        // Fenster: gewünscht oder als Rückfall, wenn Benachrichtigungen nicht gehen
        val l = alle.filter { it.id !in gemeldet }
        val m = l.firstOrNull()
        val schluessel = m?.let { "${it.id}|${l.size}|${it.bis}" }
        // genau zum nächsten Beginn/Ende noch einmal prüfen (nicht erst im 15-s-Takt)
        haupt.removeCallbacks(genau)
        Mitteilungen.naechsteAenderung(Mitteilungen.liste(), System.currentTimeMillis(), Mitteilungen.haus, Mitteilungen.ordner)
            ?.let { haupt.postDelayed(genau, maxOf(200L, it - System.currentTimeMillis() + 300L)) }
        // nichts mehr als Fenster: altes Fenster immer wegnehmen (auch wenn „gezeigt“ gerade zurückgesetzt wurde)
        if (schluessel != null && schluessel == gezeigt && fenster != null) return
        weg()
        if (m == null || !Settings.canDrawOverlays(this)) return
        zeigen(m, l.size)
        gezeigt = schluessel
    }

    private fun weg() {
        fenster?.let { try { wm?.removeView(it) } catch (_: Exception) {} }
        fenster = null
        gezeigt = null
    }

    private val Int.dp get() = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, toFloat(), resources.displayMetrics).toInt()
    private fun text(t: CharSequence, sp: Float, farbe: Int, fett: Boolean = false) = TextView(this).apply {
        text = t; setTextSize(TypedValue.COMPLEX_UNIT_SP, sp); setTextColor(farbe); if (fett) typeface = Typeface.DEFAULT_BOLD
    }

    private fun zeigen(m: Mitteilungen.Mitteilung, anzahl: Int) {
        val dm = resources.displayMetrics
        val breite = minOf(dm.widthPixels * 85 / 100, 960.dp)
        val uhr = SimpleDateFormat("HH:mm", Locale.GERMAN)
        val karte = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(24.dp, 18.dp, 24.dp, 18.dp)
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#1C1E21")); cornerRadius = 22.dp.toFloat()
                if (m.wichtig) setStroke(5.dp, Color.parseColor("#E01E3C"))
            }
            elevation = 12.dp.toFloat()
        }
        val kopf = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        kopf.addView(text(if (m.wichtig) "❗ Wichtige Mitteilung" else "📣 Mitteilung", 16f, Color.parseColor("#A0A6AE"), true), LinearLayout.LayoutParams(0, -2, 1f))
        kopf.addView(text(listOfNotNull(m.autor.ifBlank { null }, "bis ${uhr.format(Date(m.bis))} Uhr", if (anzahl > 1) "1 von $anzahl" else null).joinToString(" · "), 16f, Color.parseColor("#A0A6AE")))
        karte.addView(kopf)
        if (m.titel.isNotBlank()) karte.addView(text(m.titel, 32f, Color.WHITE, true).apply { setPadding(0, 10.dp, 0, 4.dp) })
        val inhalt = text(Html.fromHtml(m.html, Html.FROM_HTML_MODE_LEGACY), 26f, Color.parseColor("#1F2124")).apply {
            setLineSpacing(0f, 1.15f)
            setPadding(18.dp, 14.dp, 18.dp, 14.dp)
            background = GradientDrawable().apply { setColor(Color.WHITE); cornerRadius = 14.dp.toFloat() }
        }
        val rollen = ScrollView(this).apply { addView(inhalt) }
        val hoeheMax = dm.heightPixels * (if (m.wichtig) 35 else 60) / 100
        karte.addView(object : FrameLayout(this) {
            override fun onMeasure(w: Int, h: Int) = super.onMeasure(w, View.MeasureSpec.makeMeasureSpec(hoeheMax, View.MeasureSpec.AT_MOST))
        }.apply { addView(rollen) }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = 10.dp })
        if (!m.wichtig) {
            val ok = text("OK", 22f, Color.WHITE, true).apply {
                gravity = Gravity.CENTER
                setPadding(44.dp, 12.dp, 44.dp, 12.dp)
                background = GradientDrawable().apply { setColor(Color.parseColor("#E01E3C")); cornerRadius = 40.dp.toFloat() }
                isClickable = true
                setOnClickListener { Mitteilungen.quittieren(m.id); pruefen() }
            }
            karte.addView(ok, LinearLayout.LayoutParams(-2, -2).apply { gravity = Gravity.END; topMargin = 14.dp })
        }
        val typ = WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        val (v, lp) = if (m.wichtig) {
            // oben als Band, darunter bleibt das Board bedienbar
            karte to WindowManager.LayoutParams(breite, -2, typ, WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL, PixelFormat.TRANSLUCENT)
                .apply { gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL; y = 24.dp }
        } else {
            FrameLayout(this).apply {
                setBackgroundColor(Color.parseColor("#99000000"))
                isClickable = true // Tippen daneben geht nicht durch
                addView(karte, FrameLayout.LayoutParams(breite, -2, Gravity.CENTER))
            } to WindowManager.LayoutParams(-1, -1, typ, WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN, PixelFormat.TRANSLUCENT)
        }
        lp.title = "DammLauncher-Mitteilung"
        try { wm?.addView(v, lp); fenster = v } catch (_: Exception) { fenster = null }
    }

    companion object {
        private const val KANAL = "mitteilungen"
        private const val KANAL_WICHTIG = "mitteilung_wichtig"
        private const val KANAL_NORMAL = "mitteilung_normal"
        @Volatile private var laufend = false
        @Volatile private var dienst: MitteilungDienst? = null

        /** Läuft der Dienst schon: gleich neu prüfen (sonst erst im nächsten 15-s-Takt) */
        fun neu() { dienst?.let { d -> d.haupt.post { d.gezeigt = null; d.pruefen() } } }

        /** Starten, falls nicht schon da (braucht „über anderen Apps einblenden“) */
        fun starten(c: Context) {
            if (laufend) return
            // läuft mit Fenster-Erlaubnis oder mit Benachrichtigungen (eins von beiden reicht)
            if (!Settings.canDrawOverlays(c) && c.getSystemService(NotificationManager::class.java)?.areNotificationsEnabled() != true) return
            try { c.startForegroundService(Intent(c, MitteilungDienst::class.java)) } catch (_: Exception) { /* aus dem Hintergrund verboten – beim nächsten Öffnen */ }
        }
    }
}
