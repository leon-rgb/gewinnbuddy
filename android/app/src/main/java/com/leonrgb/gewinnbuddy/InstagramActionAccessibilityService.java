package com.leonrgb.gewinnbuddy;

import android.accessibilityservice.AccessibilityService;
import android.accessibilityservice.GestureDescription;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.graphics.Path;
import android.graphics.Rect;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.util.DisplayMetrics;
import android.view.WindowManager;
import android.view.WindowMetrics;
import android.view.accessibility.AccessibilityEvent;
import android.view.accessibility.AccessibilityNodeInfo;
import android.view.accessibility.AccessibilityWindowInfo;
import com.leonrgb.gewinnbuddy.InstagramNodeMatcher.MatchResult;
import com.leonrgb.gewinnbuddy.InstagramNodeMatcher.MatchStatus;
import com.leonrgb.gewinnbuddy.InstagramNodeMatcher.NodeSnapshot;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Instagram-scoped Android AccessibilityService that executes a single giveaway task
 * (like, save, follow, comment, share to story, DM share) ONLY when explicitly tapped by the user.
 */
public class InstagramActionAccessibilityService extends AccessibilityService {

    private static final String INSTAGRAM_PKG = "com.instagram.android";
    private static final int MAX_TREE_DEPTH = 35;
    private static final int MAX_TREE_NODES = 600;

    private static volatile InstagramActionAccessibilityService instance;

    private Handler mainHandler;
    private final AtomicBoolean busy = new AtomicBoolean(false);

    public static boolean isConnected() {
        return instance != null;
    }

    public static class TaskExecutionRequest {
        public final String taskType;
        public final List<String> targetHandles;
        public final String commentText;
        public final List<String> dmFriendHandles;
        public final String organizerHandle;
        public final boolean autoSubmit;

        public TaskExecutionRequest(
            String taskType,
            List<String> targetHandles,
            String commentText,
            List<String> dmFriendHandles,
            String organizerHandle,
            boolean autoSubmit
        ) {
            this.taskType = taskType == null ? "" : taskType;
            this.targetHandles = targetHandles != null ? new ArrayList<>(targetHandles) : new ArrayList<String>();
            this.commentText = commentText == null ? "" : commentText;
            this.dmFriendHandles = dmFriendHandles != null ? new ArrayList<>(dmFriendHandles) : new ArrayList<String>();
            this.organizerHandle = organizerHandle == null ? "" : organizerHandle;
            this.autoSubmit = autoSubmit;
        }
    }

    public interface TaskExecutionCallback {
        void onProgress(String shortLabel);

        void onComplete(boolean success, boolean markCompleted, boolean reopenPanel, String message);
    }

    private static class HierarchySnapshot {
        final int screenW;
        final int screenH;
        final List<AccessibilityNodeInfo> rawNodes;
        final List<NodeSnapshot> snapshots;

        HierarchySnapshot(
            int screenW,
            int screenH,
            List<AccessibilityNodeInfo> rawNodes,
            List<NodeSnapshot> snapshots
        ) {
            this.screenW = screenW;
            this.screenH = screenH;
            this.rawNodes = rawNodes;
            this.snapshots = snapshots;
        }
    }

    @Override
    protected void onServiceConnected() {
        super.onServiceConnected();
        mainHandler = new Handler(Looper.getMainLooper());
        instance = this;
        notifyOverlayStateChanged();
    }

    @Override
    public void onAccessibilityEvent(AccessibilityEvent event) {
        // Strictly reactive on user tap; no background polling or passive event scraping.
    }

    @Override
    public void onInterrupt() {
        busy.set(false);
    }

    @Override
    public boolean onUnbind(Intent intent) {
        if (instance == this) {
            instance = null;
        }
        busy.set(false);
        notifyOverlayStateChanged();
        return super.onUnbind(intent);
    }

    @Override
    public void onDestroy() {
        if (instance == this) {
            instance = null;
        }
        busy.set(false);
        if (mainHandler != null) {
            mainHandler.removeCallbacksAndMessages(null);
        }
        super.onDestroy();
    }

    private void notifyOverlayStateChanged() {
        if (OverlayAssistService.isRunning()) {
            Intent refreshIntent = new Intent(this, OverlayAssistService.class);
            refreshIntent.setAction(OverlayAssistService.ACTION_REFRESH_STATE);
            try {
                startService(refreshIntent);
            } catch (Exception ignored) {
                // Ignore if service is tearing down
            }
        }
    }

    public static void executeTask(final TaskExecutionRequest req, final TaskExecutionCallback callback) {
        final InstagramActionAccessibilityService service = instance;
        if (service == null) {
            if (callback != null) {
                new Handler(Looper.getMainLooper()).post(new Runnable() {
                    @Override
                    public void run() {
                        callback.onComplete(
                            false,
                            false,
                            true,
                            "Bedienungshilfe „GewinnBuddy 1-Tap-Assistent“ ist nicht aktiv."
                        );
                    }
                });
            }
            return;
        }
        service.runTaskInternal(req, callback);
    }

