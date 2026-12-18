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
import android.widget.ImageView;
import android.graphics.drawable.Drawable;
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

    private ImageView waveView;
    private boolean speaking;
    private TextView statusHeaderTextView;
    private ImageView playPauseConfigBtn;
    private static FishOverlayService running;
    static void enterReader(){
        FishOverlayService active=running;
        if(active!=null && !active.destroyed && (active.readingSession.hasDocument() || active.scanSession.isPending()))
            active.stopReadingAndResetToCircle();
    }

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
        visibleKeys.clear();
        for (FishAccessibilityService.ScreenBlock b : currentBlocks)
            for (String phrase : b.sentences){
                visibleKeys.add(SentenceMap.key(phrase));
                sentenceKeys.add(SentenceMap.Bookmark.digest(SentenceMap.key(phrase)));
            }
    }



    private ValueAnimator pulseAnimator;
    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private final ScanSession scanSession = new ScanSession();
    private final ReadingSession readingSession = new ReadingSession();
    private TextView diagnosticText;
    private TextView voicePickerButton, speedPickerButton;
    private int dockX, dockY;
    private boolean commanded,downRequested,autoRequested,nativeRequest,gestureTried,realign;
    private Rect requestAnchor;
    private Runnable timeout;
    private long pageWaitStart;
    private final List<String> visibleKeys=new ArrayList<>();
    private String appliedTheme = "";
    private String sourcePackage = "";
    private final PageFollow follow = new PageFollow();
    private AdvanceButton advance;
    private int sessionMode=-1;
    private boolean systemSurface, pausedBetweenPages, terminalPage, movedPage;
    private final List<String> pageText=new ArrayList<>();
    private final Runnable panelCheck=this::checkPanel;
    private Runnable pendingScrollScan;
    private boolean destroyed;

    @Override
    public void onCreate() {
        super.onCreate();
        this.windowManager = (WindowManager) getSystemService(Context.WINDOW_SERVICE);
        ReaderMetrics.init(this);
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
                if (voiceEngine.getCurrentIndex()+1==voiceEngine.getTotalSentences()) {
                    bookmark.clear();
                    if(follow.pending()){
                        follow.endOfAudio();
                        pageWaitStart=ReaderMetrics.now();
                    }
                    else readingSession.pause();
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
                            .newInstance(CHANNEL_ID, "Vespr Vox — Bulle & Lecture d’écran", 2);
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
            builder.setContentTitle("Vespr Vox actif")
                    .setContentText("Touchez la bulle pour scanner l’écran et choisir une phrase")
                    .setSmallIcon(R.drawable.ic_vespr)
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
        FrameLayout circle = new BubbleIcon(this, diameter);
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
        GradientDrawable shell = new GradientDrawable();
        shell.setCornerRadius(dp(24));
        shell.setColor(getColor(R.color.vespr_teal));
        pill.setBackground(shell);
        pill.setElevation(dp(6));

        // Separate touch targets keep the divider and the controls from overlapping.
        waveView = pillButton(R.drawable.ic_waves, "Mettre en pause", () -> {
            if (voiceEngine.getTotalSentences() > 0 || follow.waiting() || pausedBetweenPages) togglePlayback();
            else onIdleCircleTapped();
        });
        playbackButton = waveView;
        pill.addView(waveView);
        View divider = new View(this);
        divider.setBackgroundColor(getColor(R.color.ic_launcher_background));
        pill.addView(divider, new LinearLayout.LayoutParams(dp(26), Math.max(1, dp(1))));
        pill.addView(pillButton(R.drawable.ic_chevron_up, "Ouvrir les commandes de lecture",
                () -> switchUiState(UI_STATE_CONFIG_PANEL)));
        return pill;
    }

    private ImageView pillButton(int image, String label, Runnable tap) {
        ImageView button = new ImageView(this);
        button.setLayoutParams(new LinearLayout.LayoutParams(dp(48), dp(48)));
        button.setScaleType(ImageView.ScaleType.CENTER);
        button.setImageResource(image);
        button.setColorFilter(getColor(R.color.ic_launcher_background));
        button.setContentDescription(label);
        attachDragAndClickListener(button, tap);
        return button;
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
        ImageView close = iconButton(R.drawable.ic_close, "Réduire les commandes", this::collapseCommands);
        close.setLayoutParams(new LinearLayout.LayoutParams(dp(48), dp(48)));
        header.addView(close);
        panel.addView(header);

        LinearLayout transport = new LinearLayout(this);
        transport.addView(iconButton(R.drawable.ic_text, "Choisir une autre phrase", this::showParagraphSelection));
        transport.addView(iconButton(R.drawable.ic_previous, "Phrase précédente", () -> voiceEngine.previousSentence()));
        playPauseConfigBtn = iconButton(R.drawable.ic_play, "Lire", this::togglePlayback);
        playPauseConfigBtn.setColorFilter(getColor(R.color.ic_launcher_background));
        playPauseConfigBtn.setBackground(tile(true));
        transport.addView(playPauseConfigBtn);
        transport.addView(iconButton(R.drawable.ic_next, "Phrase suivante", () -> voiceEngine.nextSentence()));
        panel.addView(transport);

        LinearLayout options = new LinearLayout(this);
        voicePickerButton = compactButton(R.drawable.ic_voice, "Voix", "Choisir la voix", () -> {
            android.widget.PopupMenu menu = new android.widget.PopupMenu(this, voicePickerButton);
            List<FishVoiceEngine.VoiceSpec> voices = voiceEngine.voices();
            voices.removeIf(spec -> !VoicePacks.ready(this,spec.pocket()));
            if (voices.isEmpty()) {
                Toast.makeText(this, "Télécharge une voix dans Vespr Vox → Voix.", Toast.LENGTH_SHORT).show();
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
        speedPickerButton = compactButton(R.drawable.ic_speed, "1×", "Choisir la vitesse", () -> {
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
        actions.addView(compactButton(R.drawable.ic_scan, "Scanner", "Scanner un nouveau document", () -> beginScreenScan()));
        actions.addView(compactButton(R.drawable.ic_clipboard, "Texte copié", "Lire le texte copié", this::readCopiedOrSelectedTextWithFocus));
        panel.addView(actions);
        LinearLayout finish = new LinearLayout(this);
        finish.addView(compactButton(R.drawable.ic_stop, "Terminer la session", "Terminer la session", this::endSession));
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
            TextView inspect=compactButton(R.drawable.ic_compare, "Comparer le texte", "Comparer la phrase et la prononciation", () -> {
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

    private Drawable tile(boolean active) {
        GradientDrawable shape = new GradientDrawable();
        shape.setCornerRadius(dp(13));
        shape.setColor(getColor(active ? R.color.vespr_teal : R.color.vespr_tile));
        return new android.graphics.drawable.RippleDrawable(
                android.content.res.ColorStateList.valueOf(active ? 0x36FFFFFF : 0x231F5759), shape, null);
    }

    private void setupTile(View button, String description, Runnable action) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, dp(48), 1);
        lp.setMargins(dp(3), dp(3), dp(3), dp(3));
        button.setLayoutParams(lp);
        button.setBackground(tile(false));
        button.setContentDescription(description);
        button.setTooltipText(description);
        button.setOnClickListener(v -> action.run());
    }

    private ImageView iconButton(int image, String description, Runnable action) {
        ImageView button = new ImageView(this);
        setupTile(button, description, action);
        button.setScaleType(ImageView.ScaleType.CENTER);
        button.setImageResource(image);
        return button;
    }

    private TextView compactButton(int image, String text, String description, Runnable action) {
        TextView button = new TextView(this);
        setupTile(button, description, action);
        button.setText(text);
        button.setSingleLine();
        button.setEllipsize(TextUtils.TruncateAt.END);
        button.setTextSize(13);
        button.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        button.setTextColor(getColor(R.color.vespr_teal));
        button.setGravity(Gravity.CENTER);
        button.setPaddingRelative(dp(10), 0, dp(8), 0);
        button.setCompoundDrawablesRelativeWithIntrinsicBounds(image, 0, 0, 0);
        button.setCompoundDrawablePadding(dp(5));
        return button;
    }

    private String speedLabel(float speed) {
        return String.format(Locale.ROOT, "%.2f", speed).replaceAll("0+$", "").replaceAll("\\.$", "")
                .replace('.', ',') + "×";
    }

    private void refreshCompactPickers() {
        if (voicePickerButton != null) {
            String voice = voiceEngine.getSelectedVoice().label;
            voicePickerButton.setText(voice);
            voicePickerButton.setContentDescription("Choisir la voix, " + voice);
        }
        if (speedPickerButton != null) {
            String speed = speedLabel(voiceEngine.getSpeedMultiplier());
            speedPickerButton.setText(speed);
            speedPickerButton.setContentDescription("Choisir la vitesse, " + speed);
        }
    }

    private void collapseCommands() {
        switchUiState(readingSession.hasDocument() ? UI_STATE_VERTICAL_PILL : UI_STATE_IDLE_CIRCLE);
    }

    private void togglePlayback() {
        if(follow.waiting()) {
            cancelTurn();
            pausedBetweenPages=true;
            readingSession.pause();
            updateUiFromEngine(false,false,0,0,"","",1,-1);
            return;
        }
        if(pausedBetweenPages) {
            pausedBetweenPages=false;
            readingSession.play();
            if(validPage(FishAccessibilityService.getInstance())) {
                schedulePage();
                follow.endOfAudio();
                updateUiFromEngine(false,false,0,0,"","",1,-1);
            } else readingSession.pause();
            return;
        }
        cancelCapture();
        if(voiceEngine.isPlaying()){
            readingSession.pause();
            voiceEngine.pause();
        } else if(voiceEngine.getTotalSentences()>0){
            readingSession.play();
            voiceEngine.resume();
            if(movedPage && mode()!=ContinuousReading.SCREEN && validPage(FishAccessibilityService.getInstance()))
                schedulePage();
        } else if(!currentBlocks.isEmpty()) startReadingFromParagraph(0);
        else beginScreenScan();
    }

    private void showParagraphSelection() {
        cancelCapture();
        if (movedPage || currentBlocks.isEmpty() || currentBlocks.get(0).bounds.isEmpty()) { beginScreenScan(); return; }
        readingSession.pause();
        voiceEngine.pause();
        switchUiState(UI_STATE_SCAN_SELECT);
        attachInteractiveScanCanvas();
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
        if(state==UI_STATE_VERTICAL_PILL && voiceEngine.isPlaying()) mainHandler.post(this::prepareTurn);
        refreshAdvance();
        updateWaveAnimation();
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
            if (!follow.pending()) cancelCapture();
            switchUiState(UI_STATE_CONFIG_PANEL);
            refreshCompactPickers();
        } else beginScreenScan();
    }

    static int preferredMode(android.content.SharedPreferences prefs) {
        int legacy=prefs.contains("scan_after_scroll")
                ? (prefs.getBoolean("scan_after_scroll",false)?ContinuousReading.MANUAL:ContinuousReading.SCREEN)
                : ContinuousReading.ASSISTED;
        return prefs.getInt(ContinuousReading.KEY,legacy);
    }

    private int mode(){
        return sessionMode>=0 ? sessionMode : preferredMode(getSharedPreferences("fish_reader_prefs",MODE_PRIVATE));
    }

    private void refreshAdvance(){
        boolean playing=voiceEngine!=null && voiceEngine.isPlaying() && currentUiState==UI_STATE_VERTICAL_PILL;
        boolean show=!destroyed && !systemSurface && !scanSession.isPending()
                && readingSession.hasScreenSource() && !sourcePackage.isEmpty()
                && (currentUiState==UI_STATE_VERTICAL_PILL || currentUiState==UI_STATE_SCAN_SELECT && (screenCanvasAttached || follow.pending()))
                && getSharedPreferences("fish_reader_prefs",MODE_PRIVATE).getBoolean("show_arrows",true)
                && canDrawOverlays();
        if(advance==null && show) advance=new AdvanceButton(this,()->navigate(false),()->navigate(true),this::toggleAuto);
        if(advance!=null) advance.display(show,mode()==ContinuousReading.AUTO,follow.pending(),playing);
    }

    private boolean sameWindow(FishAccessibilityService svc){
        return !destroyed && !MainActivity.visible && !BookActivity.visible && svc!=null && !systemSurface
                && !svc.systemPanelVisible() && readingSession.matches(svc.getDocumentScope())
                && sourcePackage.equals(svc.getForegroundPackage());
    }

    private void scrollRefused(){
        boolean fallback=getSharedPreferences("fish_reader_prefs",MODE_PRIVATE).getBoolean("swipe_fallback",false);
        Toast.makeText(this,fallback?"Impossible de défiler ici. Vérifie la limite de la page.":
                "Défilement refusé. Essaie le glissement de secours dans Réglages.",Toast.LENGTH_LONG).show();
    }

    private void navigate(boolean forward){
        if(follow.pending() || scanSession.isPending()) return;
        FishAccessibilityService svc=FishAccessibilityService.getInstance();
        if(!sameWindow(svc)){
            Toast.makeText(this,"Fenêtre non reconnue. Relance le scan dans le document.",Toast.LENGTH_SHORT).show();
            return;
        }
        if(!forward && mode()==ContinuousReading.AUTO) sessionMode=ContinuousReading.ASSISTED;
        if(forward && mode()==ContinuousReading.SCREEN && voiceEngine.isPlaying())
            sessionMode=ContinuousReading.ASSISTED;
        requestMovement(svc,forward,false);
    }

    private void requestMovement(FishAccessibilityService svc,boolean forward,boolean automatic){
        // A tap is a viewport request. It never pauses or replaces the voice queue.
        boolean selecting=currentUiState==UI_STATE_SCAN_SELECT;
        if(selecting) detachScreenCanvasOverlay();
        int index=activeParagraphIndex>=0 && activeParagraphIndex<currentBlocks.size()
                ?activeParagraphIndex:currentBlocks.size()/2;
        Rect anchor=currentBlocks.isEmpty()?null:currentBlocks.get(index).bounds;
        FishAccessibilityService.Request request=svc.scrollContent(anchor,scanScope,forward,!automatic,false);
        if(request==FishAccessibilityService.Request.REFUSED){
            if(automatic) sessionMode=ContinuousReading.ASSISTED;
            if(selecting) attachInteractiveScanCanvas();
            ReaderMetrics.record(ReaderMetrics.Event.REFUSED);
            refreshAdvance();
            scrollRefused();
            return;
        }
        commanded=true;
        downRequested=forward;
        autoRequested=automatic;
        nativeRequest=request==FishAccessibilityService.Request.NATIVE;
        gestureTried=!nativeRequest;
        requestAnchor=anchor;
        schedulePage();
    }

    private void toggleAuto(){
        if(follow.pending() || !voiceEngine.isPlaying()) return;
        boolean auto=mode()!=ContinuousReading.AUTO;
        sessionMode=auto?ContinuousReading.AUTO:ContinuousReading.ASSISTED;
        Toast.makeText(this,auto?"Défilement automatique activé":"Défilement assisté",Toast.LENGTH_SHORT).show();
        refreshAdvance();
        if(auto) prepareTurn();
    }

    private void cancelTurn(){
        if(timeout!=null) mainHandler.removeCallbacks(timeout);
        if(pendingScrollScan!=null) mainHandler.removeCallbacks(pendingScrollScan);
        timeout=pendingScrollScan=null;
        commanded=gestureTried=nativeRequest=autoRequested=false;
        requestAnchor=null;
        follow.cancel();
        refreshAdvance();
    }

    private void resetRun(){
        terminalPage=movedPage=pausedBetweenPages=false;
        realign=false;
        pageWaitStart=0;
        visibleKeys.clear();
        pageText.clear();
        cancelTurn();
    }

    private boolean validPage(FishAccessibilityService svc) {
        return !destroyed && svc!=null && mode()!=ContinuousReading.SCREEN && !systemSurface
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
    private void limitPage(List<FishAccessibilityService.ScreenBlock> blocks,int start,int sentence) {
        FishAccessibilityService svc=FishAccessibilityService.getInstance();
        if(!validPage(svc)) return;
        int end=svc.endMarkerBelow(blocks.get(start).bounds.top);
        if(end!=Integer.MAX_VALUE) terminalPage=true;
        for(int i=start;i<blocks.size();i++) {
            FishAccessibilityService.ScreenBlock b=blocks.get(i);
            if(i>start && b.bounds.top>=end) {
                blocks.subList(i,blocks.size()).clear();
                break;
            }
            for(int k=i==start?sentence+1:0;k<b.sentences.size();k++) {
                if(!ContinuousReading.boundary(b.sentences.get(k))) continue;
                terminalPage=true;
                if(k>0) {
                    FishAccessibilityService.ScreenBlock head=new FishAccessibilityService.ScreenBlock(
                            b.text,b.bounds,b.sentences.subList(0,k));
                    head.words.addAll(b.words);
                    blocks.set(i,head);
                }
                blocks.subList(k==0?i:i+1,blocks.size()).clear();
                return;
            }
        }
    }

    private void prepareTurn(){
        if(mode()==ContinuousReading.AUTO && voiceEngine.getTotalSentences()-voiceEngine.getCurrentIndex()<=3)
            advancePage(true);
    }

    private void advancePage(boolean automatic){
        if(MainActivity.visible || BookActivity.visible)return;
        if(follow.pending() || terminalPage || movedPage || currentBlocks.isEmpty() || pageText.isEmpty()
                || !voiceEngine.isPlaying() || currentUiState!=UI_STATE_VERTICAL_PILL) return;
        FishAccessibilityService svc=FishAccessibilityService.getInstance();
        if(!validPage(svc)) return;
        Rect anchor=currentBlocks.get(currentBlocks.size()-1).bounds;
        if(anchor.isEmpty()) return;
        if(automatic){
            List<String> rest=svc.accessibleRemainder(anchor,pageText);
            if(rest!=null){
                for(int i=0;i<rest.size();i++){
                    if(ContinuousReading.boundary(rest.get(i))){ rest.subList(i,rest.size()).clear(); break; }
                }
                terminalPage=true;
                if(!rest.isEmpty()) voiceEngine.appendBlocks(java.util.Collections.singletonList(
                        new FishAccessibilityService.ScreenBlock(TextUtils.join(" ",rest),new Rect(),rest)));
                refreshAdvance();
                return;
            }
        }
        requestMovement(svc,true,automatic);
    }

    private Viewport snapshot(List<FishAccessibilityService.ScreenBlock> blocks){
        Viewport view=new Viewport();
        for(FishAccessibilityService.ScreenBlock block:blocks)
            for(String sentence:block.sentences) view.add(sentence,block.bounds.top);
        return view;
    }

    private void schedulePage(){
        movedPage=true;
        detachScreenCanvasOverlay();
        activeSentence=activeParagraphIndex=-1;
        int token=follow.moved();
        refreshAdvance();
        if(pendingScrollScan!=null) mainHandler.removeCallbacks(pendingScrollScan);
        if(timeout!=null) mainHandler.removeCallbacks(timeout);
        pendingScrollScan=()->{
            if(!follow.current(token) || systemSurface) return;
            FishAccessibilityService svc=FishAccessibilityService.getInstance();
            if(!sameWindow(svc)){ failedPage(token); return; }
            refreshAdvance();
            svc.captureScreen(new FishAccessibilityService.CaptureCallback(){
                public void onFailure(String message){failedPage(token);}
                public void onCaptured(List<FishAccessibilityService.ScreenBlock> blocks){
                    if(!follow.current(token) || systemSurface) return;
                    if(!sameWindow(svc) || blocks.isEmpty()){ failedPage(token); return; }
                    matchPage(token,svc,blocks);
                }
            });
        };
        long delay=commanded?(gestureTried?680:470):350;
        mainHandler.postDelayed(pendingScrollScan,delay);
        timeout=()->{ if(!systemSurface) failedPage(token); };
        mainHandler.postDelayed(timeout,15000);
    }

    private void matchPage(int token,FishAccessibilityService svc,List<FishAccessibilityService.ScreenBlock> blocks){
        List<String> flat=flatten(blocks);
        String id=signature(flat);
        int movement=snapshot(currentBlocks).movement(snapshot(blocks),dp(6));
        if(movement==Viewport.UNKNOWN) ReaderMetrics.record(ReaderMetrics.Event.UNKNOWN);
        else ReaderMetrics.record(ReaderMetrics.Event.MOVE,movement);
        boolean stationary=movement==0 || movement==Viewport.UNKNOWN && id.equals(signature(flatten(currentBlocks)));
        if(stationary){
            ReaderMetrics.record(ReaderMetrics.Event.STATIONARY);
            if(Viewport.retry(movement,commanded && nativeRequest,gestureTried) && sameWindow(svc)){
                gestureTried=true;
                if(svc.scrollContent(requestAnchor,scanScope,downRequested,!autoRequested,true)
                        ==FishAccessibilityService.Request.GESTURE){
                    schedulePage();
                    return;
                }
            }
            if(commanded){
                if(autoRequested) sessionMode=ContinuousReading.ASSISTED;
                Toast.makeText(this,"Page immobile. Essaie de faire glisser le texte.",Toast.LENGTH_SHORT).show();
            }
            finishViewport(blocks);
            return;
        }
        boolean backwards=commanded && !downRequested || movement!=Viewport.UNKNOWN && movement<0;
        if(backwards) {
            if(mode()==ContinuousReading.AUTO) sessionMode=ContinuousReading.ASSISTED;
            ReaderMetrics.record(ReaderMetrics.Event.BACK);
        }
        // Reposition even on an old page. Only the unseen end can extend speech.
        if(backwards || !validPage(svc) || terminalPage || pageText.isEmpty()
                || !follow.unseen(id) || (!voiceEngine.isPlaying() && !follow.waiting())){
            finishViewport(blocks);
            return;
        }
        ContinuousReading.Cut cut=ContinuousReading.screenContinuation(pageText,flat);
        if(cut==null){
            ReaderMetrics.record(ReaderMetrics.Event.UNMATCHED);
            if(mode()==ContinuousReading.AUTO) sessionMode=ContinuousReading.ASSISTED;
            finishViewport(blocks);
            Toast.makeText(this,"Suite incertaine. Remonte un peu pour retrouver le passage.",Toast.LENGTH_SHORT).show();
            return;
        }
        int anchor=cut.sentence-(cut.offset==0?1:0);
        int y=0;
        for(FishAccessibilityService.ScreenBlock b:blocks){
            if(anchor<b.sentences.size()){ y=b.bounds.top; break; }
            anchor-=b.sentences.size();
        }
        List<FishAccessibilityService.ScreenBlock> tail=sliceBlocks(blocks,cut.sentence,cut.offset);
        if(tail.isEmpty() || ContinuousReading.boundary(tail.get(0).sentences.get(0))
                || svc.endMarkerBelow(y)<=tail.get(0).bounds.top){
            terminalPage=true;
            finishViewport(blocks);
            return;
        }
        boolean drained=follow.waiting();
        if(!follow.accept(token,id)) return;
        limitPage(tail,0,0);
        List<String> added=flatten(tail);
        pageText.addAll(added);
        if(pageText.size()>12) pageText.subList(0,pageText.size()-12).clear();
        ReaderMetrics.record(ReaderMetrics.Event.JOIN,added.size());
        // Keep the whole viewport, including sentences still being played.
        finishViewport(blocks);
        if(drained){
            attachInteractiveScanCanvas();
            convertCanvasToPassThroughHighlight();
            voiceEngine.speakBlocksFromParagraph(tail,0,0);
        }
        else voiceEngine.appendBlocks(tail);
    }

    private void finishViewport(List<FishAccessibilityService.ScreenBlock> blocks){
        boolean waiting=follow.waiting();
        if(waiting) readingSession.pause();
        cancelTurn();
        if(pageWaitStart!=0){
            ReaderMetrics.record(ReaderMetrics.Event.WAIT,ReaderMetrics.now()-pageWaitStart);
            pageWaitStart=0;
        }
        currentBlocks=new ArrayList<>(blocks);
        indexScan(scanScope);
        movedPage=false;
        realign=true;
        if(currentUiState==UI_STATE_SCAN_SELECT){
            attachInteractiveScanCanvas();
        } else if(voiceEngine.getTotalSentences()>0){
            attachInteractiveScanCanvas();
            convertCanvasToPassThroughHighlight();
            if(currentUiState==UI_STATE_CONFIG_PANEL && screenCanvasView!=null) screenCanvasView.setVisibility(View.INVISIBLE);
            updatePosition(voiceEngine.getCurrentIndex(),voiceEngine.isPlaying());
        } else if(waiting) updateUiFromEngine(false,false,0,0,"","",1,-1);
        refreshAdvance();
    }

    private void failedPage(int token){
        if(!follow.current(token)) return;
        boolean waiting=follow.waiting();
        if(mode()==ContinuousReading.AUTO) sessionMode=ContinuousReading.ASSISTED;
        cancelTurn();
        if(waiting){
            readingSession.pause();
            updateUiFromEngine(false,false,0,0,"","",1,-1);
        }
        if(currentUiState==UI_STATE_SCAN_SELECT) stopReadingAndResetToCircle();
        Toast.makeText(this,"Scan indisponible. Utilise Nouveau scan pour réessayer.",Toast.LENGTH_SHORT).show();
    }

    private void cancelCapture() {
        cancelTurn();
        pageWaitStart=0;
        pausedBetweenPages=false;
        scanSession.cancel();
        if (rootContainer != null) rootContainer.setVisibility(View.VISIBLE);
        refreshAdvance();
    }

    private void beginScreenScan() {
        FishAccessibilityService svc = FishAccessibilityService.getInstance();
        if (svc == null) { showScanFailure("Activez Vespr Vox dans Accessibilité pour scanner."); return; }
        if (svc.systemPanelVisible()) { suspendCaptureForPanel(); return; }
        final String expectedScope = svc.getDocumentScope();
        if (getPackageName().equals(svc.getForegroundPackage()) || svc.getForegroundPackage().isEmpty()) {
            showScanFailure("Ouvrez le document à lire dans une autre application avant de scanner.");
            return;
        }
        stopReadingAndResetToCircle();
        sourcePackage = svc.getForegroundPackage();
        final String expectedPackage = sourcePackage;
        final long token = scanSession.begin();
        {
            switchUiState(UI_STATE_SCAN_SELECT);
            if (rootContainer != null) rootContainer.setVisibility(View.GONE);
        }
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
        }, 20000L);
    }



    private void offerSelection(List<FishAccessibilityService.ScreenBlock> blocks) {
        currentBlocks=new ArrayList<>(blocks);
        indexScan(scanScope);
        activeParagraphIndex=-1;
        switchUiState(UI_STATE_SCAN_SELECT);
        attachInteractiveScanCanvas();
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

    private void checkPanel(){
        if(!systemSurface || destroyed) return;
        FishAccessibilityService svc=FishAccessibilityService.getInstance();
        if(svc==null || svc.systemPanelVisible() || ReaderNavigation.systemPanel(svc.getForegroundPackage())){
            mainHandler.postDelayed(panelCheck,500);
            return;
        }
        onScreenChanged(svc.getForegroundPackage(),false);
    }

    private void suspendCaptureForPanel(){
        systemSurface=true;
        if(follow.pending()){ follow.moved(); commanded=false; nativeRequest=false; }
        refreshAdvance();
        if(scanSession.isPending() || currentUiState==UI_STATE_SCAN_SELECT && follow.pending()){
            cancelCapture();
            collapseCommands();
        }
        mainHandler.removeCallbacks(panelCheck);
        mainHandler.postDelayed(panelCheck,500);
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
        if(systemSurface){
            systemSurface=false;
            mainHandler.removeCallbacks(panelCheck);
            if(follow.pending()) schedulePage();
            else if(voiceEngine.isPlaying()) prepareTurn();
            refreshAdvance();
        }
        if(!scrolled || !foreground.equals(packageName) || sourcePackage.isEmpty()) return;
        if(follow.pending()){ schedulePage(); return; }
        if(currentUiState==UI_STATE_SCAN_SELECT || !readingSession.hasScreenSource()) return;
        if(voiceEngine.getTotalSentences()>0 && readingSession.matches(scope)) schedulePage();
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
            // Android places the most recently added overlay on top.
            if(advance!=null) advance.display(false,false,false,false);
            this.windowManager.addView(this.screenCanvasView, this.screenCanvasParams);
            this.screenCanvasAttached = true;
            refreshAdvance();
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
                this.windowManager.removeViewImmediate(this.screenCanvasView);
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
        resetRun();
        if (readingSession.hasScreenSource()) {
            if(mode()!=ContinuousReading.SCREEN) {
                limitPage(currentBlocks,safeIdx,sentence);
                if(screenCanvasView!=null)attachInteractiveScanCanvas();
            }
            indexScan(scanScope);
            pageText.addAll(flatten(currentBlocks));
            follow.start(signature(pageText));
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
        sessionMode=-1;
        activeSentence=-1;
        resetRun();
        readingSession.clear();
        sourcePackage = "";
        scanSession.cancel();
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

    private void updatePosition(int sentIdx,boolean isPlaying){
            int local=realign?Viewport.locate(visibleKeys,voiceEngine.phraseAt(sentIdx),
                    voiceEngine.phraseAt(sentIdx-1),voiceEngine.phraseAt(sentIdx+1)):sentIdx;
            activeParagraphIndex=activeSentence=-1;
            if(local>=0 && local<sentenceKeys.size()){
                activeSentence=local;
                for(int i=0;i<currentBlocks.size();i++){
                    if(local<currentBlocks.get(i).sentences.size()){activeParagraphIndex=i; break;}
                    local-=currentBlocks.get(i).sentences.size();
                }
                if(isPlaying && readingSession.matches(scanScope))
                    bookmark.save(scanScope,sentenceKeys,activeSentence,android.os.SystemClock.elapsedRealtime());
            }
            if(screenCanvasView!=null) screenCanvasView.invalidate();
    }

    private void updateUiFromEngine(boolean isPlaying, boolean isLoading, int sentIdx, int totalSents, String currentSent, String voiceLabel, float speedMult, int paraIdx) {
        if (totalSents == 0 && !isPlaying && this.currentUiState != UI_STATE_SCAN_SELECT) {
            this.activeParagraphIndex = -1;
            detachScreenCanvasOverlay();
            if (this.currentUiState == UI_STATE_VERTICAL_PILL && !readingSession.hasDocument()) {
                switchUiState(UI_STATE_IDLE_CIRCLE);
            }
        } else if(!movedPage && !currentBlocks.isEmpty()){
            updatePosition(sentIdx,isPlaying);
        }
        refreshAdvance();
        if(isPlaying && !isLoading && mode()==ContinuousReading.AUTO && totalSents-sentIdx<=3)
            mainHandler.post(this::prepareTurn);
        if(follow.waiting()) isPlaying=true;
        if (playbackButton != null) playbackButton.setContentDescription(isPlaying
                ? "Mettre en pause" : totalSents > 0 || pausedBetweenPages ? "Reprendre la lecture" : "Ouvrir les commandes");
        speaking = isPlaying && !isLoading && !follow.waiting();
        if (waveView != null) {
            waveView.setImageResource(isPlaying ? R.drawable.ic_waves : R.drawable.ic_play);
            updateWaveAnimation();
        }

        if (statusHeaderTextView != null) {
            String status = isLoading ? "Préparation" : isPlaying ? "Lecture" : "Pause";
            statusHeaderTextView.setText(follow.waiting()?"Recherche de la suite":totalSents > 0 ? status + "  ·  " + (sentIdx + 1) + " sur " + totalSents
                    : currentBlocks.isEmpty() ? "Prêt à scanner" : currentBlocks.size() + " paragraphes");
        }

        if (this.playPauseConfigBtn != null) {
            playPauseConfigBtn.setImageResource(isPlaying ? R.drawable.ic_pause : R.drawable.ic_play);
            playPauseConfigBtn.setTooltipText(isPlaying ? "Mettre en pause" : "Lire");
            this.playPauseConfigBtn.setContentDescription(isPlaying ? "Mettre en pause" : "Lire");
        }

        refreshCompactPickers();
    }

    private void updateWaveAnimation() {
        if (waveView == null) return;
        boolean animate = speaking && currentUiState == UI_STATE_VERTICAL_PILL
                && ValueAnimator.areAnimatorsEnabled() && !destroyed;
        if (!animate) {
            if (pulseAnimator != null) pulseAnimator.cancel();
            waveView.setScaleX(1f);
            waveView.setScaleY(1f);
            waveView.setAlpha(1f);
            return;
        }
        if (pulseAnimator == null) {
            pulseAnimator = ValueAnimator.ofFloat(0f, 1f);
            pulseAnimator.setDuration(850L);
            pulseAnimator.setRepeatCount(ValueAnimator.INFINITE);
            pulseAnimator.setRepeatMode(ValueAnimator.REVERSE);
            pulseAnimator.addUpdateListener(animation -> {
                float phase = (float) animation.getAnimatedValue();
                float scale = .94f + .12f * phase;
                waveView.setScaleX(scale);
                waveView.setScaleY(scale);
                waveView.setAlpha(.78f + .22f * phase);
            });
        }
        if (!pulseAnimator.isStarted()) pulseAnimator.start();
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
                if(!block.cells.isEmpty()){
                    SentenceMap row=new SentenceMap();
                    row.rows.add(block.cells);
                    maps.add(row);
                    continue;
                }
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
                SentenceMap map=maps.get(frames.size());
                if(!block.words.isEmpty() || !block.cells.isEmpty()){
                    RectF ink=new RectF();
                    for(List<SentenceMap.Box> row:map.rows)
                        for(SentenceMap.Box box:row) ink.union(box.left,box.top,box.right,box.bottom);
                    if(!ink.isEmpty()) r.set(ink);
                }
                r.offset(-origin[0], -origin[1]);
                r.inset(-dp(3), 0);
                r.left = Math.max(dp(2), r.left);
                r.right = Math.min(getWidth()-dp(2), r.right);
                frames.add(r);
            }
            // Draw a shared contour for overlapping regions, retaining separate hit targets.
            for(int i=0;i<frames.size();i++){
                RectF r=frames.get(i);
                if(r.isEmpty())continue;
                for(int k=i+1;k<frames.size();k++){
                    RectF other=frames.get(k);
                    if(other.isEmpty() || !RectF.intersects(r,other)) continue;
                    float overlap=Math.min(r.bottom,other.bottom)-Math.max(r.top,other.top);
                    if(overlap<dp(5) && r.top<other.top){
                        float mid=(r.bottom+other.top)/2;
                        r.bottom=mid-density;
                        other.top=mid+density;
                    }else{
                        r.union(other);
                        other.setEmpty();
                    }
                }
            }
            // Share the gap between neighbours, leaving a sliver of clear paper.
            for (RectF r : frames) {
                if(r.isEmpty()) continue;
                float above = dp(2), below = dp(2);
                for (RectF other : frames) {
                    if (other.isEmpty() || other == r || other.left >= r.right || other.right <= r.left) continue;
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
            // Leave the browser title clear. Prefer a free strip between text blocks.
            float y=toolbarBelow?bottom-dp(52):Math.min(bottom-dp(52),top+dp(54));
            if(!toolbarBelow) for(float slot=y;slot<=bottom-dp(52);slot+=dp(4)){
                boolean free=true;
                for(RectF r:frames) if(!r.isEmpty() && r.bottom>slot && r.top<slot+dp(52)){free=false;break;}
                if(free){ y=slot; break; }
            }
            bannerRect.set((w-barWidth)/2f,y,(w+barWidth)/2f,y+dp(52));
            if (shine == null) shine = new android.graphics.LinearGradient(0,0,0,dp(52),
                    0xFF395053,0xFF183034,android.graphics.Shader.TileMode.CLAMP);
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
            glass.setColor(0xFFF5F3EB);
            c.drawRoundRect(frame,dp(19),dp(19),glass);
            lettering.setColor(0xFF1F5759);
            lettering.setTextSize(dp(13));
            float baseline = cy-(lettering.ascent()+lettering.descent())/2;
            c.drawText("Tout lire",readAllBtnRect.centerX(),baseline,lettering);
            lettering.setColor(Color.WHITE);
            float space = readAllBtnRect.left-bannerRect.left;
            String title = resumeAt >= 0 ? "Reprendre" : "Touche une phrase";
            if (lettering.measureText(title)+dp(8)>space) title = resumeAt>=0 ? "Reprendre" : "Sélection";
            resumeBtn.setEmpty();
            if (resumeAt>=0) resumeBtn.set(bannerRect.left,y,readAllBtnRect.left,y+dp(30));
            if (space > lettering.measureText(title)) {
                c.drawText(title,bannerRect.left+space/2,baseline-dp(7),lettering);
                lettering.setTextSize(dp(10));
                lettering.setColor(0xFFF5F3EB);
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
                navigate(event.getRawY() < gestureStartY);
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
        if(timeout!=null) mainHandler.removeCallbacks(timeout);
        if(pendingScrollScan!=null) mainHandler.removeCallbacks(pendingScrollScan);
        timeout=pendingScrollScan=null;
        commanded=gestureTried=nativeRequest=autoRequested=false;
        requestAnchor=null;
        follow.cancel();
        refreshAdvance();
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


