package de.oejendorferdamm.dammlauncher

import android.app.Activity
import android.os.Bundle
import android.util.Log
import de.oejendorferdamm.dammlauncher.abgleich.SchulZugang
import de.oejendorferdamm.dammlauncher.abgleich.WebDav
import de.oejendorferdamm.dammlauncher.konfig.Geraet
import de.oejendorferdamm.dammlauncher.nutzung.Nutzung
import de.oejendorferdamm.dammlauncher.nutzung.StatistikServer

/**
 * NUR in der Testversion (Workflow „Statistik-Test“ in DammTable, dort liegt das Secret): echter Schul-Zugang als
 * Extra „zugaenge64“ (Base64 der Zugänge-JSON), 14 Tage ausgedachte Nutzung, Hochladen nach Statistik/Test/Test über
 * Androids echten Netzwerkstapel, dann zurücklesen. Ergebnis im Logcat unter „STATISTIKTEST“.
 */
class StatistikEchtTestActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val roh = intent.getStringExtra("zugaenge64")
        Thread {
            try {
                val json = String(android.util.Base64.decode(roh ?: throw IllegalStateException("Extra zugaenge64 fehlt"), android.util.Base64.DEFAULT), Charsets.UTF_8)
                val z = SchulZugang.aus(json) ?: throw IllegalStateException("Zugänge-JSON ohne nutzbaren Nextcloud-Zugang")
                Geraet.init(this); Geraet.name = "Test"
                Nutzung.init(this)
                Nutzung.beispiel(listOf("de.westermann.anton", "de.schule.mathe.rakete", "de.schule.lesefuchs", "de.oejendorferdamm.dammboard",
                    "de.oejendorferdamm.dammzeit", "de.schule.tierquiz", "de.schule.malkasten", "de.schule.musikbox"))
                StatistikServer.init(this)
                val dav = WebDav(z.dav, z.benutzer, z.passwort)
                val ordner = "${StatistikServer.SCHUL_WURZEL}/Test/Test"
                StatistikServer.hochladenNach(this, dav, ordner)
                val dateien = dav.liste(ordner)
                val jsonZurueck = dav.get("$ordner/nutzung.json").daten?.let { String(it, Charsets.UTF_8) } ?: ""
                check(dateien.contains("nutzung.json") && dateien.contains("nutzung.csv")) { "Dateien fehlen: $dateien" }
                check(dateien.none { it.endsWith(".tmp") }) { "Umbenennen hat nicht geklappt: $dateien" }
                check(jsonZurueck.contains("\"board\": \"Test\"")) { "nutzung.json unerwartet" }
                Log.i("STATISTIKTEST", "OK ${dateien.sorted()} (${jsonZurueck.length} Zeichen JSON, Haus-Zugang ${z.haus.ifBlank { "ohne Namen" }})")
            } catch (e: Throwable) {
                Log.e("STATISTIKTEST", "FEHLER ${e.javaClass.simpleName}: ${e.message}")
            }
            runOnUiThread { finish() }
        }.start()
    }
}
