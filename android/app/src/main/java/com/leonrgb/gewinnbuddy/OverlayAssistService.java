package com.leonrgb.gewinnbuddy;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.ActivityNotFoundException;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.hardware.display.DisplayManager;
import android.hardware.display.VirtualDisplay;
import android.media.Image;
import android.media.ImageReader;
import android.media.projection.MediaProjection;
import android.media.projection.MediaProjectionManager;
import android.net.Uri;
import android.os.Build;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.IBinder;
import android.os.Looper;
import android.provider.Settings;
import android.text.TextUtils;
import android.util.Base64;
import android.util.DisplayMetrics;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.view.WindowMetrics;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;
import java.io.ByteArrayOutputStream;
import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Foreground service hosting GewinnBuddy's floating assistant pill & result card over Instagram.
 * Captures single frames on explicit user tap via MediaProjection, analyzes via Gemini Vision,
 * and auto-copies the prepared German comment + rotated @friends to the Android clipboard.
 */
public class OverlayAssistService extends Service {

    public static final String ACTION_START = "com.leonrgb.gewinnbuddy.action.START_OVERLAY";
    public static final String ACTION_STOP = "com.leonrgb.gewinnbuddy.action.STOP_OVERLAY";
    public static final String ACTION_REFRESH_STATE = "com.leonrgb.gewinnbuddy.action.REFRESH_OVERLAY";
    public static final String EXTRA_RESULT_CODE = "extra_result_code";
    public static final String EXTRA_RESULT_DATA = "extra_result_data";

    private static final String CHANNEL_ID = "gewinnbuddy_overlay_v1";
    private static final int NOTIF_ID = 4107;
    private static final int MAX_CAPTURE_SIDE = 1440;
    private static final int JPEG_QUALITY = 82;

    // GewinnBuddy palette
    private static final int COL_BG_CARD = Color.parseColor("#1A1C21");
    private static final int COL_BG_SUBTLE = Color.parseColor("#23262D");
    private static final int COL_BG_INPUT = Color.parseColor("#15171B");
    private static final int COL_BORDER = Color.parseColor("#30FFFFFF");
    private static final int COL_TEXT_PRIMARY = Color.parseColor("#F4F3EF");
    private static final int COL_TEXT_SECONDARY = Color.parseColor("#A5A7B0");
    private static final int COL_ACCENT = Color.parseColor("#EB5E28");
    private static final int COL_SUCCESS = Color.parseColor("#22A06B");
    private static final int COL_SUCCESS_BG = Color.parseColor("#2622A06B");
    private static final int COL_WARNING = Color.parseColor("#DF8C28");
    private static final int COL_WARNING_BG = Color.parseColor("#26DF8C28");
    private static final int COL_DANGER = Color.parseColor("#DE4B4B");
    private static final int COL_DANGER_BG = Color.parseColor("#26DE4B4B");

    private static final AtomicBoolean RUNNING = new AtomicBoolean(false);

    public static boolean isRunning() {
        return RUNNING.get();
    }

    private WindowManager windowManager;
    private Handler mainHandler;
    private HandlerThread captureThread;
    private Handler captureHandler;
    private ExecutorService networkExecutor;

    private MediaProjection mediaProjection;
    private VirtualDisplay virtualDisplay;
    private ImageReader imageReader;
    private int capWidth = 720;
    private int capHeight = 1280;
    private int screenWidth = 1080;
    private int screenHeight = 1920;

    private final List<String> capturedFrames = new ArrayList<>();
    private volatile String lastFrameJpegBase64;
    private volatile boolean isScanning = false;
    private volatile boolean isExecutingTask = false;
    private String executingLabel = "";

    // Current overlay analysis state
    private OverlayLogic.OverlayAnalysis currentAnalysis;
    private String currentError;
    private int variantIdx = 0;
    private int tagOffset = 0;
    private int dmOffset = 0;
    private List<OverlayLogic.FriendItem> selectedTagFriends = new ArrayList<>();
    private List<OverlayLogic.FriendItem> selectedDmFriends = new ArrayList<>();
    private String currentFinalComment = "";

    // Window views
    private LinearLayout bubbleContainer;
    private TextView scanPillView;
    private TextView reopenPillView;
    private WindowManager.LayoutParams bubbleParams;

    private FrameLayout panelContainer;
    private WindowManager.LayoutParams panelParams;

    private final MediaProjection.Callback projectionCallback = new MediaProjection.Callback() {
        @Override
        public void onStop() {
            if (mainHandler != null) {
                mainHandler.post(new Runnable() {
                    @Override
                    public void run() {
                        stopServiceAndCleanup();
                    }
                });
            }
        }
    };

    @Override
    public void onCreate() {
        super.onCreate();
        windowManager = (WindowManager) getSystemService(WINDOW_SERVICE);
        mainHandler = new Handler(Looper.getMainLooper());
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        String action = intent != null ? intent.getAction() : null;

        if (ACTION_STOP.equals(action)) {
            stopServiceAndCleanup();
            return START_NOT_STICKY;
        }

        if (ACTION_REFRESH_STATE.equals(action)) {
            refreshBubbleLabel();
            if (panelContainer != null) {
                rebuildPanelContent();
            }
            return START_NOT_STICKY;
        }

        if (!ACTION_START.equals(action) || intent == null) {
            if (!RUNNING.get()) {
                stopSelf();
            }
            return START_NOT_STICKY;
        }

        if (!Settings.canDrawOverlays(this)) {
            stopSelf();
            return START_NOT_STICKY;
        }

        int resultCode = intent.getIntExtra(EXTRA_RESULT_CODE, Integer.MIN_VALUE);
        Intent resultData = getParcelableExtraCompat(intent, EXTRA_RESULT_DATA, Intent.class);
        if (resultCode == Integer.MIN_VALUE || resultData == null) {
            stopSelf();
            return START_NOT_STICKY;
        }

        startForegroundNotificationFirst();

        if (RUNNING.get() && mediaProjection != null) {
            refreshBubbleLabel();
            return START_NOT_STICKY;
        }

        MediaProjectionManager mpm = (MediaProjectionManager) getSystemService(MEDIA_PROJECTION_SERVICE);
        if (mpm == null) {
            stopServiceAndCleanup();
            return START_NOT_STICKY;
        }

        try {
            mediaProjection = mpm.getMediaProjection(resultCode, resultData);
        } catch (Exception ignored) {
            mediaProjection = null;
        }
        if (mediaProjection == null) {
            stopServiceAndCleanup();
            return START_NOT_STICKY;
        }

        captureThread = new HandlerThread("GewinnBuddyCapture");
        captureThread.start();
        captureHandler = new Handler(captureThread.getLooper());
        networkExecutor = Executors.newSingleThreadExecutor();

        // Android 14+ requires registering MediaProjection.Callback BEFORE createVirtualDisplay
        mediaProjection.registerCallback(projectionCallback, captureHandler);
        setupVirtualDisplay();

        RUNNING.set(true);
        showFloatingBubble();
        return START_NOT_STICKY;
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    @Override
    public void onDestroy() {
        cleanupInternal();
        super.onDestroy();
    }

    private void startForegroundNotificationFirst() {
        NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && nm != null) {
            NotificationChannel ch = new NotificationChannel(
                CHANNEL_ID,
                "GewinnBuddy Halbautomatik",
                NotificationManager.IMPORTANCE_LOW
            );
            ch.setDescription("Schwebender Bildschirm-Knopf für Instagram-Gewinnspiele");
            nm.createNotificationChannel(ch);
        }

        Intent openAppIntent = new Intent(this, MainActivity.class);
        openAppIntent.addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP | Intent.FLAG_ACTIVITY_NEW_TASK);
        PendingIntent openPending = PendingIntent.getActivity(
            this,
            101,
            openAppIntent,
            PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE
        );

