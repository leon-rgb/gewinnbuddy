import { useMemo, useState } from 'react';
import { Pause, Play, Plus, Trash2, Users } from 'lucide-react';
import type { FriendAccount } from '../types';
import { normalizeHandle, parseBulkHandles } from '../lib/friends';
import { createId } from '../lib/storage';

interface FriendsTabProps {
  friends: FriendAccount[];
  onChange: (next: FriendAccount[]) => void;
  onNotify: (msg: string) => void;
}

export function FriendsTab({ friends, onChange, onNotify }: FriendsTabProps) {
  const [singleInput, setSingleInput] = useState('');
  const [bulkInput, setBulkInput] = useState('');
  const [showBulk, setShowBulk] = useState(false);
  const [newCanTag, setNewCanTag] = useState(true);
  const [newCanDm, setNewCanDm] = useState(true);

  const sortedFriends = useMemo(() => {
    return [...friends].sort((a, b) => {
      if (a.active !== b.active) return a.active ? -1 : 1;
      const aLast = a.lastTaggedAt ?? 0;
      const bLast = b.lastTaggedAt ?? 0;
      if (aLast !== bLast) return aLast - bLast;
      return a.handle.localeCompare(b.handle, 'de');
    });
  }, [friends]);

  const activeTagCount = friends.filter((f) => f.active && f.canTag).length;
  const activeDmCount = friends.filter((f) => f.active && f.canDm).length;
  const nextUpId = sortedFriends.find((f) => f.active && f.canTag)?.id;

  const addHandles = (handles: string[]) => {
    if (handles.length === 0) {
      onNotify('Bitte mindestens einen gültigen @Accountnamen eingeben.');
      return;
    }

    const existingSet = new Set(friends.map((f) => f.handle.toLowerCase()));
    const fresh: FriendAccount[] = [];
    for (const handle of handles) {
      if (existingSet.has(handle.toLowerCase())) continue;
      existingSet.add(handle.toLowerCase());
      fresh.push({
        id: createId('fr'),
        handle,
        canTag: newCanTag,
        canDm: newCanDm,
        active: true,
        tagCount: 0,
        lastTaggedAt: null,
        dmCount: 0,
        lastDmAt: null,
      });
    }

    if (fresh.length === 0) {
      onNotify('Alle angegebenen Accounts sind schon in deiner Liste.');
      return;
    }

    onChange([...friends, ...fresh]);
    onNotify(
      fresh.length === 1
        ? `${fresh[0].handle} hinzugefügt.`
        : `${fresh.length} Accounts hinzugefügt.`,
    );
  };

  const handleAddSingle = (e: React.FormEvent) => {
    e.preventDefault();
    const norm = normalizeHandle(singleInput);
    if (!norm) {
      onNotify('Ungültiger Instagram-Name (z. B. @anna_m oder anna_m).');
      return;
    }
    addHandles([norm]);
    setSingleInput('');
  };

  const handleAddBulk = () => {
    const parsed = parseBulkHandles(bulkInput);
    addHandles(parsed);
    if (parsed.length > 0) {
      setBulkInput('');
      setShowBulk(false);
    }
  };

  const toggleFriendField = (id: string, field: 'canTag' | 'canDm' | 'active') => {
    onChange(
      friends.map((f) => (f.id === id ? { ...f, [field]: !f[field] } : f)),
    );
  };

  const removeFriend = (id: string) => {
    onChange(friends.filter((f) => f.id !== id));
  };

  return (
    <div className="app-tab" style={{ display: 'flex', flexDirection: 'column', gap: 14 }}>
      <section className="card">
        <div className="row-between">
          <div>
            <h2 className="section-heading">Freundesliste &amp; Rotation</h2>
            <p className="section-sub">
              {activeTagCount} zum Markieren · {activeDmCount} für DMs aktiv
            </p>
          </div>
          <button
            type="button"
            className="btn btn--secondary btn--sm"
            onClick={() => setShowBulk((v) => !v)}
          >
            <Users size={14} />
            {showBulk ? 'Einzeln' : 'Mehrere einfügen'}
          </button>
        </div>

        <div className="chip-row" aria-label="Rollen für neue Accounts">
          <button
            type="button"
            className={`chip ${newCanTag ? 'chip--active' : ''}`}
            onClick={() => setNewCanTag((v) => !v)}
          >
            Für @Markierungen
          </button>
          <button
            type="button"
            className={`chip ${newCanDm ? 'chip--active' : ''}`}
            onClick={() => setNewCanDm((v) => !v)}
          >
            Für DM-Versand
          </button>
        </div>

        {!showBulk ? (
          <form onSubmit={handleAddSingle} className="row-inline">
            <input
              type="text"
              className="input"
              placeholder="@freund oder Instagram-Link"
              value={singleInput}
              onChange={(e) => setSingleInput(e.target.value)}
              aria-label="Instagram-Accountname"
            />
            <button type="submit" className="btn btn--primary" aria-label="Account hinzufügen">
              <Plus size={18} />
              Dazu
            </button>
          </form>
        ) : (
          <div className="field">
            <label className="field-label" htmlFor="bulk-friends-input">
              Mehrere Accounts (komma- oder zeilengetrennt)
            </label>
            <textarea
              id="bulk-friends-input"
              className="textarea"
              placeholder="@anna_test, @max_test, @lisa_test"
              value={bulkInput}
              onChange={(e) => setBulkInput(e.target.value)}
            />
            <button type="button" className="btn btn--primary btn--full" onClick={handleAddBulk}>
              <Plus size={16} />
              Alle Accounts übernehmen
            </button>
          </div>
        )}
      </section>

      {sortedFriends.length === 0 ? (
        <div className="card card--subtle" style={{ textAlign: 'center', padding: 24 }}>
          <Users size={28} color="var(--text-muted)" style={{ margin: '0 auto' }} />
          <p style={{ margin: '6px 0 0', fontWeight: 600 }}>Noch keine Freunde gespeichert</p>
          <p className="small-note">
            Füge 2–10 Accounts hinzu, die du markieren oder anschreiben darfst. GewinnBuddy rotiert
            sie automatisch fair durch.
          </p>
        </div>
      ) : (
        <div className="friends-list" aria-label="Gespeicherte Freunde">
          {sortedFriends.map((friend) => (
            <div
              key={friend.id}
              className={`friend-row ${friend.active ? '' : 'friend-row--paused'}`}
            >
              <div style={{ minWidth: 0, flex: 1 }}>
                <div className="row-inline" style={{ flexWrap: 'wrap' }}>
                  <span className="friend-handle">{friend.handle}</span>
                  {friend.id === nextUpId && (
                    <span className="badge badge--accent">Als Nächstes dran</span>
                  )}
                </div>
                <div className="friend-meta">
                  {friend.tagCount}× markiert · {friend.dmCount}× per DM
                </div>
                <div className="chip-row" style={{ marginTop: 8 }}>
                  <button
                    type="button"
                    className={`chip ${friend.canTag ? 'chip--active' : ''}`}
                    onClick={() => toggleFriendField(friend.id, 'canTag')}
                  >
                    @Tag
                  </button>
                  <button
                    type="button"
                    className={`chip ${friend.canDm ? 'chip--active' : ''}`}
                    onClick={() => toggleFriendField(friend.id, 'canDm')}
                  >
                    DM
                  </button>
                </div>
              </div>

              <div className="row-inline">
                <button
                  type="button"
                  className="icon-btn"
                  aria-label={friend.active ? `${friend.handle} pausieren` : `${friend.handle} aktivieren`}
                  title={friend.active ? 'Pausieren' : 'Aktivieren'}
                  onClick={() => toggleFriendField(friend.id, 'active')}
                >
                  {friend.active ? <Pause size={15} /> : <Play size={15} />}
                </button>
                <button
                  type="button"
                  className="icon-btn"
                  aria-label={`${friend.handle} löschen`}
                  title="Löschen"
                  onClick={() => removeFriend(friend.id)}
                >
                  <Trash2 size={15} />
                </button>
              </div>
            </div>
          ))}
        </div>
      )}
    </div>
  );
}
