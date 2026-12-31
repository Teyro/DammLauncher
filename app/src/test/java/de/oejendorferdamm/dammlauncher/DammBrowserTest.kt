package de.oejendorferdamm.dammlauncher

import de.oejendorferdamm.dammlauncher.konfig.*
import de.oejendorferdamm.dammlauncher.sperre.AppSperren
import de.oejendorferdamm.dammlauncher.update.DammUpdates
import org.json.JSONArray
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class DammBrowserTest {
    private val firefox = Element.App("org.mozilla.firefox", "org.mozilla.firefox.App", 2, 3, titel = "Internet", icon = "0123abcd.png")
    private val fennec = Element.App("org.mozilla.fennec_fdroid", "org.mozilla.fenix.HomeActivity", 1, 1)
    private val anton = Element.App("com.solocode.anton", "com.solocode.anton.MainActivity", 0, 0)
    private fun Element.App.ohnePlatz() = copy(spalte = 0, zeile = 0) // so liegt es in Ordner, Dock und Seitenleiste
    private val neu = DammBrowser.ersetzen(Konfig(elemente = listOf(firefox)), DammBrowser.FF).elemente[0] as Element.App

    @Test
    fun ersetztUeberallUndBehaeltPlatzNameUndLehrerSchutz() {
        val suche = Element.Widget("org.mozilla.firefox/org.mozilla.gecko.search.SearchWidgetProvider", "suche1", 0, 2, 3, 1, zoom = 150)
        val k = Konfig(
            elemente = listOf(anton, firefox, suche, Ordner("o1", "Netz", listOf(fennec.ohnePlatz(), anton), 5, 0)),
            dock = listOf(fennec.ohnePlatz()), seitenleiste = Seitenleiste(apps = listOf(firefox.ohnePlatz(), anton)),
            profile = listOf(Profil("Mathe", listOf(fennec))),
            schueler = SchuelerAnsicht(nurLehrer = setOf(firefox.schluessel, anton.schluessel)), stand = 42
        )
        val n = DammBrowser.ersetzen(k, DammBrowser.FF)
        assertEquals(firefox.copy(paket = DammBrowser.FF, aktivitaet = DammBrowser.AKTIVITAET), n.elemente[1])
        assertEquals(suche.copy(provider = Element.INTERNET, zoom = 100), n.elemente[2])
        assertEquals(listOf(DammBrowser.FF, anton.paket), (n.elemente[3] as Ordner).apps.map { it.paket })
        assertEquals(DammBrowser.FF, n.dock.single().paket)
        assertEquals(listOf(DammBrowser.FF, anton.paket), n.seitenleiste.apps.map { it.paket })
        assertEquals(DammBrowser.FF, (n.profile[0].elemente[0] as Element.App).paket)
        assertEquals(setOf(neu.schluessel, anton.schluessel), n.schueler.nurLehrer)
        assertEquals(42L, n.stand)
        assertEquals("ein zweites Mal ändert nichts (sonst Endlosschleife)", n, DammBrowser.ersetzen(n, DammBrowser.FF))
        val gelesen = KonfigJson.lese(KonfigJson.schreibe(n))
        assertEquals(emptyList<String>(), gelesen.warnungen)
        assertEquals(n, gelesen.konfig)
    }

    @Test
    fun keineDoppeltenUndOhneFirefoxUnveraendert() {
        assertEquals(1, DammBrowser.ersetzen(Konfig(elemente = listOf(firefox, fennec)), DammBrowser.WEBVIEW).elemente.size)
        assertEquals(listOf(neu), DammBrowser.ersetzen(Konfig(elemente = listOf(fennec, neu)), DammBrowser.FF).elemente)
        val ohne = Konfig(elemente = listOf(anton))
        assertEquals(ohne, DammBrowser.ersetzen(ohne, DammBrowser.FF))
    }

    @Test
    fun firefoxSperreGiltAuchFuerDammBrowser() {
        val r = listOf(AppSperren.Regel("org.mozilla.firefox", "Firefox", setOf(1), Zeitraum(0, 600)))
        assertNotNull(AppSperren.sperrt(r, DammBrowser.WEBVIEW, 1, 100))
        assertNull(AppSperren.sperrt(r, DammBrowser.WEBVIEW, 2, 100))
        assertNull(AppSperren.sperrt(r, "com.solocode.anton", 1, 100))
    }

    @Test
    fun waehltDieDateiFuerDenProzessor() {
        val a = JSONArray("""[{"versionCode":2,"apkName":"alt","nativecode":["arm64-v8a"]},{"versionCode":3,"apkName":"v7","nativecode":["armeabi-v7a"]},
            {"versionCode":3,"apkName":"v8","nativecode":["arm64-v8a"]}]""")
        fun name(vararg abis: String) = DammUpdates.passende(a, abis.toList())?.optString("apkName")
        assertEquals("v8", name("arm64-v8a", "armeabi-v7a"))
        assertEquals("v7", name("armeabi-v7a", "armeabi"))
        assertNull(name("x86_64"))
        assertEquals("ohne Prozessor-Angabe passt es überall", "x", DammUpdates.passende(JSONArray("""[{"versionCode":1,"apkName":"x"}]"""), listOf("x86"))?.optString("apkName"))
        assertNull(DammUpdates.passende(null, listOf("x86")))
    }
}
