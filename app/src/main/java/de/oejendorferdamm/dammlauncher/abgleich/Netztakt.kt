/*
 * DammLauncher – Copyright (C) 2026 Teyro – GNU GPL v3 oder neuer, siehe LICENSE
 */
package de.oejendorferdamm.dammlauncher.abgleich

import android.content.Context
import kotlin.random.Random

/**
 * Ein gemeinsamer Takt für alles, was der Launcher mit der Schul-Nextcloud austauscht – Mitteilungen (samt Schnellmodus),
 * Online-Meldung, Nutzungsstatistik und App-Sperren in EINER Runde: gleich nach dem Start, dann alle 30–45 Minuten
 * (zufällig, damit die Boards eines Hauses nicht gleichzeitig kommen). Schnellmodus aus dem Dashboard: eine Zeit lang alle 5 Minuten.
 */
object Netztakt {
    const val SCHNELL = 5 * 60_000L
    @Volatile private var naechste = 0L
    @Volatile var schnellBis = 0L
        private set

    fun ruhig(zufall: Random = Random.Default) = (30 + zufall.nextInt(16)) * 60_000L
    fun abstand(jetzt: Long, zufall: Random = Random.Default) = if (jetzt < schnellBis) SCHNELL else ruhig(zufall)

    /** Ist eine Runde dran? Merkt sich gleich die nächste – der Minutentakt fragt also nicht doppelt. */
    @Synchronized
    fun faellig(jetzt: Long = System.currentTimeMillis()): Boolean {
        if (jetzt < naechste) return false
        naechste = jetzt + abstand(jetzt)
        return true
    }

    /** Schnellmodus bis [bis] (0 = aus). Neu eingeschaltet → spätestens in 5 Minuten die nächste Runde. */
    @Synchronized
    fun schnell(bis: Long, jetzt: Long = System.currentTimeMillis()) {
        if (bis > jetzt && bis > schnellBis) naechste = minOf(naechste, jetzt + SCHNELL)
        schnellBis = bis
    }

    /** Eine Runde (Netz-Thread). Jeder Schritt für sich – ein Fehler hält die anderen nicht auf. */
    fun runde(c: Context, appVorn: Boolean) {
        val app = c.applicationContext
        fun schritt(b: () -> Unit) = try { b() } catch (_: Exception) {}
        schritt { de.oejendorferdamm.dammlauncher.mitteilung.Mitteilungen.abrufen(app) }   // zuerst: bringt auch den Schnellmodus mit
        schritt { Status.onlineSenden(app, appVorn) }
        schritt {
            val st = de.oejendorferdamm.dammlauncher.nutzung.StatistikServer
            if (de.oejendorferdamm.dammlauncher.nutzung.Nutzung.an && st.faellig(app)) st.hochladen(app)   // höchstens stündlich
        }
        schritt { val s = de.oejendorferdamm.dammlauncher.sperre.AppSperren; if (s.faellig(app)) s.abrufen(app) }   // höchstens stündlich
    }
}
