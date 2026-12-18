package app.fishreadv2;

import android.animation.ValueAnimator;
import android.app.Notification;
import android.app.NotificationChannel;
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
    private int sentenceBase;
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
    private ScreenMedia screenMedia;

    @Override
    public void onCreate() {
        super.onCreate();
        this.windowManager = (WindowManager) getSystemService(Context.WINDOW_SERVICE);
        ReaderMetrics.init(this);
        running = this;
        setupVoice();
        screenMedia = new ScreenMedia(this, new ScreenMedia.Controls() {
            // Headset and lock-screen commands act on the loaded reading only, never start a scan.
            public void toggle() {
                if (voiceEngine.getTotalSentences() > 0 || follow.waiting() || pausedBetweenPages) togglePlayback();
            }
            public void next() { if (voiceEngine.getTotalSentences() > 0) voiceEngine.nextSentence(); }
            public void previous() { if (voiceEngine.getTotalSentences() > 0) voiceEngine.previousSentence(); }
            public void close() { endSession(); }
            public void hidden() { showMediaNotice(false); }
        });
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
                if (screenMedia != null) {
                    screenMedia.update(isPlaying || isLoading, totalSentences > 0, currentSentence, currentSentenceIndex, totalSentences);
                    showMediaNotice(totalSentences > 0);
                }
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

    private boolean mediaNotice;

    private Notification overlayNotice(boolean media) {
        NotificationManager nm = getSystemService(NotificationManager.class);
        NotificationChannel channel = new NotificationChannel(CHANNEL_ID, "Vespr Vox — Bulle & Lecture d’écran",
                NotificationManager.IMPORTANCE_LOW);
        channel.setDescription("Maintient la bulle discrète et la surbrillance directe actives");
        if (nm != null) nm.createNotificationChannel(channel);
        Intent openApp = new Intent(this, MainActivity.class);
        openApp.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        PendingIntent pi = PendingIntent.getActivity(this, 0, openApp, PendingIntent.FLAG_IMMUTABLE);
        Notification.Builder builder = new Notification.Builder(this, CHANNEL_ID)
                .setContentTitle("Vespr Vox actif")
                .setContentText(media ? "Lecture en cours : écouteurs et écran verrouillé disponibles"
                        : "Touche la bulle pour lire la sélection ou choisir un mot")
                .setSmallIcon(R.drawable.ic_vespr)
                .setContentIntent(pi)
                .setOngoing(true);
        // Lock-screen and shade controls come from the media session on recent Android.
        if (media && screenMedia != null)
            builder.setStyle(new Notification.MediaStyle().setMediaSession(screenMedia.token()))
                    .setVisibility(Notification.VISIBILITY_PUBLIC);
        return builder.build();
    }

    private void startForegroundSafe() {
        try {
            startForeground(NOTIFICATION_ID, overlayNotice(false));
        } catch (Throwable ignored) {
        }
    }

    private void showMediaNotice(boolean media) {
        // A long-paused reading hid its player; only playing again brings it back.
        if (media && screenMedia != null && !screenMedia.active()) media = false;
        if (media == mediaNotice || destroyed) return;
        mediaNotice = media;
        try {
            NotificationManager nm = getSystemService(NotificationManager.class);
            if (nm != null) nm.notify(NOTIFICATION_ID, overlayNotice(media));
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
        transport.addView(iconButton(R.drawable.ic_text, "Choisir un passage", this::showParagraphSelection));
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
        actions.addView(compactButton(R.drawable.ic_clipboard, "Texte copié", "Lire le texte copié", this::readClipboardWithFocus));
        panel.addView(actions);
        LinearLayout finish = new LinearLayout(this);
        finish.addView(compactButton(R.drawable.ic_stop, "Terminer la session", "Terminer la session", this::endSession));
        panel.addView(finish);
        if (BuildConfig.DEBUG) {
            TextView detail=new TextView(this);
            detail.setTextColor(Color.parseColor(palette.ink));
            detail.setTextSize(13);
            detail.setPadding(dp(8),dp(4),dp(8),dp(4));
            detail.setMaxLines(16);
            detail.setVerticalScrollBarEnabled(true);
            detail.setMovementMethod(android.text.method.ScrollingMovementMethod.getInstance());
            detail.setVisibility(View.GONE);
            TextView inspect=compactButton(R.drawable.ic_compare, "Comparer le texte", "Comparer la phrase et la prononciation", () -> {
                if (detail.getVisibility()==View.VISIBLE) {
                    detail.setText("");
                    detail.setVisibility(View.GONE);
                } else {
                    // Scan first: it is what testers need. Long press copies everything.
                    detail.setText(FishAccessibilityService.lastScanReport()+"\n\n"+voiceEngine.diagnostic());
                    Toast.makeText(this,"Appui long sur ce bouton : copier le rapport complet",Toast.LENGTH_SHORT).show();
                    detail.scrollTo(0,0);
                    detail.setVisibility(View.VISIBLE);
                }
                positionFloatingWindow();
            });
            inspect.setOnLongClickListener(v -> {
                // Paste this report in a test note: it shows exactly what was read and in which order.
                android.content.ClipboardManager clip=(android.content.ClipboardManager)getSystemService(CLIPBOARD_SERVICE);
                if(clip!=null) clip.setPrimaryClip(android.content.ClipData.newPlainText("Rapport Vespr Vox",
                        FishAccessibilityService.lastScanReport()+"\n\n"+voiceEngine.diagnostic()));
                Toast.makeText(this,"Rapport de scan copié",Toast.LENGTH_SHORT).show();
                return true;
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
                && !(currentUiState==UI_STATE_SCAN_SELECT && screenCanvasView!=null && screenCanvasView.hasRange())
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

    /** In selection mode the reader's own swipe moves the page, then the screen is read again. */
    private void followSwipe(int x,int fromY,int toY,long duration){
        if(follow.pending() || scanSession.isPending()) return;
        FishAccessibilityService svc=FishAccessibilityService.getInstance();
        if(!sameWindow(svc)){
            Toast.makeText(this,"Fenêtre non reconnue. Relance le scan dans le document.",Toast.LENGTH_SHORT).show();
            return;
        }
        boolean forward=toY<fromY;
        int index=activeParagraphIndex>=0 && activeParagraphIndex<currentBlocks.size()
                ?activeParagraphIndex:currentBlocks.size()/2;
        Rect anchor=currentBlocks.isEmpty()?null:currentBlocks.get(index).bounds;
        // The overlay must be gone before Android delivers the replayed touch.
        detachScreenCanvasOverlay();
        mainHandler.postDelayed(()->{
            if(destroyed || currentUiState!=UI_STATE_SCAN_SELECT) return;
            if(svc.replaySwipe(scanScope,x,fromY,toY,duration)==FishAccessibilityService.Request.REFUSED){
                // Pages without room to move still accept the usual scroll request.
                requestMovement(svc,forward,false);
                return;
            }
            commanded=true;
            downRequested=forward;
            autoRequested=false;
            nativeRequest=false;
            gestureTried=true;
            requestAnchor=anchor;
            schedulePage();
        },90L);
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
        sentenceBase=0;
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
            svc.captureScreen(currentUiState==UI_STATE_SCAN_SELECT,new FishAccessibilityService.CaptureCallback(){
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
        String selected=svc.selectedNow(expectedScope);
        stopReadingAndResetToCircle();
        if(!SpokenText.clean(selected).trim().isEmpty()){
            ReaderMetrics.record(ReaderMetrics.Event.SELECTION);
            readingSession.load("");
            switchUiState(UI_STATE_VERTICAL_PILL);
            voiceEngine.speakText(selected);
            return;
        }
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
            svc.captureScreen(currentUiState==UI_STATE_SCAN_SELECT,new FishAccessibilityService.CaptureCallback() {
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
        if(!readingSession.hasScreenSource()) return;
        if(currentUiState==UI_STATE_SCAN_SELECT){
            if(screenCanvasAttached && readingSession.matches(scope))schedulePage();
            return;
        }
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
            this.screenCanvasView.menu.setVisibility(View.GONE);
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

    private void readClipboardWithFocus() {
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
                if (!TextUtils.isEmpty(text)) {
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
                    voiceEngine.phraseAt(sentIdx-1),voiceEngine.phraseAt(sentIdx+1)):sentIdx+sentenceBase;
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
        private final WordSelection selection=new WordSelection();
        private final int[] origin=new int[2];
        private final Paint paint=new Paint(Paint.ANTI_ALIAS_FLAG);
        private final LinearLayout menu;
        private final TextView play,resume,close;
        private final int resumeAt;
        private int first=-1,last=-1,anchor=-1,pressed=-1;
        private int clipStart=0,clipEnd=-1;
        private int x0,y0,shiftX,shiftY;
        private long downAt;
        private boolean moved,dragging,swiping,below=true;
        private final Runnable hold=()->{
            if(pressed<0 || moved || !picking())return;
            anchor=first=last=pressed;
            dragging=true;
            updateMenu();
            performHapticFeedback(android.view.HapticFeedbackConstants.LONG_PRESS);
            refreshAdvance();
            invalidate();
        };

        ScreenCanvasOverlayView(Context context){
            super(context);
            setWillNotDraw(false);
            resumeAt=bookmark.find(scanScope,sentenceKeys,android.os.SystemClock.elapsedRealtime());
            for(FishAccessibilityService.ScreenBlock b:currentBlocks) selection.add(b.sentences,b.words);
            menu=new LinearLayout(context);
            GradientDrawable bg=new GradientDrawable();
            bg.setColor(0xFA1F5759);
            bg.setCornerRadius(dp(25));
            bg.setStroke(dp(1),0xAAF5F3EB);
            menu.setBackground(bg);
            menu.setElevation(dp(4));
            resume=button("Reprendre","Reprendre à la phrase interrompue",this::resumeSentence);
            play=button("Tout lire","Tout lire",()->{
                if(!validSource())return;
                if(hasRange())playWords(first,last);
                else startReadingFromParagraph(0);
            });
            close=button("×","Fermer",()->{
                if(hasRange()){clearRange();return;}
                if(voiceEngine.getTotalSentences()==0)stopReadingAndResetToCircle();
                else {readingSession.pause(); detachScreenCanvasOverlay(); collapseCommands();}
            });
            close.setTextSize(23);
            addView(menu,new FrameLayout.LayoutParams(LayoutParams.WRAP_CONTENT,dp(48)));
            updateMenu();
        }

        private TextView button(String label,String description,Runnable action){
            TextView v=new TextView(getContext());
            v.setText(label);
            v.setTextSize(14);
            v.setTextColor(0xFFF5F3EB);
            v.setTypeface(Typeface.DEFAULT_BOLD);
            v.setGravity(Gravity.CENTER);
            v.setMinWidth(dp(48));
            v.setPadding(dp(12),0,dp(12),0);
            v.setContentDescription(description);
            v.setOnClickListener(ignore->{if(picking())action.run();});
            menu.addView(v,new LinearLayout.LayoutParams(LayoutParams.WRAP_CONTENT,LayoutParams.MATCH_PARENT));
            return v;
        }

        private boolean picking(){
            return screenCanvasView==this && currentUiState==UI_STATE_SCAN_SELECT && !systemSurface;
        }

        private boolean validSource(){
            FishAccessibilityService svc=FishAccessibilityService.getInstance();
            if(picking() && svc!=null && !svc.systemPanelVisible() && sourcePackage.equals(svc.getForegroundPackage())
                    && (scanScope.isEmpty() || sameWindow(svc)))return true;
            stopReadingAndResetToCircle();
            Toast.makeText(getContext(),"Le document a changé. Relance le scan.",Toast.LENGTH_SHORT).show();
            return false;
        }

        boolean hasRange(){return first>=0;}

        private void clearRange(){
            first=last=anchor=pressed=-1;
            dragging=false;
            refreshAdvance();
            updateMenu();
            invalidate();
        }

        private void resumeSentence(){
            if(!validSource())return;
            int at=resumeAt;
            for(int i=0;at>=0 && i<currentBlocks.size();i++){
                int count=currentBlocks.get(i).sentences.size();
                if(at<count){readingSession.chooseStart();playBlocksFromSentence(i,at);return;}
                at-=count;
            }
        }

        private void playWords(int start,int end){
            List<FishAccessibilityService.ScreenBlock> audio=new ArrayList<>();
            int flat=0;
            for(FishAccessibilityService.ScreenBlock b:currentBlocks){
                List<String> parts=new ArrayList<>();
                for(int i=0;i<b.sentences.size();i++){
                    String piece=selection.part(flat++,start,end);
                    if(!piece.isEmpty())parts.add(piece);
                }
                if(!parts.isEmpty())audio.add(new FishAccessibilityService.ScreenBlock(TextUtils.join(" ",parts),b.bounds,parts));
            }
            if(audio.isEmpty())return;
            readingSession.chooseStart();
            resetRun();
            sentenceBase=selection.words.get(start).sentence;
            clipStart=start;
            clipEnd=end;
            indexScan(scanScope);
            if(end>=0)terminalPage=true;
            else limitPage(audio,0,0);
            pageText.addAll(flatten(audio));
            follow.start(signature(flatten(currentBlocks)));
            ReaderMetrics.record(end>=0?ReaderMetrics.Event.RANGE:ReaderMetrics.Event.WORD);
            convertCanvasToPassThroughHighlight();
            switchUiState(UI_STATE_VERTICAL_PILL);
            voiceEngine.speakBlocksFromParagraph(audio,0,0);
        }

        private void updateMenu(){
            menu.setVisibility(currentUiState==UI_STATE_SCAN_SELECT && !dragging?VISIBLE:GONE);
            resume.setVisibility(!hasRange() && resumeAt>=0?VISIBLE:GONE);
            String label=hasRange()?"▶  Lire la sélection":"Tout lire";
            play.setText(label);
            play.setContentDescription(label);
            close.setContentDescription(hasRange()?"Annuler la sélection":"Fermer");
            requestLayout();
        }

        @Override protected void onLayout(boolean changed,int l,int t,int r,int b){
            super.onLayout(changed,l,t,r,b);
            getLocationOnScreen(origin);
            int top=dp(32),bottom=Math.max(top,getHeight()-dp(38)-menu.getMeasuredHeight());
            int y=below?bottom:top;
            if(hasRange()){
                int above=box(first).top-origin[1]-dp(32)-menu.getMeasuredHeight();
                int under=box(last).bottom-origin[1]+dp(32);
                y=above>=top?above:under<=bottom?under:y;
            }
            menu.setX(Math.max(0,(getWidth()-menu.getMeasuredWidth())/2f));
            menu.setY(y);
        }

        private SentenceMap.Box box(int i){return selection.words.get(i).box;}
        private int hx(boolean start){return start?box(first).left:box(last).right;}
        private int hy(boolean start){return start?box(first).top-dp(8):box(last).bottom+dp(8);}
        private void handle(Canvas canvas,boolean start){
            int x=hx(start),y=hy(start);
            paint.setColor(0xFF1F5759);
            paint.setStrokeWidth(dp(2));
            canvas.drawLine(x,y,x,start?box(first).bottom:box(last).top,paint);
            paint.setColor(0xFFF5F3EB);
            canvas.drawCircle(x,y,dp(9),paint);
            paint.setColor(0xFF1F5759);
            canvas.drawCircle(x,y,dp(7),paint);
        }

        @Override protected void onDraw(Canvas canvas){
            super.onDraw(canvas);
            boolean pick=currentUiState==UI_STATE_SCAN_SELECT;
            getLocationOnScreen(origin);
            canvas.save();
            canvas.translate(-origin[0],-origin[1]);
            for(int i=0;i<selection.words.size();i++){
                if(pick){
                    if(hasRange()?i<first || i>last:i!=pressed)continue;
                }else if(i<clipStart || clipEnd>=0 && i>clipEnd || selection.words.get(i).sentence!=activeSentence)continue;
                SentenceMap.Box w=box(i);
                if(pick){
                    paint.setColor(0x665FC9CA);
                    canvas.drawRoundRect(w.left,w.top,w.right,w.bottom,dp(3),dp(3),paint);
                    continue;
                }
                // While reading, keep the letters at full contrast: a faint tint and a
                // solid bar under the line, never an opaque block over the text.
                paint.setColor(0x285FC9CA);
                canvas.drawRoundRect(w.left,w.top,w.right,w.bottom,dp(3),dp(3),paint);
                paint.setColor(0xFF0E8A8C);
                canvas.drawRoundRect(w.left,w.bottom,w.right+dp(4),w.bottom+dp(3),dp(2),dp(2),paint);
            }
            if(pick && hasRange()){handle(canvas,true);handle(canvas,false);}
            canvas.restore();
        }

        private boolean grabHandle(int x,int y){
            if(!hasRange())return false;
            double a=Math.hypot(x-hx(true),y-hy(true)),b=Math.hypot(x-hx(false),y-hy(false));
            if(Math.min(a,b)>dp(23))return false;
            boolean start=a<b;
            anchor=start?last:first;
            SentenceMap.Box w=box(start?first:last);
            shiftX=(start?w.left+1:w.right-1)-x;
            shiftY=(w.top+w.bottom)/2-y;
            dragging=true;
            updateMenu();
            return true;
        }

        @Override protected void onDetachedFromWindow(){
            removeCallbacks(hold);
            super.onDetachedFromWindow();
        }

        @Override public boolean onTouchEvent(MotionEvent e){
            if(!picking())return false;
            int x=(int)e.getRawX(),y=(int)e.getRawY();
            switch(e.getActionMasked()){
                case MotionEvent.ACTION_DOWN:
                    x0=x;y0=y;
                    downAt=e.getEventTime();
                    shiftX=shiftY=0;
                    moved=dragging=swiping=false;
                    if(grabHandle(x,y))return true;
                    pressed=selection.hit(x,y,dp(4));
                    if(pressed>=0)postDelayed(hold,android.view.ViewConfiguration.getLongPressTimeout());
                    invalidate();
                    return true;
                case MotionEvent.ACTION_MOVE:
                    if(dragging){
                        int at=selection.hit(x+shiftX,y+shiftY,dp(20));
                        if(at>=0){
                            first=Math.min(anchor,at);
                            last=Math.max(anchor,at);
                            invalidate();
                        }
                    }else if(Math.hypot(x-x0,y-y0)>dp(10)){
                        removeCallbacks(hold);
                        pressed=-1;
                        moved=true;
                        invalidate();
                        // A vertical swipe is replayed on the page when the finger lifts.
                        if(!hasRange() && Math.abs(y-y0)>dp(36) && Math.abs(y-y0)>Math.abs(x-x0))
                            swiping=true;
                    }
                    return true;
                case MotionEvent.ACTION_UP:
                    removeCallbacks(hold);
                    int at=pressed;
                    pressed=-1;
                    if(dragging){dragging=false;updateMenu();}
                    else if(swiping){
                        swiping=false;
                        followSwipe(x0,y0,y,e.getEventTime()-downAt);
                    }
                    else if(!moved){
                        if(hasRange())clearRange();
                        else if(at>=0 && at==selection.hit(x,y,dp(5))){
                            if(validSource())playWords(at,-1);
                        }else{
                            below=!below;
                            requestLayout();
                            if(selection.words.isEmpty())Toast.makeText(getContext(),
                                "Utilise Tout lire ou sélectionne le texte dans l’application puis touche la bulle.",Toast.LENGTH_LONG).show();
                        }
                    }
                    invalidate();
                    return true;
                case MotionEvent.ACTION_CANCEL:
                case MotionEvent.ACTION_POINTER_DOWN:
                    removeCallbacks(hold);
                    pressed=-1;
                    moved=true;
                    dragging=swiping=false;
                    updateMenu();
                    invalidate();
                    return true;
                default:return true;
            }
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
        if (screenMedia != null) screenMedia.release(true);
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


