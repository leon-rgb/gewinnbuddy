# GewinnBuddy — Smarter Instagram-Gewinnspiel-Assistent (Android APK & PWA)

[![CI](https://github.com/leon-rgb/gewinnbuddy/actions/workflows/ci.yml/badge.svg)](https://github.com/leon-rgb/gewinnbuddy/actions/workflows/ci.yml)
[![Build Android APK](https://github.com/leon-rgb/gewinnbuddy/actions/workflows/build-android-apk.yml/badge.svg)](https://github.com/leon-rgb/gewinnbuddy/actions/workflows/build-android-apk.yml)

**GewinnBuddy** ist ein sicherer, halbautomatischer Begleiter für Instagram-Gewinnspiele auf dem Smartphone. Er automatisiert **nicht** das Klicken in Instagram (damit dein Account nicht gesperrt wird), sondern übernimmt die gesamte Denk- und Tipparbeit per **Android-Teilen-Menü + Google Gemini Vision**.

---

## Features

- **Android Teilen-Integration (`Screenshot → Teilen → GewinnBuddy`)**: Mache bei einem Instagram-Gewinnspiel einen Screenshot (oder teile den Beitragslink) und wähle **Mit GewinnBuddy prüfen**.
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

### Option 1: Native Android App (.apk) — Empfohlen
1. Lade die aktuelle APK direkt auf deinem Handy herunter:
   **[GewinnBuddy.apk (Latest Release)](https://github.com/leon-rgb/gewinnbuddy/releases/latest/download/GewinnBuddy.apk)**
2. Öffne die heruntergeladene Datei und erlaube bei Nachfrage **Unbekannte Apps installieren**.
3. Öffne Instagram bei einem Gewinnspiel → **Screenshot machen** → **Teilen → GewinnBuddy**.

### Option 2: Live Web-App (PWA) im Handy-Browser
- Öffne **[leon-rgb.github.io/gewinnbuddy](https://leon-rgb.github.io/gewinnbuddy/)** in Android Chrome und tippe im Menü auf **App installieren / Zum Startbildschirm hinzufügen**.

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
