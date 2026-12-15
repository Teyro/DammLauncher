package de.oejendorferdamm.dammlauncher

import de.oejendorferdamm.dammlauncher.abgleich.WebDav
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.ServerSocket
import kotlin.concurrent.thread

class WebDavTest {
    /** Kleiner Server: merkt sich die Anfragezeilen und antwortet der Reihe nach */
    private fun server(vararg antworten: String): Pair<Int, MutableList<String>> {
        val ss = ServerSocket(0)
        val zeilen = java.util.Collections.synchronizedList(mutableListOf<String>())
        thread(isDaemon = true) {
            for (a in antworten) ss.accept().use { s ->
                val ein = s.getInputStream().bufferedReader()
                val kopf = generateSequence { ein.readLine()?.takeIf { it.isNotEmpty() } }.toList()
                zeilen += kopf.first() + (kopf.firstOrNull { it.startsWith("Destination:") }?.let { " | $it" } ?: "")
                s.getOutputStream().write(a.toByteArray()); s.getOutputStream().flush()
            }
            ss.close()
        }
        return ss.localPort to zeilen
    }

    @Test
    fun mkcolUndMoveWirklichGesendet() {
        val (port, zeilen) = server("HTTP/1.1 201 Created\r\nContent-Length: 0\r\n\r\n", "HTTP/1.1 405 Not Allowed\r\nContent-Length: 0\r\n\r\n",
            "HTTP/1.1 201 Created\r\nContent-Length: 0\r\n\r\n")
        val dav = WebDav("http://127.0.0.1:$port/remote.php/dav/files/tafel", "b", "p")
        dav.ordner("Statistik/Ohne Haus")
        dav.verschiebe("a.json.tmp", "a.json")
        Thread.sleep(100)
        assertEquals("MKCOL /remote.php/dav/files/tafel/Statistik HTTP/1.1", zeilen[0])
        assertEquals("MKCOL /remote.php/dav/files/tafel/Statistik/Ohne%20Haus HTTP/1.1", zeilen[1])
        assertTrue(zeilen[2], zeilen[2].startsWith("MOVE /remote.php/dav/files/tafel/a.json.tmp HTTP/1.1 | Destination: http://127.0.0.1:$port/remote.php/dav/files/tafel/a.json"))
    }

    @Test
    fun umbenennenScheitertTmpWirdGeloescht() {
        val (port, zeilen) = server("HTTP/1.1 201 Created\r\nContent-Length: 0\r\n\r\n", "HTTP/1.1 423 Locked\r\nContent-Length: 0\r\n\r\n",
            "HTTP/1.1 204 No Content\r\n\r\n")
        val dav = WebDav("http://127.0.0.1:$port/dav", "b", "p")
        val fehler = runCatching { dav.putAtomar("a.json", "{}".toByteArray(), "application/json") }.exceptionOrNull()
        Thread.sleep(100)
        assertTrue(fehler?.message.orEmpty(), fehler?.message.orEmpty().contains("423")) // der eigentliche Fehler bleibt sichtbar
        assertEquals(listOf("PUT", "MOVE", "DELETE"), zeilen.map { it.substringBefore(' ') })
        assertTrue(zeilen[2], zeilen[2].startsWith("DELETE /dav/a.json.tmp "))
    }

    @Test
    fun chunkedAntwort() {
        val (code, daten) = WebDav.antwortLesen("HTTP/1.1 207 Multi-Status\r\nTransfer-Encoding: chunked\r\n\r\n5\r\nHallo\r\n6\r\n Welt!\r\n0\r\n\r\n".toByteArray())
        assertEquals(207, code)
        assertEquals("Hallo Welt!", String(daten))
    }
}
