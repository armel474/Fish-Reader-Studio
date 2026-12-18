package app.fishreadv2;

import android.animation.ValueAnimator;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.provider.Settings;
import android.text.TextUtils;
import android.util.DisplayMetrics;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public class FishOverlayService extends Service implements FishAccessibilityService.ScreenChangeListener {
    public static final String ACTION_START_OVERLAY = "ACTION_START_OVERLAY";
    public static final String ACTION_STOP_OVERLAY = "ACTION_STOP_OVERLAY";
    public static final String ACTION_SPEAK_TEXT = "ACTION_SPEAK_TEXT";
    public static final String EXTRA_TEXT = "extra_text";

    private static final String CHANNEL_ID = "fish_reader_overlay_channel";
    private static final int NOTIFICATION_ID = 4102;

    private static final int UI_STATE_IDLE_CIRCLE = 0;
    private static final int UI_STATE_SCAN_SELECT = 1;
    private static final int UI_STATE_VERTICAL_PILL = 2;
    private static final int UI_STATE_CONFIG_PANEL = 3;

    // Couleurs : surligneur jaune translucide (le texte reste lisible dessous, clair ou sombre).
    private static final int COLOR_SENTENCE_FILL = 0x52FFD84D;
    private static final int COLOR_PARAGRAPH_FILL = 0x26FFD84D;
    private static final int COLOR_ACCENT = 0xFF2F8F6B;
    private static final int COLOR_FRAME = 0xCC2F8F6B;
    private static final int COLOR_FRAME_FILL = 0x0F2F8F6B;
    private static final int COLOR_FRAME_PRESSED = 0x402F8F6B;

    private WindowManager windowManager;
    private FishVoiceEngine voiceEngine;
    private FrameLayout rootContainer;
    private WindowManager.LayoutParams floatingParams;

    private View idleCircleView;
    private View verticalPillView;
    private View configPanelView;

    private GradientDrawable verticalCircleHaloDrawable;
    private TextView verticalCircleSymbolView;
    private TextView statusHeaderTextView;
    private TextView playPauseConfigBtn;
    private TextView wpmLabelView;

    private final List<TextView> voiceButtons = new ArrayList<>();
    private final List<TextView> speedButtons = new ArrayList<>();

    private ScreenCanvasOverlayView screenCanvasView;
    private WindowManager.LayoutParams screenCanvasParams;
    private WindowManager canvasWindowManager;
    private boolean screenCanvasAttached = false;

    private int currentUiState = UI_STATE_IDLE_CIRCLE;
    private List<FishAccessibilityService.ScreenBlock> currentBlocks = new ArrayList<>();
    private int activeParagraphIndex = -1;
    private float scanBeamProgress = -1.0f;
    private boolean scanInProgress = false;
    private boolean replayInProgress = false;
    private int pillY = -1;

    // Surbrillance calculée en arrière-plan (positions réelles, actualisées au défilement).
    private List<RectF> highlightRects = new ArrayList<>();
    private boolean highlightIsSentence = false;
    private int highlightGeneration = 0;
    private boolean highlightRefreshPending = false;

    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private ValueAnimator scanAnimator;
    private ValueAnimator pulseAnimator;
    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private final Runnable rescanRunnable = new Runnable() {
        @Override
        public void run() {
            rescanSelectionBlocks();
        }
    };
    private final Runnable highlightRunnable = new Runnable() {
        @Override
        public void run() {
            highlightRefreshPending = false;
            refreshHighlightNow();
        }
    };

    @Override
    public void onCreate() {
        super.onCreate();
        this.windowManager = (WindowManager) getSystemService(Context.WINDOW_SERVICE);
        this.voiceEngine = new FishVoiceEngine(this);
        this.voiceEngine.setListener(new FishVoiceEngine.PlaybackListener() {
            @Override
            public void onStateChanged(boolean isPlaying, boolean isLoading, int currentSentenceIndex, int totalSentences, String currentSentence, String activeVoiceLabel, float speedMultiplier, int activeParagraphIndex) {
                updateUiFromEngine(isPlaying, currentSentenceIndex, totalSentences, speedMultiplier, activeParagraphIndex);
            }
        });
        FishAccessibilityService.setScreenChangeListener(this);
        startForegroundSafe();
        ensureOverlayAttached();
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent != null) {
            String action = intent.getAction();
            if (ACTION_STOP_OVERLAY.equals(action)) {
                stopSelf();
                return START_NOT_STICKY;
            }
            ensureOverlayAttached();
            if (ACTION_SPEAK_TEXT.equals(action)) {
                String text = intent.getStringExtra(EXTRA_TEXT);
                if (!TextUtils.isEmpty(text)) {
                    speakFreeText(text);
                }
            }
        } else {
            ensureOverlayAttached();
        }
        return START_STICKY;
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    private void startForegroundSafe() {
        try {
            Notification.Builder builder;
            if (Build.VERSION.SDK_INT >= 26) {
                NotificationManager nm = (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
                if (nm != null) {
                    NotificationChannel channel = new NotificationChannel(
                            CHANNEL_ID, "Fish Reader — Bulle de lecture", NotificationManager.IMPORTANCE_LOW);
                    channel.setDescription("Garde la bulle de lecture active par-dessus vos applis");
                    nm.createNotificationChannel(channel);
                }
                builder = new Notification.Builder(this, CHANNEL_ID);
            } else {
                builder = new Notification.Builder(this);
            }
            Intent openApp = new Intent(this, MainActivity.class);
            openApp.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP);
            PendingIntent pi = PendingIntent.getActivity(this, 0, openApp, PendingIntent.FLAG_IMMUTABLE);
            builder.setContentTitle("Fish Reader actif")
                    .setContentText("Touchez la bulle pour choisir le paragraphe à lire")
                    .setSmallIcon(R.drawable.ic_launcher)
                    .setContentIntent(pi)
                    .setOngoing(true);
            startForeground(NOTIFICATION_ID, builder.build());
        } catch (Throwable ignored) {
        }
    }

    private boolean canDrawOverlays() {
        return Build.VERSION.SDK_INT < 23 || Settings.canDrawOverlays(this);
    }

    private int overlayWindowType() {
        return Build.VERSION.SDK_INT >= 26
                ? WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
                : WindowManager.LayoutParams.TYPE_PHONE;
    }

    // ---------------------------------------------------------------------------------------------
    // Bulle flottante (rond / pilule / panneau)
    // ---------------------------------------------------------------------------------------------

    private void ensureOverlayAttached() {
        if (!canDrawOverlays() || this.rootContainer != null) {
            return;
        }
        this.floatingParams = new WindowManager.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
                overlayWindowType(),
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                        | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
                        | WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH,
                PixelFormat.TRANSLUCENT
        );
        this.floatingParams.gravity = Gravity.TOP | Gravity.START;
        DisplayMetrics dm = getResources().getDisplayMetrics();
        this.floatingParams.x = Math.max(0, dm.widthPixels - dp(56));
        this.floatingParams.y = dp(240);

        this.rootContainer = new FrameLayout(this) {
            @Override
            public boolean dispatchTouchEvent(MotionEvent ev) {
                if (ev.getActionMasked() == MotionEvent.ACTION_OUTSIDE) {
                    if (currentUiState == UI_STATE_CONFIG_PANEL) {
                        collapsePanel();
                    }
                    return true;
                }
                return super.dispatchTouchEvent(ev);
            }
        };
        this.idleCircleView = buildIdleCircleView();
        this.verticalPillView = buildVerticalPillView();
        this.configPanelView = buildConfigPanelView();
        this.rootContainer.addView(this.idleCircleView);
        this.rootContainer.addView(this.verticalPillView);
        this.rootContainer.addView(this.configPanelView);

        switchUiState(UI_STATE_IDLE_CIRCLE);
        try {
            this.windowManager.addView(this.rootContainer, this.floatingParams);
            startHaloPulseAnimation();
        } catch (Throwable ignored) {
        }
    }

    private View buildIdleCircleView() {
        FrameLayout circle = new FrameLayout(this);
        int size = dp(48);
        circle.setLayoutParams(new FrameLayout.LayoutParams(size, size));
        GradientDrawable bg = new GradientDrawable();
        bg.setShape(GradientDrawable.OVAL);
        bg.setColor(Color.parseColor("#B3141311"));
        bg.setStroke(dp(2), Color.parseColor("#AA4BA37E"));
        circle.setBackground(bg);
        circle.setElevation(dp(6));

        TextView icon = new TextView(this);
        icon.setText("◉");
        icon.setTextColor(Color.parseColor("#6EE7B7"));
        icon.setTextSize(TypedValue.COMPLEX_UNIT_SP, 20.0f);
        icon.setTypeface(Typeface.DEFAULT_BOLD);
        icon.setGravity(Gravity.CENTER);
        circle.addView(icon, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        circle.setContentDescription("Fish Reader : choisir un paragraphe à lire");

        attachDragAndClickListener(circle, new Runnable() {
            @Override
            public void run() {
                onIdleCircleTapped();
            }
        });
        return circle;
    }

    private View buildVerticalPillView() {
        LinearLayout pill = new LinearLayout(this);
        pill.setOrientation(LinearLayout.VERTICAL);
        pill.setGravity(Gravity.CENTER_HORIZONTAL);
        pill.setPadding(dp(5), dp(6), dp(5), dp(6));
        GradientDrawable pillBg = new GradientDrawable();
        pillBg.setCornerRadius(dp(26));
        pillBg.setColor(Color.parseColor("#E6141311"));
        pillBg.setStroke(dp(1), Color.parseColor("#804BA37E"));
        pill.setBackground(pillBg);
        pill.setElevation(dp(8));

        FrameLayout topCircle = new FrameLayout(this);
        int circleSize = dp(40);
        topCircle.setLayoutParams(new LinearLayout.LayoutParams(circleSize, circleSize));
        this.verticalCircleHaloDrawable = new GradientDrawable();
        this.verticalCircleHaloDrawable.setShape(GradientDrawable.OVAL);
        this.verticalCircleHaloDrawable.setColor(Color.parseColor("#2E4BA37E"));
        this.verticalCircleHaloDrawable.setStroke(dp(2), Color.parseColor("#6EE7B7"));
        topCircle.setBackground(this.verticalCircleHaloDrawable);

        this.verticalCircleSymbolView = new TextView(this);
        this.verticalCircleSymbolView.setText("❚❚");
        this.verticalCircleSymbolView.setTextColor(Color.parseColor("#6EE7B7"));
        this.verticalCircleSymbolView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14.0f);
        this.verticalCircleSymbolView.setTypeface(Typeface.DEFAULT_BOLD);
        this.verticalCircleSymbolView.setGravity(Gravity.CENTER);
        topCircle.addView(this.verticalCircleSymbolView, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        attachDragAndClickListener(topCircle, new Runnable() {
            @Override
            public void run() {
                if (voiceEngine.getTotalSentences() > 0) {
                    voiceEngine.togglePlayPause();
                } else {
                    onIdleCircleTapped();
                }
            }
        });

        View divider = new View(this);
        LinearLayout.LayoutParams divLp = new LinearLayout.LayoutParams(dp(22), dp(1));
        divLp.topMargin = dp(5);
        divLp.bottomMargin = dp(3);
        divider.setLayoutParams(divLp);
        divider.setBackgroundColor(Color.parseColor("#38FFFFFF"));

        TextView dotsBtn = new TextView(this);
        dotsBtn.setText("⋯");
        dotsBtn.setTextColor(Color.parseColor("#F5F2EB"));
        dotsBtn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 20.0f);
        dotsBtn.setTypeface(Typeface.DEFAULT_BOLD);
        dotsBtn.setGravity(Gravity.CENTER);
        dotsBtn.setLayoutParams(new LinearLayout.LayoutParams(dp(40), dp(34)));
        attachDragAndClickListener(dotsBtn, new Runnable() {
            @Override
            public void run() {
                switchUiState(UI_STATE_CONFIG_PANEL);
            }
        });

        pill.addView(topCircle);
        pill.addView(divider);
        pill.addView(dotsBtn);
        return pill;
    }

    private View buildConfigPanelView() {
        LinearLayout panel = new LinearLayout(this);
        panel.setOrientation(LinearLayout.VERTICAL);
        int pad = dp(14);
        panel.setPadding(pad, dp(12), pad, pad);
        panel.setLayoutParams(new FrameLayout.LayoutParams(dp(316), ViewGroup.LayoutParams.WRAP_CONTENT));
        GradientDrawable panelBg = new GradientDrawable();
        panelBg.setColor(Color.parseColor("#F7161513"));
        panelBg.setCornerRadius(dp(20));
        panelBg.setStroke(dp(1), Color.parseColor("#554BA37E"));
        panel.setBackground(panelBg);
        panel.setElevation(dp(12));

        LinearLayout headerRow = new LinearLayout(this);
        headerRow.setOrientation(LinearLayout.HORIZONTAL);
        headerRow.setGravity(Gravity.CENTER_VERTICAL);

        this.statusHeaderTextView = new TextView(this);
        this.statusHeaderTextView.setText("Prêt");
        this.statusHeaderTextView.setTextColor(Color.parseColor("#6EE7B7"));
        this.statusHeaderTextView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14.0f);
        this.statusHeaderTextView.setTypeface(Typeface.DEFAULT_BOLD);
        this.statusHeaderTextView.setLayoutParams(new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1.0f));
        attachDragAndClickListener(this.statusHeaderTextView, null);

        TextView closeBtn = createChip("Réduire", "#29FFFFFF", "#F5F2EB");
        closeBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                collapsePanel();
            }
        });

        TextView stopBtn = createChip("■ Stop", "#3DDF4B4B", "#FECACA");
        LinearLayout.LayoutParams stopLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        stopLp.leftMargin = dp(6);
        stopBtn.setLayoutParams(stopLp);
        stopBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                stopReadingAndResetToCircle();
            }
        });

        headerRow.addView(this.statusHeaderTextView);
        headerRow.addView(closeBtn);
        headerRow.addView(stopBtn);
        panel.addView(headerRow);

        LinearLayout transportRow = newRow(dp(12));
        TextView prevBtn = createFlexButton("⏮ Phrase", "#24FFFFFF", "#F5F2EB");
        prevBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                voiceEngine.previousSentence();
            }
        });
        this.playPauseConfigBtn = createFlexButton("❚❚ Pause", "#1E4D3B", "#FFFFFF");
        LinearLayout.LayoutParams ppLp = (LinearLayout.LayoutParams) this.playPauseConfigBtn.getLayoutParams();
        ppLp.leftMargin = dp(6);
        ppLp.rightMargin = dp(6);
        this.playPauseConfigBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (voiceEngine.getTotalSentences() > 0) {
                    voiceEngine.togglePlayPause();
                } else {
                    switchUiState(UI_STATE_IDLE_CIRCLE);
                    onIdleCircleTapped();
                }
            }
        });
        TextView nextBtn = createFlexButton("Phrase ⏭", "#24FFFFFF", "#F5F2EB");
        nextBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                voiceEngine.nextSentence();
            }
        });
        transportRow.addView(prevBtn);
        transportRow.addView(this.playPauseConfigBtn);
        transportRow.addView(nextBtn);
        panel.addView(transportRow);

        panel.addView(sectionLabel("Voix"));
        LinearLayout voiceRow = newRow(dp(6));
        this.voiceButtons.clear();
        String[] shortNames = new String[]{"Clara", "Thomas", "Nicolas", "Emma"};
        for (int i = 0; i < FishVoiceEngine.VOICES.length; i++) {
            final FishVoiceEngine.VoiceSpec spec = FishVoiceEngine.VOICES[i];
            TextView vBtn = createFlexButton(i < shortNames.length ? shortNames[i] : spec.label, "#22FFFFFF", "#E5E7EB");
            vBtn.setTag(spec.id);
            if (i > 0) {
                ((LinearLayout.LayoutParams) vBtn.getLayoutParams()).leftMargin = dp(5);
            }
            vBtn.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    voiceEngine.setSelectedVoiceById(spec.id);
                }
            });
            this.voiceButtons.add(vBtn);
            voiceRow.addView(vBtn);
        }
        panel.addView(voiceRow);

        this.wpmLabelView = sectionLabel("Vitesse");
        panel.addView(this.wpmLabelView);
        LinearLayout speedRow = newRow(dp(6));
        this.speedButtons.clear();
        float[] speeds = new float[]{0.85f, 1.0f, 1.25f, 1.5f, 1.75f, 2.0f};
        String[] speedLabels = new String[]{"0,85", "1", "1,25", "1,5", "1,75", "2"};
        for (int i = 0; i < speeds.length; i++) {
            final float mult = speeds[i];
            TextView sBtn = createFlexButton(speedLabels[i], "#22FFFFFF", "#E5E7EB");
            sBtn.setPadding(dp(1), dp(10), dp(1), dp(10));
            sBtn.setTag(mult);
            if (i > 0) {
                ((LinearLayout.LayoutParams) sBtn.getLayoutParams()).leftMargin = dp(4);
            }
            sBtn.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    voiceEngine.setSpeedMultiplier(mult);
                }
            });
            this.speedButtons.add(sBtn);
            speedRow.addView(sBtn);
        }
        panel.addView(speedRow);

        LinearLayout actionRow = newRow(dp(14));
        TextView rescanBtn = createFlexButton("Choisir un paragraphe", "#264BA37E", "#A7F3D0");
        rescanBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                voiceEngine.stopAndClear();
                onIdleCircleTapped();
            }
        });
        TextView clipBtn = createFlexButton("Lire le texte copié", "#24FFFFFF", "#F5F2EB");
        ((LinearLayout.LayoutParams) clipBtn.getLayoutParams()).leftMargin = dp(6);
        clipBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                readClipboardViaActivity();
            }
        });
        actionRow.addView(rescanBtn);
        actionRow.addView(clipBtn);
        panel.addView(actionRow);

        refreshVoiceAndSpeedButtons(this.voiceEngine.getSelectedVoice().id, this.voiceEngine.getSpeedMultiplier());
        return panel;
    }

    private LinearLayout newRow(int topMargin) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = topMargin;
        row.setLayoutParams(lp);
        return row;
    }

    private TextView sectionLabel(String text) {
        TextView tv = new TextView(this);
        tv.setText(text);
        tv.setTextColor(Color.parseColor("#D1D5DB"));
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.0f);
        tv.setTypeface(Typeface.DEFAULT_BOLD);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(14);
        tv.setLayoutParams(lp);
        return tv;
    }

    private TextView createChip(String text, String bgHex, String fgHex) {
        TextView tv = new TextView(this);
        tv.setText(text);
        tv.setTextColor(Color.parseColor(fgHex));
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.0f);
        tv.setTypeface(Typeface.DEFAULT_BOLD);
        tv.setGravity(Gravity.CENTER);
        tv.setMinHeight(dp(40));
        tv.setPadding(dp(12), dp(8), dp(12), dp(8));
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(Color.parseColor(bgHex));
        bg.setCornerRadius(dp(14));
        tv.setBackground(bg);
        return tv;
    }

    private TextView createFlexButton(String text, String bgHex, String fgHex) {
        TextView tv = new TextView(this);
        tv.setText(text);
        tv.setTextColor(Color.parseColor(fgHex));
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14.0f);
        tv.setTypeface(Typeface.DEFAULT_BOLD);
        tv.setGravity(Gravity.CENTER);
        tv.setMinHeight(dp(44));
        tv.setMaxLines(2);
        tv.setPadding(dp(6), dp(9), dp(6), dp(9));
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(Color.parseColor(bgHex));
        bg.setCornerRadius(dp(12));
        tv.setBackground(bg);
        tv.setLayoutParams(new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1.0f));
        return tv;
    }

    private void collapsePanel() {
        if (this.voiceEngine.getTotalSentences() > 0) {
            switchUiState(UI_STATE_VERTICAL_PILL);
        } else {
            switchUiState(UI_STATE_IDLE_CIRCLE);
        }
    }

    private void switchUiState(int state) {
        int previous = this.currentUiState;
        this.currentUiState = state;
        if (this.idleCircleView == null || this.verticalPillView == null || this.configPanelView == null) {
            return;
        }
        this.idleCircleView.setVisibility(state == UI_STATE_IDLE_CIRCLE ? View.VISIBLE : View.GONE);
        this.verticalPillView.setVisibility(state == UI_STATE_VERTICAL_PILL ? View.VISIBLE : View.GONE);
        this.configPanelView.setVisibility(state == UI_STATE_CONFIG_PANEL ? View.VISIBLE : View.GONE);
        // Pendant le choix du paragraphe, la bulle se cache : elle ne masque plus le texte.
        this.rootContainer.setVisibility(state == UI_STATE_SCAN_SELECT ? View.INVISIBLE : View.VISIBLE);

        if (this.floatingParams != null) {
            DisplayMetrics dm = getResources().getDisplayMetrics();
            if (state == UI_STATE_IDLE_CIRCLE || state == UI_STATE_VERTICAL_PILL) {
                if (previous == UI_STATE_CONFIG_PANEL && this.pillY >= 0) {
                    this.floatingParams.y = this.pillY;
                }
                this.floatingParams.x = this.floatingParams.x > dm.widthPixels / 3
                        ? Math.max(0, dm.widthPixels - dp(58)) : dp(6);
            } else if (state == UI_STATE_CONFIG_PANEL) {
                this.pillY = this.floatingParams.y;
                this.floatingParams.x = Math.max(dp(8), Math.min(this.floatingParams.x, dm.widthPixels - dp(324)));
                int maxY = dm.heightPixels - dp(440);
                this.floatingParams.y = Math.max(dp(40), Math.min(this.floatingParams.y, maxY));
            }
            try {
                this.windowManager.updateViewLayout(this.rootContainer, this.floatingParams);
            } catch (Throwable ignored) {
            }
        }
    }

    // ---------------------------------------------------------------------------------------------
    // Scan et choix du paragraphe
    // ---------------------------------------------------------------------------------------------

    private void onIdleCircleTapped() {
        if (FishAccessibilityService.getInstance() == null) {
            Toast.makeText(this, "Activez « Fish Reader » dans Paramètres › Accessibilité pour lire l’écran.", Toast.LENGTH_LONG).show();
            Intent openApp = new Intent(this, MainActivity.class);
            openApp.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            startActivity(openApp);
            return;
        }
        this.currentBlocks = new ArrayList<>();
        this.activeParagraphIndex = -1;
        clearHighlight();
        switchUiState(UI_STATE_SCAN_SELECT);
        attachScreenCanvas(true);
        startScanWaveAnimation();
        runScan(true);
    }

    private void runScan(final boolean firstScan) {
        final FishAccessibilityService svc = FishAccessibilityService.getInstance();
        if (svc == null || this.scanInProgress) {
            return;
        }
        this.scanInProgress = true;
        this.worker.execute(new Runnable() {
            @Override
            public void run() {
                List<FishAccessibilityService.ScreenBlock> found;
                try {
                    found = svc.captureStructuredScreenBlocks();
                } catch (Throwable t) {
                    found = new ArrayList<>();
                }
                final List<FishAccessibilityService.ScreenBlock> result = found;
                mainHandler.post(new Runnable() {
                    @Override
                    public void run() {
                        scanInProgress = false;
                        replayInProgress = false;
                        if (currentUiState != UI_STATE_SCAN_SELECT) {
                            return;
                        }
                        if (result.isEmpty() && firstScan) {
                            detachScreenCanvasOverlay();
                            switchUiState(UI_STATE_IDLE_CIRCLE);
                            Toast.makeText(FishOverlayService.this,
                                    "Aucun texte lisible ici. Astuce : sélectionnez le texte puis « Fish Reader » dans le menu.",
                                    Toast.LENGTH_LONG).show();
                            return;
                        }
                        currentBlocks = result;
                        setCanvasTouchable(true);
                        if (screenCanvasView != null) {
                            screenCanvasView.invalidate();
                        }
                    }
                });
            }
        });
    }

    private void rescanSelectionBlocks() {
        if (this.currentUiState == UI_STATE_SCAN_SELECT && !this.replayInProgress) {
            runScan(false);
        }
    }

    /** Appelé par le service d'accessibilité quand l'écran défile ou change. */
    @Override
    public void onScreenScrolledOrChanged() {
        if (this.currentUiState == UI_STATE_SCAN_SELECT) {
            if (!this.replayInProgress) {
                this.mainHandler.removeCallbacks(this.rescanRunnable);
                this.mainHandler.postDelayed(this.rescanRunnable, 300L);
            }
        } else if (this.activeParagraphIndex >= 0 && this.screenCanvasAttached) {
            requestHighlightRefresh(50L);
        }
    }

    private void attachScreenCanvas(boolean touchable) {
        detachScreenCanvasOverlay();
        if (!canDrawOverlays()) {
            return;
        }
        // De préférence, on crée la couche depuis le service d'accessibilité : une fenêtre
        // TYPE_ACCESSIBILITY_OVERLAY est « de confiance » pour Android 12+, donc les gestes passent
        // à travers elle vers l'appli (défilement normal pendant la lecture).
        FishAccessibilityService svc = FishAccessibilityService.getInstance();
        int type;
        Context ctx;
        if (svc != null && Build.VERSION.SDK_INT >= 22) {
            ctx = svc;
            this.canvasWindowManager = (WindowManager) svc.getSystemService(Context.WINDOW_SERVICE);
            type = WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY;
        } else {
            ctx = this;
            this.canvasWindowManager = this.windowManager;
            type = overlayWindowType();
        }
        this.screenCanvasParams = new WindowManager.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT,
                type,
                canvasFlags(touchable),
                PixelFormat.TRANSLUCENT
        );
        this.screenCanvasParams.gravity = Gravity.TOP | Gravity.START;
        if (type != WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY && Build.VERSION.SDK_INT >= 31) {
            // Android 12+ bloque les gestes qui traversent une superposition opaque d'une autre appli.
            this.screenCanvasParams.alpha = 0.8f;
        }
        if (Build.VERSION.SDK_INT >= 28) {
            this.screenCanvasParams.layoutInDisplayCutoutMode =
                    WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES;
        }
        this.screenCanvasView = new ScreenCanvasOverlayView(ctx);
        try {
            this.canvasWindowManager.addView(this.screenCanvasView, this.screenCanvasParams);
            this.screenCanvasAttached = true;
        } catch (Throwable t) {
            this.screenCanvasAttached = false;
            this.screenCanvasView = null;
        }
    }

    private int canvasFlags(boolean touchable) {
        int f = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
                | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS;
        if (!touchable) {
            f |= WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE;
        }
        return f;
    }

    private void setCanvasTouchable(boolean touchable) {
        if (!this.screenCanvasAttached || this.screenCanvasView == null || this.screenCanvasParams == null) {
            return;
        }
        int wanted = canvasFlags(touchable);
        if (this.screenCanvasParams.flags == wanted) {
            return;
        }
        this.screenCanvasParams.flags = wanted;
        try {
            this.canvasWindowManager.updateViewLayout(this.screenCanvasView, this.screenCanvasParams);
        } catch (Throwable ignored) {
        }
    }

    private void detachScreenCanvasOverlay() {
        if (this.scanAnimator != null) {
            try {
                this.scanAnimator.cancel();
            } catch (Throwable ignored) {
            }
            this.scanAnimator = null;
        }
        this.mainHandler.removeCallbacks(this.rescanRunnable);
        this.scanBeamProgress = -1.0f;
        if (this.screenCanvasAttached && this.screenCanvasView != null && this.canvasWindowManager != null) {
            try {
                this.canvasWindowManager.removeView(this.screenCanvasView);
            } catch (Throwable ignored) {
            }
        }
        this.screenCanvasAttached = false;
        this.screenCanvasView = null;
    }

    private void startScanWaveAnimation() {
        if (this.scanAnimator != null) {
            this.scanAnimator.cancel();
        }
        this.scanBeamProgress = 0.0f;
        this.scanAnimator = ValueAnimator.ofFloat(0.0f, 1.0f);
        this.scanAnimator.setDuration(450L);
        this.scanAnimator.addUpdateListener(new ValueAnimator.AnimatorUpdateListener() {
            @Override
            public void onAnimationUpdate(ValueAnimator animation) {
                float v = (Float) animation.getAnimatedValue();
                scanBeamProgress = v >= 1.0f ? -1.0f : v;
                if (screenCanvasView != null) {
                    screenCanvasView.invalidate();
                }
            }
        });
        this.scanAnimator.start();
    }

    private void startReadingFromParagraph(int index) {
        if (this.currentBlocks == null || this.currentBlocks.isEmpty()) {
            return;
        }
        int safeIdx = Math.max(0, Math.min(index, this.currentBlocks.size() - 1));
        this.activeParagraphIndex = safeIdx;
        setCanvasTouchable(false);
        switchUiState(UI_STATE_VERTICAL_PILL);
        this.voiceEngine.speakBlocksFromParagraph(this.currentBlocks, safeIdx);
        requestHighlightRefresh(0L);
    }

    /** Glissement pendant le choix : on retire la couche tactile, on rejoue le geste, puis on rescanne. */
    private void replaySwipeUnderOverlay(float[] xs, float[] ys, int count, long durationMs) {
        FishAccessibilityService svc = FishAccessibilityService.getInstance();
        this.replayInProgress = true;
        this.currentBlocks = new ArrayList<>();
        setCanvasTouchable(false);
        if (this.screenCanvasView != null) {
            this.screenCanvasView.invalidate();
        }
        final float[] fx = xs.clone();
        final float[] fy = ys.clone();
        final int n = count;
        final long d = durationMs;
        final FishAccessibilityService fsvc = svc;
        this.mainHandler.postDelayed(new Runnable() {
            @Override
            public void run() {
                boolean ok = fsvc != null && fsvc.replaySwipe(fx, fy, n, d, new Runnable() {
                    @Override
                    public void run() {
                        // On laisse l'inertie du défilement se terminer avant de rescanner.
                        mainHandler.postDelayed(new Runnable() {
                            @Override
                            public void run() {
                                replayInProgress = false;
                                rescanSelectionBlocks();
                            }
                        }, 450L);
                    }
                });
                if (!ok) {
                    replayInProgress = false;
                    detachScreenCanvasOverlay();
                    switchUiState(UI_STATE_IDLE_CIRCLE);
                    Toast.makeText(FishOverlayService.this,
                            "Faites défiler, puis touchez de nouveau la bulle.", Toast.LENGTH_SHORT).show();
                }
            }
        }, 60L);
    }

    private void stopReadingAndResetToCircle() {
        this.voiceEngine.stopAndClear();
        this.activeParagraphIndex = -1;
        this.currentBlocks = new ArrayList<>();
        clearHighlight();
        detachScreenCanvasOverlay();
        switchUiState(UI_STATE_IDLE_CIRCLE);
    }

    private void speakFreeText(String text) {
        this.currentBlocks = new ArrayList<>();
        this.activeParagraphIndex = -1;
        clearHighlight();
        detachScreenCanvasOverlay();
        switchUiState(UI_STATE_VERTICAL_PILL);
        this.voiceEngine.speakText(text);
    }

    /**
     * Android 10+ interdit la lecture du presse-papiers en arrière-plan.
     * On passe par une activité transparente qui a le focus un instant (fiable sur Samsung).
     */
    private void readClipboardViaActivity() {
        try {
            Intent i = new Intent(this, ReadTextActivity.class);
            i.setAction(ReadTextActivity.ACTION_READ_CLIPBOARD);
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_NO_ANIMATION | Intent.FLAG_ACTIVITY_EXCLUDE_FROM_RECENTS);
            startActivity(i);
        } catch (Throwable t) {
            String fallback = FishAccessibilityService.getLastCopiedOrSelectedText();
            if (!TextUtils.isEmpty(fallback)) {
                speakFreeText(fallback);
            }
        }
    }

    // ---------------------------------------------------------------------------------------------
    // Surbrillance (phrase en cours, positions réelles)
    // ---------------------------------------------------------------------------------------------

    private void clearHighlight() {
        this.highlightGeneration++;
        this.highlightRects = new ArrayList<>();
        this.highlightIsSentence = false;
    }

    private void requestHighlightRefresh(long delayMs) {
        if (this.highlightRefreshPending) {
            return;
        }
        this.highlightRefreshPending = true;
        this.mainHandler.postDelayed(this.highlightRunnable, delayMs);
    }

    private void refreshHighlightNow() {
        final FishAccessibilityService svc = FishAccessibilityService.getInstance();
        final int para = this.activeParagraphIndex;
        if (svc == null || para < 0 || para >= this.currentBlocks.size()) {
            return;
        }
        final FishAccessibilityService.ScreenBlock block = this.currentBlocks.get(para);
        final int local = this.voiceEngine.getCurrentSentenceLocalIndex();
        final int gen = ++this.highlightGeneration;
        this.worker.execute(new Runnable() {
            @Override
            public void run() {
                List<RectF> rects = null;
                boolean sentence = false;
                try {
                    if (local >= 0 && local < block.sentenceRanges.size()) {
                        int[] r = block.sentenceRanges.get(local);
                        rects = svc.computeRangeRects(block, r[0], r[1], true);
                        sentence = rects != null;
                    }
                    if (rects == null) {
                        int start = block.segments.isEmpty() ? 0 : block.segments.get(0).blockStart;
                        int end = block.segments.isEmpty() ? 0 : block.segments.get(block.segments.size() - 1).blockEnd;
                        rects = svc.computeRangeRects(block, start, end, false);
                    }
                } catch (Throwable t) {
                    rects = new ArrayList<>();
                }
                final List<RectF> result = rects == null ? new ArrayList<RectF>() : rects;
                final boolean isSentence = sentence;
                mainHandler.post(new Runnable() {
                    @Override
                    public void run() {
                        if (gen != highlightGeneration) {
                            return;
                        }
                        highlightRects = result;
                        highlightIsSentence = isSentence;
                        if (screenCanvasView != null) {
                            screenCanvasView.invalidate();
                        }
                    }
                });
            }
        });
    }

    private void updateUiFromEngine(boolean isPlaying, int sentIdx, int totalSents, float speedMult, int paraIdx) {
        if (totalSents == 0 && !isPlaying && this.currentUiState != UI_STATE_SCAN_SELECT) {
            this.activeParagraphIndex = -1;
            clearHighlight();
            detachScreenCanvasOverlay();
            if (this.currentUiState == UI_STATE_VERTICAL_PILL) {
                switchUiState(UI_STATE_IDLE_CIRCLE);
            }
        } else if (!this.currentBlocks.isEmpty() && paraIdx >= 0 && paraIdx < this.currentBlocks.size()
                && this.currentUiState != UI_STATE_SCAN_SELECT) {
            this.activeParagraphIndex = paraIdx;
            requestHighlightRefresh(0L);
        }

        if (this.verticalCircleSymbolView != null && this.verticalCircleHaloDrawable != null) {
            if (isPlaying) {
                this.verticalCircleSymbolView.setText("❚❚");
                this.verticalCircleSymbolView.setTextColor(Color.parseColor("#6EE7B7"));
                this.verticalCircleHaloDrawable.setColor(Color.parseColor("#384BA37E"));
                this.verticalCircleHaloDrawable.setStroke(dp(2), Color.parseColor("#6EE7B7"));
            } else {
                this.verticalCircleSymbolView.setText("▶");
                this.verticalCircleSymbolView.setTextColor(Color.parseColor("#FCD34D"));
                this.verticalCircleHaloDrawable.setColor(Color.parseColor("#28F59E0B"));
                this.verticalCircleHaloDrawable.setStroke(dp(2), Color.parseColor("#FCD34D"));
            }
        }

        if (this.statusHeaderTextView != null) {
            if (totalSents > 0) {
                this.statusHeaderTextView.setText((isPlaying ? "Lecture" : "En pause")
                        + " · " + (sentIdx + 1) + "/" + totalSents);
            } else {
                this.statusHeaderTextView.setText("Prêt");
            }
        }
        if (this.playPauseConfigBtn != null) {
            this.playPauseConfigBtn.setText(isPlaying ? "❚❚ Pause" : "▶ Lire");
        }
        if (this.wpmLabelView != null) {
            int wpm = Math.round(175.0f * speedMult);
            String formatted = String.format(Locale.CANADA_FRENCH, "%.2f", speedMult)
                    .replaceAll("0+$", "").replaceAll("[,.]$", "");
            this.wpmLabelView.setText("Vitesse · " + formatted + "× (≈ " + wpm + " mots/min)");
        }
        refreshVoiceAndSpeedButtons(this.voiceEngine.getSelectedVoice().id, speedMult);
    }

    private void refreshVoiceAndSpeedButtons(String activeVoiceId, float activeSpeed) {
        for (TextView btn : this.voiceButtons) {
            styleToggle(btn, activeVoiceId.equals(btn.getTag()));
        }
        for (TextView btn : this.speedButtons) {
            Float tagVal = (Float) btn.getTag();
            styleToggle(btn, tagVal != null && Math.abs(tagVal - activeSpeed) < 0.04f);
        }
    }

    private void styleToggle(TextView btn, boolean selected) {
        GradientDrawable bg = new GradientDrawable();
        bg.setCornerRadius(dp(12));
        if (selected) {
            bg.setColor(Color.parseColor("#1E4D3B"));
            bg.setStroke(dp(2), Color.parseColor("#6EE7B7"));
            btn.setTextColor(Color.WHITE);
        } else {
            bg.setColor(Color.parseColor("#22FFFFFF"));
            btn.setTextColor(Color.parseColor("#E5E7EB"));
        }
        btn.setBackground(bg);
    }

    private void startHaloPulseAnimation() {
        this.pulseAnimator = ValueAnimator.ofFloat(0.9f, 1.06f);
        this.pulseAnimator.setDuration(1050L);
        this.pulseAnimator.setRepeatCount(ValueAnimator.INFINITE);
        this.pulseAnimator.setRepeatMode(ValueAnimator.REVERSE);
        this.pulseAnimator.addUpdateListener(new ValueAnimator.AnimatorUpdateListener() {
            @Override
            public void onAnimationUpdate(ValueAnimator animation) {
                if (verticalCircleSymbolView == null) {
                    return;
                }
                float scale = (voiceEngine != null && voiceEngine.isPlaying()
                        && currentUiState == UI_STATE_VERTICAL_PILL)
                        ? (Float) animation.getAnimatedValue() : 1.0f;
                verticalCircleSymbolView.setScaleX(scale);
                verticalCircleSymbolView.setScaleY(scale);
            }
        });
        this.pulseAnimator.start();
    }

    private void attachDragAndClickListener(View target, final Runnable onTap) {
        target.setOnTouchListener(new View.OnTouchListener() {
            private int initialX;
            private int initialY;
            private float touchX;
            private float touchY;
            private boolean moved;

            @Override
            public boolean onTouch(View v, MotionEvent event) {
                if (floatingParams == null || rootContainer == null) {
                    return false;
                }
                switch (event.getActionMasked()) {
                    case MotionEvent.ACTION_DOWN:
                        this.initialX = floatingParams.x;
                        this.initialY = floatingParams.y;
                        this.touchX = event.getRawX();
                        this.touchY = event.getRawY();
                        this.moved = false;
                        return true;
                    case MotionEvent.ACTION_MOVE:
                        int dx = Math.round(event.getRawX() - this.touchX);
                        int dy = Math.round(event.getRawY() - this.touchY);
                        if (Math.abs(dx) > dp(8) || Math.abs(dy) > dp(8)) {
                            this.moved = true;
                        }
                        if (this.moved) {
                            floatingParams.x = this.initialX + dx;
                            floatingParams.y = this.initialY + dy;
                            try {
                                windowManager.updateViewLayout(rootContainer, floatingParams);
                            } catch (Throwable ignored) {
                            }
                        }
                        return true;
                    case MotionEvent.ACTION_UP:
                        if (!this.moved) {
                            if (onTap != null) {
                                onTap.run();
                            }
                            return true;
                        }
                        if (currentUiState == UI_STATE_IDLE_CIRCLE || currentUiState == UI_STATE_VERTICAL_PILL) {
                            DisplayMetrics dm = getResources().getDisplayMetrics();
                            int centerX = floatingParams.x + rootContainer.getWidth() / 2;
                            floatingParams.x = centerX > dm.widthPixels / 2
                                    ? Math.max(0, dm.widthPixels - dp(58)) : dp(6);
                            try {
                                windowManager.updateViewLayout(rootContainer, floatingParams);
                            } catch (Throwable ignored) {
                            }
                        }
                        return true;
                    default:
                        return false;
                }
            }
        });
    }

    // ---------------------------------------------------------------------------------------------
    // Couche plein écran : cadres de choix, puis surligneur pendant la lecture
    // ---------------------------------------------------------------------------------------------

    private class ScreenCanvasOverlayView extends View {
        private final Paint framePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint frameFillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint pressedPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint sentencePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint paragraphPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint accentPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint bannerPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint buttonPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint closePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint titlePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint hintPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint btnTextPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint beamPaint = new Paint(Paint.ANTI_ALIAS_FLAG);

        private final RectF bannerRect = new RectF();
        private final RectF readAllRect = new RectF();
        private final RectF closeRect = new RectF();
        private final int[] loc = new int[2];
        private final RectF tmp = new RectF();

        private int pressedIndex = -1;
        private boolean dragging = false;
        private float downX;
        private float downY;
        private long downTime;
        private final float[] xs = new float[64];
        private final float[] ys = new float[64];
        private int pointCount = 0;
        private final int touchSlop;

        ScreenCanvasOverlayView(Context context) {
            super(context);
            this.touchSlop = Math.max(dp(10), ViewConfiguration.get(context).getScaledTouchSlop());
            this.framePaint.setStyle(Paint.Style.STROKE);
            this.framePaint.setStrokeWidth(dp(2));
            this.framePaint.setColor(COLOR_FRAME);
            this.frameFillPaint.setColor(COLOR_FRAME_FILL);
            this.pressedPaint.setColor(COLOR_FRAME_PRESSED);
            this.sentencePaint.setColor(COLOR_SENTENCE_FILL);
            this.paragraphPaint.setColor(COLOR_PARAGRAPH_FILL);
            this.accentPaint.setColor(COLOR_ACCENT);
            this.bannerPaint.setColor(0xF0141311);
            this.buttonPaint.setColor(0xFF2F8F6B);
            this.closePaint.setColor(0x33FFFFFF);
            this.beamPaint.setColor(0x996EE7B7);
            this.titlePaint.setColor(Color.WHITE);
            this.titlePaint.setTextSize(sp(15));
            this.titlePaint.setTypeface(Typeface.DEFAULT_BOLD);
            this.hintPaint.setColor(0xFFD1D5DB);
            this.hintPaint.setTextSize(sp(13));
            this.btnTextPaint.setColor(Color.WHITE);
            this.btnTextPaint.setTextSize(sp(14));
            this.btnTextPaint.setTypeface(Typeface.DEFAULT_BOLD);
            this.btnTextPaint.setTextAlign(Paint.Align.CENTER);
        }

        @Override
        protected void onDraw(Canvas canvas) {
            super.onDraw(canvas);
            // Les positions viennent de l'arbre d'accessibilité en coordonnées ÉCRAN :
            // on décale le dessin de la position réelle de cette fenêtre (barre d'état, encoche…).
            getLocationOnScreen(this.loc);
            canvas.save();
            canvas.translate(-this.loc[0], -this.loc[1]);
            int screenW = getWidth() + this.loc[0];
            int screenH = getHeight() + this.loc[1];

            if (scanBeamProgress >= 0.0f) {
                float y = this.loc[1] + scanBeamProgress * getHeight();
                canvas.drawRect(0, y - dp(2), screenW, y + dp(2), this.beamPaint);
            }

            if (currentUiState == UI_STATE_SCAN_SELECT) {
                drawSelection(canvas, screenW, screenH);
            } else {
                drawReadingHighlight(canvas);
            }
            canvas.restore();
        }

        private void drawSelection(Canvas canvas, int screenW, int screenH) {
            float r = dp(8);
            for (int i = 0; i < currentBlocks.size(); i++) {
                Rect b = currentBlocks.get(i).bounds;
                this.tmp.set(b.left - dp(4), b.top - dp(3), b.right + dp(4), b.bottom + dp(3));
                canvas.drawRoundRect(this.tmp, r, r, i == this.pressedIndex ? this.pressedPaint : this.frameFillPaint);
                canvas.drawRoundRect(this.tmp, r, r, this.framePaint);
            }

            // Bandeau en bas (zone du pouce), il ne recouvre pas le haut de l'appli.
            float margin = dp(12);
            float bottom = screenH - dp(52);
            this.bannerRect.set(margin, bottom - dp(64), screenW - margin, bottom);
            canvas.drawRoundRect(this.bannerRect, dp(18), dp(18), this.bannerPaint);

            this.closeRect.set(this.bannerRect.right - dp(56), this.bannerRect.top + dp(10),
                    this.bannerRect.right - dp(10), this.bannerRect.bottom - dp(10));
            this.readAllRect.set(this.closeRect.left - dp(112), this.bannerRect.top + dp(10),
                    this.closeRect.left - dp(8), this.bannerRect.bottom - dp(10));
            canvas.drawRoundRect(this.readAllRect, dp(12), dp(12), this.buttonPaint);
            canvas.drawRoundRect(this.closeRect, dp(12), dp(12), this.closePaint);
            canvas.drawText("Tout lire", this.readAllRect.centerX(), this.readAllRect.centerY() + sp(5), this.btnTextPaint);
            canvas.drawText("✕", this.closeRect.centerX(), this.closeRect.centerY() + sp(5), this.btnTextPaint);

            float textX = this.bannerRect.left + dp(16);
            String title = replayInProgress || (scanInProgress && currentBlocks.isEmpty())
                    ? "Lecture de l’écran…" : "Touchez un paragraphe";
            canvas.drawText(title, textX, this.bannerRect.top + dp(28), this.titlePaint);
            canvas.drawText("ou glissez pour défiler", textX, this.bannerRect.top + dp(49), this.hintPaint);
        }

        private void drawReadingHighlight(Canvas canvas) {
            if (highlightRects.isEmpty()) {
                return;
            }
            float top = Float.MAX_VALUE;
            float bottom = -Float.MAX_VALUE;
            float left = Float.MAX_VALUE;
            Paint fill = highlightIsSentence ? this.sentencePaint : this.paragraphPaint;
            for (RectF r : highlightRects) {
                this.tmp.set(r.left - dp(2), r.top - dp(1), r.right + dp(2), r.bottom + dp(1));
                canvas.drawRoundRect(this.tmp, dp(4), dp(4), fill);
                top = Math.min(top, r.top);
                bottom = Math.max(bottom, r.bottom);
                left = Math.min(left, r.left);
            }
            // Repère vertical dans la marge : on voit où on en est sans rien masquer.
            float barX = Math.max(dp(2), left - dp(8));
            this.tmp.set(barX - dp(3), top, barX, bottom);
            canvas.drawRoundRect(this.tmp, dp(2), dp(2), this.accentPaint);
        }

        private int hitBlock(float x, float y) {
            for (int i = 0; i < currentBlocks.size(); i++) {
                Rect b = currentBlocks.get(i).bounds;
                if (x >= b.left - dp(10) && x <= b.right + dp(10) && y >= b.top - dp(8) && y <= b.bottom + dp(8)) {
                    return i;
                }
            }
            return -1;
        }

        private void addPoint(float x, float y) {
            if (this.pointCount == this.xs.length) {
                // On garde un point sur deux pour rester sous la limite.
                int k = 0;
                for (int i = 0; i < this.pointCount; i += 2) {
                    this.xs[k] = this.xs[i];
                    this.ys[k] = this.ys[i];
                    k++;
                }
                this.pointCount = k;
            }
            this.xs[this.pointCount] = x;
            this.ys[this.pointCount] = y;
            this.pointCount++;
        }

        @Override
        public boolean onTouchEvent(MotionEvent event) {
            if (currentUiState != UI_STATE_SCAN_SELECT || replayInProgress) {
                return false;
            }
            float x = event.getRawX();
            float y = event.getRawY();
            switch (event.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    this.downX = x;
                    this.downY = y;
                    this.downTime = event.getEventTime();
                    this.dragging = false;
                    this.pointCount = 0;
                    addPoint(x, y);
                    this.pressedIndex = this.bannerRect.contains(x, y) ? -1 : hitBlock(x, y);
                    invalidate();
                    return true;
                case MotionEvent.ACTION_MOVE:
                    if (!this.dragging && Math.hypot(x - this.downX, y - this.downY) > this.touchSlop) {
                        this.dragging = true;
                        this.pressedIndex = -1;
                        invalidate();
                    }
                    if (this.dragging) {
                        addPoint(x, y);
                    }
                    return true;
                case MotionEvent.ACTION_UP:
                    this.pressedIndex = -1;
                    if (this.dragging) {
                        addPoint(x, y);
                        replaySwipeUnderOverlay(this.xs, this.ys, this.pointCount, event.getEventTime() - this.downTime);
                        return true;
                    }
                    if (this.closeRect.contains(x, y)) {
                        stopReadingAndResetToCircle();
                        return true;
                    }
                    if (this.readAllRect.contains(x, y)) {
                        startReadingFromParagraph(0);
                        return true;
                    }
                    if (this.bannerRect.contains(x, y)) {
                        invalidate();
                        return true;
                    }
                    int hit = hitBlock(x, y);
                    if (hit >= 0) {
                        startReadingFromParagraph(hit);
                    } else {
                        invalidate();
                    }
                    return true;
                case MotionEvent.ACTION_CANCEL:
                    this.pressedIndex = -1;
                    this.dragging = false;
                    invalidate();
                    return true;
                default:
                    return true;
            }
        }
    }

    private int dp(int value) {
        return Math.round(TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, value, getResources().getDisplayMetrics()));
    }

    private float sp(int value) {
        return TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, value, getResources().getDisplayMetrics());
    }

    @Override
    public void onDestroy() {
        FishAccessibilityService.setScreenChangeListener(null);
        if (this.pulseAnimator != null) {
            try {
                this.pulseAnimator.cancel();
            } catch (Throwable ignored) {
            }
        }
        detachScreenCanvasOverlay();
        if (this.voiceEngine != null) {
            this.voiceEngine.shutdown();
        }
        if (this.rootContainer != null && this.windowManager != null) {
            try {
                this.windowManager.removeView(this.rootContainer);
            } catch (Throwable ignored) {
            }
            this.rootContainer = null;
        }
        this.worker.shutdownNow();
        super.onDestroy();
    }
}
