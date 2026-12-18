/*
 * DammLauncher – Copyright (C) 2026 Teyro – GNU GPL v3 oder neuer, siehe LICENSE
 */
package de.oejendorferdamm.dammlauncher.ui

import android.annotation.SuppressLint
import android.content.Context
import android.content.SharedPreferences
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.os.SystemClock
import android.view.MotionEvent
import android.view.View
import de.oejendorferdamm.dammlauncher.konfig.Schrift
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin
import kotlin.random.Random

/**
 * Fußball-Glücksrad: Wer bekommt heute den Ball? Vollbild-Rad mit den Namen aus den Einstellungen,
 * Antippen → es dreht sich (langsam auslaufend, der Zeiger klackert über die Stifte), der gezogene Name springt groß ins Bild,
 * Luftballons steigen und Fußbälle fliegen – nach 10 Sekunden zurück zum Startbildschirm. Im Sparmodus weniger Teilchen.
 */
@SuppressLint("ViewConstructor")
class GluecksradAnsicht(context: Context, private val maedchenFussball: Boolean = false, private val onEinstellungen: () -> Unit = {}, private val onZu: () -> Unit) : View(context) {

    /**
     * Listen (je Board): eine für alle („namen“) oder getrennt nach Jungen und Mädchen; bei Mädchen-Fußball dann nur die Mädchen.
     * „nie“: stehen im Rad, werden aber nie gezogen. „immer“: dieses Kind wird jedes Mal gezogen (wenn es im Rad steht).
     */
    object Einstellung {
        private fun p(c: Context): SharedPreferences = c.applicationContext.getSharedPreferences("gluecksrad", Context.MODE_PRIVATE)
        private fun liste(c: Context, k: String) = aufteilen(p(c).getString(k, "") ?: "")
        private fun setze(c: Context, k: String, text: String) = p(c).edit().putString(k, aufteilen(text).joinToString("\n")).apply()
        fun getrennt(c: Context) = p(c).getBoolean("getrennt", false)
        fun setzeGetrennt(c: Context, an: Boolean) = p(c).edit().putBoolean("getrennt", an).apply()
        /** Eine Liste für alle */
        fun namen(c: Context): List<String> = liste(c, "namen")
        fun setzeNamen(c: Context, text: String) = setze(c, "namen", text)
        fun jungen(c: Context) = liste(c, "jungen")
        fun setzeJungen(c: Context, text: String) = setze(c, "jungen", text)
        fun maedchen(c: Context) = liste(c, "maedchen")
        fun setzeMaedchen(c: Context, text: String) = setze(c, "maedchen", text)
        fun nie(c: Context) = liste(c, "nie")
        fun setzeNie(c: Context, text: String) = setze(c, "nie", text)
        fun immer(c: Context) = (p(c).getString("immer", "") ?: "").trim()
        fun setzeImmer(c: Context, name: String) = p(c).edit().putString("immer", name.trim().take(30)).apply()
        fun aufteilen(text: String) = text.split('\n', ',', ';').map { it.trim().take(30) }.filter { it.isNotEmpty() }.distinct().take(40)

        /** Namen im Rad: getrennt → bei Mädchen-Fußball nur die Mädchen, sonst Jungen und Mädchen gemischt */
        fun imRad(c: Context, maedchenFussball: Boolean): List<String> =
            if (!getrennt(c)) namen(c)
            else if (maedchenFussball) maedchen(c)
            else (jungen(c) + maedchen(c)).distinct()

        /** Wer gezogen wird: „immer“ (falls im Rad), sonst zufällig ohne die „nie“-Kinder (sind alle „nie“, dann doch aus allen) */
        fun ziehe(namen: List<String>, nie: List<String>, immer: String, zufall: Random = Random.Default): Int {
            namen.indexOfFirst { it.equals(immer, ignoreCase = true) }.takeIf { immer.isNotBlank() && it >= 0 }?.let { return it }
            val erlaubt = namen.indices.filter { i -> nie.none { it.equals(namen[i], ignoreCase = true) } }.ifEmpty { namen.indices.toList() }
            return erlaubt[zufall.nextInt(erlaubt.size)]
        }
    }

