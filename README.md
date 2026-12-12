# GewinnBuddy — Smarter Instagram-Gewinnspiel-Assistent (Android APK & PWA)

[![CI](https://github.com/leon-rgb/gewinnbuddy/actions/workflows/ci.yml/badge.svg)](https://github.com/leon-rgb/gewinnbuddy/actions/workflows/ci.yml)
[![Build Android APK](https://github.com/leon-rgb/gewinnbuddy/actions/workflows/build-android-apk.yml/badge.svg)](https://github.com/leon-rgb/gewinnbuddy/actions/workflows/build-android-apk.yml)

**GewinnBuddy** ist ein sicherer, halbautomatischer Begleiter für Instagram-Gewinnspiele auf dem Smartphone. Er automatisiert **nicht** das Klicken in Instagram (damit dein Account nicht gesperrt wird), sondern legt auf Wunsch einen **schwebenden Knopf direkt über Instagram** — ein Tipp scannt deinen Bildschirm per Google Gemini Vision und legt dir Checkliste + fertigen Kommentar sofort in die Zwischenablage.

---

## Features

- **Halbautomatischer Schwebender Instagram-Knopf (Android APK)**:
  - Während du durch Instagram scrollst, schwebt ein kleiner Knopf (`🎁 0/20`) am Bildschirmrand.
  - **1× Antippen** liest den sichtbaren Post per Android-Bildschirmaufnahme (`MediaProjection`) aus, prüft Laufzeit & Bedingungen und öffnet eine kompakte Ergebnis-Karte direkt über Instagram.
  - **Auto-Kopieren:** Der fertige Kommentar (inkl. persönlicher Antwort + rotierter `@Freunde`) wird automatisch kopiert — in Instagram nur noch auf *Einfügen → Posten* tippen.
  - **`+ Bild` für lange Texte:** Scrolle kurz weiter und tippe auf `+ Bild`, um bis zu 3 Ausschnitte eines langen Gewinnspiels gemeinsam auszuwerten.
- **Alternativ per Android Teilen-Menü (`Screenshot → Teilen → GewinnBuddy`)**: Funktioniert jederzeit auch ohne schwebenden Knopf.
- **KI-Auswertung & Laufzeit-Check**:
  - Erkennt automatisch, ob es sich wirklich um ein Gewinnspiel handelt.
  - Prüft das Enddatum sowie sichtbare Beitrags-Zeitstempel (*„vor 3 Wochen“*) gegen das heutige Datum, damit abgelaufene Gewinnspiele sofort aussortiert werden.
  - Erstellt eine abhakbare Aufgaben-Checkliste (*Folgen, Liken, Speichern, Kommentieren, DM senden, Story-Extralos*).
- **Persönliche Antworten nach deinem Steckbrief**:
  - Erkennt Fragen wie *„Was isst du am liebsten?“* oder *„Wohin würdest du reisen?“* und formuliert mit deinem Steckbrief 3 natürliche, lockere deutsche Kommentar-Vorschläge.
- **Freundesliste & Faire Rotation**:
  - Verwalte Accounts zum `@Markieren` und für `DM-Versand` (inkl. Massen-Import).
  - Rotiert automatisch die am längsten nicht genutzten Freunde durch, schließt Veranstalter-Accounts aus und lässt dich per Tipp neu rotieren.
- **20 / Stunde Schutzlimit & Teilnahme-Verlauf**:
  - Zählt Teilnahmen im rollierenden 60-Minuten-Fenster mit Countdown, warnt bei doppelten Gewinnspielen und speichert Gewinne (`🎉`) inkl. JSON-Backup.

---

## Installation auf Android

### Option 1: Native Android App (.apk) — Empfohlen (inkl. Schwebendem Knopf)
1. Lade die aktuelle APK direkt auf deinem Handy herunter:
   **[GewinnBuddy.apk (Latest Release)](https://github.com/leon-rgb/gewinnbuddy/releases/latest/download/GewinnBuddy.apk)**
2. Öffne die heruntergeladene Datei und erlaube bei Nachfrage **Unbekannte Apps installieren**.
3. Hinterlege im Tab **Steckbrief** deinen kostenlosen Gemini API-Key und im Tab **Freunde** deine Accounts.
4. Tippe im Tab **Prüfen** auf **„Über anderen Apps einblenden“ erlauben** → **Schwebenden Knopf starten** → **Zu Instagram wechseln**.

### Option 2: Live Web-App (PWA) im Handy- oder Desktop-Browser
- Öffne **[leon-rgb.github.io/gewinnbuddy](https://leon-rgb.github.io/gewinnbuddy/)** in Android Chrome (oder Desktop-Browser inkl. *Bildschirm-Fenster scannen*) und installiere die App über das Browser-Menü.

---

## Kostenlosen Google Gemini API-Key einrichten (ca. 30 Sekunden)

1. Öffne [aistudio.google.com/apikey](https://aistudio.google.com/apikey) und melde dich mit deinem Google-Konto an.
2. Tippe auf **Create API key** (das kostenlose Free-Tier genügt vollkommen).
3. Füge den Key in GewinnBuddy unter **Steckbrief** ein und tippe auf **Verbindung testen**. Der Key bleibt ausschließlich lokal in deinem Handy-Speicher.

---

## Entwicklung & Tests

```bash
npm install
npm run lint        # oxlint (--deny-warnings)
npm run typecheck   # tsc -b
npm test            # Vitest Unit- & UI-Tests
npm run cap:sync    # Web-Build + Sync nach Android
```
