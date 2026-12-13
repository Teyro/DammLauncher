/*
 * DammLauncher – Copyright (C) 2026 Teyro – GNU GPL v3 oder neuer, siehe LICENSE
 */
package de.oejendorferdamm.dammlauncher.update

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.util.Log

/**
 * Nach einem Update des DammLaunchers beendet Android den alten Prozess – manche Boards zeigen danach nur einen
 * schwarzen Bildschirm, bis jemand „Home“ drückt. Android schickt der neuen Version MY_PACKAGE_REPLACED: dann den
 * Startbildschirm sofort wieder öffnen – nur, wenn der DammLauncher der Standard-Startbildschirm ist UND beim Update vorne
 * war (läuft gerade DammBoard o. Ä., wird die Stunde nicht unterbrochen).
 * Erlaubt, obwohl die App im Hintergrund ist: ein Home-Launcher darf das, ab Android 10 zusätzlich über
 * „Über anderen Apps einblenden“, das der Launcher ohnehin hat.
 */
class NachUpdate : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_MY_PACKAGE_REPLACED) return
        if (!istStandard(context) || !warVorne(context)) return
        try {
            context.startActivity(startIntent(context))
        } catch (e: Exception) {
            Log.w("DammLauncher", "Startbildschirm nach dem Update nicht geöffnet: ${e.message}")
        }
    }

    companion object {
        private fun prefs(c: Context) = c.getSharedPreferences("nach_update", Context.MODE_PRIVATE)

        /** Von HomeActivity (onResume/onPause) – überlebt den Prozess, den Android beim Update beendet */
        fun vorne(c: Context, ja: Boolean) = prefs(c).edit().putBoolean("vorne", ja).apply()
        /** Vorne – oder der Launcher hat das Update selbst angestoßen (bis Android 11 steht dabei die Rückfrage „Installieren?“ davor) */
        fun warVorne(c: Context) = prefs(c).getBoolean("vorne", false) || System.currentTimeMillis() - prefs(c).getLong("eigenes", 0) < 15 * 60_000L

        fun eigenesUpdate(c: Context) = prefs(c).edit().putLong("eigenes", System.currentTimeMillis()).apply()

        fun startIntent(c: Context): Intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME).setPackage(c.packageName)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED)

        fun istStandard(c: Context): Boolean = try {
            val home = c.packageManager.resolveActivity(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME), PackageManager.MATCH_DEFAULT_ONLY)
            home?.activityInfo?.packageName == c.packageName
        } catch (_: Exception) {
            false
        }
    }
}