    companion object {
        const val DREHDAUER = 6500L
        const val ANZEIGE = 10_000L
        private val FARBEN = intArrayOf(0xFFE11D48.toInt(), 0xFFF59E0B.toInt(), 0xFF16A34A.toInt(), 0xFF2563EB.toInt(), 0xFF9333EA.toInt(),
            0xFF0891B2.toInt(), 0xFFEA580C.toInt(), 0xFFDB2777.toInt(), 0xFF65A30D.toInt(), 0xFF4F46E5.toInt())

        /** Auslaufen: schnell los, sehr weich am Ende */
        fun auslauf(t: Float) = 1f - (1f - t.coerceIn(0f, 1f)).pow(4)

        /** Endwinkel (Grad, im Uhrzeigersinn), bei dem die Mitte von Feld [gewinner] unter dem Zeiger oben steht */
        fun zielWinkel(start: Float, gewinner: Int, n: Int, runden: Int, versatz: Float): Float {
            val feld = 360f / n
            val mitte = gewinner * feld + feld / 2 + versatz * feld * 0.35f   // nicht immer genau mittig – sieht echter aus
            val ziel = ((-mitte) % 360f + 360f) % 360f                        // Rad so drehen, dass „mitte“ nach oben (−90°) zeigt
            val basis = start - (start % 360f)
            var w = basis + ziel
            while (w < start + runden * 360f) w += 360f
            return w
        }

        /** Welches Feld steht bei Drehwinkel [winkel] unter dem Zeiger? */
        fun feldBei(winkel: Float, n: Int): Int = (((-winkel % 360f) + 360f) % 360f / (360f / n)).toInt().coerceIn(0, n - 1)
    }

