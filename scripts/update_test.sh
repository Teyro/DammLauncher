#!/bin/sh
# Prüft im Emulator: Nach einem Update des DammLaunchers ist der Startbildschirm von selbst wieder da (NachUpdate).
# $1 = alte APK, $2 = neue APK (höhere Version, gleicher Schlüssel)
P=de.oejendorferdamm.dammlauncher
vorne() { adb shell dumpsys activity activities | grep -E "mResumedActivity|topResumedActivity|ResumedActivity:" | head -1; }
adb install -r "$1" || exit 1
adb shell appops set $P SYSTEM_ALERT_WINDOW allow
adb shell pm grant $P android.permission.POST_NOTIFICATIONS >/dev/null 2>&1 || true  # ab Android 13 – sonst liegt die Rückfrage über dem Launcher
adb shell cmd package set-home-activity $P/.HomeActivity >/dev/null 2>&1 || true
adb shell am start -W -a android.intent.action.MAIN -c android.intent.category.HOME -n $P/.HomeActivity >/dev/null
sleep 6
echo "vorher: $(vorne)"
alt=$(adb shell pidof $P)
# Fall 1: Launcher vorne, Update kommt
adb install -r "$2" || exit 1
sleep 8
nachher=$(vorne); neu=$(adb shell pidof $P)
echo "nach Update (vorne): $nachher, Prozess $alt → $neu"
case "$nachher" in *dammlauncher*) ;; *) echo "FEHLER: nach dem Update ist der Launcher nicht wieder vorne"; exit 1;; esac
[ -n "$neu" ] && [ "$neu" != "$alt" ] || { echo "FEHLER: kein neuer Launcher-Prozess"; exit 1; }
# Fall 2: eine andere App ist vorne (z. B. DammBoard im Unterricht) – das Update darf sie NICHT verdrängen
adb shell am start -W -a android.settings.SETTINGS >/dev/null; sleep 4
adb install -r -d "$1" >/dev/null 2>&1
adb shell am start -W -a android.settings.SETTINGS >/dev/null; sleep 3
adb install -r "$2" || exit 1
sleep 8
echo "Update im Hintergrund, vorne: $(vorne)"
case "$(vorne)" in *dammlauncher*) echo "FEHLER: Update hat die andere App verdrängt"; exit 1;; esac
adb logcat -d | grep -A12 "FATAL EXCEPTION" | grep -q "Process: $P" && { echo "FEHLER: Absturz"; adb logcat -d | grep -A30 "FATAL EXCEPTION" | head -40; exit 1; }
echo "Update-Neustart in Ordnung"