    private void runTaskInternal(final TaskExecutionRequest req, final TaskExecutionCallback callback) {
        if (mainHandler == null) {
            mainHandler = new Handler(Looper.getMainLooper());
        }
        if (!busy.compareAndSet(false, true)) {
            mainHandler.post(new Runnable() {
                @Override
                public void run() {
                    if (callback != null) {
                        callback.onComplete(false, false, true, "Es läuft bereits eine Aufgabe.");
                    }
                }
            });
            return;
        }

        final AtomicBoolean finished = new AtomicBoolean(false);
        final Runnable completeWrapper = new Runnable() {
            @Override
            public void run() {
                busy.set(false);
            }
        };

        final TaskExecutionCallback safeCallback = new TaskExecutionCallback() {
            @Override
            public void onProgress(final String shortLabel) {
                if (finished.get() || callback == null) return;
                mainHandler.post(new Runnable() {
                    @Override
                    public void run() {
                        if (!finished.get()) {
                            callback.onProgress(shortLabel);
                        }
                    }
                });
            }

            @Override
            public void onComplete(
                final boolean success,
                final boolean markCompleted,
                final boolean reopenPanel,
                final String message
            ) {
                if (!finished.compareAndSet(false, true)) return;
                mainHandler.post(new Runnable() {
                    @Override
                    public void run() {
                        completeWrapper.run();
                        if (callback != null) {
                            callback.onComplete(success, markCompleted, reopenPanel, message);
                        }
                    }
                });
            }
        };

        // Safety watchdog so busy never deadlocks if an OS transition stalls
        mainHandler.postDelayed(new Runnable() {
            @Override
            public void run() {
                safeCallback.onComplete(
                    false,
                    false,
                    true,
                    "Zeitüberschreitung — bitte prüfen ob der Instagram-Post sichtbar ist."
                );
            }
        }, 20_000L);

        switch (req.taskType) {
            case "like":
                executeLike(safeCallback);
                break;
            case "save":
                executeSave(safeCallback);
                break;
            case "follow":
                executeFollow(req, safeCallback);
                break;
            case "comment":
                executeComment(req, safeCallback);
                break;
            case "story":
                executeStory(req, safeCallback);
                break;
            case "dm_share":
                executeDmShare(req, safeCallback);
                break;
            default:
                safeCallback.onComplete(false, false, true, "Unbekannter Aufgabentyp.");
                break;
        }
    }

    private void executeLike(final TaskExecutionCallback cb) {
        cb.onProgress("♥ Like...");
        HierarchySnapshot snap = captureInstagramHierarchy();
        if (snap.snapshots.isEmpty()) {
            cb.onComplete(false, false, true, "Instagram ist aktuell nicht im Vordergrund.");
            return;
        }

        MatchResult res = InstagramNodeMatcher.findLikeButton(snap.snapshots, snap.screenW, snap.screenH);
        if (res.status == MatchStatus.ALREADY_DONE) {
            cb.onComplete(true, true, true, "Beitrag war bereits gelikt ♥");
            return;
        }
        if (res.status != MatchStatus.FOUND || res.nodeIndex < 0) {
            cb.onComplete(false, false, true, res.reason);
            return;
        }

        performSmartClick(snap.rawNodes.get(res.nodeIndex), snap.snapshots.get(res.nodeIndex));
        mainHandler.postDelayed(new Runnable() {
            @Override
            public void run() {
                cb.onComplete(true, true, true, "Beitrag gelikt ♥");
            }
        }, 320L);
    }

    private void executeSave(final TaskExecutionCallback cb) {
        cb.onProgress("🔖 Speichern...");
        HierarchySnapshot snap = captureInstagramHierarchy();
        if (snap.snapshots.isEmpty()) {
            cb.onComplete(false, false, true, "Instagram ist aktuell nicht im Vordergrund.");
            return;
        }

        MatchResult direct = InstagramNodeMatcher.findSaveButton(snap.snapshots, snap.screenW, snap.screenH);
        if (direct.status == MatchStatus.ALREADY_DONE) {
            cb.onComplete(true, true, true, "Beitrag war bereits gespeichert ✓");
            return;
        }
        if (direct.status == MatchStatus.FOUND && direct.nodeIndex >= 0) {
            performSmartClick(snap.rawNodes.get(direct.nodeIndex), snap.snapshots.get(direct.nodeIndex));
            mainHandler.postDelayed(new Runnable() {
                @Override
                public void run() {
                    cb.onComplete(true, true, true, "Beitrag gespeichert 🔖");
                }
            }, 320L);
            return;
        }

        // Reels fallback: open "Weitere Optionen" (•••) and click "Speichern" inside bottom sheet
        MatchResult moreBtn = InstagramNodeMatcher.findMoreOptionsButton(snap.snapshots, snap.screenW, snap.screenH);
        if (moreBtn.status != MatchStatus.FOUND || moreBtn.nodeIndex < 0) {
            cb.onComplete(false, false, true, "Speichern-Button auf diesem Bildschirm nicht gefunden.");
            return;
        }

        performSmartClick(snap.rawNodes.get(moreBtn.nodeIndex), snap.snapshots.get(moreBtn.nodeIndex));
        mainHandler.postDelayed(new Runnable() {
            @Override
            public void run() {
                HierarchySnapshot sheetSnap = captureInstagramHierarchy();
                MatchResult sheetSave = InstagramNodeMatcher.findSaveButton(
                    sheetSnap.snapshots,
                    sheetSnap.screenW,
                    sheetSnap.screenH
                );
                if (sheetSave.status == MatchStatus.ALREADY_DONE) {
                    performGlobalAction(GLOBAL_ACTION_BACK);
                    mainHandler.postDelayed(new Runnable() {
                        @Override
                        public void run() {
                            cb.onComplete(true, true, true, "Beitrag war bereits gespeichert ✓");
                        }
                    }, 350L);
                    return;
                }
                if (sheetSave.status == MatchStatus.FOUND && sheetSave.nodeIndex >= 0) {
                    performSmartClick(
                        sheetSnap.rawNodes.get(sheetSave.nodeIndex),
                        sheetSnap.snapshots.get(sheetSave.nodeIndex)
                    );
                    mainHandler.postDelayed(new Runnable() {
                        @Override
                        public void run() {
                            cb.onComplete(true, true, true, "Beitrag gespeichert 🔖");
                        }
                    }, 420L);
                    return;
                }
                cb.onComplete(false, false, false, "Optionen geöffnet — bitte kurz auf Speichern tippen.");
            }
        }, 620L);
    }

