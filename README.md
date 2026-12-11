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

# Vegan-Scanner – dritte App (Modul `vegan`)

Zutatenliste eines Produkts fotografieren, die App fragt Claude (KI von Anthropic) und zeigt an, ob das Produkt vegan ist.

- Großer Knopf „Zutatenliste fotografieren“ öffnet die Kamera, „Bild aus Galerie“ nimmt ein vorhandenes Foto.
- Ergebnis als große Karte: grün „Vegan“, rot „Nicht vegan“, gelb „Unklar“.
- Darunter: kritische Zutaten (tierisch) und unsichere Zutaten (z. B. E471, Aromen) jeweils mit Grund, der Spurenhinweis („Kann Spuren von Milch enthalten“ macht ein Produkt **nicht** unvegan), eine kurze Erklärung, der erkannte Text zum Aufklappen und das Foto.
- Auch fremdsprachige Zutatenlisten werden ausgewertet.
- „⚙“ oben rechts: Einstellungen mit API-Schlüssel, Version und Update-Knopf. Ein oranger Punkt zeigt ein Update an.

## Installation

1. Auf dem Handy öffnen: https://github.com/steffen-png/Netzelch/releases/download/vegan/VeganScanner.apk
2. Die Datei antippen und „Installieren“ wählen (beim ersten Mal „Apps aus dieser Quelle erlauben“ einschalten).

## API-Schlüssel einrichten

Die App braucht einen eigenen Anthropic-API-Schlüssel:

1. Auf https://console.anthropic.com anmelden bzw. ein Konto anlegen und unter „Billing“ etwas Guthaben aufladen.
2. Unter „API Keys“ → „Create Key“ einen Schlüssel erzeugen (beginnt mit `sk-ant-`) und kopieren.
3. In der App auf „⚙“ tippen, den Schlüssel einfügen und „Speichern“ tippen.

Ohne Schlüssel führt der Scan-Knopf direkt zu den Einstellungen.

## Kosten und Datenschutz

- Jeder Scan ist ein bezahlter API-Aufruf über dein Anthropic-Konto (Modell Claude Opus 5.5). Die Kosten siehst du in der Console unter „Usage“/„Billing“.
- Der Schlüssel liegt nur auf dem Handy (privater App-Speicher), nicht im Code und nicht auf GitHub. Wer die App mit deinem Schlüssel benutzt, scannt auf deine Kosten. Die App ist deshalb nur für den privaten Gebrauch gedacht. Gib das Handy mit eingetragenem Schlüssel nicht weiter und teile den Schlüssel nicht.
- Das Foto wird zur Auswertung an Anthropic geschickt.

Download: https://github.com/steffen-png/Netzelch/releases/download/vegan/VeganScanner.apk

Das Ergebnis ist eine KI-Einschätzung. Im Zweifel die Verpackung selbst prüfen.
