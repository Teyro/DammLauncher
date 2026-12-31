#!/usr/bin/env python3
"""DammBrowser im Emulator: aus den Einstellungen laden (echtes Damm-F-Droid-Repo), installieren, Firefox wird ersetzt."""
import os
import sys
import time
from ui_test import PAKET, ORDNER, adb, bildschirm, home, knoten, knoten_alle, lang, scrolle_zu, screenshot, tippe

BROWSER = "de.oejendorferdamm.dammbrowser.webview"
fehler = []


def pruefe(name, ok):
    print("OK     " if ok else "FEHLER ", name, flush=True)
    if not ok:
        fehler.append(name)
        screenshot(f"b-fehler-{len(fehler)}.png")


def warte(was, sek):
    ende = time.time() + sek
    while time.time() < ende:
        if was():
            return True
        time.sleep(1.5)
    return False


os.makedirs(ORDNER, exist_ok=True)
adb("logcat", "-c")
adb("uninstall", BROWSER)
adb("shell", "settings", "put", "secure", "immersive_mode_confirmations", "confirmed")
adb("shell", "cmd", "package", "set-home-activity", f"{PAKET}/.HomeActivity")
adb("shell", "am", "force-stop", PAKET)
adb("shell", "appops", "set", PAKET, "REQUEST_INSTALL_PACKAGES", "allow")
adb("shell", "am", "start", "-n", f"{PAKET}/.TestEinrichtungActivity", "--ez", "browser", "true")
time.sleep(3)
home()
time.sleep(4)
screenshot("b1-vorher.png")
pruefe("ohne DammBrowser bleibt Firefox stehen", knoten("Firefox", teil=True) is not None)

w, h = bildschirm()
lang(w * 11 // 12, h * 3 // 4)
time.sleep(2)
scrolle_zu("Wartung & Updates", w // 6)
time.sleep(1.5)
pruefe("Download in den Einstellungen", scrolle_zu("DammBrowser WebView laden", w // 6, antippen=False))
screenshot("b2-einstellungen.png")
tippe("DammBrowser WebView laden")
# Rückfrage von Android
pruefe("Android fragt nach", warte(lambda: knoten("Install", "INSTALL") is not None, 90))
screenshot("b3-rueckfrage.png")
tippe("Install", "INSTALL")
pruefe("installiert", warte(lambda: BROWSER in adb("shell", "pm", "list", "packages", BROWSER).stdout, 60))
time.sleep(4)
for _ in range(2):
    home()
    time.sleep(2)
screenshot("b4-ersetzt.png")
pruefe("Symbol ersetzt", knoten("DammBrowser WebView") is not None and knoten("Firefox", teil=True) is None)
pruefe("Suchleiste ersetzt", knoten("Internet") is not None)
if not tippe("Internet"):
    print([(k.get("text"), k.get("content-desc")) for k in knoten_alle()])
pruefe("Suchleiste öffnet den DammBrowser", warte(lambda: f"{BROWSER}/" in "".join(z for z in adb("shell", "dumpsys", "window").stdout.splitlines() if "mCurrentFocus" in z), 20))
time.sleep(3)
screenshot("b5-browser.png")
home()
time.sleep(1)
absturz = adb("logcat", "-d", "-b", "crash").stdout
pruefe("kein Absturz", f"Process: {PAKET}" not in absturz)
if f"Process: {PAKET}" in absturz:
    print(absturz[:3000])
adb("uninstall", BROWSER)
print(f"{len(fehler)} Fehler: {', '.join(fehler)}" if fehler else "Alles in Ordnung")
sys.exit(1 if fehler else 0)
