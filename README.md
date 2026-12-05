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

# Tickets – dritte App (Modul `tickets`)

Speichert Veranstaltungstickets auf dem Handy und zeigt sie offline zum Vorzeigen.

- **Hinzufügen:** „+ Ticket hinzufügen“ und PDF, Wallet-Ticket (.pkpass/.pkpasses/.espass), Screenshot oder Foto wählen (auch mehrere Dateien
  auf einmal, z. B. Tickets für mehrere Personen). Oder in Mail, Browser oder Galerie
  „Teilen → Tickets“ bzw. „Öffnen mit → Tickets“.
- Die App sucht automatisch QR-, Aztec-, PDF417-, Data-Matrix- und Strichcodes auf allen Seiten.
- **Datum automatisch:** Eine Texterkennung (Google ML Kit, offline in der App) liest die ersten
  Seiten und sucht das Veranstaltungsdatum samt Beginn-Uhrzeit, auch Festival-Zeiträume.
  Kauf-, Bestell- und vergangene Daten werden ignoriert. Danach nur Name prüfen und speichern.
- **Zusammenfassen:** Ein neues Ticket am selben Tag wie ein gespeichertes und mit ähnlichem Namen
  wird automatisch angehängt (wie ein Gruppenticket, „QR-Code 2 von 2“). Bei anderem Namen fragt die
  App nach. Dasselbe Ticket ein zweites Mal wird erkannt und nicht doppelt gespeichert.
- **Vorzeigen:** Ticket antippen. Der Code erscheint groß bei voller Helligkeit, das Display bleibt an.
  Mehrere Codes: wischen oder „Nächster“, mit Blätter-Animation (am Ende federt die Karte kurz). „Ganzes Ticket anzeigen“ zeigt die Seiten mit Zoom
  (zwei Finger oder doppelt tippen), blättern mit „‹ Zurück“ / „Weiter ›“ oder Wischen.
  Zoom und Position bleiben beim Blättern erhalten, auch hier mit Blätter-Animation.
- Code kleiner/größer: „−“ / „+“ neben der Beschriftung oder mit zwei Fingern. Die Größe wird gemerkt
  (manche Scanner lesen kleinere Codes besser).
- **Wallet-Tickets (.pkpass):** Code, Name, Datum, Uhrzeit und Festival-Zeitraum kommen exakt aus dem Pass.
  Für „Ganzes Ticket“ zeichnet die App eine Ticketseite im Wallet-Stil (Farben, Logo, Felder, Rückseite).
  Bündel (.pkpasses) werden zu einem Ticket mit mehreren Codes. Ebenso **.espass** (Format der App
  PassAndroid): Code, Beschreibung, Zeitraum, Farbe und Felder werden übernommen. Die Dateiart erkennt die App am Inhalt,
  auch wenn eine Mail-App sie als „unbekannte Datei“ weitergibt.
- Der Code wird gestochen scharf neu gezeichnet, wenn sein Inhalt dabei garantiert gleich bleibt
  (Probelesen). Sonst – z. B. bei Binärdaten wie DB-Tickets – zeigt die App den Ausschnitt aus dem Original.
- **Ablauf:** Nach der Veranstaltung rutscht das Ticket abgeblendet nach unten unter „Vorbei“ und wird
  7 Tage nach dem (letzten) Veranstaltungstag morgens um 6 Uhr samt Bildern gelöscht.
- Ticket lange drücken: bearbeiten oder löschen. „⚙“: Version und Update.
- Alles liegt nur im privaten App-Speicher, Internet braucht nur die Update-Prüfung.

Download: https://github.com/steffen-png/Netzelch/releases/download/tickets/Tickets.apk
