# Hallo Welt – Android-App

Eine minimale Android-App: Sie zeigt „Hallo Welt!“ und darunter das Gerätemodell.

## Auf dem Handy installieren

1. Auf GitHub unter **Releases** den Eintrag „Hallo Welt (neuester Build)“ öffnen.
2. `HalloWelt.apk` antippen und herunterladen.
3. Die Datei öffnen. Android fragt einmal, ob der Browser Apps installieren darf: erlauben.
4. Installieren und die App „Hallo Welt“ starten.

Die APK baut GitHub Actions automatisch bei jedem Push (`.github/workflows/android.yml`).

## Selbst bauen

Mit installiertem Android-SDK und Gradle 8.9+: `gradle assembleDebug`

## Automatische Updates

Beim Start prüft die App `version.txt` im Release `hallo-welt`. Ist die Nummer höher als die
installierte Version, bietet sie „Jetzt aktualisieren“ an, lädt die neue APK und öffnet den
Android-Installationsdialog. Die Versionsnummer ist die Nummer des GitHub-Actions-Laufs.

Alle Builds werden mit `app/netzelch.keystore` signiert, damit Android Updates akzeptiert.
Der Schlüssel liegt öffentlich im Repo. Für eine App, die du weitergibst, gehört er in ein
GitHub-Secret.

# Reanimation – zweite App (Modul `reanimation`)

Zeitgeber für eine Reanimation mit großen Kacheln:

| Kachel | Intervall |
|---|---|
| Gesamtzeit | – (startet mit dem ersten Tipp) |
| Rhythmusanalyse / Schock | alle 2:00 |
| Helferwechsel | alle 2:00 |
| Adrenalin | alle 4:00 (Leitlinie: 3–5 min) |

- Antippen setzt eine Kachel auf 0 und zählt mit (z. B. „3×“ Adrenalin).
- 15 s vor Ablauf wird die Kachel orange, bei Ablauf rot blinkend und das Handy vibriert.
- Gesamtzeit lange drücken setzt alles für eine neue Reanimation zurück.
- Display bleibt an, die Zeiten überstehen das Schließen der App.
- Farbige Griffe am rechten Rand öffnen die Seitenleiste. Orange „HITS“: Checkliste der reversiblen Ursachen, Abhaken wird protokolliert.
- Grau „⚙“: Einstellungen mit Version und Update-Button. Ein oranger Punkt am Griff zeigt ein Update an.
- „Protokoll anzeigen“ listet jeden Tipp mit Uhrzeit und Zeit seit Beginn, „Teilen“ verschickt es als Text.

Download: https://github.com/steffen-png/Netzelch/releases/download/reanimation/Reanimation.apk

Die App ist eine Merkhilfe und ersetzt keine Leitlinie oder Ausbildung.

# Screenshot-Knopf – dritte App (Modul `screenshot`)

Ein schwebender Kamera-Knopf über der Trainingsapp: Ein Tipp speichert einen Screenshot.

- Tippen: Screenshot. Der Knopf blendet sich dafür kurz aus, das Handy vibriert und der Knopf leuchtet grün.
- Lange drücken (bis es vibriert) und loslassen: **langer Screenshot**. Die App wischt selbst Stück für Stück nach oben, nimmt jeweils
  auf und setzt alles zu einem Bild zusammen (`…_lang.png`). Sie hört am Seitenende auf, spätestens nach
  25 Bildern. Den Bildschirm berühren bricht ab und speichert das bisherige Stück.
  Statusleiste und schwebende Knöpfe oben erscheinen nur einmal, der Scrollbalken wird übermalt.
  Unten klebende Leisten („Übungen“, „Start“) kommen nicht ins Bild: Es endet direkt über ihnen.
  Die Aufnahme endet über dem Abschnitt „Übungen“, egal in welcher Farbe: Die App liest die Überschrift als
  Text und hört auf, sobald sie nicht mehr unten klebt, sondern nach oben wandert.
  Die Meldung am Ende nennt den Grund (Übungen erreicht, Seitenende, Höchstlänge …).
- Doppeltippen: **Serienmodus**. Auf der Übersicht eines Trainings tippt die App alle Teile
  (z. B. „Allgemein: Row Pace Finder“, „Spezifisch: Bell Cycle“, „Daily Workout, Part 1: Strength“ …)
  der Reihe nach an, macht von jedem einen langen Screenshot, scrollt wieder nach oben und nimmt den
  nächsten. Dateinamen: `2026-11-30_1 Allgemein - Row Pace Finder.png` usw. Bildschirm berühren bricht ab.
  Die erkannte Seitenstruktur liegt zur Fehlersuche in `Download/Trainingsapp/seitenstruktur.txt`.
- Jeder lange Screenshot schreibt ein Protokoll nach `Download/Trainingsapp/protokoll.txt` (Gerät, Bildgröße,
  jede Aufnahme, Verschiebung, Wischgesten, Grund für das Ende, Fehler) – zur Fehlersuche.