    private val namen = Einstellung.imRad(context, maedchenFussball)
    private val titel = if (maedchenFussball) "⚽ Mädchen-Fußball: Wer bekommt den Ball?" else "⚽ Wer bekommt den Ball?"
    private val spar = Leistung.sparsam
    private val fett = Schriften.von(context, Schrift.FETT, true)
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    private val schrift = Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER; typeface = fett }
    private val oval = RectF()
    private val pfad = Path()

    private var winkel = 0f
    private var startWinkel = 0f
    private var zielWinkel = 0f
    private var drehStart = 0L
    private var gewinner = -1
    private var gezeigtSeit = 0L
    private var zuletztFeld = -1
    private var zeigerSchlag = 0f
    private var radBild: Bitmap? = null
    private var hintergrund: Shader? = null
    private val start = SystemClock.uptimeMillis()

    private class Ballon(var x: Float, var y: Float, val vy: Float, val phase: Float, val farbe: Int, val r: Float)
    private class Ball(var x: Float, var y: Float, var vx: Float, var vy: Float, var dreh: Float, val dv: Float, val r: Float)
    private class Konfetti(var x: Float, var y: Float, var vx: Float, var vy: Float, var w: Float, val dw: Float, val farbe: Int, val b: Float)
    private val ballons = ArrayList<Ballon>()
    private val baelle = ArrayList<Ball>()
    private val konfetti = ArrayList<Konfetti>()
    private val knoepfe = HashMap<String, RectF>()
    private var zuletzt = 0L

    override fun onSizeChanged(w: Int, h: Int, ow: Int, oh: Int) {
        radBild?.recycle(); radBild = null
        hintergrund = RadialGradient(w / 2f, h * 0.45f, max(w, h) * 0.75f, intArrayOf(0xFF14532D.toInt(), 0xFF052E16.toInt(), 0xFF020617.toInt()), floatArrayOf(0f, 0.55f, 1f), Shader.TileMode.CLAMP)
    }

    override fun onDetachedFromWindow() { radBild?.recycle(); radBild = null; super.onDetachedFromWindow() }

    private val radius get() = min(width, height) * 0.36f

    /** Das Rad (Felder, Namen, goldener Rand) einmal als Bild – gedreht wird nur das Bild */
    private fun radBauen(): Bitmap {
        val r = radius
        val groesse = (r * 2.3f).toInt()
        val b = Bitmap.createBitmap(groesse, groesse, Bitmap.Config.ARGB_8888)
        val c = Canvas(b)
        val m = groesse / 2f
        val n = max(1, namen.size)
        val feld = 360f / n
        // Schatten unter dem Rad
        p.shader = RadialGradient(m, m + r * 0.06f, r * 1.12f, intArrayOf(0x88000000.toInt(), 0x00000000), null, Shader.TileMode.CLAMP)
        c.drawCircle(m, m + r * 0.06f, r * 1.12f, p)
        oval.set(m - r, m - r, m + r, m + r)
        for (i in 0 until n) {
            val farbe = if (n > 1 && i == n - 1 && n % FARBEN.size == 1) FARBEN[2] else FARBEN[i % FARBEN.size]
            p.shader = RadialGradient(m, m, r, intArrayOf(hell(farbe, 0.45f), farbe, dunkel(farbe, 0.25f)), floatArrayOf(0f, 0.7f, 1f), Shader.TileMode.CLAMP)
            c.drawArc(oval, -90f + i * feld, feld, true, p)
        }
        p.shader = null
        // Trennlinien
        p.style = Paint.Style.STROKE; p.strokeWidth = r * 0.012f; p.color = 0xCCFFFFFF.toInt()
        if (n > 1) for (i in 0 until n) {
            val a = Math.toRadians((-90f + i * feld).toDouble())
            c.drawLine(m, m, m + (r * cos(a)).toFloat(), m + (r * sin(a)).toFloat(), p)
        }
        p.style = Paint.Style.FILL
        // Namen entlang der Felder
        schrift.color = Color.WHITE
        val groesseText = min(r * 0.13f, r * 2.6f / max(4, n))
        for (i in 0 until n) {
            val name = namen.getOrNull(i) ?: "?"
            c.save()
            c.rotate(-90f + i * feld + feld / 2, m, m)
            schrift.textSize = groesseText
            var t = name
            while (schrift.measureText(t) > r * 0.62f && t.length > 3) t = t.dropLast(2) + "…"
            schrift.textAlign = Paint.Align.RIGHT
            schrift.setShadowLayer(r * 0.025f, 0f, r * 0.008f, 0xEE000000.toInt())   // kräftiger Schatten: Namen auf hellen Feldern gut lesbar
            c.drawText(t, m + r * 0.88f, m + groesseText * 0.35f, schrift)
            schrift.clearShadowLayer()
            c.restore()
        }
        schrift.textAlign = Paint.Align.CENTER
        // Goldener Rand mit Glanz
        p.style = Paint.Style.STROKE; p.strokeWidth = r * 0.075f
        p.shader = LinearGradient(m - r, m - r, m + r, m + r, intArrayOf(0xFFFDE68A.toInt(), 0xFFB45309.toInt(), 0xFFFBBF24.toInt(), 0xFF92400E.toInt(), 0xFFFDE68A.toInt()), null, Shader.TileMode.CLAMP)
        c.drawCircle(m, m, r + p.strokeWidth / 2, p)
        p.shader = null; p.strokeWidth = r * 0.008f; p.color = 0x66FFFFFF
        c.drawCircle(m, m, r + r * 0.07f, p)
        p.style = Paint.Style.FILL
        return b
    }

    private fun hell(f: Int, a: Float) = Color.rgb((Color.red(f) + (255 - Color.red(f)) * a).toInt(), (Color.green(f) + (255 - Color.green(f)) * a).toInt(), (Color.blue(f) + (255 - Color.blue(f)) * a).toInt())
    private fun dunkel(f: Int, a: Float) = Color.rgb((Color.red(f) * (1 - a)).toInt(), (Color.green(f) * (1 - a)).toInt(), (Color.blue(f) * (1 - a)).toInt())

    /** Fußball: weiß mit schwarzen Fünfecken, schattiert */
    private fun fussball(c: Canvas, x: Float, y: Float, r: Float, dreh: Float) {
        p.shader = RadialGradient(x - r * 0.35f, y - r * 0.35f, r * 1.4f, intArrayOf(Color.WHITE, 0xFFE5E7EB.toInt(), 0xFF9CA3AF.toInt()), floatArrayOf(0f, 0.6f, 1f), Shader.TileMode.CLAMP)
        c.drawCircle(x, y, r, p); p.shader = null
        c.save(); pfad.reset(); pfad.addCircle(x, y, r, Path.Direction.CW); c.clipPath(pfad)
        p.color = 0xFF111827.toInt()
        fun fuenfeck(cx: Float, cy: Float, pr: Float, w: Float) {
            pfad.reset()
            for (k in 0 until 5) {
                val a = Math.toRadians((w + k * 72f - 90f).toDouble())
                val px = cx + (pr * cos(a)).toFloat(); val py = cy + (pr * sin(a)).toFloat()
                if (k == 0) pfad.moveTo(px, py) else pfad.lineTo(px, py)
            }
            pfad.close(); c.drawPath(pfad, p)
        }
        fuenfeck(x, y, r * 0.36f, dreh)
        p.style = Paint.Style.STROKE; p.strokeWidth = r * 0.05f
        for (k in 0 until 5) {
            val a = Math.toRadians((dreh + k * 72f - 90f).toDouble())
            c.drawLine(x + (r * 0.36f * cos(a)).toFloat(), y + (r * 0.36f * sin(a)).toFloat(), x + (r * 0.78f * cos(a)).toFloat(), y + (r * 0.78f * sin(a)).toFloat(), p)
        }
        p.style = Paint.Style.FILL
        for (k in 0 until 5) {
            val a = Math.toRadians((dreh + k * 72f + 36f - 90f).toDouble())
            fuenfeck(x + (r * 1.02f * cos(a)).toFloat(), y + (r * 1.02f * sin(a)).toFloat(), r * 0.34f, dreh + 36f)
        }
        c.restore()
        p.style = Paint.Style.STROKE; p.strokeWidth = r * 0.04f; p.color = 0x55000000
        c.drawCircle(x, y, r, p); p.style = Paint.Style.FILL
    }

    private fun ballon(c: Canvas, b: Ballon, t: Float) {
        val x = b.x + sin(t * 1.6f + b.phase) * b.r * 0.4f
        p.style = Paint.Style.STROKE; p.strokeWidth = b.r * 0.04f; p.color = 0xAAFFFFFF.toInt()
        pfad.reset(); pfad.moveTo(x, b.y + b.r * 1.2f)
        pfad.quadTo(x + sin(t * 3 + b.phase) * b.r * 0.4f, b.y + b.r * 2f, x, b.y + b.r * 2.8f)
        c.drawPath(pfad, p); p.style = Paint.Style.FILL
        p.shader = RadialGradient(x - b.r * 0.35f, b.y - b.r * 0.4f, b.r * 1.5f, intArrayOf(hell(b.farbe, 0.5f), b.farbe, dunkel(b.farbe, 0.35f)), floatArrayOf(0f, 0.55f, 1f), Shader.TileMode.CLAMP)
        oval.set(x - b.r, b.y - b.r * 1.2f, x + b.r, b.y + b.r * 1.2f); c.drawOval(oval, p); p.shader = null
        p.color = dunkel(b.farbe, 0.2f)
        pfad.reset(); pfad.moveTo(x - b.r * 0.15f, b.y + b.r * 1.32f); pfad.lineTo(x + b.r * 0.15f, b.y + b.r * 1.32f); pfad.lineTo(x, b.y + b.r * 1.16f); pfad.close(); c.drawPath(pfad, p)
        p.color = 0x88FFFFFF.toInt(); oval.set(x - b.r * 0.55f, b.y - b.r * 0.85f, x - b.r * 0.2f, b.y - b.r * 0.35f); c.drawOval(oval, p)
    }

    private fun feiern() {
        val w = width.toFloat(); val h = height.toFloat(); val s = min(w, h) / 1000f
        repeat(if (spar) 10 else 22) { ballons += Ballon(Random.nextFloat() * w, h + Random.nextFloat() * h * 0.6f, (110 + Random.nextFloat() * 120) * s, Random.nextFloat() * 6f, FARBEN[Random.nextInt(FARBEN.size)], (34 + Random.nextFloat() * 22) * s) }
        repeat(if (spar) 5 else 12) {
            val links = it % 2 == 0
            baelle += Ball(if (links) -60 * s else w + 60 * s, h * (0.35f + Random.nextFloat() * 0.5f), (if (links) 1 else -1) * (380 + Random.nextFloat() * 420) * s, -(500 + Random.nextFloat() * 600) * s, Random.nextFloat() * 360, (Random.nextFloat() - 0.5f) * 720, (28 + Random.nextFloat() * 22) * s)
        }
        repeat(if (spar) 60 else 180) {
            val a = Random.nextFloat() * 2 * PI.toFloat(); val v = (300 + Random.nextFloat() * 900) * s
            konfetti += Konfetti(w / 2, h / 2, cos(a) * v, sin(a) * v - 400 * s, Random.nextFloat() * 360, (Random.nextFloat() - 0.5f) * 900, FARBEN[Random.nextInt(FARBEN.size)], (8 + Random.nextFloat() * 10) * s)
        }
    }

    override fun onDraw(c: Canvas) {
        val w = width.toFloat(); val h = height.toFloat(); val s = min(w, h) / 1000f
        val jetzt = SystemClock.uptimeMillis()
        val dt = if (zuletzt == 0L) 0f else ((jetzt - zuletzt) / 1000f).coerceAtMost(0.05f)
        zuletzt = jetzt
        val t = (jetzt - start) / 1000f

        // Hintergrund: dunkles Stadion-Grün, Flutlicht-Strahlen von oben
        p.shader = hintergrund; c.drawRect(0f, 0f, w, h, p); p.shader = null
        if (!spar) for (i in 0..1) {
            val x = if (i == 0) w * 0.12f else w * 0.88f
            val schwenk = sin(t * 0.4f + i * 2f) * w * 0.08f
            pfad.reset(); pfad.moveTo(x, -10f); pfad.lineTo(w / 2 + schwenk - w * 0.18f, h); pfad.lineTo(w / 2 + schwenk + w * 0.18f, h); pfad.close()
            p.shader = LinearGradient(x, 0f, w / 2, h, 0x33FFFFFF, 0x00FFFFFF, Shader.TileMode.CLAMP); c.drawPath(pfad, p); p.shader = null
        }
        // Rasenstreifen unten
        for (i in 0 until 8) { p.color = if (i % 2 == 0) 0x2216A34A else 0x1115803D; c.drawRect(i * w / 8, h * 0.88f, (i + 1) * w / 8, h, p) }

        val cx = w / 2; val cy = h * 0.52f; val r = radius
        if (namen.isEmpty()) {
            schrift.color = Color.WHITE; schrift.textSize = 52 * s
            c.drawText("Noch keine Namen im Glücksrad", cx, cy - 20 * s, schrift)
            schrift.textSize = 32 * s; schrift.color = 0xCCFFFFFF.toInt()
            c.drawText("Oben links ⚙ → Namen eintragen", cx, cy + 40 * s, schrift)
            fussball(c, cx, cy - 170 * s, 70 * s, t * 40)
            knopfZu(c, w, s); knopfEinstellungen(c, s); postInvalidateOnAnimation(); return
        }

        // Drehen
        val n = namen.size
        if (drehStart > 0 && gewinner >= 0 && gezeigtSeit == 0L) {
            val f = ((jetzt - drehStart).toFloat() / DREHDAUER).coerceIn(0f, 1f)
            winkel = startWinkel + (zielWinkel - startWinkel) * auslauf(f)
            if (f >= 1f) { gezeigtSeit = jetzt + 500; feiern(); melden(namen[gewinner]) }
        } else if (drehStart == 0L) winkel += dt * 6f   // langsames Warten-Drehen
        val feldJetzt = feldBei(winkel, n)
        if (feldJetzt != zuletztFeld) { if (zuletztFeld >= 0 && drehStart > 0) zeigerSchlag = 1f; zuletztFeld = feldJetzt }
        zeigerSchlag = max(0f, zeigerSchlag - dt * 6f)

        // Leuchtkranz
        if (!spar) { p.shader = RadialGradient(cx, cy, r * 1.35f, intArrayOf(0x55FDE68A, 0x00FDE68A), floatArrayOf(0.75f, 1f), Shader.TileMode.CLAMP); c.drawCircle(cx, cy, r * 1.35f, p); p.shader = null }
        val bild = radBild ?: radBauen().also { radBild = it }
        c.save(); c.rotate(winkel, cx, cy); c.drawBitmap(bild, cx - bild.width / 2f, cy - bild.height / 2f, null)
        // Lämpchen im Rand: blinken beim Drehen
        val lampen = 24
        for (i in 0 until lampen) {
            val a = Math.toRadians((i * 360.0 / lampen))
            val lx = cx + ((r + r * 0.0375f) * cos(a)).toFloat(); val ly = cy + ((r + r * 0.0375f) * sin(a)).toFloat()
            val an = if (drehStart > 0 && gezeigtSeit == 0L) ((i + (t * 12).toInt()) % 2 == 0) else ((i + (t * 2).toInt()) % 3 != 0)
            p.color = if (an) 0xFFFFFBEB.toInt() else 0xFFB45309.toInt()
            if (an && !spar) p.setShadowLayer(r * 0.03f, 0f, 0f, 0xFFFDE68A.toInt())
            c.drawCircle(lx, ly, r * 0.018f, p); p.clearShadowLayer()
        }
        c.restore()
        // Nabe: Fußball, dreht mit
        fussball(c, cx, cy, r * 0.16f, winkel)

        // Zeiger oben (rot, wackelt beim Überfahren eines Feldes)
        c.save(); c.rotate(-zeigerSchlag * 18f, cx, cy - r - r * 0.06f)
        pfad.reset(); pfad.moveTo(cx - r * 0.075f, cy - r - r * 0.17f); pfad.lineTo(cx + r * 0.075f, cy - r - r * 0.17f); pfad.lineTo(cx, cy - r + r * 0.07f); pfad.close()
        p.color = 0x66000000; c.save(); c.translate(r * 0.012f, r * 0.02f); c.drawPath(pfad, p); c.restore()
        p.shader = LinearGradient(cx - r * 0.075f, 0f, cx + r * 0.075f, 0f, intArrayOf(0xFFF87171.toInt(), 0xFFB91C1C.toInt()), null, Shader.TileMode.CLAMP)
        c.drawPath(pfad, p); p.shader = null
        p.color = 0xFFFDE68A.toInt(); c.drawCircle(cx, cy - r - r * 0.13f, r * 0.03f, p)
        c.restore()

        // Überschrift und Hinweis
        schrift.color = Color.WHITE; schrift.textSize = 56 * s
        if (!spar) schrift.setShadowLayer(10 * s, 0f, 3 * s, 0xAA000000.toInt())
        c.drawText(titel, cx, h * 0.09f, schrift)
        schrift.clearShadowLayer()
        if (drehStart == 0L) {
            schrift.textSize = 34 * s; schrift.color = (0x00FFFFFF or ((0.8f + 0.2f * sin(t * 3f)) * 255).toInt().shl(24))
            c.drawText("Antippen zum Drehen", cx, h * 0.96f, schrift)
        }

        // Ergebnis: Name springt groß ins Bild
        if (gezeigtSeit in 1..jetzt) {
            val g = (jetzt - gezeigtSeit) / 1000f
            p.color = (min(0.82f, g * 2f) * 255).toInt().shl(24); c.drawRect(0f, 0f, w, h, p)
            if (!spar) {   // Strahlenkranz hinter dem Namen
                c.save(); c.rotate(g * 20f, cx, h * 0.45f)
                for (i in 0 until 16) {
                    p.color = if (i % 2 == 0) 0x33FDE68A else 0x22FFFFFF
                    c.drawArc(cx - w, h * 0.45f - w, cx + w, h * 0.45f + w, i * 22.5f, 11.25f, true, p)
                }
                c.restore()
            }
            val federn = (1f + 0.25f * sin(min(g, 1.2f) * 9f) * (1f - min(g, 1.2f) / 1.2f)) * auslauf(min(1f, g * 2.5f))
            c.save(); c.scale(federn, federn, cx, h * 0.45f)
            val name = namen[gewinner]
            schrift.textSize = 190 * s
            while (schrift.measureText(name) > w * 0.86f && schrift.textSize > 40 * s) schrift.textSize *= 0.92f
            schrift.style = Paint.Style.STROKE; schrift.strokeWidth = schrift.textSize * 0.08f; schrift.color = 0xFF7C2D12.toInt()
            c.drawText(name, cx, h * 0.45f + schrift.textSize * 0.35f, schrift)
            schrift.style = Paint.Style.FILL
            schrift.shader = LinearGradient(0f, h * 0.45f - schrift.textSize * 0.6f, 0f, h * 0.45f + schrift.textSize * 0.4f, intArrayOf(0xFFFFFBEB.toInt(), 0xFFFBBF24.toInt(), 0xFFD97706.toInt()), null, Shader.TileMode.CLAMP)
            if (!spar) schrift.setShadowLayer(40 * s, 0f, 0f, 0xFFFDE68A.toInt())
            c.drawText(name, cx, h * 0.45f + schrift.textSize * 0.35f, schrift)
            schrift.shader = null; schrift.clearShadowLayer()
            val zeile = "darf heute den Ball mit in die Pause nehmen! ⚽"
            schrift.textSize = 48 * s; schrift.color = Color.WHITE
            while (schrift.measureText(zeile) > w * 0.9f && schrift.textSize > 20 * s) schrift.textSize *= 0.92f
            c.drawText(zeile, cx, h * 0.45f + 150 * s, schrift)
            c.restore()
            if (jetzt - gezeigtSeit > ANZEIGE) { onZu(); return }
        }

        // Feier: Konfetti, Ballons, fliegende Fußbälle
        val it1 = konfetti.iterator()
        while (it1.hasNext()) {
            val k = it1.next(); k.vy += 900 * s * dt; k.vx *= 0.99f; k.x += k.vx * dt; k.y += k.vy * dt; k.w += k.dw * dt
            if (k.y > h + 40) { it1.remove(); continue }
            c.save(); c.rotate(k.w, k.x, k.y); p.color = k.farbe; c.drawRect(k.x - k.b / 2, k.y - k.b / 4, k.x + k.b / 2, k.y + k.b / 4, p); c.restore()
        }
        val it2 = ballons.iterator()
        while (it2.hasNext()) { val b = it2.next(); b.y -= b.vy * dt; if (b.y < -b.r * 4) it2.remove() else ballon(c, b, t) }
        for (b in baelle) {
            b.vy += 900 * s * dt; b.x += b.vx * dt; b.y += b.vy * dt; b.dreh += b.dv * dt
            if (b.y > h * 0.94f - b.r && b.vy > 0) { b.y = h * 0.94f - b.r; b.vy = -b.vy * 0.72f; b.vx *= 0.9f }
            fussball(c, b.x, b.y, b.r, b.dreh)
        }
        knopfZu(c, w, s)
        knopfEinstellungen(c, s)
        postInvalidateOnAnimation()
    }

    /** Zahnrad oben links: schnell in die Einstellungen des Glücksrads */
    private fun knopfEinstellungen(c: Canvas, s: Float) {
        val r = 40 * s; val x = 70 * s; val y = 70 * s
        p.color = 0x66000000; c.drawCircle(x, y, r, p)
        schrift.color = Color.WHITE; schrift.textSize = 44 * s; c.drawText("⚙", x, y + 15 * s, schrift)
        knoepfe["einstellungen"] = RectF(x - r, y - r, x + r, y + r)
    }

    /** Ausgelostes Kind an DammTable: steht dann heute klein unter dem Fußballplatz im Widget „Tages-Symbole“ */
    private fun melden(name: String) = try {
        context.sendBroadcast(android.content.Intent("de.oejendorferdamm.dammtable.FUSSBALL_KIND").setPackage("de.oejendorferdamm.dammtable").putExtra("name", name).putExtra("maedchen", maedchenFussball))
    } catch (_: Exception) {}

    private fun knopfZu(c: Canvas, w: Float, s: Float) {
        val r = 40 * s; val x = w - 70 * s; val y = 70 * s
        p.color = 0x66000000; c.drawCircle(x, y, r, p)
        schrift.color = Color.WHITE; schrift.textSize = 40 * s; c.drawText("✕", x, y + 14 * s, schrift)
        knoepfe["zu"] = RectF(x - r, y - r, x + r, y + r)
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(e: MotionEvent): Boolean {
        if (e.actionMasked != MotionEvent.ACTION_UP) return true
        if (knoepfe["zu"]?.contains(e.x, e.y) == true) { onZu(); return true }
        if (knoepfe["einstellungen"]?.contains(e.x, e.y) == true && (drehStart == 0L || gezeigtSeit > 0)) { onEinstellungen(); return true }
        if (gezeigtSeit > 0) { onZu(); return true }   // nach dem Ziehen: Tippen schließt sofort
        if (drehStart == 0L && namen.isNotEmpty()) {
            gewinner = Einstellung.ziehe(namen, Einstellung.nie(context), Einstellung.immer(context))
            startWinkel = winkel
            zielWinkel = zielWinkel(winkel, gewinner, namen.size, 5 + Random.nextInt(3), Random.nextFloat() * 2 - 1)
            drehStart = SystemClock.uptimeMillis()
        }
        return true
    }
}
