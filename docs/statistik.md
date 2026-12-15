# Nutzungsstatistik in der Schul-Nextcloud

Jedes Board mit DammTable-Zugang lädt einmal am Tag (TagesJob) die Nutzung der letzten 14 Tage hoch:

```
Statistik/
  Haus 2/
    <Board-Name>/
      nutzung.json   ← fürs Dashboard (Format unten)
      nutzung.csv    ← Rohdaten, Semikolon, für Calc/Excel
      Nutzung <Board> <Datum>.odt  ← fertiger Bericht
```

Ohne Hausnamen heißt der Ordner nach dem Jahrgang („Jahrgang 4“). Ein eigener Webserver unter
Einstellungen → Verwaltung → Nutzungsstatistik geht vor. Übertragen werden nur App-Namen und Zeiten
dieses Boards, keine Inhalte und keine Personen.

## Gemeinsamer Datenordner

Liefert DammTable in `nextcloud` das Feld `wurzel` (z. B. `NAS/cleverTouch/App Daten`), liegen alle Pfade darunter.
Dann heißt der Board-Ordner nach der **Kennung** (bleibt beim Umbenennen gleich), und die Berichte liegen in `Berichte/`.
Dazu gehört `benutzerId`: Bei Schuldock steht im WebDAV-Pfad eine interne ID, angemeldet wird mit `benutzer` (E-Mail).
Ohne `wurzel` bleibt alles wie oben. Mitteilungen an ein Board gelten für Kennung und Name.

## nutzung.json (format 2)

```json
{
  "format": 2, "board": "Board 2b", "kennung": "a1b2…", "version": "26.11.28",
  "erstellt": 1764316800000, "haus": "Haus 2", "klasse": "2b",
  "tage": [
    { "datum": "2026-11-27", "anMinuten": 412, "appMinuten": 305,
      "erstesAn": 1764226200000, "letztesAus": 1764251400000,
      "apps": { "DammBoard": 180, "DammZeit": 40 },
      "appListe": [ { "paket": "de.oejendorferdamm.dammboard", "name": "DammBoard", "minuten": 180, "starts": 12 } ] }
  ]
}
```

Ein Dashboard liest per WebDAV (`PROPFIND Statistik/` mit Depth 1, je Haus und Board) alle `nutzung.json`
und fasst zusammen: meistgenutzte Apps (Minuten, Starts) je Haus, Board und Tag, Einschaltzeiten.
Jede Datei enthält immer die letzten 14 Tage – beim Zusammenführen nach (kennung, datum) entdoppeln.
