import { useState } from 'react';
import { CheckCircle2, ExternalLink, Eye, EyeOff, KeyRound, Loader2, ShieldCheck } from 'lucide-react';
import type { AppSettings, CommentTone, EmojiLevel, GeminiModel, UserProfile } from '../types';
import { testGeminiConnection } from '../lib/geminiAnalyzer';

interface ProfileTabProps {
  profile: UserProfile;
  settings: AppSettings;
  onProfileChange: (next: UserProfile) => void;
  onSettingsChange: (next: AppSettings) => void;
}

const MODEL_OPTIONS: Array<{ id: string; label: string }> = [
  { id: 'gemini-3.5-flash-lite', label: 'Gemini 3.5 Flash-Lite (Empfohlen · schnell & gratis)' },
  { id: 'gemini-3.8-flash', label: 'Gemini 3.8 Flash (Sehr stark · gratis)' },
  { id: 'gemini-4-hydrogen', label: 'Gemini 4 Hydrogen (Neuestes Gemini 4 · gratis)' },
  { id: 'gemini-3.6-flash', label: 'Gemini 3.6 Flash (Gratis)' },
  { id: 'gemini-3.1-flash-lite', label: 'Gemini 3.1 Flash-Lite (Kompakt · gratis)' },
];

export function ProfileTab({
  profile,
  settings,
  onProfileChange,
  onSettingsChange,
}: ProfileTabProps) {
  const [showKey, setShowKey] = useState(false);
  const [testingKey, setTestingKey] = useState(false);
  const [testResult, setTestResult] = useState<{ ok: boolean; message: string } | null>(null);

  const hasCustomModel = !MODEL_OPTIONS.some((opt) => opt.id === settings.geminiModel);

  const handleTestConnection = async () => {
    setTestingKey(true);
    setTestResult(null);
    const res = await testGeminiConnection(settings.geminiApiKey, settings.geminiModel);
    if (res.ok && res.resolvedModel && res.resolvedModel !== settings.geminiModel) {
      onSettingsChange({ ...settings, geminiModel: res.resolvedModel });
    }
    setTestResult({ ok: res.ok, message: res.message });
    setTestingKey(false);
  };

  return (
    <div className="app-tab" style={{ display: 'flex', flexDirection: 'column', gap: 14 }}>
      <section className="card" aria-label="Google Gemini API-Key">
        <div className="row-between">
          <div className="row-inline">
            <KeyRound size={18} color="var(--accent)" />
            <h2 className="section-heading">KI-Screenshot-Erkennung (Gemini)</h2>
          </div>
          <span
            className={`badge ${settings.geminiApiKey.trim() ? 'badge--active' : 'badge--soon'}`}
          >
            {settings.geminiApiKey.trim() ? 'Bereit' : 'Key fehlt'}
          </span>
        </div>

        <p className="section-sub">
          Liest deine Instagram-Screenshots aus, prüft das Ablaufdatum und beantwortet Fragen
          passend zu deinem Steckbrief.
        </p>

        <div className="field">
          <label className="field-label" htmlFor="gemini-key-input">
            Kostenloser Google Gemini API-Key (bleibt nur auf deinem Gerät)
          </label>
          <div className="row-inline">
            <input
              id="gemini-key-input"
              type={showKey ? 'text' : 'password'}
              className="input mono"
              placeholder="AIzaSy..."
              value={settings.geminiApiKey}
              onChange={(e) => {
                setTestResult(null);
                onSettingsChange({
                  ...settings,
                  geminiApiKey: e.target.value.replace(/\s+/g, ''),
                });
              }}
            />
            <button
              type="button"
              className="icon-btn"
              aria-label={showKey ? 'API-Key verbergen' : 'API-Key anzeigen'}
              onClick={() => setShowKey((v) => !v)}
            >
              {showKey ? <EyeOff size={16} /> : <Eye size={16} />}
            </button>
          </div>
        </div>

        <div className="field">
          <label className="field-label" htmlFor="gemini-model-select">
            KI-Modell
          </label>
          <select
            id="gemini-model-select"
            className="select"
            value={settings.geminiModel}
            onChange={(e) =>
              onSettingsChange({ ...settings, geminiModel: e.target.value as GeminiModel })
            }
          >
            {MODEL_OPTIONS.map((opt) => (
              <option key={opt.id} value={opt.id}>
                {opt.label}
              </option>
            ))}
            {hasCustomModel && settings.geminiModel && (
              <option value={settings.geminiModel}>{settings.geminiModel} (Auto-erkannt)</option>
            )}
          </select>
        </div>

        <div className="row-between">
          <a
            href="https://aistudio.google.com/apikey"
            target="_blank"
            rel="noopener noreferrer"
            className="btn btn--secondary btn--sm"
          >
            <ExternalLink size={14} />
            Kostenlosen Key holen
          </a>
          <button
            type="button"
            className="btn btn--primary btn--sm"
            disabled={testingKey || !settings.geminiApiKey.trim()}
            onClick={() => void handleTestConnection()}
          >
            {testingKey ? <Loader2 size={14} className="spin" /> : <CheckCircle2 size={14} />}
            Verbindung testen
          </button>
        </div>

        {testResult && (
          <div className={`banner ${testResult.ok ? 'banner--success' : 'banner--danger'}`}>
            <span>{testResult.message}</span>
          </div>
        )}

        <ol className="step-list">
          <li>Auf „Kostenlosen Key holen“ tippen &amp; mit deinem Google-Konto anmelden.</li>
          <li>Auf „Create API key“ tippen (kostenloses Free-Tier reicht locker).</li>
          <li>Key kopieren und oben einfügen — fertig.</li>
        </ol>
      </section>

      <section className="card" aria-label="Mein Steckbrief">
        <div>
          <h2 className="section-heading">Mein Steckbrief für Gewinnspiel-Fragen</h2>
          <p className="section-sub">
            Optional: Auch wenn du hier nichts ausfüllst, denkt sich GewinnBuddy automatisch passende
            Antworten aus (inkl. Rätsel &amp; Aktien/Unternehmen z. B. bei Trade Republic). Wenn du
            Vorlieben einträgst, klingen persönliche Antworten noch mehr nach dir.
          </p>
        </div>

        <div className="field">
          <label className="field-label" htmlFor="profile-food">
            Lieblingsessen &amp; Drinks
          </label>
          <input
            id="profile-food"
            type="text"
            className="input"
            placeholder="z. B. Steinofenpizza, Pasta, Sushi, Iced Matcha"
            value={profile.favoriteFood}
            onChange={(e) => onProfileChange({ ...profile, favoriteFood: e.target.value })}
          />
        </div>

        <div className="field">
          <label className="field-label" htmlFor="profile-travel">
            Lieblings-Reiseziele
          </label>
          <input
            id="profile-travel"
            type="text"
            className="input"
            placeholder="z. B. Italien, Mallorca, Berge, Städtetrips"
            value={profile.travelDestinations}
            onChange={(e) => onProfileChange({ ...profile, travelDestinations: e.target.value })}
          />
        </div>

        <div className="field">
          <label className="field-label" htmlFor="profile-hobbies">
            Hobbys &amp; Interessen
          </label>
          <input
            id="profile-hobbies"
            type="text"
            className="input"
            placeholder="z. B. Radfahren, Kochen, Serien, Fitness, Konzerte"
            value={profile.hobbies}
            onChange={(e) => onProfileChange({ ...profile, hobbies: e.target.value })}
          />
        </div>

        <div className="field">
          <label className="field-label" htmlFor="profile-style">
            Lieblingsfarben &amp; Stil
          </label>
          <input
            id="profile-style"
            type="text"
            className="input"
            placeholder="z. B. Schwarz, Beige, minimalistisch, sportlich"
            value={profile.styleAndColors}
            onChange={(e) => onProfileChange({ ...profile, styleAndColors: e.target.value })}
          />
        </div>

        <div className="field">
          <label className="field-label" htmlFor="profile-notes">
            Weitere Infos über dich (optional)
          </label>
          <textarea
            id="profile-notes"
            className="textarea"
            placeholder="z. B. habe eine Katze, trinke gerne Espresso, liebe Weihnachten..."
            value={profile.aboutMeNotes}
            onChange={(e) => onProfileChange({ ...profile, aboutMeNotes: e.target.value })}
          />
        </div>

        <div style={{ display: 'grid', gridTemplateColumns: '1fr 1fr', gap: 10 }}>
          <div className="field">
            <label className="field-label" htmlFor="profile-tone">
              Kommentar-Tonfall
            </label>
            <select
              id="profile-tone"
              className="select"
              value={profile.tone}
              onChange={(e) =>
                onProfileChange({ ...profile, tone: e.target.value as CommentTone })
              }
            >
              <option value="casual">Locker &amp; natürlich</option>
              <option value="short">Kurz &amp; knapp</option>
              <option value="enthusiastic">Begeistert</option>
            </select>
          </div>

          <div className="field">
            <label className="field-label" htmlFor="profile-emoji">
              Emojis
            </label>
            <select
              id="profile-emoji"
              className="select"
              value={profile.emojiLevel}
              onChange={(e) =>
                onProfileChange({ ...profile, emojiLevel: e.target.value as EmojiLevel })
              }
            >
              <option value="none">Keine</option>
              <option value="subtle">Dezent (1 Emoji)</option>
              <option value="normal">Normal (2–3 Emojis)</option>
            </select>
          </div>
        </div>
      </section>

      <section className="card" aria-label="Stundenlimit">
        <div className="row-inline">
          <ShieldCheck size={18} color="var(--accent)" />
          <h2 className="section-heading">Schutzlimit pro Stunde</h2>
        </div>
        <div className="field">
          <label className="field-label" htmlFor="max-per-hour-input">
            Max. Teilnahmen innerhalb von 60 Minuten (Empfohlen: 20)
          </label>
          <input
            id="max-per-hour-input"
            type="number"
            min={1}
            max={50}
            className="input mono"
            value={settings.maxPerHour}
            onChange={(e) => {
              const val = Number.parseInt(e.target.value, 10);
              onSettingsChange({
                ...settings,
                maxPerHour: Number.isFinite(val) ? Math.max(1, Math.min(50, val)) : 20,
              });
            }}
          />
        </div>
      </section>
    </div>
  );
}
