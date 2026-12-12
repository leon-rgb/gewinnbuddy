import {
  Download,
  ExternalLink,
  Layers,
  Monitor,
  Play,
  Settings,
  ShieldAlert,
  Square,
  Zap,
} from 'lucide-react';
import type { AppTab } from '../types';
import {
  canBrowserDisplayCapture,
  isNativeAndroid,
  type OverlayStatus,
} from '../lib/nativeShare';

interface FloatingAssistCardProps {
  overlayStatus: OverlayStatus;
  hasApiKey: boolean;
  isBusy: boolean;
  autoSubmitActions: boolean;
  onToggleAutoSubmitActions: (next: boolean) => void;
  onRequestOverlayPermission: () => Promise<void>;
  onRequestAccessibilityPermission: () => Promise<void>;
  onOpenAppDetailsSettings: () => Promise<void>;
  onStartOverlay: () => Promise<void>;
  onStopOverlay: () => Promise<void>;
  onOpenInstagram: () => Promise<void>;
  onBrowserScreenScan: () => Promise<void>;
  onNavigateTab: (tab: AppTab) => void;
}

export function FloatingAssistCard({
  overlayStatus,
  hasApiKey,
  isBusy,
  autoSubmitActions,
  onToggleAutoSubmitActions,
  onRequestOverlayPermission,
  onRequestAccessibilityPermission,
  onOpenAppDetailsSettings,
  onStartOverlay,
  onStopOverlay,
  onOpenInstagram,
  onBrowserScreenScan,
  onNavigateTab,
}: FloatingAssistCardProps) {
  const nativeAndroid = isNativeAndroid();
  const browserScanSupported = !nativeAndroid && canBrowserDisplayCapture();

  if (nativeAndroid) {
    return (
      <section className="card" aria-label="Halbautomatik Schwebender Knopf">
        <div className="row-between">
          <div className="row-inline">
            <Layers size={18} color="var(--accent)" />
            <h2 className="section-heading">Halbautomatik über Instagram</h2>
          </div>
          <span
            className={`badge ${overlayStatus.isRunning ? 'badge--active' : 'badge--neutral'}`}
          >
            {overlayStatus.isRunning ? 'Aktiv' : 'Bereit'}
          </span>
        </div>

        <p className="section-sub">
          Blendet einen kleinen Knopf über Instagram ein. Beim Antippen scannt GewinnBuddy den
          sichtbaren Post, prüft Laufzeit &amp; Aufgaben und kopiert den fertigen Kommentar
          automatisch in deine Zwischenablage.
        </p>

        {!overlayStatus.canDrawOverlays && (
          <button
            type="button"
            className="btn btn--secondary btn--full"
            onClick={() => void onRequestOverlayPermission()}
          >
            <ShieldAlert size={16} />
            1. „Über anderen Apps einblenden“ erlauben
          </button>
        )}

        {!hasApiKey && (
          <button
            type="button"
            className="btn btn--secondary btn--full"
            onClick={() => onNavigateTab('profile')}
          >
            Gemini API-Key im Steckbrief hinterlegen
          </button>
        )}

        {!overlayStatus.isRunning ? (
          <button
            type="button"
            className="btn btn--primary btn--full"
            disabled={isBusy || !overlayStatus.canDrawOverlays || !hasApiKey}
            onClick={() => void onStartOverlay()}
          >
            <Play size={16} />
            Schwebenden Knopf starten
          </button>
        ) : (
          <div style={{ display: 'flex', flexDirection: 'column', gap: 8 }}>
            <button
              type="button"
              className="btn btn--primary btn--full"
              onClick={() => void onOpenInstagram()}
            >
              <ExternalLink size={16} />
              Zu Instagram wechseln
            </button>
            <button
              type="button"
              className="btn btn--secondary btn--full"
              onClick={() => void onStopOverlay()}
            >
              <Square size={15} />
              Schwebenden Knopf beenden
            </button>
          </div>
        )}

        <div
          style={{
            marginTop: 4,
            paddingTop: 12,
            borderTop: '1px solid var(--border)',
            display: 'flex',
            flexDirection: 'column',
            gap: 10,
          }}
        >
          <div className="row-between">
            <div className="row-inline">
              <Zap size={16} color="var(--accent)" />
              <strong style={{ fontSize: '0.92rem' }}>1-Tap-Aufgaben (Bedienungshilfe)</strong>
            </div>
            <span
              className={`badge ${
                overlayStatus.accessibilityEnabled ? 'badge--active' : 'badge--neutral'
              }`}
            >
              {overlayStatus.accessibilityEnabled ? 'Aktiv' : 'Aus'}
            </span>
          </div>

          <p className="section-sub" style={{ marginTop: 0 }}>
            Erledigt Liken, Speichern, Folgen, Kommentieren, Story &amp; DM-Senden direkt in
            Instagram, sobald du im Overlay auf eine Aufgabe tippst.
          </p>

          {!overlayStatus.accessibilityEnabled && (
            <>
              <button
                type="button"
                className="btn btn--secondary btn--full"
                onClick={() => void onRequestAccessibilityPermission()}
              >
                <Zap size={16} />
                Bedienungshilfe aktivieren (1-Tap Liken/Folgen/Story)
              </button>
              <div className="banner banner--info" style={{ alignItems: 'center' }}>
                <div style={{ flex: 1, fontSize: '0.8rem' }}>
                  <strong>Android 13+ Hinweis:</strong> Falls der Schalter blockiert ist, zuerst in
                  den App-Infos oben rechts über <strong>⋮</strong>{' '}
                  „Eingeschränkte Einstellungen zulassen“ freigeben.
                </div>
                <button
                  type="button"
                  className="btn btn--secondary btn--sm"
                  onClick={() => void onOpenAppDetailsSettings()}
                >
                  <Settings size={13} />
                  App-Info öffnen
                </button>
              </div>
            </>
          )}

          <label
            style={{
              display: 'flex',
              alignItems: 'flex-start',
              gap: 10,
              cursor: 'pointer',
              padding: '8px 10px',
              borderRadius: 'var(--radius-md)',
              backgroundColor: 'var(--bg-subtle)',
              border: '1px solid var(--border)',
            }}
          >
            <input
              type="checkbox"
              checked={autoSubmitActions}
              onChange={(e) => onToggleAutoSubmitActions(e.target.checked)}
              style={{ marginTop: 2, width: 18, height: 18, accentColor: 'var(--accent)' }}
            />
            <div>
              <div style={{ fontSize: '0.88rem', fontWeight: 600 }}>
                Kommentar, DM &amp; Story direkt absenden
              </div>
              <div className="small-note">
                Aus = erst prüfen &amp; selbst auf Posten/Senden tippen
              </div>
            </div>
          </label>
        </div>
      </section>
    );
  }

  return (
    <section className="card card--subtle" aria-label="Halbautomatik Modus">
      <div className="row-between">
        <div className="row-inline">
          <Layers size={18} color="var(--accent)" />
          <h2 className="section-heading">Schwebender Instagram-Knopf</h2>
        </div>
        <span className="badge badge--accent">Android APK</span>
      </div>

      <p className="section-sub">
        In der installierten Android-App schwebt ein kleiner Knopf direkt über Instagram: 1×
        tippen scannt den sichtbaren Post, danach erledigst du Liken, Folgen, Story, Kommentar
        &amp; DM per Tipp auf jede Aufgabe.
      </p>

      <div className="chip-row">
        <a
          href="https://github.com/leon-rgb/gewinnbuddy/releases/latest/download/GewinnBuddy.apk"
          target="_blank"
          rel="noopener noreferrer"
          className="btn btn--secondary btn--sm"
        >
          <Download size={14} />
          Android-APK laden
        </a>

        {browserScanSupported && (
          <button
            type="button"
            className="btn btn--primary btn--sm"
            disabled={isBusy}
            onClick={() => void onBrowserScreenScan()}
          >
            <Monitor size={14} />
            Bildschirm-Fenster scannen
          </button>
        )}
      </div>
    </section>
  );
}
