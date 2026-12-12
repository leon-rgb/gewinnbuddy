import { useCallback, useEffect, useMemo, useRef, useState } from 'react';
import { Clock, Gift, History, Moon, SearchCheck, Sun, UserCog, Users } from 'lucide-react';
import type {
  AppSettings,
  AppTab,
  BackupPayload,
  FriendAccount,
  GiveawayAnalysis,
  ParticipationEntry,
  UploadedImage,
  UserProfile,
} from './types';
import { AnalyzeTab } from './components/AnalyzeTab';
import { FriendsTab } from './components/FriendsTab';
import { HistoryTab } from './components/HistoryTab';
import { ProfileTab } from './components/ProfileTab';
import { analyzeWithGemini } from './lib/geminiAnalyzer';
import { base64JpegToUploadedImage, compressImageToJpegBase64 } from './lib/imageUtils';
import { analyzeLocallyFallback } from './lib/localFallbackAnalyzer';
import {
  consumeNativePendingShare,
  consumePwaPendingShare,
  subscribeNativeShares,
  type IncomingSharePayload,
} from './lib/nativeShare';
import { getRollingHourStats } from './lib/rateLimiter';
import {
  loadFriends,
  loadHistory,
  loadProfile,
  loadSettings,
  saveFriends,
  saveHistory,
  saveProfile,
  saveSettings,
} from './lib/storage';

