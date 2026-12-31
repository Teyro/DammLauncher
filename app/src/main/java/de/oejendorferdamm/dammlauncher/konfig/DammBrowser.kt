/*
 * DammLauncher – Copyright (C) 2026 Teyro – GNU GPL v3 oder neuer, siehe LICENSE
 */
package de.oejendorferdamm.dammlauncher.konfig

/** Der DammBrowser löst Firefox und Fennec auf dem Startbildschirm ab (reine Logik, getestet). */
object DammBrowser {
    const val FF = "de.oejendorferdamm.dammbrowser"
    const val WEBVIEW = "$FF.webview"
    const val AKTIVITAET = "$FF.MainActivity"
    /** In dieser Reihenfolge bevorzugt, wenn beide installiert sind. */
    val PAKETE = listOf(FF, WEBVIEW)
    val FIREFOX = setOf("org.mozilla.firefox", "org.mozilla.firefox_beta", "org.mozilla.fenix", "org.mozilla.fennec_fdroid")

    /**
     * Jedes Firefox-Symbol (Startbildschirm, Ordner, Dock, Seitenleiste, Profile) wird zu [paket], jedes Firefox-Widget zur
     * Kachel [Element.INTERNET] am selben Platz. Eigener Name, eigenes Symbol und „nur für Lehrkräfte“ bleiben. Steht der
     * DammBrowser in derselben Liste schon, fällt Firefox weg. Ohne Firefox kommt [k] unverändert zurück.
     */
    fun ersetzen(k: Konfig, paket: String): Konfig {
        val neu = "app:$paket/$AKTIVITAET"
        fun liste(l: List<Element>, schonDa: Boolean = false): List<Element> {
            var da = schonDa || l.any { it.schluessel == neu }
            return l.mapNotNull { e ->
                when (e) {
                    is Element.App -> if (e.paket !in FIREFOX) e else if (da) null else { da = true; e.copy(paket = paket, aktivitaet = AKTIVITAET) }
                    is Element.Widget -> if (e.provider.substringBefore('/') in FIREFOX) e.copy(provider = Element.INTERNET, zoom = 100) else e
                    is Ordner -> e.copy(apps = liste(e.apps).filterIsInstance<Element.App>())
                }
            }
        }
        fun apps(l: List<Element.App>) = liste(l).filterIsInstance<Element.App>()
        val elemente = liste(k.elemente)
        return k.copy(
            elemente = elemente,
            nichtPlatziert = liste(k.nichtPlatziert, elemente.any { it.schluessel == neu }),
            dock = apps(k.dock),
            seitenleiste = k.seitenleiste.copy(apps = apps(k.seitenleiste.apps)),
            profile = k.profile.map { it.copy(elemente = liste(it.elemente)) },
            schueler = k.schueler.copy(nurLehrer = k.schueler.nurLehrer.map { s ->
                if (s.startsWith("app:") && s.removePrefix("app:").substringBefore('/') in FIREFOX) neu else s
            }.toSet())
        )
    }
}