    private void executeFollow(final TaskExecutionRequest req, final TaskExecutionCallback cb) {
        final List<String> handles = new ArrayList<>();
        if (req.targetHandles != null) {
            for (String h : req.targetHandles) {
                String norm = OverlayLogic.normalizeHandle(h);
                if (!norm.isEmpty() && !handles.contains(norm)) {
                    handles.add(norm);
                }
            }
        }
        if (handles.isEmpty() && req.organizerHandle != null && !req.organizerHandle.isEmpty()) {
            String norm = OverlayLogic.normalizeHandle(req.organizerHandle);
            if (!norm.isEmpty()) handles.add(norm);
        }
        if (handles.isEmpty()) {
            cb.onComplete(false, false, true, "Kein @Accountname für die Folge-Aufgabe gefunden.");
            return;
        }

        cb.onProgress("➕ Folgen...");
        if (handles.size() == 1) {
            HierarchySnapshot snap = captureInstagramHierarchy();
            MatchResult inline = InstagramNodeMatcher.findInlineFollowButton(
                snap.snapshots,
                handles.get(0),
                snap.screenW,
                snap.screenH
            );
            if (inline.status == MatchStatus.ALREADY_DONE) {
                cb.onComplete(true, true, true, "Du folgst " + handles.get(0) + " bereits ✓");
                return;
            }
            if (inline.status == MatchStatus.FOUND && inline.nodeIndex >= 0) {
                performSmartClick(snap.rawNodes.get(inline.nodeIndex), snap.snapshots.get(inline.nodeIndex));
                mainHandler.postDelayed(new Runnable() {
                    @Override
                    public void run() {
                        cb.onComplete(true, true, true, handles.get(0) + " gefolgt ✓");
                    }
                }, 380L);
                return;
            }
        }

        final int[] counts = new int[] { 0, 0, 0 }; // [profilesOpened, newlyFollowed, alreadyFollowed]
        processFollowHandleStep(handles, 0, counts, cb);
    }

    private void processFollowHandleStep(
        final List<String> handles,
        final int idx,
        final int[] counts,
        final TaskExecutionCallback cb
    ) {
        if (idx >= handles.size()) {
            final int totalHandled = counts[1] + counts[2];
            final int total = handles.size();
            navigateBackSteps(counts[0], new Runnable() {
                @Override
                public void run() {
                    boolean allDone = totalHandled >= total;
                    String msg;
                    if (allDone && counts[1] > 0) {
                        msg = total == 1
                            ? handles.get(0) + " gefolgt ✓"
                            : total + " Accounts gefolgt ✓";
                    } else if (allDone) {
                        msg = total == 1
                            ? "Du folgst " + handles.get(0) + " bereits ✓"
                            : "Du folgst bereits allen " + total + " Accounts ✓";
                    } else if (totalHandled > 0) {
                        msg = totalHandled + " von " + total + " Accounts erledigt — Rest bitte prüfen.";
                    } else {
                        msg = "Folgen-Button im Profil nicht rechtzeitig gefunden.";
                    }
                    cb.onComplete(allDone, allDone, true, msg);
                }
            });
            return;
        }

        final String handle = handles.get(idx);
        final String bare = handle.replaceFirst("^@+", "");
        cb.onProgress("➕ " + handle);

        Intent profileIntent = new Intent(
            Intent.ACTION_VIEW,
            Uri.parse("https://www.instagram.com/" + Uri.encode(bare) + "/")
        );
        profileIntent.setPackage(INSTAGRAM_PKG);
        profileIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);

        try {
            startActivity(profileIntent);
            counts[0]++;
        } catch (Exception err) {
            processFollowHandleStep(handles, idx + 1, counts, cb);
            return;
        }

