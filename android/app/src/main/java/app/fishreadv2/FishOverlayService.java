package app.fishreadv2;

import android.animation.ValueAnimator;
import android.app.Notification;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.ClipData;
import android.content.ClipboardManager;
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
import android.view.ViewGroup;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

public class FishOverlayService extends Service {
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

    private WindowManager windowManager;
    private FishVoiceEngine voiceEngine;
    private FrameLayout rootContainer;
    private WindowManager.LayoutParams floatingParams;

    private View idleCircleView;
    private View verticalPillView;
    private View playbackButton;
    private View configPanelView;

    private GradientDrawable verticalCircleHaloDrawable;
    private TextView verticalCircleSymbolView;
    private TextView statusHeaderTextView;
    private TextView playPauseConfigBtn;
    private static FishOverlayService running;
    static void refreshEngineIfIdle() {
        if (running != null && !running.voiceEngine.isPlaying()) {
            running.voiceEngine.shutdown();
            running.setupVoice();
        }
    }

    private ScreenCanvasOverlayView screenCanvasView;
    private WindowManager.LayoutParams screenCanvasParams;
    private boolean screenCanvasAttached = false;

    private int currentUiState = UI_STATE_IDLE_CIRCLE;
    private List<FishAccessibilityService.ScreenBlock> currentBlocks = new ArrayList<>();
    private int activeParagraphIndex = -1;
    private int activeSentence = -1;
    private final SentenceMap.Bookmark bookmark = new SentenceMap.Bookmark();
    private final List<String> sentenceKeys = new ArrayList<>();
    private String scanScope = "";

    private void indexScan(String scope) {
        scanScope = scope;
        sentenceKeys.clear();
        for (FishAccessibilityService.ScreenBlock b : currentBlocks)
            for (String phrase : b.sentences)
                sentenceKeys.add(SentenceMap.Bookmark.digest(SentenceMap.key(phrase)));
    }



    private ValueAnimator pulseAnimator;
    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private final ScanSession scanSession = new ScanSession();
    private final ReadingSession readingSession = new ReadingSession();
    private TextView diagnosticText;
    private TextView voicePickerButton, speedPickerButton;
    private int dockX, dockY;
    private boolean selectionScrollRequested;
    private String appliedTheme = "";
    private String sourcePackage = "";
    private final ScrollHandoff handoff = new ScrollHandoff();
    private Runnable pendingScrollScan;
    private boolean destroyed;

    @Override
    public void onCreate() {
        super.onCreate();
        this.windowManager = (WindowManager) getSystemService(Context.WINDOW_SERVICE);
        running = this;
        setupVoice();
        FishAccessibilityService.setScreenListener(this::onScreenChanged);
        startForegroundSafe();
        ensureOverlayAttached();
    }

