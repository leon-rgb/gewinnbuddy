import { Download, ExternalLink, Layers, Monitor, Play, ShieldAlert, Square } from 'lucide-react';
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
  onRequestOverlayPermission: () => Promise<void>;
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
  onRequestOverlayPermission,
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
        tippen scannt den sichtbaren Post, prüft das Datum und kopiert Antwort + @Freunde sofort.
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
