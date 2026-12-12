import { useMemo, useState } from 'react';
import {
  AlertTriangle,
  Camera,
  CheckCircle2,
  ClipboardCopy,
  ExternalLink,
  ImagePlus,
  Loader2,
  RefreshCw,
  Send,
  Sparkles,
  Trash2,
  UserPlus,
  X,
} from 'lucide-react';
import type {
  AppSettings,
  AppTab,
  FriendAccount,
  GiveawayAnalysis,
  ParticipationEntry,
  UploadedImage,
  UserProfile,
} from '../types';
import { getDemoPosts } from '../lib/demoPosts';
import { extractFirstInstagramUrl, extractInstagramShortcode, findDuplicateEntry } from '../lib/duplicates';
import { composeFinalComment, pickRotatedFriends } from '../lib/friends';
import { compressImageToJpegBase64 } from '../lib/imageUtils';
import { buildCommentsFromHint } from '../lib/localFallbackAnalyzer';
import {
  copyToClipboard,
  openInstagramTarget,
  type OverlayStatus,
} from '../lib/nativeShare';
import type { RollingHourStats } from '../lib/rateLimiter';
import { createId } from '../lib/storage';
import { FloatingAssistCard } from './FloatingAssistCard';

interface AnalyzeTabProps {
  settings: AppSettings;
  profile: UserProfile;
  friends: FriendAccount[];
  history: ParticipationEntry[];
  rateStats: RollingHourStats;
  overlayStatus: OverlayStatus;
  images: UploadedImage[];
  captionText: string;
  analysis: GiveawayAnalysis | null;
  isAnalyzing: boolean;
  analysisError: string | null;
  analysisRunId: number;
  hasSavedCurrent: boolean;
  onImagesChange: (images: UploadedImage[]) => void;
  onCaptionTextChange: (text: string) => void;
  onAnalysisChange: (next: GiveawayAnalysis | null) => void;
  onAnalysisErrorChange: (msg: string | null) => void;
  onHasSavedChange: (saved: boolean) => void;
  onRunAnalysis: (overrideText?: string, overrideImages?: UploadedImage[], customHint?: string) => Promise<void>;
  onRecordParticipation: (payload: {
    entry: ParticipationEntry;
    taggedFriendIds: string[];
    dmFriendIds: string[];
  }) => void;
  onToggleAutoSubmitActions: (next: boolean) => void;
  onRequestOverlayPermission: () => Promise<void>;
  onRequestAccessibilityPermission: () => Promise<void>;
  onOpenAppDetailsSettings: () => Promise<void>;
  onStartOverlay: () => Promise<void>;
  onStopOverlay: () => Promise<void>;
  onBrowserScreenScan: () => Promise<void>;
  onNavigateTab: (tab: AppTab) => void;
  onNotify: (msg: string) => void;
}