export function App() {
  const [activeTab, setActiveTab] = useState<AppTab>('analyze');
  const [friends, setFriends] = useState<FriendAccount[]>(() => loadFriends());
  const [profile, setProfile] = useState<UserProfile>(() => loadProfile());
  const [settings, setSettings] = useState<AppSettings>(() => loadSettings());
  const [history, setHistory] = useState<ParticipationEntry[]>(() => loadHistory());

  const [images, setImages] = useState<UploadedImage[]>([]);
  const [captionText, setCaptionText] = useState('');
  const [analysis, setAnalysis] = useState<GiveawayAnalysis | null>(null);
  const [isAnalyzing, setIsAnalyzing] = useState(false);
  const [analysisError, setAnalysisError] = useState<string | null>(null);
  const [analysisRunId, setAnalysisRunId] = useState(0);
  const [hasSavedCurrent, setHasSavedCurrent] = useState(false);

  const [nowMs, setNowMs] = useState(() => Date.now());
  const [toast, setToast] = useState<string | null>(null);
  const toastTimerRef = useRef<number | null>(null);

  const settingsRef = useRef(settings);
  const profileRef = useRef(profile);
  useEffect(() => {
    settingsRef.current = settings;
    profileRef.current = profile;
  }, [settings, profile]);

  const showToast = useCallback((message: string) => {
    setToast(message);
    if (toastTimerRef.current !== null) {
      window.clearTimeout(toastTimerRef.current);
    }
    toastTimerRef.current = window.setTimeout(() => {
      setToast(null);
      toastTimerRef.current = null;
    }, 3200);
  }, []);

  useEffect(() => {
    document.documentElement.setAttribute('data-theme', settings.theme);
  }, [settings.theme]);

  useEffect(() => {
    const id = window.setInterval(() => setNowMs(Date.now()), 15_000);
    return () => window.clearInterval(id);
  }, []);

  const runAnalysis = useCallback(
    async (overrideText?: string, overrideImages?: UploadedImage[], customHint?: string) => {
      const textToUse = overrideText ?? captionText;
      const imagesToUse = overrideImages ?? images;
      const currentSettings = settingsRef.current;
      const currentProfile = profileRef.current;

      if (!textToUse.trim() && imagesToUse.length === 0) {
        setAnalysisError('Bitte mindestens einen Screenshot hochladen oder Post-Text einfügen.');
        return;
      }

      setIsAnalyzing(true);
      setAnalysisError(null);
      setHasSavedCurrent(false);

      try {
        let result: GiveawayAnalysis;
        if (currentSettings.geminiApiKey.trim()) {
          result = await analyzeWithGemini({
            apiKey: currentSettings.geminiApiKey,
            model: currentSettings.geminiModel,
            images: imagesToUse,
            captionText: textToUse,
            profile: currentProfile,
            customHint,
          });
        } else {
          result = analyzeLocallyFallback({
            captionText: textToUse,
            imageCount: imagesToUse.length,
            profile: currentProfile,
            customHint,
          });
        }
        setAnalysis(result);
        setAnalysisRunId((c) => c + 1);
      } catch (err) {
        const message = err instanceof Error ? err.message : 'Analyse fehlgeschlagen.';
        if (textToUse.trim()) {
          const fallback = analyzeLocallyFallback({
            captionText: textToUse,
            imageCount: imagesToUse.length,
            profile: currentProfile,
            customHint,
          });
          setAnalysis(fallback);
          setAnalysisRunId((c) => c + 1);
          setAnalysisError(`${message} — Fallback-Auswertung aus dem Text genutzt.`);
        } else {
          setAnalysisError(message);
        }
      } finally {
        setIsAnalyzing(false);
      }
    },
    [captionText, images],
  );

  const handleIncomingNativeShare = useCallback(
    (payload: IncomingSharePayload) => {
      if (!payload.hasShare) return;
      const incomingImages = (payload.images ?? [])
        .slice(0, 3)
        .map((b64, idx) => base64JpegToUploadedImage(b64, `share_${idx + 1}.jpg`));
      const incomingText = payload.text?.trim() ?? '';
      if (incomingImages.length > 0) {
        setImages(incomingImages);
      }
      if (incomingText) {
        setCaptionText(incomingText);
      }
      setActiveTab('analyze');
      showToast('Geteilter Inhalt übernommen — Analyse startet...');
      void runAnalysis(incomingText, incomingImages);
    },
    [runAnalysis, showToast],
  );

  useEffect(() => {
    let cleanupListener: (() => void) | null = null;

    const initShares = async () => {
      const nativeShare = await consumeNativePendingShare();
      if (nativeShare) {
        handleIncomingNativeShare(nativeShare);
      }

      const pwaShare = await consumePwaPendingShare();
      if (pwaShare) {
        const converted = await Promise.all(
          pwaShare.imageBlobs
            .slice(0, 3)
            .map((blob, idx) => compressImageToJpegBase64(blob, 1600, 0.84, `pwa_${idx + 1}.jpg`)),
        );
        if (converted.length > 0) setImages(converted);
        if (pwaShare.text) setCaptionText(pwaShare.text);
        if (converted.length > 0 || pwaShare.text) {
          setActiveTab('analyze');
          showToast('Geteilter Inhalt übernommen — Analyse startet...');
          void runAnalysis(pwaShare.text, converted);
        }
      }

      cleanupListener = await subscribeNativeShares(handleIncomingNativeShare);
    };

    void initShares();
    return () => {
      cleanupListener?.();
    };
  }, [handleIncomingNativeShare, runAnalysis, showToast]);

  const rateStats = useMemo(
    () => getRollingHourStats(history, settings.maxPerHour, nowMs),
    [history, settings.maxPerHour, nowMs],
  );

  const updateFriends = (next: FriendAccount[]) => {
    setFriends(next);
    saveFriends(next);
  };

  const updateProfile = (next: UserProfile) => {
    setProfile(next);
    saveProfile(next);
  };

  const updateSettings = (next: AppSettings) => {
    setSettings(next);
    saveSettings(next);
  };

  const handleRecordParticipation = ({
    entry,
    taggedFriendIds,
    dmFriendIds,
  }: {
    entry: ParticipationEntry;
    taggedFriendIds: string[];
    dmFriendIds: string[];
  }) => {
    const now = Date.now();
    const taggedSet = new Set(taggedFriendIds);
    const dmSet = new Set(dmFriendIds);

    const updatedFriends = friends.map((f) => {
      let updated = f;
      if (taggedSet.has(f.id)) {
        updated = { ...updated, tagCount: updated.tagCount + 1, lastTaggedAt: now };
      }
      if (dmSet.has(f.id)) {
        updated = { ...updated, dmCount: updated.dmCount + 1, lastDmAt: now };
      }
      return updated;
    });

    const nextHistory = [entry, ...history];
    updateFriends(updatedFriends);
    setHistory(nextHistory);
    saveHistory(nextHistory);
    setHasSavedCurrent(true);
    setNowMs(now);
  };

  const handleToggleOutcome = (id: string) => {
    const next = history.map((item) =>
      item.id === id
        ? { ...item, outcome: item.outcome === 'won' ? ('open' as const) : ('won' as const) }
        : item,
    );
    setHistory(next);
    saveHistory(next);
  };

  const handleDeleteEntry = (id: string) => {
    const next = history.filter((item) => item.id !== id);
    setHistory(next);
    saveHistory(next);
  };

  const handleImportBackup = (backup: BackupPayload) => {
    updateFriends(backup.friends);
    updateProfile(backup.profile);
    updateSettings({
      ...settings,
      maxPerHour: backup.settings?.maxPerHour ?? settings.maxPerHour,
      theme: backup.settings?.theme ?? settings.theme,
      geminiModel: backup.settings?.geminiModel ?? settings.geminiModel,
    });
    setHistory(backup.history);
    saveHistory(backup.history);
  };

  const pillClass = rateStats.isLimitReached
    ? 'limit-pill limit-pill--full'
    : rateStats.remaining <= 4
      ? 'limit-pill limit-pill--warn'
      : 'limit-pill';

  return (
    <div className="app-shell">
      <header className="app-header">
        <div className="brand-wrap">
          <div className="brand-mark" aria-hidden="true">
            <Gift size={18} />
          </div>
          <h1 className="brand-title">GewinnBuddy</h1>
        </div>

        <div className="header-actions">
          <div
            className={pillClass}
            title={
              rateStats.isLimitReached
                ? `Nächster Platz frei in ${rateStats.nextSlotFormatted}`
                : `${rateStats.remaining} Teilnahmen diese Stunde übrig`
            }
          >
            <Clock size={13} />
            <span>
              {rateStats.countLastHour} / {rateStats.maxPerHour} pro Std.
            </span>
          </div>

          <button
            type="button"
            className="icon-btn"
            aria-label={settings.theme === 'dark' ? 'Helles Design' : 'Dunkles Design'}
            onClick={() =>
              updateSettings({
                ...settings,
                theme: settings.theme === 'dark' ? 'light' : 'dark',
              })
            }
          >
            {settings.theme === 'dark' ? <Sun size={16} /> : <Moon size={16} />}
          </button>
        </div>
      </header>

      <main className="app-main">
        {activeTab === 'analyze' && (
          <AnalyzeTab
            settings={settings}
            profile={profile}
            friends={friends}
            history={history}
            rateStats={rateStats}
            images={images}
            captionText={captionText}
            analysis={analysis}
            isAnalyzing={isAnalyzing}
            analysisError={analysisError}
            analysisRunId={analysisRunId}
            hasSavedCurrent={hasSavedCurrent}
            onImagesChange={setImages}
            onCaptionTextChange={setCaptionText}
            onAnalysisChange={setAnalysis}
            onAnalysisErrorChange={setAnalysisError}
            onHasSavedChange={setHasSavedCurrent}
            onRunAnalysis={runAnalysis}
            onRecordParticipation={handleRecordParticipation}
            onNavigateTab={setActiveTab}
            onNotify={showToast}
          />
        )}

        {activeTab === 'friends' && (
          <FriendsTab friends={friends} onChange={updateFriends} onNotify={showToast} />
        )}

        {activeTab === 'profile' && (
          <ProfileTab
            profile={profile}
            settings={settings}
            onProfileChange={updateProfile}
            onSettingsChange={updateSettings}
          />
        )}

        {activeTab === 'history' && (
          <HistoryTab
            history={history}
            friends={friends}
            profile={profile}
            settings={settings}
            rateStats={rateStats}
            onToggleOutcome={handleToggleOutcome}
            onDeleteEntry={handleDeleteEntry}
            onImportBackup={handleImportBackup}
            onNotify={showToast}
          />
        )}
      </main>

      {toast && (
        <div className="toast" role="status" aria-live="polite">
          {toast}
        </div>
      )}

      <nav id="bottom-nav" className="bottom-nav" aria-label="Hauptnavigation">
        <button
          type="button"
          className={`nav-item ${activeTab === 'analyze' ? 'nav-item--active' : ''}`}
          onClick={() => setActiveTab('analyze')}
        >
          <SearchCheck size={20} />
          <span>Prüfen</span>
        </button>
        <button
          type="button"
          className={`nav-item ${activeTab === 'friends' ? 'nav-item--active' : ''}`}
          onClick={() => setActiveTab('friends')}
        >
          <Users size={20} />
          <span>Freunde</span>
        </button>
        <button
          type="button"
          className={`nav-item ${activeTab === 'profile' ? 'nav-item--active' : ''}`}
          onClick={() => setActiveTab('profile')}
        >
          <UserCog size={20} />
          <span>Steckbrief</span>
        </button>
        <button
          type="button"
          className={`nav-item ${activeTab === 'history' ? 'nav-item--active' : ''}`}
          onClick={() => setActiveTab('history')}
        >
          <History size={20} />
          <span>Verlauf</span>
        </button>
      </nav>
    </div>
  );
}

export default App;