- „Kopfbereich abschneiden“ (Einstellungen, an): Das lange Bild beginnt an der Überschrift des aufgeklappten
  Abschnitts (z. B. „Daily Workout, Part 1: Strength“). Erkannt am Feld über die volle Breite, das etwas heller
  als der schwarze Hintergrund ist (Karten darüber haben schwarzen Rand). Ohne Treffer bleibt das Bild ganz.
  Das Datum steht dann nur noch im Dateinamen; fehlt es in der Kopfzeile, gilt das Aufnahmedatum.
- „Schrift beim Aufnehmen verkleinern“ (Einstellungen): Während eines langen Screenshots oder einer Serie wird
  die Schriftgröße des Systems auf 85/75/65 % gestellt und danach zurückgesetzt, damit lange Titel nicht mit „…“
  enden. Braucht die Erlaubnis „Systemeinstellungen ändern“.
- Ziehen: Knopf verschieben (die Position bleibt gespeichert).
- Upload-Status am Knopf (oben rechts): orange Zahl = so viele Bilder warten bzw. werden hochgeladen
  (blinkt beim Hochladen), grau = wartet auf Internet, rot „!“ = Fehler (Details in der App),
  grüner Haken = alles in Drive.
- Gespeichert als PNG in **Bilder/Trainingsapp**. Dateiname ist das Datum aus der Kopfzeile der Trainingsapp,
  z. B. „30. November 2026“ → `2026-11-30.png` (bei mehreren `2026-11-30 (1).png` …). Weiter unten auf der Seite
  gilt das zuletzt gesehene Datum. Ohne Datum: App-Name und Uhrzeit.
- „Trainingsapp wählen“: Der Knopf erscheint nur, solange diese App vorn ist. Sonst erscheint er überall.
- Die App hat zwei Reiter. **Bedienung**: Status (Bedienungshilfe, Knopf an/aus, Drive), die Screenshots auf dem
  Handy mit „Alle hochladen“ und „Alle löschen“ sowie eine Kurzanleitung. **Einstellungen**: Bedienungshilfe,
  Trainingsapp, Google Drive und App-Update. Tippen auf ein Vorschaubild öffnet es, lange drücken teilt oder löscht es.

**Updates:** Die App prüft alle 6 Stunden selbst und meldet eine neue Version per Benachrichtigung. Im Reiter
„Bedienung“ erscheint dann oben ein Kasten mit „1. Play Protect öffnen“ und „2. Herunterladen & installieren“
(der Browser lädt die APK, denn Android lässt Apps aus unbekannter Quelle sich nicht selbst installieren).
Nach dem Update erinnert die App einmal daran, Play Protect wieder einzuschalten.

**Google Drive:** Die App lädt Screenshots über ein kleines Google-Apps-Skript in deinem eigenen Konto in den
Drive-Ordner hoch, der in der App unter „Ordner in Drive“ steht (Standard „Trainingsapp“; auch Pfade wie
`Sport/Kernwerk` oder der Link zu einem Drive-Ordner). Das Skript liegt in `screenshot/src/main/res/raw/drive_script.txt`. Einrichten in der App unter „Google Drive“: Skript kopieren, auf
script.google.com als Web-App bereitstellen (Ausführen als: Ich, Zugriff: Jeder), die URL eintragen, „Testen“.
Zweites Gerät (z. B. Tablet): Auf dem ersten Gerät „QR-Code zeigen“, auf dem zweiten „QR-Code scannen“ und den
Code mit der Kamera-App fotografieren – URL und Schlüssel werden übernommen und getestet. (Alternativ den
Schlüssel kopieren und einfügen.) Ohne denselben Schlüssel meldet das Skript „Falscher Schlüssel“.
Ohne Internet wartet der Upload und läuft später von selbst. Nach erfolgreichem Upload wird das Bild auf dem
Handy gelöscht (abschaltbar: „Nach dem Hochladen vom Handy löschen“). Ein geheimer Schlüssel im Skript sorgt dafür,
dass nur diese App hochladen kann.

Einrichtung (einmalig): App öffnen → „Einstellungen öffnen“ → unter Bedienungshilfen „Screenshot-Knopf“
einschalten. Android schützt Bedienungshilfen von Apps, die nicht aus dem Play Store kommen. Ist der
Schalter gesperrt, in der App „App-Info öffnen“ → ⋮ → „Eingeschränkte Einstellungen zulassen“ tippen.

Blockiert Google Play Protect die Installation (bei Apps mit Bedienungshilfe außerhalb des Play Stores
üblich): Play Store → Profilbild → Play Protect → Zahnrad → „Apps mit Play Protect scannen“ kurz
ausschalten, installieren, danach wieder einschalten. Das gilt auch für Updates.

Die App braucht Android 11 oder neuer. Bildschirmtext liest sie nur, um das Datum zu finden. Ins Internet geht
sie nur für die Update-Prüfung und den Drive-Upload.

Download: https://github.com/steffen-png/Netzelch/releases/download/screenshot/Screenshot.apk