        pollProfileFollow(handles, idx, counts, 0, cb);
    }

    private void pollProfileFollow(
        final List<String> handles,
        final int idx,
        final int[] counts,
        final int attempt,
        final TaskExecutionCallback cb
    ) {
        long delayMs = attempt == 0 ? 800L : 350L;
        mainHandler.postDelayed(new Runnable() {
            @Override
            public void run() {
                HierarchySnapshot snap = captureInstagramHierarchy();
                MatchResult res = InstagramNodeMatcher.findProfileFollowButton(
                    snap.snapshots,
                    snap.screenW,
                    snap.screenH
                );
                if (res.status == MatchStatus.ALREADY_DONE) {
                    counts[2]++;
                    processFollowHandleStep(handles, idx + 1, counts, cb);
                    return;
                }
                if (res.status == MatchStatus.FOUND && res.nodeIndex >= 0) {
                    performSmartClick(snap.rawNodes.get(res.nodeIndex), snap.snapshots.get(res.nodeIndex));
                    counts[1]++;
                    mainHandler.postDelayed(new Runnable() {
                        @Override
                        public void run() {
                            processFollowHandleStep(handles, idx + 1, counts, cb);
                        }
                    }, 480L);
                    return;
                }
                if (attempt < 7) {
                    pollProfileFollow(handles, idx, counts, attempt + 1, cb);
                } else {
                    processFollowHandleStep(handles, idx + 1, counts, cb);
                }
            }
        }, delayMs);
    }

    private void navigateBackSteps(final int remainingBack, final Runnable onDone) {
        if (remainingBack <= 0) {
            mainHandler.postDelayed(onDone, 320L);
            return;
        }
        performGlobalAction(GLOBAL_ACTION_BACK);
        mainHandler.postDelayed(new Runnable() {
            @Override
            public void run() {
                navigateBackSteps(remainingBack - 1, onDone);
            }
        }, 460L);
    }

    private void executeComment(final TaskExecutionRequest req, final TaskExecutionCallback cb) {
        final String comment = req.commentText == null ? "" : req.commentText.trim();
        if (comment.isEmpty()) {
            cb.onComplete(false, false, true, "Kein Kommentartext vorbereitet.");
            return;
        }

        copyToClipboard("GewinnBuddy Kommentar", comment);
        cb.onProgress("💬 Kommentar...");

        HierarchySnapshot snap = captureInstagramHierarchy();
        if (snap.snapshots.isEmpty()) {
            cb.onComplete(false, false, true, "Instagram ist aktuell nicht im Vordergrund.");
            return;
        }

        MatchResult inputDirect = InstagramNodeMatcher.findCommentInput(snap.snapshots, snap.screenW, snap.screenH);
        if (inputDirect.status == MatchStatus.FOUND && inputDirect.nodeIndex >= 0) {
            focusAndTypeComment(
                snap.rawNodes.get(inputDirect.nodeIndex),
                snap.snapshots.get(inputDirect.nodeIndex),
                req,
                cb
            );
            return;
        }

        MatchResult openBtn = InstagramNodeMatcher.findCommentButton(snap.snapshots, snap.screenW, snap.screenH);
        if (openBtn.status != MatchStatus.FOUND || openBtn.nodeIndex < 0) {
            cb.onComplete(false, false, true, "Kommentar-Button nicht gefunden (Kommentar wurde kopiert).");
            return;
        }

        performSmartClick(snap.rawNodes.get(openBtn.nodeIndex), snap.snapshots.get(openBtn.nodeIndex));
        pollForCommentInput(req, 0, cb);
    }

    private void pollForCommentInput(
        final TaskExecutionRequest req,
        final int attempt,
        final TaskExecutionCallback cb
    ) {
        long delayMs = attempt == 0 ? 550L : 350L;
        mainHandler.postDelayed(new Runnable() {
            @Override
            public void run() {
                HierarchySnapshot snap = captureInstagramHierarchy();
                MatchResult inputRes = InstagramNodeMatcher.findCommentInput(
                    snap.snapshots,
                    snap.screenW,
                    snap.screenH
                );
                if (inputRes.status == MatchStatus.FOUND && inputRes.nodeIndex >= 0) {
                    focusAndTypeComment(
                        snap.rawNodes.get(inputRes.nodeIndex),
                        snap.snapshots.get(inputRes.nodeIndex),
                        req,
                        cb
                    );
                    return;
                }
                if (attempt < 6) {
                    pollForCommentInput(req, attempt + 1, cb);
                } else {
                    cb.onComplete(
                        false,
                        false,
                        false,
                        "Kommentarfeld nicht gefunden — Text liegt in der Zwischenablage!"
                    );
                }
            }
        }, delayMs);
    }

    private void focusAndTypeComment(
        AccessibilityNodeInfo initialNode,
        NodeSnapshot initialSnap,
        final TaskExecutionRequest req,
        final TaskExecutionCallback cb
    ) {
        performSmartClick(initialNode, initialSnap);
        mainHandler.postDelayed(new Runnable() {
            @Override
            public void run() {
                HierarchySnapshot refreshed = captureInstagramHierarchy();
                MatchResult inputAgain = InstagramNodeMatcher.findCommentInput(
                    refreshed.snapshots,
                    refreshed.screenW,
                    refreshed.screenH
                );
                AccessibilityNodeInfo targetNode = (inputAgain.status == MatchStatus.FOUND && inputAgain.nodeIndex >= 0)
                    ? refreshed.rawNodes.get(inputAgain.nodeIndex)
                    : null;

                if (targetNode == null) {
                    cb.onComplete(
                        false,
                        false,
                        false,
                        "Kommentarfeld nicht fokussierbar — Text liegt in der Zwischenablage!"
                    );
                    return;
                }

                boolean typed = performSetText(targetNode, req.commentText);
                if (!typed) {
                    cb.onComplete(
                        false,
                        false,
                        false,
                        "Bitte kurz ins Textfeld einfügen (Kommentar wurde kopiert)."
                    );
                    return;
                }

                if (!req.autoSubmit) {
                    cb.onComplete(true, true, false, "Kommentar eingefügt — kurz prüfen & auf Posten tippen!");
                    return;
                }

                mainHandler.postDelayed(new Runnable() {
                    @Override
                    public void run() {
                        HierarchySnapshot postSnap = captureInstagramHierarchy();
                        MatchResult postBtn = InstagramNodeMatcher.findCommentPostButton(
                            postSnap.snapshots,
                            postSnap.screenW,
                            postSnap.screenH
                        );
                        if (postBtn.status == MatchStatus.FOUND && postBtn.nodeIndex >= 0) {
                            performSmartClick(
                                postSnap.rawNodes.get(postBtn.nodeIndex),
                                postSnap.snapshots.get(postBtn.nodeIndex)
                            );
                            mainHandler.postDelayed(new Runnable() {
                                @Override
                                public void run() {
                                    cb.onComplete(true, true, true, "Kommentar gepostet ✓");
                                }
                            }, 550L);
                        } else {
                            cb.onComplete(
                                true,
                                false,
                                false,
                                "Kommentar eingefügt — bitte manuell auf Posten tippen."
                            );
                        }
                    }
                }, 420L);
            }
        }, 280L);
    }

    private void executeStory(final TaskExecutionRequest req, final TaskExecutionCallback cb) {
        if (req.organizerHandle != null && !req.organizerHandle.isEmpty()) {
            copyToClipboard("Accountname", req.organizerHandle);
        }
        cb.onProgress("📖 Story...");

        HierarchySnapshot snap = captureInstagramHierarchy();
        if (snap.snapshots.isEmpty()) {
            cb.onComplete(false, false, true, "Instagram ist aktuell nicht im Vordergrund.");
            return;
        }

        // Check if Share sheet with "Zur Story hinzufügen" is already open
        MatchResult alreadyAddStory = InstagramNodeMatcher.findAddToStoryButton(
            snap.snapshots,
            snap.screenW,
            snap.screenH
        );
        if (alreadyAddStory.status == MatchStatus.FOUND && alreadyAddStory.nodeIndex >= 0) {
            performSmartClick(
                snap.rawNodes.get(alreadyAddStory.nodeIndex),
                snap.snapshots.get(alreadyAddStory.nodeIndex)
            );
            handleAfterAddToStoryClick(req, cb);
            return;
        }

        MatchResult shareBtn = InstagramNodeMatcher.findShareButton(snap.snapshots, snap.screenW, snap.screenH);
        if (shareBtn.status != MatchStatus.FOUND || shareBtn.nodeIndex < 0) {
            cb.onComplete(false, false, true, "Teilen-Button für Story nicht gefunden.");
            return;
        }

        performSmartClick(snap.rawNodes.get(shareBtn.nodeIndex), snap.snapshots.get(shareBtn.nodeIndex));
        pollForAddToStory(req, 0, cb);
    }

    private void pollForAddToStory(
        final TaskExecutionRequest req,
        final int attempt,
        final TaskExecutionCallback cb
    ) {
        long delayMs = attempt == 0 ? 600L : 350L;
        mainHandler.postDelayed(new Runnable() {
            @Override
            public void run() {
                HierarchySnapshot snap = captureInstagramHierarchy();
                MatchResult addBtn = InstagramNodeMatcher.findAddToStoryButton(
                    snap.snapshots,
                    snap.screenW,
                    snap.screenH
                );
                if (addBtn.status == MatchStatus.FOUND && addBtn.nodeIndex >= 0) {
                    performSmartClick(snap.rawNodes.get(addBtn.nodeIndex), snap.snapshots.get(addBtn.nodeIndex));
                    handleAfterAddToStoryClick(req, cb);
                    return;
                }
                if (attempt < 6) {
                    pollForAddToStory(req, attempt + 1, cb);
                } else {
                    cb.onComplete(
                        false,
                        false,
                        false,
                        "„Zur Story hinzufügen“ im Teilen-Menü nicht gefunden — bitte manuell wählen."
                    );
                }
            }
        }, delayMs);
    }

    private void handleAfterAddToStoryClick(final TaskExecutionRequest req, final TaskExecutionCallback cb) {
        if (!req.autoSubmit) {
            final String markHint = (req.organizerHandle != null && !req.organizerHandle.isEmpty())
                ? "Story-Editor geöffnet (" + req.organizerHandle + " kopiert) — bei Bedarf markieren & posten!"
                : "Story-Editor geöffnet — jetzt in deiner Story posten!";
            mainHandler.postDelayed(new Runnable() {
                @Override
                public void run() {
                    cb.onComplete(true, true, false, markHint);
                }
            }, 800L);
            return;
        }

        pollForPublishStory(0, cb);
    }

    private void pollForPublishStory(final int attempt, final TaskExecutionCallback cb) {
        long delayMs = attempt == 0 ? 1100L : 480L;
        mainHandler.postDelayed(new Runnable() {
            @Override
            public void run() {
                HierarchySnapshot snap = captureInstagramHierarchy();
                MatchResult pubBtn = InstagramNodeMatcher.findPublishStoryButton(
                    snap.snapshots,
                    snap.screenW,
                    snap.screenH
                );
                if (pubBtn.status == MatchStatus.FOUND && pubBtn.nodeIndex >= 0) {
                    performSmartClick(snap.rawNodes.get(pubBtn.nodeIndex), snap.snapshots.get(pubBtn.nodeIndex));
                    mainHandler.postDelayed(new Runnable() {
                        @Override
                        public void run() {
                            HierarchySnapshot confirmSnap = captureInstagramHierarchy();
                            MatchResult confirmBtn = InstagramNodeMatcher.findStoryConfirmShareButton(
                                confirmSnap.snapshots,
                                confirmSnap.screenW,
                                confirmSnap.screenH
                            );
                            if (confirmBtn.status == MatchStatus.FOUND && confirmBtn.nodeIndex >= 0) {
                                performSmartClick(
                                    confirmSnap.rawNodes.get(confirmBtn.nodeIndex),
                                    confirmSnap.snapshots.get(confirmBtn.nodeIndex)
                                );
                                mainHandler.postDelayed(new Runnable() {
                                    @Override
                                    public void run() {
                                        cb.onComplete(true, true, true, "In deiner Story geteilt ✓");
                                    }
                                }, 600L);
                            } else {
                                cb.onComplete(true, true, true, "In deiner Story geteilt ✓");
                            }
                        }
                    }, 700L);
                    return;
                }
                if (attempt < 6) {
                    pollForPublishStory(attempt + 1, cb);
                } else {
                    cb.onComplete(
                        false,
                        false,
                        false,
                        "Story-Editor offen — bitte manuell auf „Deine Story“ tippen."
                    );
                }
            }
        }, delayMs);
    }

    private void executeDmShare(final TaskExecutionRequest req, final TaskExecutionCallback cb) {
        final List<String> bareFriends = new ArrayList<>();
        if (req.dmFriendHandles != null) {
            for (String h : req.dmFriendHandles) {
                String bare = h == null ? "" : h.trim().replaceFirst("^@+", "");
                if (!bare.isEmpty() && bareFriends.size() < 3) {
                    bareFriends.add(bare);
                }
            }
        }

        cb.onProgress("✈ DM senden...");
        HierarchySnapshot snap = captureInstagramHierarchy();
        if (snap.snapshots.isEmpty()) {
            cb.onComplete(false, false, true, "Instagram ist aktuell nicht im Vordergrund.");
            return;
        }

        MatchResult shareBtn = InstagramNodeMatcher.findShareButton(snap.snapshots, snap.screenW, snap.screenH);
        if (shareBtn.status != MatchStatus.FOUND || shareBtn.nodeIndex < 0) {
            cb.onComplete(false, false, true, "Teilen-/Senden-Button nicht gefunden.");
            return;
        }

        performSmartClick(snap.rawNodes.get(shareBtn.nodeIndex), snap.snapshots.get(shareBtn.nodeIndex));

        if (bareFriends.isEmpty()) {
            mainHandler.postDelayed(new Runnable() {
                @Override
                public void run() {
                    cb.onComplete(
                        true,
                        false,
                        false,
                        "Teilen-Menü geöffnet — wähle einen Freund oder pflege DM-Freunde in der App."
                    );
                }
            }, 600L);
            return;
        }

        pollForDmSearchInput(bareFriends, req.autoSubmit, 0, cb);
    }

    private void pollForDmSearchInput(
        final List<String> bareFriends,
        final boolean autoSubmit,
        final int attempt,
        final TaskExecutionCallback cb
    ) {
        long delayMs = attempt == 0 ? 600L : 350L;
        mainHandler.postDelayed(new Runnable() {
            @Override
            public void run() {
                HierarchySnapshot snap = captureInstagramHierarchy();
                MatchResult searchInput = InstagramNodeMatcher.findShareSheetSearchInput(
                    snap.snapshots,
                    snap.screenW,
                    snap.screenH
                );
                if (searchInput.status == MatchStatus.FOUND && searchInput.nodeIndex >= 0) {
                    selectNextDmFriend(bareFriends, 0, new int[] { 0 }, autoSubmit, cb);
                    return;
                }
                if (attempt < 5) {
                    pollForDmSearchInput(bareFriends, autoSubmit, attempt + 1, cb);
                } else {
                    cb.onComplete(
                        false,
                        false,
                        false,
                        "Teilen-Menü offen — Empfängersuche nicht gefunden, bitte manuell wählen."
                    );
                }
            }
        }, delayMs);
    }

    private void selectNextDmFriend(
        final List<String> bareFriends,
        final int idx,
        final int[] selectedCount,
        final boolean autoSubmit,
        final TaskExecutionCallback cb
    ) {
        if (idx >= bareFriends.size()) {
            if (selectedCount[0] == 0) {
                cb.onComplete(
                    false,
                    false,
                    false,
                    "Freund im Teilen-Menü nicht gefunden — bitte manuell auswählen."
                );
                return;
            }
            if (!autoSubmit) {
                cb.onComplete(true, true, false, "Freund(e) ausgewählt — tippe auf Senden!");
                return;
            }

            mainHandler.postDelayed(new Runnable() {
                @Override
                public void run() {
                    HierarchySnapshot sendSnap = captureInstagramHierarchy();
                    MatchResult sendBtn = InstagramNodeMatcher.findDmSendButton(
                        sendSnap.snapshots,
                        sendSnap.screenW,
                        sendSnap.screenH
                    );
                    if (sendBtn.status == MatchStatus.FOUND && sendBtn.nodeIndex >= 0) {
                        performSmartClick(
                            sendSnap.rawNodes.get(sendBtn.nodeIndex),
                            sendSnap.snapshots.get(sendBtn.nodeIndex)
                        );
                        mainHandler.postDelayed(new Runnable() {
                            @Override
                            public void run() {
                                cb.onComplete(true, true, true, "Per DM gesendet ✓");
                            }
                        }, 550L);
                    } else {
                        cb.onComplete(
                            true,
                            false,
                            false,
                            "Freund(e) ausgewählt — bitte manuell auf Senden tippen."
                        );
                    }
                }
            }, 350L);
            return;
        }

        final String bare = bareFriends.get(idx);
        cb.onProgress("✈ @" + bare);

        HierarchySnapshot snap = captureInstagramHierarchy();
        MatchResult searchRes = InstagramNodeMatcher.findShareSheetSearchInput(
            snap.snapshots,
            snap.screenW,
            snap.screenH
        );
        if (searchRes.status != MatchStatus.FOUND || searchRes.nodeIndex < 0) {
            selectNextDmFriend(bareFriends, bareFriends.size(), selectedCount, autoSubmit, cb);
            return;
        }

        final AccessibilityNodeInfo initialSearch = snap.rawNodes.get(searchRes.nodeIndex);
        performSmartClick(initialSearch, snap.snapshots.get(searchRes.nodeIndex));

        mainHandler.postDelayed(new Runnable() {
            @Override
            public void run() {
                HierarchySnapshot refSnap = captureInstagramHierarchy();
                MatchResult refRes = InstagramNodeMatcher.findShareSheetSearchInput(
                    refSnap.snapshots,
                    refSnap.screenW,
                    refSnap.screenH
                );
                AccessibilityNodeInfo searchNode = (refRes.status == MatchStatus.FOUND && refRes.nodeIndex >= 0)
                    ? refSnap.rawNodes.get(refRes.nodeIndex)
                    : initialSearch;
                performSetText(searchNode, bare);
                pollDmRecipientResult(bareFriends, idx, bare, selectedCount, autoSubmit, 0, cb);
            }
        }, 220L);
    }

    private void pollDmRecipientResult(
        final List<String> bareFriends,
        final int idx,
        final String bare,
        final int[] selectedCount,
        final boolean autoSubmit,
        final int retry,
        final TaskExecutionCallback cb
    ) {
        long delayMs = retry == 0 ? 900L : 500L;
        mainHandler.postDelayed(new Runnable() {
            @Override
            public void run() {
                HierarchySnapshot snap = captureInstagramHierarchy();
                MatchResult recipient = InstagramNodeMatcher.findDmRecipientMatch(
                    snap.snapshots,
                    bare,
                    snap.screenW,
                    snap.screenH
                );
                if (recipient.status == MatchStatus.FOUND && recipient.nodeIndex >= 0) {
                    performSmartClick(
                        snap.rawNodes.get(recipient.nodeIndex),
                        snap.snapshots.get(recipient.nodeIndex)
                    );
                    selectedCount[0]++;
                    mainHandler.postDelayed(new Runnable() {
                        @Override
                        public void run() {
                            selectNextDmFriend(bareFriends, idx + 1, selectedCount, autoSubmit, cb);
                        }
                    }, 350L);
                    return;
                }
                if (retry < 1) {
                    pollDmRecipientResult(bareFriends, idx, bare, selectedCount, autoSubmit, retry + 1, cb);
                } else {
                    selectNextDmFriend(bareFriends, idx + 1, selectedCount, autoSubmit, cb);
                }
            }
        }, delayMs);
    }

    private HierarchySnapshot captureInstagramHierarchy() {
        int[] dims = getScreenDimensions();
        int w = dims[0];
        int h = dims[1];

        List<AccessibilityNodeInfo> rawNodes = new ArrayList<>();
        List<NodeSnapshot> snapshots = new ArrayList<>();

        List<AccessibilityWindowInfo> windows = getWindows();
        List<AccessibilityWindowInfo> igWindows = new ArrayList<>();

        if (windows != null) {
            for (AccessibilityWindowInfo win : windows) {
                if (win == null) continue;
                AccessibilityNodeInfo root = win.getRoot();
                if (root == null) continue;
                CharSequence pkg = root.getPackageName();
                if (pkg != null && INSTAGRAM_PKG.equals(pkg.toString())) {
                    igWindows.add(win);
                }
            }
        }

        Collections.sort(igWindows, new Comparator<AccessibilityWindowInfo>() {
            @Override
            public int compare(AccessibilityWindowInfo a, AccessibilityWindowInfo b) {
                return Integer.compare(b.getLayer(), a.getLayer());
            }
        });

        for (AccessibilityWindowInfo win : igWindows) {
            AccessibilityNodeInfo root = win.getRoot();
            if (root != null) {
                collectTree(root, 0, rawNodes, snapshots);
            }
        }

        if (snapshots.isEmpty()) {
            AccessibilityNodeInfo activeRoot = getRootInActiveWindow();
            if (activeRoot != null && activeRoot.getPackageName() != null &&
                INSTAGRAM_PKG.equals(activeRoot.getPackageName().toString())) {
                collectTree(activeRoot, 0, rawNodes, snapshots);
            }
        }

        return new HierarchySnapshot(w, h, rawNodes, snapshots);
    }

    private void collectTree(
        AccessibilityNodeInfo node,
        int depth,
        List<AccessibilityNodeInfo> rawNodes,
        List<NodeSnapshot> snapshots
    ) {
        if (node == null || depth > MAX_TREE_DEPTH || rawNodes.size() >= MAX_TREE_NODES) {
            return;
        }

        Rect bounds = new Rect();
        node.getBoundsInScreen(bounds);

        String viewId = node.getViewIdResourceName() != null ? node.getViewIdResourceName() : "";
        String cls = node.getClassName() != null ? node.getClassName().toString() : "";
        String txt = node.getText() != null ? node.getText().toString() : "";
        String desc = node.getContentDescription() != null ? node.getContentDescription().toString() : "";
        String hint = "";
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && node.getHintText() != null) {
            hint = node.getHintText().toString();
        }

        int idx = rawNodes.size();
        rawNodes.add(node);
        snapshots.add(
            new NodeSnapshot(
                idx,
                viewId,
                cls,
                txt,
                desc,
                hint,
                node.isClickable(),
                node.isEnabled(),
                node.isSelected(),
                node.isEditable(),
                node.isVisibleToUser(),
                bounds.left,
                bounds.top,
                bounds.right,
                bounds.bottom
            )
        );

        int childCount = node.getChildCount();
        for (int i = 0; i < childCount && rawNodes.size() < MAX_TREE_NODES; i++) {
            AccessibilityNodeInfo child = node.getChild(i);
            if (child != null) {
                collectTree(child, depth + 1, rawNodes, snapshots);
            }
        }
    }

    private boolean performSmartClick(AccessibilityNodeInfo node, NodeSnapshot snap) {
        if (node != null) {
            AccessibilityNodeInfo cur = node;
            for (int up = 0; up <= 3 && cur != null; up++) {
                if (cur.isClickable() && cur.isEnabled()) {
                    if (cur.performAction(AccessibilityNodeInfo.ACTION_CLICK)) {
                        return true;
                    }
                }
                cur = cur.getParent();
            }
        }

        if (snap != null) {
            int[] dims = getScreenDimensions();
            if (snap.isOnScreen(dims[0], dims[1])) {
                return performGestureTap(snap.centerX(), snap.centerY());
            }
        }
        return false;
    }

    private boolean performGestureTap(int x, int y) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.N) {
            return false;
        }
        try {
            Path p = new Path();
            p.moveTo(x, y);
            GestureDescription.StrokeDescription stroke = new GestureDescription.StrokeDescription(p, 0L, 55L);
            GestureDescription gesture = new GestureDescription.Builder().addStroke(stroke).build();
            return dispatchGesture(gesture, null, null);
        } catch (Exception ignored) {
            return false;
        }
    }

    private boolean performSetText(AccessibilityNodeInfo node, String text) {
        if (node == null || text == null) return false;
        copyToClipboard("GewinnBuddy Text", text);

        node.performAction(AccessibilityNodeInfo.ACTION_FOCUS);
        node.performAction(AccessibilityNodeInfo.ACTION_CLICK);

        Bundle args = new Bundle();
        args.putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text);
        if (node.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)) {
            return true;
        }
        return node.performAction(AccessibilityNodeInfo.ACTION_PASTE);
    }

    private void copyToClipboard(String label, String text) {
        if (text == null || text.isEmpty()) return;
        ClipboardManager cm = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
        if (cm != null) {
            cm.setPrimaryClip(ClipData.newPlainText(label, text));
        }
    }

    private int[] getScreenDimensions() {
        WindowManager wm = (WindowManager) getSystemService(WINDOW_SERVICE);
        int w = 1080;
        int h = 1920;
        if (wm != null) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                WindowMetrics metrics = wm.getMaximumWindowMetrics();
                Rect r = metrics.getBounds();
                w = Math.max(360, r.width());
                h = Math.max(640, r.height());
            } else {
                DisplayMetrics dm = new DisplayMetrics();
                @SuppressWarnings("deprecation")
                android.view.Display d = wm.getDefaultDisplay();
                if (d != null) {
                    d.getRealMetrics(dm);
                    w = Math.max(360, dm.widthPixels);
                    h = Math.max(640, dm.heightPixels);
                }
            }
        }
        return new int[] { w, h };
    }
}