    private void setupVoice() {
        this.voiceEngine = new FishVoiceEngine(this);
        this.voiceEngine.setListener(new FishVoiceEngine.PlaybackListener() {
            @Override
            public void onSentenceCompleted(String sentence) {
                readingSession.sentenceCompleted(sentence);
                if (continuous.pending() && activeSentence==pageText.size()-1) {
                    if (panelDeferred) { continuous.invalidateCapture(); prepared=null; }
                    if (continuous.audioEnded()) playPrepared();
                    return;
                }
                if (activeSentence == sentenceKeys.size()-1 && !currentBlocks.isEmpty()
                        && !handoff.needsBoundary()) {
                    bookmark.clear();
                    if(mode()==ContinuousReading.AUTO) {
                        readingSession.pause();
                        resetRun();
                    }
                }
                if (handoff.needsBoundary()) {
                    voiceEngine.stopAndClear();
                    if (handoff.finished()) consumeFollow();
                }
            }

            @Override
            public void onPlaybackError(String message) {
                cancelCapture();
                readingSession.pause();
                Toast.makeText(FishOverlayService.this, message, Toast.LENGTH_LONG).show();
            }

            @Override
            public void onStateChanged(boolean isPlaying, boolean isLoading, int currentSentenceIndex, int totalSentences, String currentSentence, String activeVoiceLabel, float speedMultiplier, int activeParagraphIndex) {
                FishOverlayService.this.updateUiFromEngine(
                        isPlaying,
                        isLoading,
                        currentSentenceIndex,
                        totalSentences,
                        currentSentence,
                        activeVoiceLabel,
                        speedMultiplier,
                        activeParagraphIndex
                );
            }
        });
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
                    stopReadingAndResetToCircle();
                    switchUiState(UI_STATE_VERTICAL_PILL);
                    readingSession.load("");
                    this.voiceEngine.speakText(text);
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
                    Class<?> channelClass = Class.forName("android.app.NotificationChannel");
                    Object channel = channelClass.getConstructor(String.class, CharSequence.class, int.class)
                            .newInstance(CHANNEL_ID, "Fish Reader — Bulle & Lecture d’écran", 2);
                    channelClass.getMethod("setDescription", String.class)
                            .invoke(channel, "Maintient la bulle discrète et la surbrillance directe actives");
                    nm.getClass().getMethod("createNotificationChannel", channelClass).invoke(nm, channel);
                }
                builder = Notification.Builder.class.getConstructor(Context.class, String.class)
                        .newInstance(this, CHANNEL_ID);
            } else {
                builder = new Notification.Builder(this);
            }
            Intent openApp = new Intent(this, MainActivity.class);
            openApp.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP);
            int piFlags = Build.VERSION.SDK_INT >= 23 ? PendingIntent.FLAG_IMMUTABLE : 0;
            PendingIntent pi = PendingIntent.getActivity(this, 0, openApp, piFlags);
            builder.setContentTitle("Fish Reader actif")
                    .setContentText("Touchez le petit rond pour scanner l’écran et choisir une phrase")
                    .setSmallIcon(R.drawable.ic_launcher)
                    .setContentIntent(pi)
                    .setOngoing(true);
            startForeground(NOTIFICATION_ID, builder.build());
        } catch (Throwable ignored) {
        }
    }

    private boolean canDrawOverlays() {
        if (Build.VERSION.SDK_INT < 23) {
            return true;
        }
        return Settings.canDrawOverlays(this);
    }

    private void ensureOverlayAttached() {
        if (!canDrawOverlays() || this.rootContainer != null) {
            return;
        }
        int windowType = Build.VERSION.SDK_INT >= 26
                ? WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
                : WindowManager.LayoutParams.TYPE_PHONE;

        this.floatingParams = new WindowManager.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
                windowType,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
                        | WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH | WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
                PixelFormat.TRANSLUCENT
        );
        this.floatingParams.gravity = Gravity.TOP | Gravity.START;
        DisplayMetrics dm = getResources().getDisplayMetrics();
        this.floatingParams.x = Math.max(0, dm.widthPixels);
        this.floatingParams.y = dp(240);
        dockX = floatingParams.x;
        dockY = floatingParams.y;

        this.rootContainer = new FrameLayout(this);
        this.rootContainer.setOnTouchListener((view, event) -> {
            if (event.getActionMasked() == MotionEvent.ACTION_OUTSIDE && currentUiState == UI_STATE_CONFIG_PANEL) {
                collapseCommands();
                return true;
            }
            return false;
        });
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

    static void refreshBubble() {
        FishOverlayService service = running;
        if (service == null || service.rootContainer == null || service.destroyed) return;
        service.rootContainer.removeView(service.idleCircleView);
        service.idleCircleView = service.buildIdleCircleView();
        service.rootContainer.addView(service.idleCircleView);
        service.switchUiState(service.currentUiState);
    }

    private View buildIdleCircleView() {
        int diameter = getSharedPreferences("fish_reader_prefs", MODE_PRIVATE)
                .getInt(BubbleSize.KEY, BubbleSize.DEFAULT);
        FrameLayout circle = new BubbleIcon(this, currentTheme(), diameter);
        int size = dp(BubbleSize.touch(diameter));
        circle.setLayoutParams(new FrameLayout.LayoutParams(size, size));
        circle.setContentDescription("Scanner le texte à l’écran");
        attachDragAndClickListener(circle, new Runnable() {
            @Override
            public void run() {
                FishOverlayService.this.onIdleCircleTapped();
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
        pillBg.setShape(GradientDrawable.RECTANGLE);
        pillBg.setCornerRadius(dp(24));
        pillBg.setColor(Color.parseColor("#1F5F63"));
        pillBg.setStroke(dp(1), Color.parseColor("#FFFCF5"));
        pill.setBackground(pillBg);
        if (Build.VERSION.SDK_INT >= 21) {
            pill.setElevation(dp(8));
        }

        FrameLayout topCircle = new FrameLayout(this);
        int circleSize = dp(36);
        topCircle.setLayoutParams(new LinearLayout.LayoutParams(circleSize, circleSize));
        this.verticalCircleHaloDrawable = new GradientDrawable();
        this.verticalCircleHaloDrawable.setShape(GradientDrawable.OVAL);
        this.verticalCircleHaloDrawable.setColor(Color.parseColor("#2E1F5F63"));
        this.verticalCircleHaloDrawable.setStroke(dp(2), Color.parseColor("#FFFCF5"));
        topCircle.setBackground(this.verticalCircleHaloDrawable);

        this.verticalCircleSymbolView = new TextView(this);
        this.verticalCircleSymbolView.setText("ıǀı");
        this.verticalCircleSymbolView.setTextColor(Color.parseColor("#FFFCF5"));
        this.verticalCircleSymbolView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16.0f);
        this.verticalCircleSymbolView.setTypeface(Typeface.DEFAULT_BOLD);
        this.verticalCircleSymbolView.setGravity(Gravity.CENTER);
        topCircle.addView(this.verticalCircleSymbolView, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
        ));

        // Include the padding in the hit target without enlarging the visible symbol.
        playbackButton = topCircle;
        topCircle.setContentDescription("Ouvrir les commandes");
        topCircle.addOnLayoutChangeListener((v,l,t,r,b,oldL,oldT,oldR,oldB) -> {
            Rect area = new Rect();
            topCircle.getHitRect(area);
            area.inset(-dp(5),-dp(5));
            pill.setTouchDelegate(new android.view.TouchDelegate(area,topCircle));
        });
        attachDragAndClickListener(topCircle, () -> {
            if (voiceEngine.getTotalSentences() > 0 || continuous.waitingForPage() || pausedBetweenPages) togglePlayback();
            else onIdleCircleTapped();
        });

        View divider = new View(this);
        LinearLayout.LayoutParams divLp = new LinearLayout.LayoutParams(dp(22), dp(1));
        divLp.topMargin = dp(5);
        divLp.bottomMargin = dp(3);
        divider.setLayoutParams(divLp);
        divider.setBackgroundColor(Color.parseColor("#38FFFFFF"));

        TextView dotsBtn = new TextView(this);
        dotsBtn.setText("⋯");
        dotsBtn.setContentDescription("Ouvrir les commandes de lecture");
        dotsBtn.setTextColor(Color.parseColor("#F5F2EB"));
        dotsBtn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 19.0f);
        dotsBtn.setTypeface(Typeface.DEFAULT_BOLD);
        dotsBtn.setGravity(Gravity.CENTER);
        dotsBtn.setLayoutParams(new LinearLayout.LayoutParams(dp(36), dp(30)));
        attachDragAndClickListener(dotsBtn, new Runnable() {
            @Override
            public void run() {
                FishOverlayService.this.switchUiState(UI_STATE_CONFIG_PANEL);
            }
        });

        pill.addView(topCircle);
        pill.addView(divider);
        pill.addView(dotsBtn);
        return pill;
    }

    private ReaderTheme currentTheme() {
        return ReaderTheme.forId(getSharedPreferences("fish_reader_prefs", MODE_PRIVATE).getString("theme", "papier"));
    }

    private View buildConfigPanelView() {
        ReaderTheme palette = currentTheme();
        appliedTheme = getSharedPreferences("fish_reader_prefs", MODE_PRIVATE).getString("theme", "papier");
        LinearLayout panel = new LinearLayout(this);
        panel.setOrientation(LinearLayout.VERTICAL);
        panel.setPadding(dp(8), dp(6), dp(8), dp(6));
        panel.setLayoutParams(new FrameLayout.LayoutParams(Math.min(dp(288), getResources().getDisplayMetrics().widthPixels - dp(16)), ViewGroup.LayoutParams.WRAP_CONTENT));
        GradientDrawable background = new GradientDrawable();
        background.setColor(Color.parseColor(palette.surface));
        background.setCornerRadius(dp(16));
        background.setStroke(dp(1), Color.parseColor(palette.rule));
        panel.setBackground(background);
        panel.setElevation(dp(8));

        LinearLayout header = new LinearLayout(this);
        header.setGravity(Gravity.CENTER_VERTICAL);
        statusHeaderTextView = new TextView(this);
        statusHeaderTextView.setText("Document prêt");
        statusHeaderTextView.setTextSize(14);
        statusHeaderTextView.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        statusHeaderTextView.setTextColor(Color.parseColor(palette.ink));
        statusHeaderTextView.setLayoutParams(new LinearLayout.LayoutParams(0, dp(40), 1));
        statusHeaderTextView.setGravity(Gravity.CENTER_VERTICAL);
        attachDragAndClickListener(statusHeaderTextView, null);
        header.addView(statusHeaderTextView);
        TextView close = compactButton("×", "Réduire les commandes", this::collapseCommands);
        close.setLayoutParams(new LinearLayout.LayoutParams(dp(44), dp(44)));
        header.addView(close);
        panel.addView(header);

        LinearLayout transport = new LinearLayout(this);
        transport.addView(compactButton("▤", "Choisir une autre phrase", this::showParagraphSelection));
        transport.addView(compactButton("⏮", "Phrase précédente", () -> voiceEngine.previousSentence()));
        playPauseConfigBtn = compactButton("▶", "Lire ou mettre en pause", this::togglePlayback);
        playPauseConfigBtn.setTextColor(Color.parseColor(palette.onAccent));
        playPauseConfigBtn.getBackground().setTint(Color.parseColor(palette.accent));
        transport.addView(playPauseConfigBtn);
        transport.addView(compactButton("⏭", "Phrase suivante", () -> voiceEngine.nextSentence()));

        panel.addView(transport);

        LinearLayout options = new LinearLayout(this);
        voicePickerButton = compactButton("Voix ▾", "Choisir la voix", () -> {
            android.widget.PopupMenu menu = new android.widget.PopupMenu(this, voicePickerButton);
            List<FishVoiceEngine.VoiceSpec> voices = voiceEngine.voices();
            voices.removeIf(spec -> !VoicePacks.ready(this,spec.pocket()));
            if (voices.isEmpty()) {
                Toast.makeText(this, "Télécharge une voix dans Fish Reader → Voix.", Toast.LENGTH_SHORT).show();
                return;
            }
            for (int i = 0; i < voices.size(); i++) {
                menu.getMenu().add(0, i, i, (voices.get(i).pocket()?"Pocket TTS · ":"Supertonic 3 · ")+voices.get(i).label);
            }
            menu.setOnMenuItemClickListener(item -> {
                voiceEngine.setSelectedVoiceById(voices.get(item.getItemId()).id);
                refreshCompactPickers();
                return true;
            });
            menu.show();
        });
        speedPickerButton = compactButton("1× ▾", "Choisir la vitesse", () -> {
            final float[] values = {0.85f, 1f, 1.25f, 1.5f, 1.75f, 2f};
            android.widget.PopupMenu menu = new android.widget.PopupMenu(this, speedPickerButton);
            for (int i = 0; i < values.length; i++) menu.getMenu().add(0, i, i, speedLabel(values[i]));
            menu.setOnMenuItemClickListener(item -> {
                voiceEngine.setSpeedMultiplier(values[item.getItemId()]);
                refreshCompactPickers();
                return true;
            });
            menu.show();
        });
        options.addView(voicePickerButton);
        options.addView(speedPickerButton);
        panel.addView(options);
        LinearLayout actions = new LinearLayout(this);
        actions.addView(compactButton("Nouveau scan", "Scanner un nouveau document", () -> beginScreenScan(false)));
        actions.addView(compactButton("Texte copié", "Lire le texte copié", this::readCopiedOrSelectedTextWithFocus));
        panel.addView(actions);
        LinearLayout finish = new LinearLayout(this);
        finish.addView(compactButton("■   Terminer la session", "Terminer la session", this::endSession));
        panel.addView(finish);
        if (BuildConfig.DEBUG) {
            TextView detail=new TextView(this);
            detail.setTextColor(Color.parseColor(palette.ink));
            detail.setTextSize(13);
            detail.setPadding(dp(8),dp(4),dp(8),dp(4));
            detail.setMaxLines(8);
            detail.setVerticalScrollBarEnabled(true);
            detail.setMovementMethod(android.text.method.ScrollingMovementMethod.getInstance());
            detail.setVisibility(View.GONE);
            TextView inspect=compactButton("Comparer le texte", "Comparer la phrase et la prononciation", () -> {
                if (detail.getVisibility()==View.VISIBLE) {
                    detail.setText("");
                    detail.setVisibility(View.GONE);
                } else {
                    detail.setText(voiceEngine.diagnostic());
                    detail.scrollTo(0,0);
                    detail.setVisibility(View.VISIBLE);
                }
                positionFloatingWindow();
            });
            LinearLayout tools=new LinearLayout(this);
            tools.addView(inspect);
            panel.addView(tools);
            panel.addView(detail);
            diagnosticText=detail;
        }
        refreshCompactPickers();
        return panel;
    }

    private TextView compactButton(String text, String description, Runnable action) {
        TextView button = createFlexButton(text, currentTheme().paper, currentTheme().ink);
        button.setContentDescription(description);
        button.setMinHeight(dp(44));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, dp(48), 1);
        lp.setMargins(dp(2),dp(2),dp(2),dp(2));
        button.setLayoutParams(lp);
        button.setTextSize(text.length() < 3 ? 19 : 13);
        button.setOnClickListener(view -> action.run());
        return button;
    }

    private String speedLabel(float speed) {
        return String.format(Locale.ROOT, "%.2f", speed).replaceAll("0+$", "").replaceAll("\\.$", "")
                .replace('.', ',') + "×";
    }

    private void refreshCompactPickers() {
        if (voicePickerButton != null) {
            voicePickerButton.setText(voiceEngine.getSelectedVoice().label + " ▾");
        }
        if (speedPickerButton != null) speedPickerButton.setText(speedLabel(voiceEngine.getSpeedMultiplier()) + " ▾");
    }

    private void collapseCommands() {
        switchUiState(readingSession.hasDocument() ? UI_STATE_VERTICAL_PILL : UI_STATE_IDLE_CIRCLE);
    }

    private void togglePlayback() {
        if (continuous.waitingForPage()) {
            pausedBetweenPages=true;
            cancelTurn();
            readingSession.pause();
            updateUiFromEngine(false,false,0,0,"","",1,-1);
            return;
        }
        if (pausedBetweenPages) {
            pausedBetweenPages=false;
            readingSession.play();
            if (!validPage(FishAccessibilityService.getInstance())) { failTurn(); return; }
            continuous.start(true);
            int token=continuous.begin(pageId);
            if(token<0) { failTurn(); return; }
            continuous.audioEnded();
            schedulePage(token);
            mainHandler.postDelayed(() -> {
                if(continuous.current(token) && prepared==null && !panelDeferred) failTurn();
            },9000);
            updateUiFromEngine(false,false,0,0,"","",1,-1);
            return;
        }
        cancelCapture();
        if (voiceEngine.isPlaying()) {
            readingSession.pause();
            voiceEngine.pause();
        } else if (voiceEngine.getTotalSentences() > 0) {
            readingSession.play();
            if (mode()==ContinuousReading.AUTO && !pageText.isEmpty() && !terminalPage)
                continuous.start(true);
            voiceEngine.resume();
        } else if (!currentBlocks.isEmpty()) startReadingFromParagraph(0);
        else beginScreenScan(false);
    }

    private void showParagraphSelection() {
        cancelCapture();
        if (movedPage || currentBlocks.isEmpty() || currentBlocks.get(0).bounds.isEmpty()) { beginScreenScan(false); return; }
        readingSession.pause();
        voiceEngine.pause();
        switchUiState(UI_STATE_SCAN_SELECT);
        attachInteractiveScanCanvas();
    }

    private TextView createFlexButton(String text, String bgHex, String fgHex) {
        TextView tv = new TextView(this);
        tv.setText(text);
        tv.setTextColor(Color.parseColor(fgHex));
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.0f);
        tv.setTypeface(Typeface.DEFAULT_BOLD);
        tv.setGravity(Gravity.CENTER);
        tv.setPadding(dp(6), dp(7), dp(6), dp(7));
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(Color.parseColor(bgHex));
        bg.setCornerRadius(dp(10));
        tv.setBackground(bg);
        tv.setLayoutParams(new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1.0f));
        return tv;
    }

    private void switchUiState(int state) {
        String theme = getSharedPreferences("fish_reader_prefs", MODE_PRIVATE).getString("theme", "papier");
        if (rootContainer != null && configPanelView != null && !theme.equals(appliedTheme)) {
            rootContainer.removeView(idleCircleView);
            idleCircleView = buildIdleCircleView();
            rootContainer.addView(idleCircleView);
            rootContainer.removeView(configPanelView);
            configPanelView = buildConfigPanelView();
            rootContainer.addView(configPanelView);
        }
        if (diagnosticText!=null) {
            diagnosticText.setText("");
            diagnosticText.setVisibility(View.GONE);
        }
        currentUiState = state;
        if (idleCircleView == null || verticalPillView == null || configPanelView == null) return;
        idleCircleView.setVisibility(state == UI_STATE_IDLE_CIRCLE ? View.VISIBLE : View.GONE);
        verticalPillView.setVisibility(state == UI_STATE_VERTICAL_PILL ? View.VISIBLE : View.GONE);
        configPanelView.setVisibility(state == UI_STATE_CONFIG_PANEL ? View.VISIBLE : View.GONE);
        if (screenCanvasView != null) screenCanvasView.setVisibility(state == UI_STATE_CONFIG_PANEL ? View.INVISIBLE : View.VISIBLE);
        positionFloatingWindow();
    }

    private void positionFloatingWindow() {
        if (rootContainer == null || floatingParams == null) return;
        rootContainer.measure(View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED),
                View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED));
        DisplayMetrics dm = getResources().getDisplayMetrics();
        int width = rootContainer.getMeasuredWidth(), height = rootContainer.getMeasuredHeight();
        floatingParams.x = Math.max(dp(6), Math.min(dockX, dm.widthPixels - width - dp(6)));
        floatingParams.y = Math.max(dp(32), Math.min(dockY, dm.heightPixels - height - dp(32)));
        try { windowManager.updateViewLayout(rootContainer, floatingParams); }
        catch (RuntimeException ignored) {}
    }

    private void onIdleCircleTapped() {
        FishAccessibilityService svc = FishAccessibilityService.getInstance();
        if (svc != null && svc.systemPanelVisible()) return;
        if (readingSession.hasScreenSource() && (svc == null || !readingSession.matches(svc.getDocumentScope()))) {
            stopReadingAndResetToCircle();
        }
        if (readingSession.hasDocument()) {
            if (!handoff.needsBoundary()) cancelCapture();
            switchUiState(UI_STATE_CONFIG_PANEL);
            refreshCompactPickers();
        } else beginScreenScan(false);
    }

    private final ContinuousReading continuous = new ContinuousReading();
    private List<FishAccessibilityService.ScreenBlock> prepared;
    private boolean movedPage, terminalPage, pausedBetweenPages;
    private Runnable settlePage;
    private int captureRevision;
    private String pageId="";
    private final List<String> pageText=new ArrayList<>();

    private int mode() {
        android.content.SharedPreferences prefs=getSharedPreferences("fish_reader_prefs",MODE_PRIVATE);
        return prefs.getInt(ContinuousReading.KEY,prefs.getBoolean("scan_after_scroll",false)
                ? ContinuousReading.MANUAL : ContinuousReading.SCREEN);
    }

    private void cancelTurn() {
        continuous.cancel();
        panelDeferred=false;
        captureRevision++;
        prepared=null;
        nextPageId="";
        if(settlePage!=null) mainHandler.removeCallbacks(settlePage);
        settlePage=null;
    }

    private void resetRun() {
        cancelTurn();
        movedPage=terminalPage=pausedBetweenPages=false;
        pageText.clear();
        pageId=nextPageId="";
    }

    private boolean validPage(FishAccessibilityService svc) {
        return !destroyed && svc!=null && mode()==ContinuousReading.AUTO
                && readingSession.follows(scanScope,true) && !svc.systemPanelVisible()
                && scanScope.equals(svc.getDocumentScope()) && sourcePackage.equals(svc.getForegroundPackage());
    }

    private List<String> flatten(List<FishAccessibilityService.ScreenBlock> blocks) {
        List<String> flat=new ArrayList<>();
        for(FishAccessibilityService.ScreenBlock block:blocks) flat.addAll(block.sentences);
        return flat;
    }

    private String signature(List<String> text) {
        return SentenceMap.Bookmark.digest(SentenceMap.key(android.text.TextUtils.join(" ",text)));
    }

    // Exclude the next visible conversation turn, article footer or comment section.
    private void limitPage(int start,int sentence) {
        FishAccessibilityService svc=FishAccessibilityService.getInstance();
        if(!validPage(svc)) { continuous.cancel(); return; }
        int end=svc.endMarkerBelow(currentBlocks.get(start).bounds.top);
        if(end!=Integer.MAX_VALUE) terminalPage=true;
        for(int i=start;i<currentBlocks.size();i++) {
            FishAccessibilityService.ScreenBlock b=currentBlocks.get(i);
            if(i>start && b.bounds.top>=end) {
                currentBlocks.subList(i,currentBlocks.size()).clear();
                break;
            }
            for(int k=i==start?sentence+1:0;k<b.sentences.size();k++) {
                if(!ContinuousReading.boundary(b.sentences.get(k))) continue;
                terminalPage=true;
                if(k>0) {
                    FishAccessibilityService.ScreenBlock head=new FishAccessibilityService.ScreenBlock(
                            b.text,b.bounds,b.sentences.subList(0,k));
                    head.words.addAll(b.words);
                    currentBlocks.set(i,head);
                }
                currentBlocks.subList(k==0?i:i+1,currentBlocks.size()).clear();
                return;
            }
        }
    }

    private void prepareTurn() {
        if(!continuous.enabled() || continuous.pending() || terminalPage || currentBlocks.isEmpty()
                || pageText.isEmpty() || !voiceEngine.isPlaying()
                || voiceEngine.getCurrentIndex()!=pageText.size()-1) return;
        FishAccessibilityService svc=FishAccessibilityService.getInstance();
        if(!validPage(svc)) return;
        int token=continuous.begin(pageId);
        if(token<0) { failTurn(); return; }
        Rect anchor=currentBlocks.get(currentBlocks.size()-1).bounds;
        if(!movedPage) {
            List<String> rest=svc.accessibleRemainder(anchor,pageText);
            if(rest!=null) {
                for(int i=0;i<rest.size();i++) {
                    if(ContinuousReading.boundary(rest.get(i))) { rest.subList(i,rest.size()).clear(); break; }
                }
                if(rest.isEmpty()) { failTurn(); return; }
                prepared=new ArrayList<>();
                prepared.add(new FishAccessibilityService.ScreenBlock(
                        android.text.TextUtils.join(" ",rest),new Rect(),rest));
                terminalPage=true;
                voiceEngine.prepareNext(prepared);
                continuous.captured(token);
                return;
            }
            if(!svc.advancePage(anchor,scanScope)) { failTurn(); return; }
            movedPage=true;
            detachScreenCanvasOverlay();
        }
        schedulePage(token);
        mainHandler.postDelayed(() -> {
            if(continuous.current(token) && prepared==null && !panelDeferred) failTurn();
        },9000);
    }

    private void schedulePage(int token) {
        if(settlePage!=null) mainHandler.removeCallbacks(settlePage);
        int revision=++captureRevision;
        settlePage=() -> {
            if(!continuous.current(token) || revision!=captureRevision) return;
            FishAccessibilityService svc=FishAccessibilityService.getInstance();
            if(!validPage(svc)) { failTurn(); return; }
            svc.captureScreen(new FishAccessibilityService.CaptureCallback() {
                public void onFailure(String message) {
                    if(continuous.current(token) && revision==captureRevision) failTurn();
                }
                public void onCaptured(List<FishAccessibilityService.ScreenBlock> blocks) {
                    if(!continuous.current(token) || revision!=captureRevision) return;
                    if(!validPage(svc)) { failTurn(); return; }
                    List<String> flat=flatten(blocks);
                    String nextId=signature(flat);
                    ContinuousReading.Cut cut=ContinuousReading.continuation(pageText,flat);
                    if(cut==null || continuous.seen(nextId)) {
                        boolean waiting=continuous.waitingForPage();
                        failTurn();
                        if (waiting) offerSelection(blocks);
                        else if (voiceEngine.isPlaying()) {
                            handoff.moved(true);
                            followResult=blocks;
                            handoff.settled();
                        }
                        return;
                    }
                    int anchorIndex=cut.sentence-(cut.offset==0 ? 1 : 0);
                    int anchorY=0;
                    for(FishAccessibilityService.ScreenBlock b:blocks) {
                        if(anchorIndex<b.sentences.size()) { anchorY=b.bounds.top; break; }
                        anchorIndex-=b.sentences.size();
                    }
                    List<FishAccessibilityService.ScreenBlock> tail=sliceBlocks(blocks,cut.sentence,cut.offset);
                    if(tail.isEmpty() || ContinuousReading.boundary(tail.get(0).sentences.get(0))
                            || svc.endMarkerBelow(anchorY)<=tail.get(0).bounds.top) { failTurn(); return; }
                    prepared=tail;
                    nextPageId=nextId;
                    voiceEngine.prepareNext(prepared);
                    if(continuous.captured(token)) playPrepared();
                }
            });
        };
        mainHandler.postDelayed(settlePage,520L);
    }

    private String nextPageId="";
    private void failTurn() {
        boolean waiting=continuous.waitingForPage();
        cancelTurn();
        terminalPage=true;
        readingSession.pause();
        if(movedPage) {
            currentBlocks.clear();
            sentenceKeys.clear();
        }
        if(waiting) updateUiFromEngine(false,false,0,0,"","",1,-1);
    }

    private void playPrepared() {
        if(prepared==null || !validPage(FishAccessibilityService.getInstance())) { failTurn(); return; }
        currentBlocks=prepared;
        prepared=null;
        movedPage=false;
        detachScreenCanvasOverlay();
        if(!currentBlocks.get(0).bounds.isEmpty()) attachInteractiveScanCanvas();
        playBlocksFromParagraph(0);
    }

    private void cancelCapture() {
        cancelTurn();
        pausedBetweenPages=false;
        handoff.cancel();
        followResult=null;
        selectionScrollRequested = false;
        scanSession.cancel();
        if (pendingScrollScan != null) mainHandler.removeCallbacks(pendingScrollScan);
        pendingScrollScan = null;
        if (rootContainer != null) rootContainer.setVisibility(View.VISIBLE);
    }

    private void beginScreenScan(boolean continuation) {
        FishAccessibilityService svc = FishAccessibilityService.getInstance();
        if (svc == null) { showScanFailure("Activez FishReader dans Accessibilité pour scanner."); return; }
        if (svc.systemPanelVisible()) { suspendCaptureForPanel(); return; }
        final String expectedScope = svc.getDocumentScope();
        if (getPackageName().equals(svc.getForegroundPackage()) || svc.getForegroundPackage().isEmpty()) {
            showScanFailure("Ouvrez le document à lire dans une autre application avant de scanner.");
            return;
        }
        boolean enabled = mode()!=ContinuousReading.SCREEN;
        if (continuation && !readingSession.follows(expectedScope, enabled)) {
            readingSession.pause();
            collapseCommands();
            return;
        }
        if (!continuation) stopReadingAndResetToCircle();
        else detachScreenCanvasOverlay();
        sourcePackage = svc.getForegroundPackage();
        final String expectedPackage = sourcePackage;
        final long token = scanSession.begin();
        if (!continuation) {
            switchUiState(UI_STATE_SCAN_SELECT);
            if (rootContainer != null) rootContainer.setVisibility(View.GONE);
        }
        if (!continuation) Toast.makeText(this, "Analyse du texte à l’écran…", Toast.LENGTH_SHORT).show();
        mainHandler.postDelayed(() -> {
            if (destroyed || !scanSession.isCurrent(token)) return;
            if (svc.systemPanelVisible()) { suspendCaptureForPanel(); return; }
            svc.captureScreen(new FishAccessibilityService.CaptureCallback() {
                @Override
                public void onCaptured(List<FishAccessibilityService.ScreenBlock> blocks) {
                    mainHandler.post(() -> {
                        if (destroyed || !scanSession.isCurrent(token)) return;
                        if (svc.systemPanelVisible()) { suspendCaptureForPanel(); return; }
                        scanSession.complete(token);
                        if (rootContainer != null) rootContainer.setVisibility(View.VISIBLE);
                        if ((!expectedScope.isEmpty() && !expectedScope.equals(svc.getDocumentScope()))
                                || !expectedPackage.equals(svc.getForegroundPackage())) {
                            showScanFailure("Le document a changé. Relancez le scan sur le texte souhaité."); return;
                        }
                        if (blocks.isEmpty()) { showScanFailure("Aucun texte lisible détecté."); return; }
                        if (continuation) {
                            if (!readingSession.follows(expectedScope,mode()!=ContinuousReading.SCREEN)) return;
                            followResult=blocks;
                            if (handoff.settled()) consumeFollow();
                            else {
                                ContinuousReading.Cut cut=readingSession.afterCurrent(flatten(blocks),voiceEngine.currentText());
                                if (cut!=null) voiceEngine.prepareNext(sliceBlocks(blocks,cut.sentence,cut.offset));
                            }
                            return;
                        }
                        scanScope=expectedScope;
                        readingSession.load(expectedScope);
                        offerSelection(blocks);
                        if (!screenCanvasAttached) showScanFailure("Vérifiez l’autorisation de superposition.");
                    });
                }
                @Override public void onFailure(String message) {
                    mainHandler.post(() -> {
                        if (destroyed || !scanSession.isCurrent(token)) return;
                        if (svc.systemPanelVisible()) { suspendCaptureForPanel(); return; }
                        if (scanSession.complete(token)) showScanFailure(message);
                    });
                }
            });
        }, 180L);
        mainHandler.postDelayed(() -> {
            if (!destroyed && scanSession.complete(token)) showScanFailure("Le scan a pris trop de temps. Réessayez.");
        }, 10000L);
    }

    private List<FishAccessibilityService.ScreenBlock> followResult;

    private void offerSelection(List<FishAccessibilityService.ScreenBlock> blocks) {
        currentBlocks=new ArrayList<>(blocks);
        indexScan(scanScope);
        activeParagraphIndex=-1;
        switchUiState(UI_STATE_SCAN_SELECT);
        attachInteractiveScanCanvas();
    }

    private void consumeFollow() {
        FishAccessibilityService svc=FishAccessibilityService.getInstance();
        List<FishAccessibilityService.ScreenBlock> blocks=followResult;
        followResult=null;
        if (blocks==null || svc==null || svc.systemPanelVisible()
                || !readingSession.follows(svc.getDocumentScope(),mode()!=ContinuousReading.SCREEN)) return;
        ContinuousReading.Cut cut=readingSession.afterCurrent(flatten(blocks),"");
        if (cut==null || ContinuousReading.boundary(flatten(blocks).get(cut.sentence))) {
            readingSession.pause();
            offerSelection(blocks);
            return;
        }
        currentBlocks=sliceBlocks(blocks,cut.sentence,cut.offset);
        indexScan(scanScope);
        attachInteractiveScanCanvas();
        playBlocksFromParagraph(0);
    }

    private List<FishAccessibilityService.ScreenBlock> sliceBlocks(List<FishAccessibilityService.ScreenBlock> blocks,int skip,int trim) {
        List<FishAccessibilityService.ScreenBlock> result = new ArrayList<>();
        for (FishAccessibilityService.ScreenBlock block : blocks) {
            int count = block.sentences.size();
            if (skip >= count) { skip -= count; continue; }
            List<String> sentences = new ArrayList<>(block.sentences.subList(skip, count));
            skip = 0;
            if (trim > 0) {
                String rest = sentences.get(0).substring(trim).trim();
                if (rest.isEmpty()) sentences.remove(0);
                else sentences.set(0, rest);
                trim = 0;
            }
            if (!sentences.isEmpty()) {
                FishAccessibilityService.ScreenBlock tail = new FishAccessibilityService.ScreenBlock(block.text, block.bounds, sentences);
                tail.words.addAll(block.words);
                result.add(tail);
            }
        }
        return result;
    }

    private void showScanFailure(String message) {
        cancelCapture();
        readingSession.pause();
        voiceEngine.pause();
        detachScreenCanvasOverlay();
        collapseCommands();
        Toast.makeText(this, message, Toast.LENGTH_LONG).show();
    }

    private boolean panelDeferred;

    private void checkPanel() {
        if (!panelDeferred || destroyed || !continuous.pending()) return;
        FishAccessibilityService svc=FishAccessibilityService.getInstance();
        if (svc==null) { failTurn(); return; }
        if (svc.systemPanelVisible() || ReaderNavigation.systemPanel(svc.getForegroundPackage())) {
            mainHandler.postDelayed(this::checkPanel,500);
            return;
        }
        if (!validPage(svc)) { failTurn(); return; }
        onScreenChanged(svc.getForegroundPackage(),false);
    }

    private void suspendCaptureForPanel() {
        boolean capturing = scanSession.isPending() || selectionScrollRequested;
        if (continuous.pending() && !panelDeferred) {
            panelDeferred=true;
            mainHandler.postDelayed(this::checkPanel,400);
            captureRevision++;
            if (settlePage!=null) mainHandler.removeCallbacks(settlePage);
        }
        if(!capturing && !handoff.needsBoundary() && pendingScrollScan==null) return;
        cancelCapture();
        if (capturing) collapseCommands();
    }

    private void onScreenChanged(String packageName, boolean scrolled) {
        FishAccessibilityService svc = FishAccessibilityService.getInstance();
        if (destroyed || svc == null) return;
        if (ReaderNavigation.systemPanel(packageName) || svc.systemPanelVisible()) {
            suspendCaptureForPanel();
            return;
        }
        String foreground = svc.getForegroundPackage();
        String scope = svc.getDocumentScope();
        if (ReaderNavigation.systemPanel(foreground)) { suspendCaptureForPanel(); return; }
        if (readingSession.hasScreenSource() && !scope.isEmpty() && !readingSession.matches(scope)
                || getPackageName().equals(foreground) && readingSession.hasScreenSource()
                || !sourcePackage.isEmpty() && !foreground.isEmpty() && !sourcePackage.equals(foreground)) {
            stopReadingAndResetToCircle(); return;
        }
        if (panelDeferred && continuous.pending() && validPage(svc)) {
            panelDeferred=false;
            if (prepared==null) {
                int token=continuous.token();
                schedulePage(token);
                mainHandler.postDelayed(() -> {
                    if (continuous.current(token) && prepared==null && !panelDeferred) failTurn();
                },9000);
            }
            else if (continuous.waitingForPage()) playPrepared();
            return;
        }
        if (!scrolled || !foreground.equals(packageName) || sourcePackage.isEmpty()) return;
        if (selectionScrollRequested) { scheduleSelectionRefresh(); return; }
        if (continuous.pending() && movedPage) {
            prepared=null;
            continuous.invalidateCapture();
            schedulePage(continuous.token());
            return;
        }
        resetRun();
        // Old coordinates become invalid even while paused, but a pause must never arm a capture.
        detachScreenCanvasOverlay();
        currentBlocks.clear();
        sentenceKeys.clear();
        activeParagraphIndex = -1;
        boolean enabled = mode()!=ContinuousReading.SCREEN;
        if (!readingSession.follows(scope, enabled)) {
            cancelCapture();
            readingSession.pause();
            // A manual scroll invalidates screen coordinates, not the loaded audio.
            if (voiceEngine.getTotalSentences() == 0) stopReadingAndResetToCircle();
            else collapseCommands();
            return;
        }
        cancelCapture();
        handoff.moved(voiceEngine.isPlaying());
        collapseCommands();
        pendingScrollScan = () -> {
            pendingScrollScan = null;
            beginScreenScan(true);
        };
        mainHandler.postDelayed(pendingScrollScan, 420L);
    }

    private void scheduleSelectionRefresh() {
        if (pendingScrollScan != null) mainHandler.removeCallbacks(pendingScrollScan);
        pendingScrollScan = () -> {
            pendingScrollScan = null;
            selectionScrollRequested = false;
            beginScreenScan(false);
        };
        mainHandler.postDelayed(pendingScrollScan, 700L);
    }

    private void attachInteractiveScanCanvas() {
        if (!canDrawOverlays()) {
            return;
        }
        detachScreenCanvasOverlay();
        int windowType = Build.VERSION.SDK_INT >= 26
                ? WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
                : WindowManager.LayoutParams.TYPE_PHONE;

        this.screenCanvasParams = new WindowManager.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT,
                windowType,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                PixelFormat.TRANSLUCENT
        );
        this.screenCanvasParams.gravity = Gravity.TOP | Gravity.START;
        this.screenCanvasView = new ScreenCanvasOverlayView(this);
        try {
            this.windowManager.addView(this.screenCanvasView, this.screenCanvasParams);
            this.screenCanvasAttached = true;
            screenCanvasView.setAlpha(.3f);
            screenCanvasView.animate().alpha(1f).setDuration(170L).start();
        } catch (Throwable ignored) {
            this.screenCanvasAttached = false;
        }
    }

    private void convertCanvasToPassThroughHighlight() {
        if (this.screenCanvasAttached && this.screenCanvasView != null && this.screenCanvasParams != null) {
            this.screenCanvasParams.alpha = 0.6f;
            this.screenCanvasParams.flags = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                    | WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
                    | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN;
            try {
                this.windowManager.updateViewLayout(this.screenCanvasView, this.screenCanvasParams);
                this.screenCanvasView.invalidate();
            } catch (Throwable ignored) {
            }
        }
    }

    private void detachScreenCanvasOverlay() {
        if (this.screenCanvasAttached && this.screenCanvasView != null) {
            try {
                this.windowManager.removeView(this.screenCanvasView);
            } catch (Throwable ignored) {
            }
        }
        this.screenCanvasAttached = false;
        this.screenCanvasView = null;
    }

    private void startReadingFromParagraph(int index) {
        readingSession.chooseStart();
        playBlocksFromParagraph(index);
    }

    private void playBlocksFromParagraph(int index) {
        playBlocksFromSentence(index, 0);
    }

    private void playBlocksFromSentence(int index, int sentence) {
        if (this.currentBlocks == null || this.currentBlocks.isEmpty()) {
            return;
        }
        int safeIdx = Math.max(0, Math.min(index, this.currentBlocks.size() - 1));
        this.activeParagraphIndex = safeIdx;
        readingSession.play();
        if (mode()==ContinuousReading.AUTO && readingSession.hasScreenSource()) {
            if(!continuous.enabled()) { resetRun(); continuous.start(true); }
            if(!currentBlocks.get(0).bounds.isEmpty()) limitPage(safeIdx,sentence);
            indexScan(scanScope);
            pageText.clear();
            pageText.addAll(flatten(currentBlocks));
            pageId=nextPageId.isEmpty()?signature(pageText):nextPageId;
            nextPageId="";
        }
        convertCanvasToPassThroughHighlight();
        switchUiState(UI_STATE_VERTICAL_PILL);
        this.voiceEngine.speakBlocksFromParagraph(this.currentBlocks, safeIdx, sentence);
    }

    private void endSession() {
        bookmark.clear();
        FishAccessibilityService.forgetSession();
        stopReadingAndResetToCircle();
    }

    private void stopReadingAndResetToCircle() {
        cancelCapture();
        voiceEngine.discardPrepared();
        scanScope="";
        activeSentence=-1;
        resetRun();
        handoff.cancel();
        readingSession.clear();
        sourcePackage = "";
        scanSession.cancel();
        if (pendingScrollScan != null) mainHandler.removeCallbacks(pendingScrollScan);
        pendingScrollScan = null;
        if (rootContainer != null) {
            rootContainer.setVisibility(View.VISIBLE);
            if (floatingParams != null) {
                floatingParams.flags |= WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE;
                try { windowManager.updateViewLayout(rootContainer, floatingParams); }
                catch (RuntimeException ignored) {}
            }
        }
        this.voiceEngine.stopAndClear();
        this.activeParagraphIndex = -1;
        this.currentBlocks.clear();
        sentenceKeys.clear();
        detachScreenCanvasOverlay();
        switchUiState(UI_STATE_IDLE_CIRCLE);
    }

    private void readCopiedOrSelectedTextWithFocus() {
        stopReadingAndResetToCircle();
        final long token = scanSession.begin();
        if (this.rootContainer != null && this.floatingParams != null) {
            try {
                this.floatingParams.flags &= ~WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE;
                this.windowManager.updateViewLayout(this.rootContainer, this.floatingParams);
            } catch (Throwable ignored) {
            }
        }
        this.mainHandler.postDelayed(new Runnable() {
            @Override
            public void run() {
                if (destroyed || !scanSession.complete(token)) return;
                String text = FishOverlayService.this.extractClipboardTextNow();
                if (FishOverlayService.this.rootContainer != null && FishOverlayService.this.floatingParams != null) {
                    try {
                        FishOverlayService.this.floatingParams.flags |= WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE;
                        FishOverlayService.this.windowManager.updateViewLayout(
                                FishOverlayService.this.rootContainer,
                                FishOverlayService.this.floatingParams
                        );
                    } catch (Throwable ignored) {
                    }
                }
                if (TextUtils.isEmpty(text)) {
                    text = FishAccessibilityService.getLastCopiedOrSelectedText();
                }
                if (!TextUtils.isEmpty(text)) {
                    FishAccessibilityService.setLastCopiedOrSelectedText(text);
                    readingSession.load("");
                    FishOverlayService.this.currentBlocks.clear();
                    sentenceKeys.clear();
                    FishOverlayService.this.activeParagraphIndex = -1;
                    FishOverlayService.this.detachScreenCanvasOverlay();
                    FishOverlayService.this.switchUiState(UI_STATE_VERTICAL_PILL);
                    FishOverlayService.this.voiceEngine.speakText(text);
                    return;
                }
                Toast.makeText(
                        FishOverlayService.this,
                        "Aucun texte copié détecté. Copiez un texte puis touchez « Texte copié ».",
                        Toast.LENGTH_SHORT
                ).show();
            }
        }, 85L);
    }

    private String extractClipboardTextNow() {
        try {
            ClipboardManager cm = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
            if (cm != null && cm.hasPrimaryClip()) {
                ClipData clip = cm.getPrimaryClip();
                if (clip != null && clip.getItemCount() > 0) {
                    CharSequence cs = clip.getItemAt(0).coerceToText(this);
                    if (cs != null && cs.toString().trim().length() > 0) {
                        return cs.toString().trim();
                    }
                }
            }
        } catch (Throwable ignored) {
        }
        return "";
    }

    private void updateUiFromEngine(boolean isPlaying, boolean isLoading, int sentIdx, int totalSents, String currentSent, String voiceLabel, float speedMult, int paraIdx) {
        if (totalSents == 0 && !isPlaying && this.currentUiState != UI_STATE_SCAN_SELECT) {
            this.activeParagraphIndex = -1;
            detachScreenCanvasOverlay();
            if (this.currentUiState == UI_STATE_VERTICAL_PILL && !readingSession.hasDocument()) {
                switchUiState(UI_STATE_IDLE_CIRCLE);
            }
        } else if (!this.currentBlocks.isEmpty() && paraIdx >= 0 && paraIdx < this.currentBlocks.size()) {
            this.activeParagraphIndex = paraIdx;
            activeSentence = sentIdx;
            if (isPlaying && readingSession.matches(scanScope) && totalSents == sentenceKeys.size())
                bookmark.save(scanScope,sentenceKeys,sentIdx,android.os.SystemClock.elapsedRealtime());
            if (this.screenCanvasView != null) {
                this.screenCanvasView.invalidate();
            }
        }

        if(isPlaying && !isLoading && continuous.enabled() && sentIdx==totalSents-1)
            mainHandler.post(this::prepareTurn);
        if(continuous.waitingForPage()) isPlaying=true;
        if (playbackButton != null) playbackButton.setContentDescription(isPlaying
                ? "Mettre en pause" : totalSents > 0 || pausedBetweenPages ? "Reprendre la lecture" : "Ouvrir les commandes");
        if (this.verticalCircleSymbolView != null && this.verticalCircleHaloDrawable != null) {
            if (isPlaying) {
                this.verticalCircleSymbolView.setText("ıǀı");
                this.verticalCircleSymbolView.setTextColor(Color.parseColor("#FFFCF5"));
                this.verticalCircleHaloDrawable.setColor(Color.parseColor("#381F5F63"));
                this.verticalCircleHaloDrawable.setStroke(dp(2), Color.parseColor("#FFFCF5"));
            } else {
                this.verticalCircleSymbolView.setText("▶");
                this.verticalCircleSymbolView.setTextColor(Color.parseColor("#F3DC9A"));
                this.verticalCircleHaloDrawable.setColor(Color.parseColor("#28F59E0B"));
                this.verticalCircleHaloDrawable.setStroke(dp(2), Color.parseColor("#F3DC9A"));
            }
        }

        if (statusHeaderTextView != null) {
            String status = isLoading ? "Préparation" : isPlaying ? "Lecture" : "Pause";
            statusHeaderTextView.setText(totalSents > 0 ? status + "  ·  " + (sentIdx + 1) + " sur " + totalSents
                    : currentBlocks.isEmpty() ? "Prêt à scanner" : currentBlocks.size() + " paragraphes");
        }

        if (this.playPauseConfigBtn != null) {
            this.playPauseConfigBtn.setText(isPlaying ? "Ⅱ" : "▶");
            this.playPauseConfigBtn.setContentDescription(isPlaying ? "Mettre en pause" : "Lire");
        }

        refreshCompactPickers();
    }

    private void startHaloPulseAnimation() {
        this.pulseAnimator = ValueAnimator.ofFloat(0.88f, 1.08f);
        this.pulseAnimator.setDuration(1050L);
        this.pulseAnimator.setRepeatCount(ValueAnimator.INFINITE);
        this.pulseAnimator.setRepeatMode(ValueAnimator.REVERSE);
        this.pulseAnimator.addUpdateListener(new ValueAnimator.AnimatorUpdateListener() {
            @Override
            public void onAnimationUpdate(ValueAnimator animation) {
                float scale = (Float) animation.getAnimatedValue();
                if (FishOverlayService.this.verticalCircleSymbolView == null
                        || FishOverlayService.this.voiceEngine == null
                        || !FishOverlayService.this.voiceEngine.isPlaying()) {
                    if (FishOverlayService.this.verticalCircleSymbolView != null) {
                        FishOverlayService.this.verticalCircleSymbolView.setScaleX(1.0f);
                        FishOverlayService.this.verticalCircleSymbolView.setScaleY(1.0f);
                    }
                    return;
                }
                FishOverlayService.this.verticalCircleSymbolView.setScaleX(scale);
                FishOverlayService.this.verticalCircleSymbolView.setScaleY(scale);
            }
        });
        this.pulseAnimator.start();
    }

    private void attachDragAndClickListener(View target, final Runnable onTap) {
        if (onTap != null) target.setOnClickListener(v -> onTap.run());
        target.setOnTouchListener(new View.OnTouchListener() {
            private int initialX;
            private int initialY;
            private float touchX;
            private float touchY;
            private boolean moved;

            @Override
            public boolean onTouch(View v, MotionEvent event) {
                if (FishOverlayService.this.floatingParams == null || FishOverlayService.this.rootContainer == null) {
                    return false;
                }
                switch (event.getActionMasked()) {
                    case MotionEvent.ACTION_DOWN:
                        this.initialX = FishOverlayService.this.floatingParams.x;
                        this.initialY = FishOverlayService.this.floatingParams.y;
                        this.touchX = event.getRawX();
                        this.touchY = event.getRawY();
                        this.moved = false;
                        return true;

                    case MotionEvent.ACTION_UP:
                        if (!this.moved && onTap != null) {
                            v.performClick();
                            return true;
                        }
                        if (!this.moved) {
                            return true;
                        }
                        if (FishOverlayService.this.currentUiState != UI_STATE_IDLE_CIRCLE
                                && FishOverlayService.this.currentUiState != UI_STATE_VERTICAL_PILL) {
                            return true;
                        }
                        DisplayMetrics dm = FishOverlayService.this.getResources().getDisplayMetrics();
                        int centerX = FishOverlayService.this.floatingParams.x
                                + (FishOverlayService.this.rootContainer.getWidth() / 2);
                        if (centerX > dm.widthPixels / 2) {
                            FishOverlayService.this.floatingParams.x = Math.max(0, dm.widthPixels);
                        } else {
                            FishOverlayService.this.floatingParams.x = FishOverlayService.this.dp(6);
                        }
                        dockX = floatingParams.x; dockY = floatingParams.y;
                        positionFloatingWindow();
                        return true;

                    case MotionEvent.ACTION_MOVE:
                        int dx = Math.round(event.getRawX() - this.touchX);
                        int dy = Math.round(event.getRawY() - this.touchY);
                        if (Math.abs(dx) > FishOverlayService.this.dp(7) || Math.abs(dy) > FishOverlayService.this.dp(7)) {
                            this.moved = true;
                        }
                        if (!this.moved) {
                            return true;
                        }
                        FishOverlayService.this.floatingParams.x = this.initialX + dx;
                        FishOverlayService.this.floatingParams.y = this.initialY + dy;
                        if (currentUiState == UI_STATE_IDLE_CIRCLE || currentUiState == UI_STATE_VERTICAL_PILL) {
                            dockX = floatingParams.x; dockY = floatingParams.y;
                        }
                        try {
                            FishOverlayService.this.windowManager.updateViewLayout(
                                    FishOverlayService.this.rootContainer,
                                    FishOverlayService.this.floatingParams
                            );
                        } catch (Throwable ignored) {
                        }
                        return true;

                    default:
                        return false;
                }
            }
        });
    }

    private class ScreenCanvasOverlayView extends FrameLayout {
        private int pressedBlock = -1;
        private float gestureStartX;
        private final List<SentenceMap> maps = new ArrayList<>();
        private int resumeAt = -1, preview = -1;
        private final RectF resumeBtn = new RectF();
        private float gestureStartY;
        private boolean swiped;
        private boolean toolbarBelow;
        private final Paint glass = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint edge = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint lettering = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF bannerRect = new RectF();
        private final RectF readAllBtnRect = new RectF();
        private final RectF closeScanBtnRect = new RectF();
        private final RectF frame = new RectF();
        private final int[] origin = new int[2];
        private final float density = getResources().getDisplayMetrics().density;
        private final List<RectF> frames = new ArrayList<>();
        private final boolean dark;
        private android.graphics.Shader shine;

        ScreenCanvasOverlayView(Context context) {
            super(context);
            setWillNotDraw(false);
            resumeAt = bookmark.find(scanScope,sentenceKeys,android.os.SystemClock.elapsedRealtime());
            for (FishAccessibilityService.ScreenBlock block : currentBlocks) {
                SentenceMap map = SentenceMap.align(block.sentences,block.words);
                maps.add(map != null ? map : estimate(block));
            }
            dark = (getResources().getConfiguration().uiMode & android.content.res.Configuration.UI_MODE_NIGHT_MASK)
                    == android.content.res.Configuration.UI_MODE_NIGHT_YES;
            lettering.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
            lettering.setTextAlign(Paint.Align.CENTER);
            edge.setStyle(Paint.Style.STROKE);
            edge.setStrokeCap(Paint.Cap.ROUND);
        }

        // Accessibility often exposes only the enclosing paragraph. Estimate the
        // visual wrap from measured character widths when word alignment fails.
        private SentenceMap estimate(FishAccessibilityService.ScreenBlock b) {
            Rect r = b.bounds;
            SentenceMap result = new SentenceMap();
            if (b.sentences.size() == 1) {
                result.rows.add(java.util.Collections.singletonList(
                    new SentenceMap.Box(b.text,r.left,r.top,r.right,r.bottom)));
                return result;
            }
            android.text.TextPaint paint = new android.text.TextPaint(Paint.ANTI_ALIAS_FLAG);
            String text = android.text.TextUtils.join(" ",b.sentences);
            float low = 5*density, high = 45*density;
            android.text.StaticLayout layout = null;
            for (int step=0;step<9;step++) {
                float size = (low+high)/2;
                paint.setTextSize(size);
                layout = android.text.StaticLayout.Builder.obtain(text,0,text.length(),paint,Math.max(1,r.width()))
                        .setIncludePad(false).build();
                if (layout.getHeight()>r.height()) high=size; else low=size;
            }
            int offset=0;
            for (String phrase : b.sentences) {
                List<SentenceMap.Box> rows = new ArrayList<>();
                result.rows.add(rows);
                int end=offset+phrase.length();
                int first=layout.getLineForOffset(offset), last=layout.getLineForOffset(end-1);
                for(int line=first;line<=last;line++) {
                    int left=line==first ? Math.round(layout.getPrimaryHorizontal(offset)) : 0;
                    int right=line==last && end<layout.getLineEnd(line)
                            ? Math.round(layout.getPrimaryHorizontal(end)) : Math.round(layout.getLineRight(line));
                    rows.add(new SentenceMap.Box("",r.left+left,r.top+line*r.height()/layout.getLineCount(),
                            r.left+right,r.top+(line+1)*r.height()/layout.getLineCount()));
                }
                offset=end+1;
            }
            return result;
        }

        private void layoutFrames() {
            getLocationOnScreen(origin);
            frames.clear();
            for (FishAccessibilityService.ScreenBlock block : currentBlocks) {
                RectF r = new RectF(block.bounds);
                r.offset(-origin[0], -origin[1]);
                r.inset(-dp(3), 0);
                r.left = Math.max(dp(2), r.left);
                r.right = Math.min(getWidth()-dp(2), r.right);
                frames.add(r);
            }
            // Share the gap between neighbours, leaving a sliver of clear paper.
            for (RectF r : frames) {
                float above = dp(2), below = dp(2);
                for (RectF other : frames) {
                    if (other == r || other.left >= r.right || other.right <= r.left) continue;
                    if (other.bottom <= r.top) above = Math.min(above,(r.top-other.bottom)/2f-density);
                    if (other.top >= r.bottom) below = Math.min(below,(other.top-r.bottom)/2f-density);
                }
                r.top -= above;
                r.bottom += below;
            }
        }

        private void drawGlass(Canvas c, RectF rect, boolean focus) {
            if (rect.isEmpty() || rect.bottom < 0 || rect.top > getHeight()) return;
            float radius = Math.min(dp(9), rect.height() * .32f);
            glass.setColor(focus ? 0x302DC9AD : 0x0C52B9AC);
            c.drawRoundRect(rect,radius,radius,glass);
            edge.setStrokeWidth(Math.max(1f,density * (focus ? 1.05f : .65f)));
            edge.setColor(focus ? 0xD4229E92 : dark ? 0x887BC7BF : 0x69327F79);
            c.drawRoundRect(rect,radius,radius,edge);
            frame.set(rect);
            frame.inset(density,density);
            edge.setStrokeWidth(Math.max(1f,density*.5f));
            edge.setColor(0x56FFFFFF);
            if (!frame.isEmpty()) c.drawRoundRect(frame,radius,radius,edge);
            if (focus) {
                edge.setStrokeWidth(dp(3));
                edge.setColor(0xFF229E92);
                float x = Math.max(density*2,rect.left-dp(3));
                c.drawLine(x,rect.top+radius,x,rect.bottom-radius,edge);
            }
        }

        private void drawBar(Canvas c) {
            int w = getWidth();
            int barWidth = Math.min(w - dp(20), dp(342));
            android.view.WindowInsets insets = getRootWindowInsets();
            float top = Math.max(dp(10), (insets == null ? dp(30) : insets.getSystemWindowInsetTop()) + dp(8));
            float bottom = getHeight() - (insets == null ? dp(34) : insets.getSystemWindowInsetBottom()) - dp(8);
            float y = toolbarBelow ? bottom - dp(52) : top;
            bannerRect.set((w-barWidth)/2f,y,(w+barWidth)/2f,y+dp(52));
            if (shine == null) shine = new android.graphics.LinearGradient(0,0,0,dp(52),
                    0xF1395053,0xF5183034,android.graphics.Shader.TileMode.CLAMP);
            c.save();
            c.translate(0,y);
            frame.set(bannerRect);
            frame.offset(0,-y);
            glass.setShader(shine);
            c.drawRoundRect(frame,dp(26),dp(26),glass);
            glass.setShader(null);
            edge.setColor(0x88FFFFFF);
            edge.setStrokeWidth(Math.max(1f,density*.75f));
            c.drawRoundRect(frame,dp(26),dp(26),edge);
            c.restore();
            float cy = bannerRect.centerY();
            closeScanBtnRect.set(bannerRect.right-dp(48),y,bannerRect.right,y+dp(52));
            readAllBtnRect.set(closeScanBtnRect.left-dp(92),y,closeScanBtnRect.left,y+dp(52));
            frame.set(readAllBtnRect);
            frame.inset(dp(1),dp(7));
            glass.setColor(0xFFD1F4E9);
            c.drawRoundRect(frame,dp(19),dp(19),glass);
            lettering.setColor(0xFF123F40);
            lettering.setTextSize(dp(13));
            float baseline = cy-(lettering.ascent()+lettering.descent())/2;
            c.drawText("Tout lire",readAllBtnRect.centerX(),baseline,lettering);
            lettering.setColor(Color.WHITE);
            float space = readAllBtnRect.left-bannerRect.left;
            String title = resumeAt >= 0 ? "▶ Reprendre" : "Touche une phrase";
            if (lettering.measureText(title)+dp(8)>space) title = resumeAt>=0 ? "Reprendre" : "Sélection";
            resumeBtn.setEmpty();
            if (resumeAt>=0) resumeBtn.set(bannerRect.left,y,readAllBtnRect.left,y+dp(30));
            if (space > lettering.measureText(title)) {
                c.drawText(title,bannerRect.left+space/2,baseline-dp(7),lettering);
                lettering.setTextSize(dp(10));
                lettering.setColor(0xFFD1F4E9);
                String tip = "Ici pour déplacer la barre";
                if (lettering.measureText(tip) > space-dp(8)) tip = "";
                c.drawText(tip,bannerRect.left+space/2,baseline+dp(9),lettering);
            }
            float x = closeScanBtnRect.centerX();
            edge.setStrokeWidth(1.6f*density);
            edge.setColor(0xFFFFFFFF);
            c.drawLine(x-dp(5),cy-dp(5),x+dp(5),cy+dp(5),edge);
            c.drawLine(x-dp(5),cy+dp(5),x+dp(5),cy-dp(5),edge);
        }

        @Override protected void onDraw(Canvas canvas) {
            super.onDraw(canvas);
            if (frames.size() != currentBlocks.size()) layoutFrames();
            if (currentUiState == UI_STATE_SCAN_SELECT) {
                for (RectF rect : frames) drawGlass(canvas,rect,false);
                highlight(canvas,preview>=0 ? preview : resumeAt);
                drawBar(canvas);
            } else if (currentUiState == UI_STATE_VERTICAL_PILL && activeParagraphIndex >= 0
                    && activeParagraphIndex < frames.size()) {
                highlight(canvas,activeSentence);
            }
        }

        private int hitBlock(MotionEvent event) {
            if (bannerRect.contains(event.getX(),event.getY())) return -1;
            int hit = -1;
            long smallest = Long.MAX_VALUE;
            for (int i = 0; i < currentBlocks.size(); i++) {
                Rect bounds = currentBlocks.get(i).bounds;
                long area = (long)bounds.width()*bounds.height();
                if (area < smallest && bounds.contains((int)event.getRawX(), (int)event.getRawY())) {
                    hit = i;
                    smallest = area;
                }
            }
            return hit;
        }

        private void highlight(Canvas canvas,int flat) {
            if(flat<0) return;
            for(SentenceMap map:maps) {
                if(flat>=map.rows.size()) { flat-=map.rows.size(); continue; }
                glass.setColor(dark ? 0x6259E7CA : 0x4636CEB2);
                edge.setColor(dark ? 0xEE74FFDF : 0xDA128375);
                edge.setStrokeWidth(Math.max(1,density));
                for(SentenceMap.Box box:map.rows.get(flat)) {
                    frame.set(box.left-origin[0],box.top-origin[1],box.right-origin[0],box.bottom-origin[1]);
                    canvas.drawRoundRect(frame,dp(4),dp(4),glass);
                    canvas.drawLine(frame.left,frame.bottom,frame.right,frame.bottom,edge);
                }
                return;
            }
        }

        private int sentenceAt(MotionEvent event) {
            int block=hitBlock(event);
            if(block<0 || block>=maps.size()) return -1;
            int local=maps.get(block).hit((int)event.getRawX(),(int)event.getRawY(),dp(5));
            if(local<0) return -1;
            for(int i=0;i<block;i++) local+=maps.get(i).rows.size();
            return local;
        }

        private void choose(int flat) {
            if(flat<0) return;
            for(int i=0;i<maps.size();i++) {
                int count=maps.get(i).rows.size();
                if(flat<count) {
                    readingSession.chooseStart();
                    playBlocksFromSentence(i,flat);
                    return;
                }
                flat-=count;
            }
        }

        @Override
        public boolean onTouchEvent(MotionEvent event) {
            if (FishOverlayService.this.currentUiState != UI_STATE_SCAN_SELECT) {
                return false;
            }
            int action = event.getActionMasked();
            if (action == MotionEvent.ACTION_CANCEL) { preview=-1; invalidate(); return true; }
            if (action == MotionEvent.ACTION_DOWN) {
                gestureStartY = event.getRawY();
                gestureStartX = event.getRawX();
                swiped = false;
                pressedBlock = hitBlock(event);
                preview=sentenceAt(event); invalidate();
                return true;
            }
            if(action==MotionEvent.ACTION_MOVE) { preview=sentenceAt(event); invalidate(); }
            if (event.getActionMasked() == MotionEvent.ACTION_MOVE && !swiped
                    && Math.abs(event.getRawY() - gestureStartY) > dp(36)) {
                swiped = true;
                FishAccessibilityService svc = FishAccessibilityService.getInstance();
                detachScreenCanvasOverlay();
                selectionScrollRequested = true;
                if (svc != null && svc.scrollContent(event.getRawY() < gestureStartY)) {
                    scheduleSelectionRefresh();
                } else {
                    selectionScrollRequested = false;
                    collapseCommands();
                    Toast.makeText(FishOverlayService.this, "Défilez dans le document puis utilisez Nouveau scan.", Toast.LENGTH_SHORT).show();
                }
                return true;
            }
            if (event.getActionMasked() != MotionEvent.ACTION_UP || swiped) return true;
            float x = event.getX();
            float y = event.getY();

            preview=-1; invalidate();
            if (Math.abs(event.getRawX()-gestureStartX)>dp(14)) return true;
            if (resumeBtn.contains(x,y)) { choose(resumeAt); return true; }
            if (this.closeScanBtnRect.contains(x, y)) {
                readingSession.pause();
                detachScreenCanvasOverlay();
                collapseCommands();
                return true;
            }
            if (this.readAllBtnRect.contains(x, y)) {
                FishOverlayService.this.startReadingFromParagraph(0);
                return true;
            }

            if (bannerRect.contains(x,y)) {
                toolbarBelow = !toolbarBelow;
                invalidate();
                return true;
            }

            int selected = hitBlock(event);
            if (selected != pressedBlock) return true;
            if (selected >= 0) {
                choose(sentenceAt(event));
            }
            // Tapping blank space must never choose an arbitrary nearby paragraph.
            return true;
        }
    }

    private int dp(int value) {
        return Math.round(TypedValue.applyDimension(
                TypedValue.COMPLEX_UNIT_DIP,
                value,
                getResources().getDisplayMetrics()
        ));
    }

    @Override
    public void onConfigurationChanged(android.content.res.Configuration configuration) {
        super.onConfigurationChanged(configuration);
        stopReadingAndResetToCircle();
    }

    @Override
    public void onDestroy() {
        running = null;
        destroyed = true;
        scanSession.cancel();
        mainHandler.removeCallbacksAndMessages(null);
        FishAccessibilityService.setScreenListener(null);
        if (this.pulseAnimator != null) {
            try {
                this.pulseAnimator.cancel();
            } catch (Throwable ignored) {
            }
        }
        detachScreenCanvasOverlay();
        if (this.voiceEngine != null) {
            this.voiceEngine.discardPrepared();
            this.voiceEngine.shutdown();
        }
        if (this.rootContainer != null && this.windowManager != null) {
            try {
                this.windowManager.removeView(this.rootContainer);
            } catch (Throwable ignored) {
            }
            this.rootContainer = null;
        }
        super.onDestroy();
    }
}


