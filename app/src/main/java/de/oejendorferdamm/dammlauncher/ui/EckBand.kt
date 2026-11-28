/*
 * DammLauncher – Copyright (C) 2026 Teyro – GNU GPL v3 oder neuer, siehe LICENSE
 */
package de.oejendorferdamm.dammlauncher.ui

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Typeface
import android.view.View

/**
 * Schräges rotes Band über der Ecke oben links („CTOUCH-Modus“), unterste Ebene über dem Hintergrund: zeigt dezent, dass hier ein älteres Board
 * mit der neuen Oberfläche läuft. Nimmt keine Berührungen an – darunter bleibt alles bedienbar.
 */
@SuppressLint("ViewConstructor")
class EckBand(context: Context, private val text: String = "CTOUCH-Modus") : View(context) {
    // kräftiges, leicht durchscheinendes Rot mit weißer Schrift (wie ein Eckband „Neu“)
    private val flaeche = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xE6D32F2F.toInt() }
    private val kante = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0x40FFFFFF; strokeWidth = 2f }
    private val schrift = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFFFFFFFF.toInt()
        textAlign = Paint.Align.CENTER
        typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        letterSpacing = 0.08f
    }

    init {
        isClickable = false
        isFocusable = false
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
    }

    override fun onTouchEvent(event: android.view.MotionEvent?) = false

    override fun onDraw(c: Canvas) {
        val dicke = 46f.vp
        val abstand = 250f.vp // doppelter Abstand der Bandmitte von der Ecke – so passt der Text ganz aufs Band
        schrift.textSize = 24f.vp
        c.save()
        // Ecke oben links: Band quer über die Ecke, 45° gedreht
        c.translate(abstand / 2f, abstand / 2f)
        c.rotate(-45f)
        c.drawRect(-abstand * 1.5f, -dicke / 2f, abstand * 1.5f, dicke / 2f, flaeche)
        // feine helle Kanten oben und unten – wirkt wie ein Stoffband
        c.drawLine(-abstand * 1.5f, -dicke / 2f + 4f, abstand * 1.5f, -dicke / 2f + 4f, kante)
        c.drawLine(-abstand * 1.5f, dicke / 2f - 4f, abstand * 1.5f, dicke / 2f - 4f, kante)
        c.drawText(text, 0f, -(schrift.descent() + schrift.ascent()) / 2f, schrift)
        c.restore()
    }
}