        Intent stopIntent = new Intent(this, OverlayAssistService.class);
        stopIntent.setAction(ACTION_STOP);
        PendingIntent stopPending = PendingIntent.getService(
            this,
            102,
            stopIntent,
            PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE
        );

        Notification.Builder builder = Build.VERSION.SDK_INT >= Build.VERSION_CODES.O
            ? new Notification.Builder(this, CHANNEL_ID)
            : new Notification.Builder(this);

        Notification notif = builder
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle("GewinnBuddy Halbautomatik aktiv")
            .setContentText("Tippe im schwebenden Knopf, um einen Instagram-Post zu scannen.")
            .setOngoing(true)
            .setContentIntent(openPending)
            .addAction(
                new Notification.Action.Builder(null, "Beenden", stopPending).build()
            )
            .build();

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(NOTIF_ID, notif, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION);
        } else {
            startForeground(NOTIF_ID, notif);
        }
    }

    private void setupVirtualDisplay() {
        int densityDpi = getResources().getConfiguration().densityDpi;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            WindowMetrics metrics = windowManager.getMaximumWindowMetrics();
            Rect bounds = metrics.getBounds();
            screenWidth = Math.max(360, bounds.width());
            screenHeight = Math.max(640, bounds.height());
        } else {
            DisplayMetrics dm = new DisplayMetrics();
            @SuppressWarnings("deprecation")
            android.view.Display display = windowManager.getDefaultDisplay();
            if (display != null) {
                display.getRealMetrics(dm);
                screenWidth = Math.max(360, dm.widthPixels);
                screenHeight = Math.max(640, dm.heightPixels);
                if (dm.densityDpi > 0) densityDpi = dm.densityDpi;
            }
        }

        int maxSide = Math.max(screenWidth, screenHeight);
        float scale = Math.min(1.0f, (float) MAX_CAPTURE_SIDE / (float) maxSide);
        capWidth = Math.max(2, (Math.round(screenWidth * scale) / 2) * 2);
        capHeight = Math.max(2, (Math.round(screenHeight * scale) / 2) * 2);

        imageReader = ImageReader.newInstance(capWidth, capHeight, PixelFormat.RGBA_8888, 2);
        virtualDisplay = mediaProjection.createVirtualDisplay(
            "GewinnBuddyScreenCapture",
            capWidth,
            capHeight,
            densityDpi,
            DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
            imageReader.getSurface(),
            null,
            captureHandler
        );
    }

    private void showFloatingBubble() {
        if (bubbleContainer != null) return;

        bubbleContainer = new LinearLayout(this);
        bubbleContainer.setOrientation(LinearLayout.HORIZONTAL);
        bubbleContainer.setGravity(Gravity.CENTER_VERTICAL);

        scanPillView = new TextView(this);
        scanPillView.setTextColor(COL_TEXT_PRIMARY);
        scanPillView.setTextSize(13f);
        scanPillView.setTypeface(Typeface.DEFAULT_BOLD);
        scanPillView.setPadding(dp(12), dp(9), dp(12), dp(9));
        scanPillView.setBackground(makeRoundedBg(COL_BG_CARD, COL_ACCENT, dp(2), dp(99)));
        scanPillView.setElevation(dp(6));

        reopenPillView = new TextView(this);
        reopenPillView.setText("📋");
        reopenPillView.setTextColor(COL_TEXT_PRIMARY);
        reopenPillView.setTextSize(13f);
        reopenPillView.setPadding(dp(10), dp(9), dp(10), dp(9));
        reopenPillView.setBackground(makeRoundedBg(COL_BG_SUBTLE, COL_BORDER, dp(1), dp(99)));
        reopenPillView.setElevation(dp(6));
        reopenPillView.setVisibility(View.GONE);
        LinearLayout.LayoutParams reopenLp = new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        );
        reopenLp.leftMargin = dp(6);
        reopenPillView.setLayoutParams(reopenLp);
        reopenPillView.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (currentAnalysis != null || currentError != null) {
                    showOrRefreshPanel();
                }
            }
        });

        bubbleContainer.addView(scanPillView);
        bubbleContainer.addView(reopenPillView);

        int windowType = Build.VERSION.SDK_INT >= Build.VERSION_CODES.O
            ? WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
            : WindowManager.LayoutParams.TYPE_PHONE;

        bubbleParams = new WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            windowType,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            PixelFormat.TRANSLUCENT
        );
        bubbleParams.gravity = Gravity.TOP | Gravity.START;
        bubbleParams.x = Math.max(dp(8), screenWidth - dp(125));
        bubbleParams.y = Math.max(dp(80), Math.round(screenHeight * 0.28f));

        attachDragAndTapListener(scanPillView);
        refreshBubbleLabel();
        windowManager.addView(bubbleContainer, bubbleParams);
    }

    private void attachDragAndTapListener(View target) {
        target.setOnTouchListener(new View.OnTouchListener() {
            private int startX;
            private int startY;
            private float touchX;
            private float touchY;
            private boolean moved;

            @Override
            public boolean onTouch(View v, MotionEvent event) {
                if (bubbleParams == null) return false;
                switch (event.getActionMasked()) {
                    case MotionEvent.ACTION_DOWN:
                        startX = bubbleParams.x;
                        startY = bubbleParams.y;
                        touchX = event.getRawX();
                        touchY = event.getRawY();
                        moved = false;
                        return true;

                    case MotionEvent.ACTION_MOVE:
                        float dx = event.getRawX() - touchX;
                        float dy = event.getRawY() - touchY;
                        if (Math.hypot(dx, dy) > dp(8)) {
                            moved = true;
                        }
                        if (moved && bubbleContainer != null) {
                            int maxX = Math.max(0, screenWidth - bubbleContainer.getWidth());
                            int maxY = Math.max(0, screenHeight - bubbleContainer.getHeight() - dp(32));
                            bubbleParams.x = Math.max(0, Math.min(maxX, startX + Math.round(dx)));
                            bubbleParams.y = Math.max(0, Math.min(maxY, startY + Math.round(dy)));
                            try {
                                windowManager.updateViewLayout(bubbleContainer, bubbleParams);
                            } catch (Exception ignored) {
                                // Ignore detached view race
                            }
                        }
                        return true;

                    case MotionEvent.ACTION_UP:
                        if (!moved) {
                            if (!isScanning && !isExecutingTask) {
                                scanCurrentScreen(false);
                            }
                        } else if (bubbleContainer != null) {
                            int w = bubbleContainer.getWidth();
                            int mid = bubbleParams.x + w / 2;
                            bubbleParams.x = mid < screenWidth / 2
                                ? dp(8)
                                : Math.max(dp(8), screenWidth - w - dp(8));
                            try {
                                windowManager.updateViewLayout(bubbleContainer, bubbleParams);
                            } catch (Exception ignored) {
                                // Ignore detached view race
                            }
                        }
                        return true;

                    default:
                        return false;
                }
            }
        });
    }

    private void setBubbleTouchable(boolean touchable) {
        if (bubbleContainer == null || bubbleParams == null || windowManager == null) return;
        if (touchable) {
            bubbleParams.flags &= ~WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE;
        } else {
            bubbleParams.flags |= WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE;
        }
        try {
            windowManager.updateViewLayout(bubbleContainer, bubbleParams);
        } catch (Exception ignored) {
            // Ignore detached view race
        }
    }

    private void refreshBubbleLabel() {
        if (scanPillView == null) return;
        if (isExecutingTask) {
            scanPillView.setText(
                executingLabel != null && !executingLabel.isEmpty() ? executingLabel : "⚡ Führe aus..."
            );
            if (reopenPillView != null) {
                reopenPillView.setVisibility(View.GONE);
            }
            return;
        }
        if (isScanning) {
            scanPillView.setText("⏳ Prüfe...");
            return;
        }
        OverlayLogic.HourlyStats stats = OverlayLogic.computeHourlyStats(
            OverlaySyncStore.loadHistory(this),
            OverlaySyncStore.getMaxPerHour(this),
            System.currentTimeMillis()
        );
        scanPillView.setText("🎁 " + stats.countLastHour + "/" + stats.maxPerHour);
        if (reopenPillView != null) {
            boolean showReopen = (currentAnalysis != null || currentError != null) && panelContainer == null;
            reopenPillView.setVisibility(showReopen ? View.VISIBLE : View.GONE);
            if (bubbleContainer != null && bubbleParams != null) {
                bubbleContainer.post(new Runnable() {
                    @Override
                    public void run() {
                        if (bubbleContainer == null || bubbleParams == null || windowManager == null) return;
                        int w = bubbleContainer.getWidth();
                        int maxX = Math.max(dp(8), screenWidth - w - dp(8));
                        if (bubbleParams.x > maxX) {
                            bubbleParams.x = maxX;
                            try {
                                windowManager.updateViewLayout(bubbleContainer, bubbleParams);
                            } catch (Exception ignored) {
                                // Ignore detached view race
                            }
                        }
                    }
                });
            }
        }
    }

    private void scanCurrentScreen(final boolean appendToExisting) {
        if (isScanning) return;
        isScanning = true;
        currentError = null;
        if (!appendToExisting) {
            capturedFrames.clear();
            currentAnalysis = null;
            variantIdx = 0;
            tagOffset = 0;
            dmOffset = 0;
        } else if (capturedFrames.size() >= 3) {
            Toast.makeText(this, "Maximal 3 Bildausschnitte pro Prüfung.", Toast.LENGTH_SHORT).show();
            isScanning = false;
            return;
        }

        // Hide overlays so SurfaceFlinger renders pure Instagram underneath
        if (bubbleContainer != null) bubbleContainer.setVisibility(View.INVISIBLE);
        if (panelContainer != null) panelContainer.setVisibility(View.INVISIBLE);

        if (captureHandler == null) {
            restoreBubbleAfterCaptureFailed("Aufnahme-Dienst nicht bereit.");
            return;
        }

        captureHandler.postDelayed(new Runnable() {
            @Override
            public void run() {
                final String base64 = acquireLatestFrameWithRetry();
                mainHandler.post(new Runnable() {
                    @Override
                    public void run() {
                        if (bubbleContainer != null) bubbleContainer.setVisibility(View.VISIBLE);
                        if (base64 == null || base64.isEmpty()) {
                            restoreBubbleAfterCaptureFailed(
                                "Kein Bild empfangen — bitte kurz im Post scrollen und nochmal auf den Knopf tippen."
                            );
                            return;
                        }
                        capturedFrames.add(base64);
                        refreshBubbleLabel();
                        showLoadingPanel();
                        runGeminiOnCapturedFrames();
                    }
                });
            }
        }, 140L);
    }

    private void restoreBubbleAfterCaptureFailed(String message) {
        isScanning = false;
        currentError = message;
        if (bubbleContainer != null) bubbleContainer.setVisibility(View.VISIBLE);
        refreshBubbleLabel();
        showOrRefreshPanel();
    }

    private String acquireLatestFrameWithRetry() {
        if (imageReader == null) return lastFrameJpegBase64;

        for (int attempt = 0; attempt < 4; attempt++) {
            Image image = null;
            try {
                image = imageReader.acquireLatestImage();
                if (image != null) {
                    Image.Plane[] planes = image.getPlanes();
                    if (planes != null && planes.length > 0) {
                        Image.Plane plane = planes[0];
                        ByteBuffer buffer = plane.getBuffer();
                        int pixelStride = plane.getPixelStride();
                        int rowStride = plane.getRowStride();
                        int rowPadding = rowStride - pixelStride * capWidth;
                        int paddedWidth = capWidth + (pixelStride > 0 ? rowPadding / pixelStride : 0);

                        Bitmap padded = Bitmap.createBitmap(paddedWidth, capHeight, Bitmap.Config.ARGB_8888);
                        padded.copyPixelsFromBuffer(buffer);
                        Bitmap clean = (paddedWidth == capWidth)
                            ? padded
                            : Bitmap.createBitmap(padded, 0, 0, capWidth, capHeight);
                        if (clean != padded) {
                            padded.recycle();
                        }

                        ByteArrayOutputStream baos = new ByteArrayOutputStream();
                        clean.compress(Bitmap.CompressFormat.JPEG, JPEG_QUALITY, baos);
                        clean.recycle();

                        String encoded = Base64.encodeToString(baos.toByteArray(), Base64.NO_WRAP);
                        lastFrameJpegBase64 = encoded;
                        return encoded;
                    }
                }
            } catch (Exception ignored) {
                // Retry once more
            } finally {
                if (image != null) {
                    image.close();
                }
            }

            try {
                Thread.sleep(85L);
            } catch (InterruptedException ignored) {
                break;
            }
        }
        return lastFrameJpegBase64;
    }

    private void runGeminiOnCapturedFrames() {
        final List<String> framesCopy = new ArrayList<>(capturedFrames);
        final String apiKey = OverlaySyncStore.getApiKey(this);
        final String model = OverlaySyncStore.getGeminiModel(this);
        final org.json.JSONObject profile = OverlaySyncStore.getProfileJson(this);

        if (networkExecutor == null) {
            restoreBubbleAfterCaptureFailed("Netzwerk-Executor nicht verfügbar.");
            return;
        }

        networkExecutor.execute(new Runnable() {
            @Override
            public void run() {
                try {
                    final OverlayLogic.OverlayAnalysis result =
                        GeminiOverlayClient.analyzeScreenshots(apiKey, model, framesCopy, profile);
                    mainHandler.post(new Runnable() {
                        @Override
                        public void run() {
                            isScanning = false;
                            currentError = null;
                            currentAnalysis = result;
                            variantIdx = 0;
                            tagOffset = 0;
                            dmOffset = 0;
                            recomputeSelectionsAndAutoCopy(true);
                            refreshBubbleLabel();
                            showOrRefreshPanel();
                        }
                    });
                } catch (final Exception err) {
                    mainHandler.post(new Runnable() {
                        @Override
                        public void run() {
                            isScanning = false;
                            currentError = err.getMessage() != null
                                ? err.getMessage()
                                : "Analyse fehlgeschlagen.";
                            refreshBubbleLabel();
                            showOrRefreshPanel();
                        }
                    });
                }
            }
        });
    }

    private void recomputeSelectionsAndAutoCopy(boolean autoCopyIfValid) {
        if (currentAnalysis == null || !currentAnalysis.isGiveaway) {
            selectedTagFriends = Collections.emptyList();
            selectedDmFriends = Collections.emptyList();
            currentFinalComment = "";
            return;
        }

        List<OverlayLogic.FriendItem> friends = OverlaySyncStore.loadFriends(this);
        List<String> excludes = new ArrayList<>();
        if (currentAnalysis.organizerHandle != null && !currentAnalysis.organizerHandle.isEmpty()) {
            excludes.add(currentAnalysis.organizerHandle);
        }
        if (currentAnalysis.coHostHandles != null) {
            excludes.addAll(currentAnalysis.coHostHandles);
        }

        selectedTagFriends = currentAnalysis.tagCount > 0
            ? OverlayLogic.pickRotatedFriends(friends, false, currentAnalysis.tagCount, excludes, tagOffset)
            : Collections.<OverlayLogic.FriendItem>emptyList();

        selectedDmFriends = (currentAnalysis.requiresDmShare && currentAnalysis.dmShareCount > 0)
            ? OverlayLogic.pickRotatedFriends(friends, true, currentAnalysis.dmShareCount, excludes, dmOffset)
            : Collections.<OverlayLogic.FriendItem>emptyList();

        String body = "";
        if (!currentAnalysis.commentBodies.isEmpty()) {
            int safeIdx = Math.max(0, Math.min(variantIdx, currentAnalysis.commentBodies.size() - 1));
            body = currentAnalysis.commentBodies.get(safeIdx);
        }
        List<String> tagHandles = new ArrayList<>();
        for (OverlayLogic.FriendItem f : selectedTagFriends) {
            tagHandles.add(f.handle);
        }
        currentFinalComment = OverlayLogic.composeComment(body, tagHandles);

        if (autoCopyIfValid && !"expired".equals(currentAnalysis.status) && !currentFinalComment.isEmpty()) {
            copyTextToClipboard("GewinnBuddy Kommentar", currentFinalComment);
        }
    }

    private void copyTextToClipboard(String label, String text) {
        if (text == null || text.isEmpty()) return;
        ClipboardManager cm = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
        if (cm != null) {
            cm.setPrimaryClip(ClipData.newPlainText(label, text));
        }
    }

    private void showLoadingPanel() {
        ensurePanelAttached();
        panelContainer.setVisibility(View.VISIBLE);
        panelContainer.removeAllViews();

        LinearLayout card = makeCardContainer();
        TextView title = makeText("GewinnBuddy scannt Bildschirm...", 15f, COL_TEXT_PRIMARY, true);
        TextView sub = makeText(
            "Laufzeit, Bedingungen, Steckbrief-Antwort und rotierte @Freunde werden vorbereitet.",
            12.5f,
            COL_TEXT_SECONDARY,
            false
        );
        sub.setPadding(0, dp(6), 0, 0);
        card.addView(title);
        card.addView(sub);
        panelContainer.addView(card);
    }

    private void showOrRefreshPanel() {
        ensurePanelAttached();
        panelContainer.setVisibility(View.VISIBLE);
        rebuildPanelContent();
        refreshBubbleLabel();
    }

    private void minimizePanel() {
        if (panelContainer != null) {
            try {
                windowManager.removeView(panelContainer);
            } catch (Exception ignored) {
                // Ignore if already removed
            }
            panelContainer = null;
        }
        refreshBubbleLabel();
    }

    private void dismissAnalysisCompletely() {
        currentAnalysis = null;
        currentError = null;
        capturedFrames.clear();
        minimizePanel();
    }

    private void ensurePanelAttached() {
        if (panelContainer != null) return;
        panelContainer = new FrameLayout(this);

        int windowType = Build.VERSION.SDK_INT >= Build.VERSION_CODES.O
            ? WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
            : WindowManager.LayoutParams.TYPE_PHONE;

        int maxWidth = Math.min(screenWidth - dp(20), dp(420));
        panelParams = new WindowManager.LayoutParams(
            maxWidth,
            WindowManager.LayoutParams.WRAP_CONTENT,
            windowType,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            PixelFormat.TRANSLUCENT
        );
        panelParams.gravity = Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL;
        panelParams.y = dp(18);
        windowManager.addView(panelContainer, panelParams);
    }

    private void rebuildPanelContent() {
        if (panelContainer == null) return;
        panelContainer.removeAllViews();

        LinearLayout card = makeCardContainer();
        OverlayLogic.HourlyStats stats = OverlayLogic.computeHourlyStats(
            OverlaySyncStore.loadHistory(this),
            OverlaySyncStore.getMaxPerHour(this),
            System.currentTimeMillis()
        );

        // Top Header Bar
        LinearLayout header = new LinearLayout(this);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);

        TextView statusBadge = buildStatusBadge();
        header.addView(statusBadge);

        TextView limitChip = makeChip(
            stats.countLastHour + "/" + stats.maxPerHour + " Std.",
            stats.isLimitReached ? COL_DANGER_BG : COL_BG_SUBTLE,
            stats.isLimitReached ? COL_DANGER : COL_TEXT_SECONDARY
        );
        LinearLayout.LayoutParams limLp = new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        );
        limLp.leftMargin = dp(6);
        limitChip.setLayoutParams(limLp);
        header.addView(limitChip);

        View spacer = new View(this);
        spacer.setLayoutParams(new LinearLayout.LayoutParams(0, 1, 1f));
        header.addView(spacer);

        if (capturedFrames.size() < 3 && currentError == null) {
            TextView addShotBtn = makeSmallButton("+ Bild", COL_BG_SUBTLE, COL_TEXT_PRIMARY);
            addShotBtn.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    scanCurrentScreen(true);
                }
            });
            header.addView(addShotBtn);
        }

        TextView minBtn = makeSmallButton("—", COL_BG_SUBTLE, COL_TEXT_SECONDARY);
        LinearLayout.LayoutParams minLp = new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        );
        minLp.leftMargin = dp(6);
        minBtn.setLayoutParams(minLp);
        minBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                minimizePanel();
            }
        });
        header.addView(minBtn);

        TextView closeBtn = makeSmallButton("✕", COL_BG_SUBTLE, COL_TEXT_SECONDARY);
        LinearLayout.LayoutParams closeLp = new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        );
        closeLp.leftMargin = dp(6);
        closeBtn.setLayoutParams(closeLp);
        closeBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                dismissAnalysisCompletely();
            }
        });
        header.addView(closeBtn);

        card.addView(header);

        // Scrollable body capped cleanly
        ScrollView scroll = new ScrollView(this);
        LinearLayout.LayoutParams scrollLp = new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        );
        scrollLp.topMargin = dp(10);
        scroll.setLayoutParams(scrollLp);

        LinearLayout body = new LinearLayout(this);
        body.setOrientation(LinearLayout.VERTICAL);

        if (currentError != null) {
            body.addView(makeBanner(currentError, COL_DANGER_BG, COL_DANGER));
            LinearLayout retryRow = new LinearLayout(this);
            retryRow.setOrientation(LinearLayout.HORIZONTAL);
            LinearLayout.LayoutParams rrLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            );
            rrLp.topMargin = dp(10);
            retryRow.setLayoutParams(rrLp);

            TextView retryBtn = makeActionButton("Erneut scannen", COL_ACCENT, Color.WHITE);
            retryBtn.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    scanCurrentScreen(false);
                }
            });
            retryRow.addView(retryBtn);

            TextView openAppBtn = makeActionButton("↗ In App", COL_BG_SUBTLE, COL_TEXT_PRIMARY);
            LinearLayout.LayoutParams oaLp = new LinearLayout.LayoutParams(
                0,
                ViewGroup.LayoutParams.WRAP_CONTENT,
                0.7f
            );
            oaLp.leftMargin = dp(8);
            openAppBtn.setLayoutParams(oaLp);
            openAppBtn.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    openCapturedInMainApp();
                }
            });
            retryRow.addView(openAppBtn);

            body.addView(retryRow);
            scroll.addView(body);
            card.addView(scroll);
            panelContainer.addView(card);
            return;
        }

        if (currentAnalysis == null) {
            panelContainer.addView(card);
            return;
        }

        if (!currentAnalysis.isGiveaway) {
            String reason = (currentAnalysis.notGiveawayReason == null || currentAnalysis.notGiveawayReason.isEmpty())
                ? "Auf dem Bildschirm wurde kein Instagram-Gewinnspiel erkannt."
                : currentAnalysis.notGiveawayReason;
            body.addView(makeBanner(reason, COL_BG_SUBTLE, COL_TEXT_SECONDARY));
            scroll.addView(body);
            card.addView(scroll);
            panelContainer.addView(card);
            return;
        }

        // Prize + Organizer
        TextView prizeTv = makeText(currentAnalysis.prize, 14.5f, COL_TEXT_PRIMARY, true);
        body.addView(prizeTv);

        String orgInfo = (currentAnalysis.organizerHandle != null && !currentAnalysis.organizerHandle.isEmpty()
            ? currentAnalysis.organizerHandle
            : "Unbekannter Account") +
            " · " +
            currentAnalysis.statusSummary;
        TextView orgTv = makeText(orgInfo, 12f, COL_TEXT_SECONDARY, false);
        orgTv.setPadding(0, dp(2), 0, dp(8));
        body.addView(orgTv);

        // Duplicate Check Banner
        OverlayLogic.HistoryItem dup = OverlayLogic.findDuplicate(
            OverlaySyncStore.loadHistory(this),
            currentAnalysis.organizerHandle,
            currentAnalysis.prize,
            System.currentTimeMillis()
        );
        if (dup != null) {
            TextView dupBanner = makeBanner(
                "⚠ Hinweis: Bei diesem Gewinnspiel hast du bereits teilgenommen.",
                COL_WARNING_BG,
                COL_WARNING
            );
            LinearLayout.LayoutParams bLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            );
            bLp.bottomMargin = dp(8);
            dupBanner.setLayoutParams(bLp);
            body.addView(dupBanner);
        }

        if ("expired".equals(currentAnalysis.status)) {
            body.addView(
                makeBanner(
                    "Teilnahmeschluss abgelaufen — Quote bleibt geschützt. Wenn unten mehr Text steht, tippe oben auf „+ Bild“.",
                    COL_DANGER_BG,
                    COL_DANGER
                )
            );
            scroll.addView(body);
            card.addView(scroll);
            panelContainer.addView(card);
            return;
        }

        // Tasks checklist
        if (!currentAnalysis.tasks.isEmpty()) {
            final boolean a11yConnected = InstagramActionAccessibilityService.isConnected();
            final boolean autoSubmit = OverlaySyncStore.getAutoSubmitActions(this);

            if (!a11yConnected) {
                TextView a11yBanner = makeBanner(
                    "⚡ 1-Tap-Ausführung aktivieren (Bedienungshilfe)",
                    COL_WARNING_BG,
                    COL_WARNING
                );
                LinearLayout.LayoutParams abLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                );
                abLp.bottomMargin = dp(8);
                a11yBanner.setLayoutParams(abLp);
                a11yBanner.setOnClickListener(new View.OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        openAccessibilitySettings();
                    }
                });
                body.addView(a11yBanner);
            }

            for (final OverlayLogic.TaskItem task : currentAnalysis.tasks) {
                LinearLayout row = new LinearLayout(this);
                row.setOrientation(LinearLayout.HORIZONTAL);
                row.setGravity(Gravity.CENTER_VERTICAL);
                row.setPadding(dp(4), dp(4), dp(8), dp(4));
                row.setBackground(makeRoundedBg(COL_BG_SUBTLE, COL_BORDER, dp(1), dp(10)));
                LinearLayout.LayoutParams rowLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                );
                rowLp.bottomMargin = dp(5);
                row.setLayoutParams(rowLp);

                TextView checkTv = makeText(
                    task.completed ? "☑" : "☐",
                    16f,
                    task.completed ? COL_SUCCESS : COL_TEXT_PRIMARY,
                    true
                );
                checkTv.setPadding(dp(8), dp(6), dp(8), dp(6));
                checkTv.setOnClickListener(new View.OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        task.completed = !task.completed;
                        rebuildPanelContent();
                    }
                });
                row.addView(checkTv);

                LinearLayout labelCol = new LinearLayout(this);
                labelCol.setOrientation(LinearLayout.VERTICAL);
                labelCol.setPadding(dp(2), dp(4), dp(6), dp(4));
                labelCol.setLayoutParams(
                    new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                );

                String labelText = task.label + (task.optional ? " (Extralos)" : "");
                TextView taskTv = makeText(
                    labelText,
                    12.5f,
                    task.completed ? COL_TEXT_SECONDARY : COL_TEXT_PRIMARY,
                    !task.completed
                );
                labelCol.addView(taskTv);

                String subTarget = "";
                if ("follow".equals(task.type)) {
                    List<String> targets = InstagramNodeMatcher.extractTargetHandlesForFollow(
                        task,
                        currentAnalysis
                    );
                    if (!targets.isEmpty()) {
                        subTarget = TextUtils.join(", ", targets);
                    }
                } else if ("dm_share".equals(task.type) && !selectedDmFriends.isEmpty()) {
                    List<String> dmList = new ArrayList<>();
                    for (OverlayLogic.FriendItem f : selectedDmFriends) {
                        dmList.add(f.handle);
                    }
                    subTarget = TextUtils.join(", ", dmList);
                }
                if (!subTarget.isEmpty()) {
                    TextView subTv = makeText(subTarget, 11f, COL_TEXT_SECONDARY, false);
                    subTv.setPadding(0, dp(1), 0, 0);
                    labelCol.addView(subTv);
                }

                final String actionLabel = getActionButtonLabel(task.type, autoSubmit);
                View.OnClickListener rowActionClick = new View.OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        triggerTaskExecution(task);
                    }
                };
                labelCol.setOnClickListener(rowActionClick);
                row.addView(labelCol);

                if (actionLabel != null) {
                    int btnBg = (!task.completed && a11yConnected) ? COL_ACCENT : COL_BG_INPUT;
                    int btnFg = (!task.completed && a11yConnected) ? Color.WHITE : COL_TEXT_PRIMARY;
                    TextView actionBtn = makeSmallButton(actionLabel, btnBg, btnFg);
                    actionBtn.setOnClickListener(rowActionClick);
                    row.addView(actionBtn);
                } else if (
                    "story".equals(task.type) &&
                    currentAnalysis.organizerHandle != null &&
                    !currentAnalysis.organizerHandle.isEmpty()
                ) {
                    TextView copyOrg = makeSmallButton(currentAnalysis.organizerHandle, COL_BG_INPUT, COL_TEXT_PRIMARY);
                    copyOrg.setOnClickListener(new View.OnClickListener() {
                        @Override
                        public void onClick(View v) {
                            copyTextToClipboard("Accountname", currentAnalysis.organizerHandle);
                            Toast.makeText(
                                OverlayAssistService.this,
                                currentAnalysis.organizerHandle + " kopiert",
                                Toast.LENGTH_SHORT
                            ).show();
                        }
                    });
                    row.addView(copyOrg);
                }

                body.addView(row);
            }
        }

        // Detected Question hint
        if (currentAnalysis.detectedQuestion != null && !currentAnalysis.detectedQuestion.isEmpty()) {
            TextView qTv = makeText(
                "Frage: „" + currentAnalysis.detectedQuestion + "“",
                12f,
                COL_ACCENT,
                true
            );
            qTv.setPadding(0, dp(4), 0, dp(4));
            body.addView(qTv);
        }

        // Comment preview box
        TextView commentBox = new TextView(this);
        commentBox.setText(currentFinalComment);
        commentBox.setTextColor(COL_TEXT_PRIMARY);
        commentBox.setTextSize(13f);
        commentBox.setPadding(dp(10), dp(9), dp(10), dp(9));
        commentBox.setBackground(makeRoundedBg(COL_BG_INPUT, COL_BORDER, dp(1), dp(10)));
        LinearLayout.LayoutParams cbLp = new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        );
        cbLp.topMargin = dp(4);
        commentBox.setLayoutParams(cbLp);
        body.addView(commentBox);

        TextView copiedHint = makeText(
            "✓ Kommentar automatisch kopiert — direkt in Instagram einfügen!",
            11.5f,
            COL_SUCCESS,
            true
        );
        copiedHint.setPadding(0, dp(4), 0, dp(6));
        body.addView(copiedHint);

        // Missing friends warning if tag pool too small
        if (currentAnalysis.tagCount > selectedTagFriends.size()) {
            int missing = currentAnalysis.tagCount - selectedTagFriends.size();
            TextView warn = makeBanner(
                "Es fehlen noch " + missing + " @Freund(e) in deiner Freundesliste — tippe auf „↗ In App“.",
                COL_WARNING_BG,
                COL_WARNING
            );
            LinearLayout.LayoutParams wLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            );
            wLp.bottomMargin = dp(6);
            warn.setLayoutParams(wLp);
            body.addView(warn);
        }

        // Variant + Rotate + Copy controls
        LinearLayout ctrlRow = new LinearLayout(this);
        ctrlRow.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams crLp = new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        );
        crLp.bottomMargin = dp(8);
        ctrlRow.setLayoutParams(crLp);

        if (currentAnalysis.commentBodies.size() > 1) {
            int count = currentAnalysis.commentBodies.size();
            TextView varBtn = makeSmallButton(
                "Variante " + (variantIdx + 1) + "/" + count + " ▸",
                COL_BG_SUBTLE,
                COL_TEXT_PRIMARY
            );
            varBtn.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    variantIdx = (variantIdx + 1) % currentAnalysis.commentBodies.size();
                    recomputeSelectionsAndAutoCopy(true);
                    rebuildPanelContent();
                }
            });
            ctrlRow.addView(varBtn);
        }

        if (currentAnalysis.tagCount > 0) {
            TextView rotBtn = makeSmallButton("🔄 Freunde", COL_BG_SUBTLE, COL_TEXT_PRIMARY);
            LinearLayout.LayoutParams rLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            );
            rLp.leftMargin = dp(6);
            rotBtn.setLayoutParams(rLp);
            rotBtn.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    tagOffset += 1;
                    recomputeSelectionsAndAutoCopy(true);
                    rebuildPanelContent();
                }
            });
            ctrlRow.addView(rotBtn);
        }

        TextView copyBtn = makeSmallButton("📋 Kopieren", COL_BG_SUBTLE, COL_TEXT_PRIMARY);
        LinearLayout.LayoutParams cLp = new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        );
        cLp.leftMargin = dp(6);
        copyBtn.setLayoutParams(cLp);
        copyBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                copyTextToClipboard("GewinnBuddy Kommentar", currentFinalComment);
                Toast.makeText(OverlayAssistService.this, "Kommentar kopiert!", Toast.LENGTH_SHORT).show();
            }
        });
        ctrlRow.addView(copyBtn);
        body.addView(ctrlRow);

        // Footer CTA: Save (+1) & Open in App
        LinearLayout footer = new LinearLayout(this);
        footer.setOrientation(LinearLayout.HORIZONTAL);

        String saveText = stats.isLimitReached
            ? ("Limit voll (" + stats.nextSlotMinutes + " Min.)")
            : ("✅ Teilgenommen (+1)");
        TextView saveBtn = makeActionButton(
            saveText,
            stats.isLimitReached ? COL_BG_SUBTLE : COL_ACCENT,
            stats.isLimitReached ? COL_TEXT_SECONDARY : Color.WHITE
        );
        if (!stats.isLimitReached) {
            saveBtn.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    OverlaySyncStore.recordParticipationFromOverlay(
                        OverlayAssistService.this,
                        currentAnalysis,
                        currentFinalComment,
                        selectedTagFriends,
                        selectedDmFriends
                    );
                    Toast.makeText(
                        OverlayAssistService.this,
                        "Teilnahme gespeichert & Stundenlimit aktualisiert!",
                        Toast.LENGTH_SHORT
                    ).show();
                    dismissAnalysisCompletely();
                }
            });
        }
        footer.addView(saveBtn);

        TextView appBtn = makeActionButton("↗ In App", COL_BG_SUBTLE, COL_TEXT_PRIMARY);
        LinearLayout.LayoutParams appLp = new LinearLayout.LayoutParams(
            0,
            ViewGroup.LayoutParams.WRAP_CONTENT,
            0.55f
        );
        appLp.leftMargin = dp(8);
        appBtn.setLayoutParams(appLp);
        appBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                openCapturedInMainApp();
            }
        });
        footer.addView(appBtn);

        body.addView(footer);
        scroll.addView(body);
        card.addView(scroll);

        // Cap scroll view max height safely so panel fits comfortably on all phone screens
        int maxScrollPx = Math.round(screenHeight * 0.56f);
        scroll.measure(
            View.MeasureSpec.makeMeasureSpec(Math.min(screenWidth - dp(48), dp(390)), View.MeasureSpec.AT_MOST),
            View.MeasureSpec.makeMeasureSpec(maxScrollPx, View.MeasureSpec.AT_MOST)
        );
        if (scroll.getMeasuredHeight() >= maxScrollPx) {
            scroll.getLayoutParams().height = maxScrollPx;
        }

        panelContainer.addView(card);
    }

    private void openCapturedInMainApp() {
        OverlaySyncStore.savePendingOpenInApp(this, capturedFrames, currentAnalysis);
        dismissAnalysisCompletely();
        Intent launch = new Intent(this, MainActivity.class);
        launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        startActivity(launch);
    }

    private String getActionButtonLabel(String taskType, boolean autoSubmit) {
        if ("like".equals(taskType)) return "♥ Liken";
        if ("save".equals(taskType)) return "🔖 Speichern";
        if ("follow".equals(taskType)) return "➕ Folgen";
        if ("comment".equals(taskType)) return autoSubmit ? "💬 Posten" : "💬 Einfügen";
        if ("story".equals(taskType)) return "📖 Story";
        if ("dm_share".equals(taskType)) return "✈ Senden";
        return null;
    }

    private String getShortProgressLabel(String taskType) {
        if ("like".equals(taskType)) return "♥ Like...";
        if ("save".equals(taskType)) return "🔖 Speichern...";
        if ("follow".equals(taskType)) return "➕ Folgen...";
        if ("comment".equals(taskType)) return "💬 Kommentar...";
        if ("story".equals(taskType)) return "📖 Story...";
        if ("dm_share".equals(taskType)) return "✈ DM...";
        return "⚡ Führe aus...";
    }

    private void openAccessibilitySettings() {
        Toast.makeText(
            this,
            "Aktiviere „GewinnBuddy 1-Tap-Assistent“ unter Bedienungshilfen.",
            Toast.LENGTH_LONG
        ).show();
        Intent accIntent = new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS);
        accIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        try {
            startActivity(accIntent);
        } catch (Exception ignored) {
            Intent detailsIntent = new Intent(
                Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                Uri.parse("package:" + getPackageName())
            );
            detailsIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            startActivity(detailsIntent);
        }
    }

    private void openInstagramProfileDirect(String handle) {
        String bare = handle == null ? "" : handle.trim().replaceFirst("^@+", "");
        if (bare.isEmpty()) return;
        Intent viewIntent = new Intent(
            Intent.ACTION_VIEW,
            Uri.parse("https://www.instagram.com/" + Uri.encode(bare) + "/")
        );
        viewIntent.setPackage("com.instagram.android");
        viewIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        try {
            startActivity(viewIntent);
        } catch (ActivityNotFoundException ignored) {
            Intent browserIntent = new Intent(
                Intent.ACTION_VIEW,
                Uri.parse("https://www.instagram.com/" + Uri.encode(bare) + "/")
            );
            browserIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            startActivity(browserIntent);
        }
    }

    private void triggerTaskExecution(final OverlayLogic.TaskItem task) {
        if (task == null || isExecutingTask || isScanning) return;

        if ("extra".equals(task.type)) {
            task.completed = !task.completed;
            rebuildPanelContent();
            return;
        }

        final List<String> followTargets = "follow".equals(task.type)
            ? InstagramNodeMatcher.extractTargetHandlesForFollow(task, currentAnalysis)
            : Collections.<String>emptyList();

        if (!InstagramActionAccessibilityService.isConnected()) {
            if ("follow".equals(task.type) && !followTargets.isEmpty()) {
                minimizePanel();
                openInstagramProfileDirect(followTargets.get(0));
                Toast.makeText(
                    this,
                    "Profil " + followTargets.get(0) + " geöffnet (für 1-Tap Bedienungshilfe aktivieren).",
                    Toast.LENGTH_SHORT
                ).show();
                return;
            }
            if ("comment".equals(task.type) && !currentFinalComment.isEmpty()) {
                copyTextToClipboard("GewinnBuddy Kommentar", currentFinalComment);
                Toast.makeText(
                    this,
                    "Kommentar kopiert — Bedienungshilfe aktivieren für automatisches Einfügen!",
                    Toast.LENGTH_SHORT
                ).show();
                return;
            }
            openAccessibilitySettings();
            return;
        }

        final List<String> dmHandles = new ArrayList<>();
        if (selectedDmFriends != null) {
            for (OverlayLogic.FriendItem f : selectedDmFriends) {
                if (f != null && f.handle != null && !f.handle.isEmpty()) {
                    dmHandles.add(f.handle);
                }
            }
        }

        final String orgHandle = currentAnalysis != null ? currentAnalysis.organizerHandle : "";
        final boolean autoSubmit = OverlaySyncStore.getAutoSubmitActions(this);
        final InstagramActionAccessibilityService.TaskExecutionRequest request =
            new InstagramActionAccessibilityService.TaskExecutionRequest(
                task.type,
                followTargets,
                currentFinalComment,
                dmHandles,
                orgHandle,
                autoSubmit
            );

        minimizePanel();
        isExecutingTask = true;
        executingLabel = getShortProgressLabel(task.type);
        setBubbleTouchable(false);
        refreshBubbleLabel();

        mainHandler.postDelayed(new Runnable() {
            @Override
            public void run() {
                InstagramActionAccessibilityService.executeTask(
                    request,
                    new InstagramActionAccessibilityService.TaskExecutionCallback() {
                        @Override
                        public void onProgress(String shortLabel) {
                            executingLabel = shortLabel != null ? shortLabel : "";
                            refreshBubbleLabel();
                        }

                        @Override
                        public void onComplete(
                            boolean success,
                            boolean markCompleted,
                            boolean reopenPanel,
                            String message
                        ) {
                            isExecutingTask = false;
                            executingLabel = "";
                            setBubbleTouchable(true);
                            if (markCompleted) {
                                task.completed = true;
                            }
                            if (message != null && !message.isEmpty()) {
                                Toast.makeText(
                                    OverlayAssistService.this,
                                    message,
                                    Toast.LENGTH_SHORT
                                ).show();
                            }
                            if (reopenPanel && currentAnalysis != null) {
                                showOrRefreshPanel();
                            } else {
                                refreshBubbleLabel();
                            }
                        }
                    }
                );
            }
        }, 180L);
    }

    private TextView buildStatusBadge() {
        if (currentError != null) {
            return makeChip("Hinweis", COL_DANGER_BG, COL_DANGER);
        }
        if (currentAnalysis == null) {
            return makeChip("Scanne...", COL_BG_SUBTLE, COL_TEXT_SECONDARY);
        }
        if (!currentAnalysis.isGiveaway) {
            return makeChip("Kein Gewinnspiel", COL_BG_SUBTLE, COL_TEXT_SECONDARY);
        }
        if ("active".equals(currentAnalysis.status)) {
            return makeChip("Aktiv", COL_SUCCESS_BG, COL_SUCCESS);
        }
        if ("ending_soon".equals(currentAnalysis.status)) {
            return makeChip("Endet bald", COL_WARNING_BG, COL_WARNING);
        }
        if ("expired".equals(currentAnalysis.status)) {
            return makeChip("Abgelaufen", COL_DANGER_BG, COL_DANGER);
        }
        return makeChip("Laufzeit prüfen", COL_BG_SUBTLE, COL_TEXT_SECONDARY);
    }

    private LinearLayout makeCardContainer() {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setPadding(dp(14), dp(14), dp(14), dp(14));
        card.setBackground(makeRoundedBg(COL_BG_CARD, COL_BORDER, dp(1), dp(18)));
        card.setElevation(dp(12));
        return card;
    }

    private TextView makeText(String text, float sp, int color, boolean bold) {
        TextView tv = new TextView(this);
        tv.setText(text);
        tv.setTextSize(sp);
        tv.setTextColor(color);
        if (bold) tv.setTypeface(Typeface.DEFAULT_BOLD);
        return tv;
    }

    private TextView makeChip(String text, int bgColor, int fgColor) {
        TextView tv = makeText(text, 11.5f, fgColor, true);
        tv.setPadding(dp(9), dp(4), dp(9), dp(4));
        tv.setBackground(makeRoundedBg(bgColor, Color.TRANSPARENT, 0, dp(99)));
        return tv;
    }

    private TextView makeSmallButton(String text, int bgColor, int fgColor) {
        TextView tv = makeText(text, 12f, fgColor, true);
        tv.setPadding(dp(10), dp(6), dp(10), dp(6));
        tv.setBackground(makeRoundedBg(bgColor, COL_BORDER, dp(1), dp(10)));
        tv.setSingleLine(true);
        tv.setEllipsize(TextUtils.TruncateAt.END);
        return tv;
    }

    private TextView makeActionButton(String text, int bgColor, int fgColor) {
        TextView tv = makeText(text, 13f, fgColor, true);
        tv.setGravity(Gravity.CENTER);
        tv.setPadding(dp(12), dp(11), dp(12), dp(11));
        tv.setBackground(makeRoundedBg(bgColor, Color.TRANSPARENT, 0, dp(12)));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
            0,
            ViewGroup.LayoutParams.WRAP_CONTENT,
            1f
        );
        tv.setLayoutParams(lp);
        return tv;
    }

    private TextView makeBanner(String text, int bgColor, int fgColor) {
        TextView tv = makeText(text, 12.2f, fgColor, true);
        tv.setPadding(dp(10), dp(8), dp(10), dp(8));
        tv.setBackground(makeRoundedBg(bgColor, Color.TRANSPARENT, 0, dp(10)));
        return tv;
    }

    private GradientDrawable makeRoundedBg(int fillColor, int strokeColor, int strokePx, int radiusPx) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(fillColor);
        d.setCornerRadius(radiusPx);
        if (strokePx > 0 && strokeColor != Color.TRANSPARENT) {
            d.setStroke(strokePx, strokeColor);
        }
        return d;
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }

    private void stopServiceAndCleanup() {
        cleanupInternal();
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            stopForeground(STOP_FOREGROUND_REMOVE);
        } else {
            @SuppressWarnings("deprecation")
            boolean unused = true;
            stopForeground(unused);
        }
        stopSelf();
    }

    private void cleanupInternal() {
        RUNNING.set(false);
        isScanning = false;
        isExecutingTask = false;
        executingLabel = "";

        if (bubbleContainer != null && windowManager != null) {
            try {
                windowManager.removeView(bubbleContainer);
            } catch (Exception ignored) {
                // Ignore already removed
            }
            bubbleContainer = null;
        }
        if (panelContainer != null && windowManager != null) {
            try {
                windowManager.removeView(panelContainer);
            } catch (Exception ignored) {
                // Ignore already removed
            }
            panelContainer = null;
        }

        if (virtualDisplay != null) {
            try {
                virtualDisplay.release();
            } catch (Exception ignored) {
                // Ignore
            }
            virtualDisplay = null;
        }

        if (imageReader != null) {
            try {
                imageReader.close();
            } catch (Exception ignored) {
                // Ignore
            }
            imageReader = null;
        }

        if (mediaProjection != null) {
            try {
                mediaProjection.unregisterCallback(projectionCallback);
                mediaProjection.stop();
            } catch (Exception ignored) {
                // Ignore
            }
            mediaProjection = null;
        }

        if (captureThread != null) {
            captureThread.quitSafely();
            captureThread = null;
            captureHandler = null;
        }

        if (networkExecutor != null) {
            networkExecutor.shutdownNow();
            networkExecutor = null;
        }
    }

    @SuppressWarnings({"deprecation", "unchecked"})
    private static <T> T getParcelableExtraCompat(Intent intent, String name, Class<T> clazz) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            return intent.getParcelableExtra(name, clazz);
        }
        return (T) intent.getParcelableExtra(name);
    }
}
