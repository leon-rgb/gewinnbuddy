import { useMemo, useState } from 'react';
import { Download, ExternalLink, Search, Trash2, Trophy, Upload } from 'lucide-react';
import type {
  AppSettings,
  BackupPayload,
  FriendAccount,
  ParticipationEntry,
  UserProfile,
} from '../types';
import { openInstagramTarget } from '../lib/nativeShare';
import type { RollingHourStats } from '../lib/rateLimiter';

interface HistoryTabProps {
  history: ParticipationEntry[];
  friends: FriendAccount[];
  profile: UserProfile;
  settings: AppSettings;
  rateStats: RollingHourStats;
  onToggleOutcome: (id: string) => void;
  onDeleteEntry: (id: string) => void;
  onImportBackup: (backup: BackupPayload) => void;
  onNotify: (msg: string) => void;
}

export function HistoryTab({
  history,
  friends,
  profile,
  settings,
  rateStats,
  onToggleOutcome,
  onDeleteEntry,
  onImportBackup,
  onNotify,
}: HistoryTabProps) {
  const [filter, setFilter] = useState<'all' | 'open' | 'won'>('all');
  const [query, setQuery] = useState('');

  const wonCount = history.filter((item) => item.outcome === 'won').length;

  const filtered = useMemo(() => {
    const q = query.trim().toLowerCase();
    return [...history]
      .sort((a, b) => b.createdAt - a.createdAt)
      .filter((item) => {
        if (filter === 'open' && item.outcome !== 'open') return false;
        if (filter === 'won' && item.outcome !== 'won') return false;
        if (!q) return true;
        return (
          item.prize.toLowerCase().includes(q) ||
          item.organizerHandle.toLowerCase().includes(q) ||
          item.commentUsed.toLowerCase().includes(q)
        );
      });
  }, [history, filter, query]);

  const handleExport = () => {
    const payload: BackupPayload = {
      version: 1,
      exportedAt: new Date().toISOString(),
      friends,
      profile,
      settings: {
        maxPerHour: settings.maxPerHour,
        theme: settings.theme,
        geminiModel: settings.geminiModel,
      },
      history,
    };

    const blob = new Blob([JSON.stringify(payload, null, 2)], { type: 'application/json' });
    const url = URL.createObjectURL(blob);
    const link = document.createElement('a');
    link.href = url;
    link.download = `gewinnbuddy-backup-${new Date().toISOString().slice(0, 10)}.json`;
    link.click();
    URL.revokeObjectURL(url);
    onNotify('Backup heruntergeladen (ohne API-Key).');
  };

  const handleImportFile = async (files: FileList | null) => {
    const file = files?.[0];
    if (!file) return;
    try {
      const text = await file.text();
      const parsed = JSON.parse(text) as BackupPayload;
      if (parsed?.version !== 1 || !Array.isArray(parsed.history) || !Array.isArray(parsed.friends)) {
        onNotify('Ungültige Backup-Datei.');
        return;
      }
      onImportBackup(parsed);
      onNotify('Backup erfolgreich wiederhergestellt!');
    } catch {
      onNotify('Backup konnte nicht gelesen werden.');
    }
  };

  return (
    <div className="app-tab" style={{ display: 'flex', flexDirection: 'column', gap: 14 }}>
      <div className="stats-grid">
        <div className="stat-box">
          <div className="stat-value">
            {rateStats.countLastHour}/{rateStats.maxPerHour}
          </div>
          <div className="stat-label">Diese Stunde</div>
        </div>
        <div className="stat-box">
          <div className="stat-value">{history.length}</div>
          <div className="stat-label">Gesamt</div>
        </div>
        <div className="stat-box">
          <div className="stat-value">{wonCount}</div>
          <div className="stat-label">Gewonnen</div>
        </div>
      </div>

      <section className="card">
        <div className="row-between">
          <h2 className="section-heading">Teilnahme-Verlauf</h2>
          <div className="row-inline">
            <button type="button" className="btn btn--secondary btn--sm" onClick={handleExport}>
              <Download size={14} />
              Export
            </button>
            <label className="btn btn--secondary btn--sm" style={{ cursor: 'pointer' }}>
              <Upload size={14} />
              Import
              <input
                type="file"
                accept="application/json"
                style={{ display: 'none' }}
                onChange={(e) => {
                  void handleImportFile(e.target.files);
                  e.target.value = '';
                }}
              />
            </label>
          </div>
        </div>

        <div className="row-inline">
          <Search size={16} color="var(--text-muted)" />
          <input
            type="search"
            className="input"
            placeholder="Suche nach Gewinn, @Account oder Kommentar..."
            value={query}
            onChange={(e) => setQuery(e.target.value)}
            aria-label="Verlauf durchsuchen"
          />
        </div>

        <div className="chip-row">
          <button
            type="button"
            className={`chip ${filter === 'all' ? 'chip--active' : ''}`}
            onClick={() => setFilter('all')}
          >
            Alle ({history.length})
          </button>
          <button
            type="button"
            className={`chip ${filter === 'open' ? 'chip--active' : ''}`}
            onClick={() => setFilter('open')}
          >
            Offen
          </button>
          <button
            type="button"
            className={`chip ${filter === 'won' ? 'chip--active' : ''}`}
            onClick={() => setFilter('won')}
          >
            Gewonnen ({wonCount})
          </button>
        </div>
      </section>

      {filtered.length === 0 ? (
        <div className="card card--subtle" style={{ textAlign: 'center', padding: 24 }}>
          <Trophy size={28} color="var(--text-muted)" style={{ margin: '0 auto' }} />
          <p style={{ margin: '6px 0 0', fontWeight: 600 }}>Noch keine Einträge gefunden</p>
          <p className="small-note">
            Nach jeder Teilnahme im Tab „Prüfen“ kannst du sie hier für das 20/Std.-Limit und
            mögliche Gewinne festhalten.
          </p>
        </div>
      ) : (
        <div className="history-list">
          {filtered.map((entry) => (
            <article key={entry.id} className="card">
              <div className="row-between">
                <div>
                  <h3 style={{ margin: 0, fontSize: '0.98rem', fontWeight: 700 }}>{entry.prize}</h3>
                  <div className="small-note">
                    <span className="mono">{entry.organizerHandle}</span> ·{' '}
                    {new Date(entry.createdAt).toLocaleDateString('de-DE')}{' '}
                    {new Date(entry.createdAt).toLocaleTimeString('de-DE', {
                      hour: '2-digit',
                      minute: '2-digit',
                    })}
                    {entry.deadlineText && entry.deadlineText !== '—'
                      ? ` · Ende: ${entry.deadlineText}`
                      : ''}
                  </div>
                </div>
                {entry.outcome === 'won' && <span className="badge badge--active">Gewonnen 🎉</span>}
              </div>

              {entry.commentUsed && (
                <p
                  style={{
                    margin: 0,
                    padding: '8px 10px',
                    borderRadius: 'var(--radius-sm)',
                    backgroundColor: 'var(--bg-subtle)',
                    fontSize: '0.86rem',
                  }}
                >
                  „{entry.commentUsed}“
                </p>
              )}

              {(entry.taggedFriends.length > 0 || entry.dmFriends.length > 0) && (
                <div className="small-note mono">
                  {entry.taggedFriends.length > 0 && `Markiert: ${entry.taggedFriends.join(' ')}`}
                  {entry.taggedFriends.length > 0 && entry.dmFriends.length > 0 && ' · '}
                  {entry.dmFriends.length > 0 && `DM: ${entry.dmFriends.join(' ')}`}
                </div>
              )}

              <div className="row-between">
                <button
                  type="button"
                  className={`btn btn--sm ${
                    entry.outcome === 'won' ? 'btn--primary' : 'btn--secondary'
                  }`}
                  onClick={() => onToggleOutcome(entry.id)}
                >
                  <Trophy size={14} />
                  {entry.outcome === 'won' ? 'Gewinn markiert' : 'Als gewonnen markieren'}
                </button>

                <div className="row-inline">
                  {(entry.postUrl || entry.organizerHandle) && (
                    <button
                      type="button"
                      className="icon-btn"
                      aria-label="In Instagram öffnen"
                      onClick={() =>
                        void openInstagramTarget({
                          url: entry.postUrl,
                          handle: entry.organizerHandle,
                        })
                      }
                    >
                      <ExternalLink size={15} />
                    </button>
                  )}
                  <button
                    type="button"
                    className="icon-btn"
                    aria-label="Eintrag löschen"
                    onClick={() => onDeleteEntry(entry.id)}
                  >
                    <Trash2 size={15} />
                  </button>
                </div>
              </div>
            </article>
          ))}
        </div>
      )}
    </div>
  );
}