export function AnalyzeTab({
  settings,
  profile,
  friends,
  history,
  rateStats,
  overlayStatus,
  images,
  captionText,
  analysis,
  isAnalyzing,
  analysisError,
  analysisRunId,
  hasSavedCurrent,
  onImagesChange,
  onCaptionTextChange,
  onAnalysisChange,
  onAnalysisErrorChange,
  onHasSavedChange,
  onRunAnalysis,
  onRecordParticipation,
  onToggleAutoSubmitActions,
  onRequestOverlayPermission,
  onRequestAccessibilityPermission,
  onOpenAppDetailsSettings,
  onStartOverlay,
  onStopOverlay,
  onBrowserScreenScan,
  onNavigateTab,
  onNotify,
}: AnalyzeTabProps) {
  const [selectedVariantIdx, setSelectedVariantIdx] = useState(0);
  const [customHint, setCustomHint] = useState('');
  const [tagOffset, setTagOffset] = useState(0);
  const [dmOffset, setDmOffset] = useState(0);
  const [manualOverride, setManualOverride] = useState<{ key: string; value: string } | null>(null);

  const demoPosts = useMemo(() => getDemoPosts(), []);

  const excludeOrganizers = useMemo(() => {
    if (!analysis) return [];
    return [analysis.organizerHandle, ...analysis.coHostHandles].filter(Boolean);
  }, [analysis]);

  const selectedTagFriends = useMemo(() => {
    if (!analysis || analysis.tagCount <= 0) return [];
    return pickRotatedFriends(friends, 'tag', analysis.tagCount, excludeOrganizers, tagOffset);
  }, [analysis, friends, excludeOrganizers, tagOffset]);

  const selectedDmFriends = useMemo(() => {
    if (!analysis || !analysis.requiresDmShare || analysis.dmShareCount <= 0) return [];
    return pickRotatedFriends(friends, 'dm', analysis.dmShareCount, excludeOrganizers, dmOffset);
  }, [analysis, friends, excludeOrganizers, dmOffset]);

  const safeVariantIdx =
    analysis && selectedVariantIdx < analysis.commentBodies.length ? selectedVariantIdx : 0;

  const activeBody = useMemo(() => {
    if (!analysis || analysis.commentBodies.length === 0) return '';
    return analysis.commentBodies[safeVariantIdx] ?? analysis.commentBodies[0] ?? '';
  }, [analysis, safeVariantIdx]);

  const composedComment = useMemo(() => {
    if (!analysis || !analysis.isGiveaway) return '';
    return composeFinalComment(
      activeBody,
      selectedTagFriends.map((f) => f.handle),
    );
  }, [analysis, activeBody, selectedTagFriends]);

  const commentKey = `${analysisRunId}:${safeVariantIdx}:${tagOffset}:${activeBody}:${selectedTagFriends.map((f) => f.handle).join(',')}`;
  const editedComment =
    manualOverride && manualOverride.key === commentKey ? manualOverride.value : composedComment;

  const handleFilesSelected = async (files: FileList | null) => {
    if (!files || files.length === 0) return;
    const slots = Math.max(0, 3 - images.length);
    if (slots === 0) {
      onNotify('Maximal 3 Screenshots pro Prüfung.');
      return;
    }

    const picked = Array.from(files).slice(0, slots);
    try {
      const processed = await Promise.all(
        picked.map((file) => compressImageToJpegBase64(file, 1600, 0.84, file.name)),
      );
      onImagesChange([...images, ...processed]);
      onAnalysisErrorChange(null);
    } catch {
      onAnalysisErrorChange('Ein Screenshot konnte nicht gelesen werden.');
    }
  };

  const handlePaste = async (e: React.ClipboardEvent) => {
    const items = Array.from(e.clipboardData?.items ?? []);
    const imageFiles = items
      .filter((item) => item.type.startsWith('image/'))
      .map((item) => item.getAsFile())
      .filter((file): file is File => Boolean(file));

    if (imageFiles.length > 0) {
      e.preventDefault();
      const dt = new DataTransfer();
      imageFiles.forEach((f) => dt.items.add(f));
      await handleFilesSelected(dt.files);
    }
  };

  const handleApplyCustomHint = async () => {
    if (!analysis || !customHint.trim()) return;
    setSelectedVariantIdx(0);
    setManualOverride(null);
    if (settings.geminiApiKey.trim()) {
      await onRunAnalysis(captionText, images, customHint);
      return;
    }
    const updatedBodies = buildCommentsFromHint(customHint, profile);
    onAnalysisChange({
      ...analysis,
      commentBodies: updatedBodies,
      profileMatchNote: `Antwort anhand deines Stichworts „${customHint.trim()}“ erstellt.`,
    });
    onNotify('Kommentar mit deinem Stichwort aktualisiert.');
  };

  const handleLoadDemo = async (caption: string) => {
    onCaptionTextChange(caption);
    onImagesChange([]);
    setCustomHint('');
    setSelectedVariantIdx(0);
    setManualOverride(null);
    await onRunAnalysis(caption, []);
  };

  const handleCopyAndOpenInstagram = async () => {
    if (!editedComment.trim()) return;
    const ok = await copyToClipboard(editedComment);
    if (ok) {
      onNotify('Kommentar kopiert — Instagram öffnet...');
    } else {
      onNotify('Bitte Kommentar manuell markieren & kopieren.');
    }
    const detectedUrl = extractFirstInstagramUrl(captionText);
    await openInstagramTarget({
      url: detectedUrl ?? undefined,
      handle: analysis?.organizerHandle || undefined,
    });
  };

  const handleSaveParticipation = () => {
    if (!analysis || !analysis.isGiveaway || rateStats.isLimitReached || hasSavedCurrent) {
      return;
    }
    const detectedUrl = extractFirstInstagramUrl(captionText) ?? undefined;
    const entry: ParticipationEntry = {
      id: createId('part'),
      createdAt: Date.now(),
      organizerHandle: analysis.organizerHandle || '@unbekannt',
      prize: analysis.prize,
      postUrl: detectedUrl,
      postShortcode: extractInstagramShortcode(detectedUrl ?? captionText) ?? undefined,
      deadlineIso: analysis.deadlineIso,
      deadlineText: analysis.deadlineText,
      commentUsed: editedComment.trim(),
      taggedFriends: selectedTagFriends.map((f) => f.handle),
      dmFriends: selectedDmFriends.map((f) => f.handle),
      outcome: 'open',
    };

    onRecordParticipation({
      entry,
      taggedFriendIds: selectedTagFriends.map((f) => f.id),
      dmFriendIds: selectedDmFriends.map((f) => f.id),
    });
    onNotify('Teilnahme gespeichert & Stundenlimit aktualisiert!');
  };

  const duplicateEntry = useMemo(() => {
    if (!analysis || !analysis.isGiveaway) return null;
    const url = extractFirstInstagramUrl(captionText) ?? undefined;
    return findDuplicateEntry(history, {
      postUrl: url,
      organizerHandle: analysis.organizerHandle,
      prize: analysis.prize,
    });
  }, [analysis, captionText, history]);

  const toggleTask = (taskId: string) => {
    if (!analysis) return;
    onAnalysisChange({
      ...analysis,
      tasks: analysis.tasks.map((t) => (t.id === taskId ? { ...t, completed: !t.completed } : t)),
    });
  };

  const missingTagFriends =
    analysis && analysis.tagCount > selectedTagFriends.length
      ? analysis.tagCount - selectedTagFriends.length
      : 0;

  return (
    <div className="app-tab" onPaste={handlePaste} style={{ display: 'flex', flexDirection: 'column', gap: 14 }}>
      <FloatingAssistCard
        overlayStatus={overlayStatus}
        hasApiKey={Boolean(settings.geminiApiKey.trim())}
        isBusy={isAnalyzing}
        autoSubmitActions={settings.autoSubmitActions}
        onToggleAutoSubmitActions={onToggleAutoSubmitActions}
        onRequestOverlayPermission={onRequestOverlayPermission}
        onRequestAccessibilityPermission={onRequestAccessibilityPermission}
        onOpenAppDetailsSettings={onOpenAppDetailsSettings}
        onStartOverlay={onStartOverlay}
        onStopOverlay={onStopOverlay}
        onOpenInstagram={() => openInstagramTarget({})}
        onBrowserScreenScan={onBrowserScreenScan}
        onNavigateTab={onNavigateTab}
      />

      {!settings.geminiApiKey.trim() && (
        <div className="banner banner--warning">
          <AlertTriangle size={18} style={{ flexShrink: 0, marginTop: 2 }} />
          <div>
            <strong>Für Screenshots Gemini API-Key hinterlegen:</strong> Unter{' '}
            <button
              type="button"
              onClick={() => onNavigateTab('profile')}
              style={{ textDecoration: 'underline', fontWeight: 700, padding: 0 }}
            >
              Steckbrief
            </button>{' '}
            kostenlos einfügen. Text- & Demo-Gewinnspiele klappen auch sofort ohne Key.
          </div>
        </div>
      )}

      {!analysis && images.length === 0 && !captionText.trim() && (
        <div className="card card--subtle">
          <div className="row-inline">
            <Camera size={18} color="var(--accent)" />
            <strong>Alternativ per Teilen-Menü</strong>
          </div>
          <ol className="step-list">
            <li>In Instagram beim Gewinnspiel einen <strong>Screenshot</strong> machen.</li>
            <li>Unten auf <strong>Teilen → GewinnBuddy</strong> tippen (oder hier hochladen).</li>
            <li>Antwort &amp; rotierte @Freunde prüfen, kopieren und sicher in Instagram absenden.</li>
          </ol>
        </div>
      )}

      <section className="card" aria-label="Gewinnspiel eingeben">
        <div className="card-header">
          <div>
            <h2 className="section-heading">Gewinnspiel prüfen</h2>
            <p className="section-sub">Screenshot(s) teilen, einfügen oder Text reinkopieren</p>
          </div>
          {(images.length > 0 || captionText.trim() || analysis) && (
            <button
              type="button"
              className="btn btn--ghost btn--sm"
              onClick={() => {
                onImagesChange([]);
                onCaptionTextChange('');
                onAnalysisChange(null);
                onAnalysisErrorChange(null);
                onHasSavedChange(false);
                setCustomHint('');
                setSelectedVariantIdx(0);
                setManualOverride(null);
              }}
              aria-label="Eingabe leeren"
            >
              <Trash2 size={15} />
              Leeren
            </button>
          )}
        </div>

        <label className="upload-zone" htmlFor="screenshot-input">
          <ImagePlus size={22} color="var(--accent)" />
          <span style={{ fontWeight: 600 }}>Screenshot(s) auswählen (max. 3)</span>
          <span className="small-note">PNG, JPG oder direkt aus Zwischenablage einfügen</span>
          <input
            id="screenshot-input"
            type="file"
            accept="image/*"
            multiple
            onChange={(e) => {
              void handleFilesSelected(e.target.files);
              e.target.value = '';
            }}
          />
        </label>

        {images.length > 0 && (
          <div className="thumb-grid">
            {images.map((img) => (
              <div key={img.id} className="thumb-item">
                <img src={img.previewDataUrl} alt={img.name ?? 'Hochgeladener Screenshot'} />
                <button
                  type="button"
                  className="thumb-remove"
                  aria-label="Screenshot entfernen"
                  onClick={() => onImagesChange(images.filter((item) => item.id !== img.id))}
                >
                  <X size={14} />
                </button>
              </div>
            ))}
          </div>
        )}

        <div className="field">
          <label className="field-label" htmlFor="caption-input">
            Post-Text oder Instagram-Link (optional bei Screenshot)
          </label>
          <textarea
            id="caption-input"
            className="textarea"
            placeholder="Text des Instagram-Posts oder Link hier einfügen..."
            value={captionText}
            onChange={(e) => onCaptionTextChange(e.target.value)}
          />
        </div>

        <div className="chip-row" aria-label="Beispiel-Gewinnspiele">
          {demoPosts.map((demo) => (
            <button
              key={demo.id}
              type="button"
              className="chip"
              onClick={() => void handleLoadDemo(demo.caption)}
            >
              <Sparkles size={13} />
              {demo.title}
            </button>
          ))}
        </div>

        <button
          id="analyze-btn"
          type="button"
          className="btn btn--primary btn--full"
          disabled={isAnalyzing || (!captionText.trim() && images.length === 0)}
          onClick={() => {
            setSelectedVariantIdx(0);
            setManualOverride(null);
            void onRunAnalysis();
          }}
        >
          {isAnalyzing ? (
            <>
              <Loader2 size={18} className="spin" />
              Analysiere Gewinnspiel...
            </>
          ) : (
            <>
              <Sparkles size={18} />
              Jetzt analysieren
            </>
          )}
        </button>

        {analysisError && (
          <div className="banner banner--danger" role="alert">
            <AlertTriangle size={18} style={{ flexShrink: 0, marginTop: 2 }} />
            <span>{analysisError}</span>
          </div>
        )}
      </section>

      {analysis && !analysis.isGiveaway && (
        <section className="card" aria-label="Kein Gewinnspiel erkannt">
          <div className="row-between">
            <span className="badge badge--neutral">Kein Gewinnspiel erkannt</span>
            {analysis.organizerHandle && <span className="mono">{analysis.organizerHandle}</span>}
          </div>
          <p style={{ margin: 0, color: 'var(--text-secondary)', fontSize: '0.92rem' }}>
            {analysis.notGiveawayReason ||
              'Dieser Beitrag sieht nicht nach einem Gewinnspiel aus.'}
          </p>
        </section>
      )}

      {analysis && analysis.isGiveaway && (
        <div style={{ display: 'flex', flexDirection: 'column', gap: 14 }}>
          <section className="card" aria-label="Auswertung und Laufzeit">
            <div className="row-between">
              <span
                className={`badge ${
                  analysis.status === 'active'
                    ? 'badge--active'
                    : analysis.status === 'ending_soon'
                      ? 'badge--soon'
                      : analysis.status === 'expired'
                        ? 'badge--expired'
                        : 'badge--neutral'
                }`}
              >
                {analysis.status === 'active'
                  ? 'Aktiv'
                  : analysis.status === 'ending_soon'
                    ? 'Endet bald'
                    : analysis.status === 'expired'
                      ? 'Abgelaufen'
                      : 'Laufzeit unklar'}
              </span>
              <span className="small-note">
                {analysis.sourceEngine === 'gemini' ? 'KI-Vision' : 'Lokale Text-Analyse'}
              </span>
            </div>

            <div>
              <h3 style={{ margin: 0, fontSize: '1.08rem', fontWeight: 700 }}>{analysis.prize}</h3>
              <p className="section-sub">
                {analysis.organizerHandle ? (
                  <>
                    Veranstalter: <strong className="mono">{analysis.organizerHandle}</strong>
                  </>
                ) : (
                  'Veranstalter nicht eindeutig erkannt'
                )}
                {analysis.coHostHandles.length > 0 && ` (+ ${analysis.coHostHandles.join(', ')})`}
              </p>
            </div>

            <div
              className={`banner ${
                analysis.status === 'expired'
                  ? 'banner--danger'
                  : analysis.status === 'ending_soon' || analysis.status === 'unknown'
                    ? 'banner--warning'
                    : 'banner--success'
              }`}
            >
              {analysis.status === 'expired' ? (
                <AlertTriangle size={18} style={{ flexShrink: 0, marginTop: 2 }} />
              ) : (
                <CheckCircle2 size={18} style={{ flexShrink: 0, marginTop: 2 }} />
              )}
              <div>
                <strong>{analysis.statusSummary}</strong>
                {analysis.postAgeHint && (
                  <div style={{ fontSize: '0.82rem', opacity: 0.9 }}>
                    Sichtbares Beitragsalter: {analysis.postAgeHint}
                  </div>
                )}
              </div>
            </div>

            {!hasSavedCurrent && duplicateEntry && (
              <div className="banner banner--warning" role="status">
                <AlertTriangle size={18} style={{ flexShrink: 0, marginTop: 2 }} />
                <div>
                  <strong>Bereits teilgenommen!</strong> Am{' '}
                  {new Date(duplicateEntry.createdAt).toLocaleDateString('de-DE')} um{' '}
                  {new Date(duplicateEntry.createdAt).toLocaleTimeString('de-DE', {
                    hour: '2-digit',
                    minute: '2-digit',
                  })}{' '}
                  Uhr schon im Verlauf gespeichert.
                </div>
              </div>
            )}
          </section>

          {analysis.status === 'expired' ? (
            <section className="card">
              <p style={{ margin: 0, fontSize: '0.92rem', color: 'var(--text-secondary)' }}>
                Dieses Gewinnspiel ist abgelaufen — deine Stundenquote bleibt geschont. Wenn das
                Datum doch falsch gelesen wurde, kannst du den Text oben ergänzen und erneut prüfen.
              </p>
            </section>
          ) : (
            <>
              {analysis.tasks.length > 0 && (
                <section className="card" aria-label="Aufgaben-Checkliste">
                  <div className="row-between">
                    <h3 className="section-heading">Aufgaben-Checkliste</h3>
                    <span className="small-note">
                      {analysis.tasks.filter((t) => t.completed).length} / {analysis.tasks.length}{' '}
                      abgehakt
                    </span>
                  </div>

                  <div className="task-list">
                    {analysis.tasks.map((task) => (
                      <div
                        key={task.id}
                        className={`task-item ${task.completed ? 'task-item--done' : ''}`}
                      >
                        <input
                          type="checkbox"
                          className="task-checkbox"
                          checked={task.completed}
                          onChange={() => toggleTask(task.id)}
                          aria-label={task.label}
                        />
                        <div className="task-content">
                          <div className="row-between">
                            <span className="task-label">{task.label}</span>
                            {task.optional && (
                              <span className="badge badge--neutral">Extralos</span>
                            )}
                          </div>
                          {task.detail && <span className="task-detail">{task.detail}</span>}

                          {(task.type === 'follow' || task.type === 'story') &&
                            analysis.organizerHandle && (
                              <div className="chip-row">
                                {task.type === 'follow' && (
                                  <button
                                    type="button"
                                    className="btn btn--secondary btn--sm"
                                    onClick={() =>
                                      void openInstagramTarget({
                                        handle:
                                          task.targetHandles?.[0] ?? analysis.organizerHandle,
                                      })
                                    }
                                  >
                                    <ExternalLink size={13} />
                                    Profil öffnen
                                  </button>
                                )}
                                <button
                                  type="button"
                                  className="btn btn--secondary btn--sm"
                                  onClick={async () => {
                                    await copyToClipboard(analysis.organizerHandle);
                                    onNotify(`${analysis.organizerHandle} kopiert`);
                                  }}
                                >
                                  <ClipboardCopy size={13} />
                                  {analysis.organizerHandle} kopieren
                                </button>
                              </div>
                            )}

                          {task.type === 'dm_share' && (
                            <div className="chip-row" style={{ alignItems: 'center' }}>
                              {selectedDmFriends.length > 0 ? (
                                <>
                                  {selectedDmFriends.map((friend) => (
                                    <button
                                      key={friend.id}
                                      type="button"
                                      className="btn btn--secondary btn--sm"
                                      onClick={async () => {
                                        await copyToClipboard(friend.handle.replace(/^@/, ''));
                                        onNotify(`${friend.handle} für DM kopiert`);
                                      }}
                                    >
                                      <Send size={13} />
                                      {friend.handle} kopieren
                                    </button>
                                  ))}
                                  <button
                                    type="button"
                                    className="btn btn--ghost btn--sm"
                                    onClick={() => setDmOffset((v) => v + 1)}
                                  >
                                    <RefreshCw size={13} />
                                    Rotieren
                                  </button>
                                </>
                              ) : (
                                <button
                                  type="button"
                                  className="btn btn--secondary btn--sm"
                                  onClick={() => onNavigateTab('friends')}
                                >
                                  <UserPlus size={13} />
                                  DM-Freunde hinterlegen
                                </button>
                              )}
                            </div>
                          )}
                        </div>
                      </div>
                    ))}
                  </div>
                </section>
              )}

              <section className="card" aria-label="Kommentar-Assistent">
                <div className="row-between">
                  <h3 className="section-heading">Kommentar-Assistent</h3>
                  {analysis.tagCount > 0 && (
                    <span className="badge badge--accent">
                      {analysis.tagCount} {analysis.tagCount === 1 ? 'Freund' : 'Freunde'} markieren
                    </span>
                  )}
                </div>

                {analysis.detectedQuestion && (
                  <div className="banner banner--info">
                    <Sparkles size={16} color="var(--accent)" style={{ flexShrink: 0, marginTop: 2 }} />
                    <div>
                      <strong>Frage erkannt:</strong> „{analysis.detectedQuestion}“
                      {analysis.profileMatchNote && (
                        <div className="small-note" style={{ marginTop: 3 }}>
                          {analysis.profileMatchNote}
                        </div>
                      )}
                    </div>
                  </div>
                )}

                {analysis.commentBodies.length > 1 && (
                  <div className="chip-row" role="tablist" aria-label="Kommentar-Varianten">
                    {analysis.commentBodies.map((_, idx) => (
                      <button
                        key={idx}
                        type="button"
                        role="tab"
                        aria-selected={safeVariantIdx === idx}
                        className={`chip ${safeVariantIdx === idx ? 'chip--active' : ''}`}
                        onClick={() => setSelectedVariantIdx(idx)}
                      >
                        Vorschlag {idx + 1}
                      </button>
                    ))}
                  </div>
                )}

                <div className="row-inline">
                  <input
                    type="text"
                    className="input"
                    placeholder="Eigene Antwort / Stichwort..."
                    value={customHint}
                    onChange={(e) => setCustomHint(e.target.value)}
                    aria-label="Eigene Antwort oder Stichwort"
                  />
                  <button
                    type="button"
                    className="btn btn--secondary"
                    disabled={!customHint.trim() || isAnalyzing}
                    onClick={() => void handleApplyCustomHint()}
                  >
                    Anwenden
                  </button>
                </div>

                {analysis.tagCount > 0 && (
                  <div className="row-between">
                    <div className="row-inline" style={{ flexWrap: 'wrap' }}>
                      <span className="small-note">Markiert:</span>
                      {selectedTagFriends.map((friend) => (
                        <span key={friend.id} className="badge badge--neutral mono">
                          {friend.handle}
                        </span>
                      ))}
                    </div>
                    <button
                      type="button"
                      className="btn btn--secondary btn--sm"
                      disabled={friends.filter((f) => f.active && f.canTag).length <= 1}
                      onClick={() => setTagOffset((v) => v + 1)}
                    >
                      <RefreshCw size={13} />
                      Andere Freunde
                    </button>
                  </div>
                )}

                {missingTagFriends > 0 && (
                  <div className="banner banner--warning">
                    <AlertTriangle size={16} style={{ flexShrink: 0, marginTop: 2 }} />
                    <div>
                      Es fehlen noch <strong>{missingTagFriends}</strong> aktive{' '}
                      {missingTagFriends === 1 ? 'Freund-Account' : 'Freunde-Accounts'} zum Markieren.{' '}
                      <button
                        type="button"
                        style={{ textDecoration: 'underline', fontWeight: 700, padding: 0 }}
                        onClick={() => onNavigateTab('friends')}
                      >
                        Jetzt in Freundesliste hinzufügen
                      </button>
                    </div>
                  </div>
                )}

                <div className="field">
                  <label className="field-label" htmlFor="final-comment-box">
                    Fertiger Kommentar (noch anpassbar)
                  </label>
                  <textarea
                    id="final-comment-box"
                    className="textarea comment-preview"
                    value={editedComment}
                    onChange={(e) =>
                      setManualOverride({ key: commentKey, value: e.target.value })
                    }
                  />
                </div>

                <button
                  type="button"
                  className="btn btn--primary btn--full"
                  disabled={!editedComment.trim()}
                  onClick={() => void handleCopyAndOpenInstagram()}
                >
                  <ExternalLink size={17} />
                  Kommentar kopieren &amp; zu Instagram
                </button>

                <button
                  type="button"
                  className="btn btn--secondary btn--full"
                  disabled={rateStats.isLimitReached || hasSavedCurrent}
                  onClick={handleSaveParticipation}
                >
                  <CheckCircle2 size={17} />
                  {hasSavedCurrent
                    ? 'Für heute im Verlauf gespeichert ✓'
                    : rateStats.isLimitReached
                      ? `Stundenlimit erreicht (${rateStats.countLastHour}/${rateStats.maxPerHour}) — frei in ${rateStats.nextSlotFormatted}`
                      : `Als teilgenommen speichern (+1 · ${rateStats.countLastHour}/${rateStats.maxPerHour} diese Std.)`}
                </button>
              </section>
            </>
          )}
        </div>
      )}
    </div>
  );
}
