package app.fishreadv2;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.provider.Settings;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;
import java.util.Locale;

public class MainActivity extends Activity {
    static boolean visible;
    private EditText quickTextEdit;
    private FishVoiceEngine voiceEngine;
    private int selectedSection;
    private ReaderTheme palette;
    private String draftText;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        ReaderMetrics.init(this);
        setupEngine();
        selectedSection = savedInstanceState == null ? 0 : savedInstanceState.getInt("section", 0);
        draftText = savedInstanceState == null ? null : savedInstanceState.getString("draft");
        buildUi();
        if(savedInstanceState==null)handleIncomingShareOrProcessText(getIntent());
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        handleIncomingShareOrProcessText(intent);
    }

    @Override
    protected void onStart() {
        super.onStart();
        visible = true;
    }

    @Override
    protected void onStop() {
        downloads.removeCallbacks(refreshDownload);
        visible = false;
        super.onStop();
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (selectedSection == 0) buildUi();
        else { renderVoices(); updatePlayback(); }
    }

    @Override
    protected void onSaveInstanceState(Bundle outState) {
        outState.putInt("section", selectedSection);
        outState.putString("draft", quickTextEdit == null ? draftText : quickTextEdit.getText().toString());
        super.onSaveInstanceState(outState);
    }

    private TextView label(String value, int size, String color) {
        TextView text = new TextView(this);
        text.setText(value);
        text.setTextSize(size);
        text.setTextColor(Color.parseColor(color));
        text.setLineSpacing(dp(2), 1f);
        return text;
    }

    private GradientDrawable fill(String color, int radius) {
        GradientDrawable shape = new GradientDrawable();
        shape.setCornerRadius(dp(radius));
        shape.setColor(Color.parseColor(color));
        return shape;
    }

    private TextView action(String name, boolean primary, View.OnClickListener click) {
        TextView button = label(name, 15, primary ? palette.onAccent : palette.accent);
        button.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        button.setBackground(fill(primary ? palette.accent : palette.paper, 14));
        button.setGravity(Gravity.CENTER);
        button.setMinHeight(dp(48));
        button.setPadding(dp(6), dp(8), dp(6), dp(8));
        button.setOnClickListener(click);
        return button;
    }

    private void stack(LinearLayout parent, View child, int gap) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.topMargin = dp(gap);
        parent.addView(child, lp);
    }

    private void cell(LinearLayout row, View child) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, -2, 1);
        if (row.getChildCount() > 0) lp.leftMargin = dp(4);
        row.addView(child, lp);
    }

    private LinearLayout card(LinearLayout parent, String title) {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setPadding(dp(18), dp(18), dp(18), dp(18));
        GradientDrawable bg = fill(palette.surface, 22);
        bg.setStroke(dp(1), Color.parseColor(palette.rule));
        card.setBackground(bg);
        TextView heading = label(title, 22, palette.ink);
        heading.setTypeface(Typeface.SERIF);
        stack(card, heading, 0);
        stack(parent, card, 16);
        return card;
    }

    private LinearLayout voiceList;
    private TextView sample, readButton, speedText;


    private void buildUi() {
        if (quickTextEdit != null) draftText = quickTextEdit.getText().toString();
        quickTextEdit = null;
        sample = readButton = speedText = null;
        voiceList = null;
        android.content.SharedPreferences prefs = getSharedPreferences("fish_reader_prefs", MODE_PRIVATE);
        String theme = prefs.getString("theme", "papier");
        palette = ReaderTheme.forId(theme);
        getWindow().setStatusBarColor(Color.parseColor(palette.paper));
        getWindow().setNavigationBarColor(Color.parseColor(palette.surface));
        getWindow().getDecorView().setSystemUiVisibility("nuit".equals(theme) ? 0 :
                View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR | View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR);
        LinearLayout screen = new LinearLayout(this);
        screen.setOrientation(LinearLayout.VERTICAL);
        screen.setBackgroundColor(Color.parseColor(palette.paper));
        ScrollView scroll = new ScrollView(this);
        screen.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1));
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(20), dp(28), dp(20), dp(24));
        scroll.addView(root);
        TextView eyebrow = label(selectedSection == 0 ? "SYNTHÈSE VOCALE HORS LIGNE" : "VESPR VOX", 12, palette.accent);
        eyebrow.setLetterSpacing(0.13f);
        eyebrow.setTypeface(Typeface.DEFAULT_BOLD);
        stack(root, eyebrow, 0);
        String[] tabs = {"Accueil", "Voix", "Réglages"};
        TextView title = label(selectedSection == 0 ? getString(R.string.app_name) : tabs[selectedSection], 36, palette.ink);
        title.setTypeface(Typeface.SERIF);
        if (selectedSection == 0) {
            android.graphics.drawable.Drawable mark = getDrawable(R.drawable.ic_vespr).mutate();
            mark.setTint(Color.parseColor(palette.accent));
            title.setCompoundDrawablesRelativeWithIntrinsicBounds(mark, null, null, null);
            title.setCompoundDrawablePadding(dp(12));
            title.setGravity(Gravity.CENTER_VERTICAL);
        }
        stack(root, title, 6);
        if (selectedSection == 0) {
            if (!VoicePacks.ready(this,false) && !VoicePacks.ready(this,true)) {
                LinearLayout setup=card(root,"Installer une voix");
                stack(setup,label("Choisis un moteur une fois pour lire ensuite hors ligne.",16,palette.muted),8);
                stack(setup,action("Choisir les voix",true,v->{selectedSection=1; buildUi();}),12);
            }
            LinearLayout library=card(root,"Mes lectures");
            stack(library,label("Ouvre un PDF, un fichier Word ou un texte. Pour un article, partage le lien depuis ton navigateur.",15,palette.muted),8);
            stack(library,action("Ouvrir la bibliothèque",true,v->startActivity(new Intent(this,BookActivity.class))),12);
            boolean overlay = Settings.canDrawOverlays(this);
            boolean access = isAccessibilityServiceEnabled();
            LinearLayout first = card(root, "Lire à l’écran");
            stack(first, label(overlay && access
                    ? "Touche une phrase pour démarrer. Touche les ondes pour faire pause, puis le triangle pour reprendre. Le chevron ouvre les commandes."
                    : "Deux autorisations permettent d’afficher la bulle et de repérer le texte à ta demande.", 16, palette.muted), 8);
            if (!overlay) stack(first, action("Autoriser la bulle", true, v -> requestOverlayPermission()), 14);
            if (!access) stack(first, action("Activer l’accessibilité", overlay, v -> openAccessibilitySettings()), 10);
            if (overlay && access) {
                stack(first, action("Afficher la bulle", true, v -> startFloatingBubbleNow(true)), 16);
                stack(first, action("Masquer et arrêter", false, v -> {
                    stopService(new Intent(this, FishOverlayService.class));
                }), 8);
            }
            LinearLayout test = card(root, "Lire un extrait");
            quickTextEdit = new EditText(this);
            quickTextEdit.setText(draftText);
            quickTextEdit.setHint("Colle ou écris ton texte ici…");
            quickTextEdit.setHintTextColor(Color.parseColor(palette.muted));
            quickTextEdit.setTextColor(Color.parseColor(palette.ink));
            quickTextEdit.setTextSize(17);
            quickTextEdit.setTypeface(Typeface.SERIF);
            quickTextEdit.setBackground(fill(palette.paper, 12));
            quickTextEdit.setPadding(dp(12),dp(12),dp(12),dp(12));
            quickTextEdit.setMinLines(3);
            quickTextEdit.setMaxLines(8);
            quickTextEdit.setGravity(Gravity.TOP);
            stack(test, quickTextEdit, 14);
            readButton = action("Lire l’extrait", true, v -> {
                if (voiceEngine.isPlaying()) voiceEngine.stopAndClear();
                else if (quickTextEdit.getText().toString().trim().isEmpty()) quickTextEdit.setError("Ajoute du texte à lire.");
                else if(WebArticle.link(quickTextEdit.getText().toString())!=null)
                    startActivity(new Intent(this,BookActivity.class).putExtra("shared",quickTextEdit.getText().toString()));
                else voiceEngine.speakText(quickTextEdit.getText().toString());
            });
            stack(test, readButton, 12);
        } else if (selectedSection == 1) {
            LinearLayout speed = card(root, "Vitesse de lecture");
            LinearLayout controls = new LinearLayout(this);
            cell(controls, action("−", false, v -> adjust(-0.05f)));
            speedText = label("", 19, palette.ink);
            speedText.setGravity(Gravity.CENTER);
            speedText.setMinHeight(dp(48));
            cell(controls, speedText);
            cell(controls, action("+", false, v -> adjust(0.05f)));
            stack(speed, controls, 12);
            sample = action("Écouter un exemple", true, v -> {
                if (voiceEngine.isPlaying()) voiceEngine.stopAndClear();
                else voiceEngine.speakText("Qu’est-ce qu’une agence tout inclus ? Une PME utilise ChatGPT pour améliorer son SEO. Le budget varie de 4 500 $ à 9 500 $.");
            });
            stack(speed, sample, 12);
            LinearLayout voices = card(root, "Français hors ligne");
            stack(voices, label("Télécharge un ou deux packs, de préférence en Wi-Fi. Les voix restent sur ce téléphone après les mises à jour. Le texte est lu localement.", 15, palette.muted), 8);
            voiceList = new LinearLayout(this);
            voiceList.setOrientation(LinearLayout.VERTICAL);
            stack(voices, voiceList, 6);
            renderVoices();
        } else {
            LinearLayout appearance = card(root, "Apparence");
            LinearLayout row = new LinearLayout(this);
            for (String id : new String[]{"papier","sepia","nuit"}) {
                String name = id.equals("papier") ? "Papier" : id.equals("sepia") ? "Sépia" : "Nuit";
                cell(row, action(name, id.equals(theme), v -> {
                    prefs.edit().putString("theme", id).apply();
                    FishOverlayService.refreshBubble();
                    buildUi();
                }));
            }
            stack(appearance, row, 14);
            LinearLayout bubble = card(root, "Taille de la bulle");
            android.widget.FrameLayout preview = new android.widget.FrameLayout(this);
            preview.setMinimumHeight(dp(64));
            preview.setBackground(fill(palette.paper, 14));
            stack(bubble, preview, 12);
            android.widget.SeekBar slider = new android.widget.SeekBar(this);
            slider.setMax(BubbleSize.MAX - BubbleSize.MIN);
            slider.setMinimumHeight(dp(48));
            slider.setContentDescription("Diamètre de la bulle flottante");
            android.content.res.ColorStateList accent = android.content.res.ColorStateList.valueOf(Color.parseColor(palette.accent));
            slider.setProgressTintList(accent);
            slider.setThumbTintList(accent);
            TextView value = label("", 15, palette.muted);
            value.setGravity(Gravity.CENTER);
            int diameter = BubbleSize.clamp(prefs.getInt(BubbleSize.KEY, BubbleSize.DEFAULT));
            slider.setProgress(diameter - BubbleSize.MIN);
            slider.setOnSeekBarChangeListener(new android.widget.SeekBar.OnSeekBarChangeListener() {
                public void onProgressChanged(android.widget.SeekBar bar, int progress, boolean user) {
                    int size = BubbleSize.MIN + progress;
                    value.setText(size + " dp");
                    preview.removeAllViews();
                    preview.addView(new BubbleIcon(MainActivity.this, size),
                            new android.widget.FrameLayout.LayoutParams(dp(56), dp(56), Gravity.CENTER));
                    if (size != prefs.getInt(BubbleSize.KEY, BubbleSize.DEFAULT)) {
                        prefs.edit().putInt(BubbleSize.KEY, size).apply();
                        FishOverlayService.refreshBubble();
                    }
                }
                public void onStartTrackingTouch(android.widget.SeekBar bar) {}
                public void onStopTrackingTouch(android.widget.SeekBar bar) {}
            });
            value.setText(diameter + " dp");
            preview.addView(new BubbleIcon(this, diameter),
                    new android.widget.FrameLayout.LayoutParams(dp(56), dp(56), Gravity.CENTER));
            stack(bubble, slider, 4);
            stack(bubble, value, 0);
            stack(bubble, action("Rétablir la taille par défaut", false,
                    v -> slider.setProgress(BubbleSize.DEFAULT - BubbleSize.MIN)), 10);
            LinearLayout options = card(root, "Défilement");
            android.widget.RadioGroup modes = new android.widget.RadioGroup(this);
            int mode = FishOverlayService.preferredMode(prefs);
            String[] labels = {"Écran visible", "Suivi manuel", "Lecture automatique", "Défilement assisté"};
            for(int i=0;i<labels.length;i++) {
                android.widget.RadioButton button = new android.widget.RadioButton(this);
                button.setId(View.generateViewId());
                button.setText(labels[i]);
                button.setTextColor(Color.parseColor(palette.ink));
                button.setMinHeight(dp(48));
                button.setButtonTintList(android.content.res.ColorStateList.valueOf(Color.parseColor(palette.accent)));
                modes.addView(button);
                if(i==mode) modes.check(button.getId());
            }
            String[] descriptions = {
                "Lis uniquement le texte scanné à l’écran.",
                "Fais défiler la page pour que Vespr Vox repère la suite.",
                "Après ton choix de phrase, Vespr Vox cherche la suite et fait défiler le texte si nécessaire. Touche les ondes pour suspendre la lecture et le défilement.",
                "Touche la flèche du bas pour avancer. Maintiens-la pour activer ou couper le défilement automatique pendant cette lecture."
            };
            TextView hint = label(descriptions[Math.max(0,Math.min(3,mode))],15,palette.muted);
            modes.setOnCheckedChangeListener((group,id) -> {
                int selected=group.indexOfChild(group.findViewById(id));
                if(selected<0) return;
                prefs.edit().putInt(ContinuousReading.KEY,selected).apply();
                hint.setText(descriptions[selected]);
            });
            stack(options,modes,6);
            stack(options,hint,4);
            android.widget.CheckBox arrows=new android.widget.CheckBox(this);
            arrows.setText("Afficher les flèches de défilement");
            arrows.setTextColor(Color.parseColor(palette.ink));
            arrows.setChecked(prefs.getBoolean("show_arrows",true));
            arrows.setOnCheckedChangeListener((v,checked)->prefs.edit().putBoolean("show_arrows",checked).apply());
            stack(options,arrows,12);
            stack(options,label("Après un scan, déplace les flèches où tu veux. Les flèches déplacent la page sans interrompre la voix. Remonter désactive le défilement automatique. Pour changer de phrase, ouvre les commandes.",14,palette.muted),4);
            TextView sizeLabel=label("",15,palette.ink);
            stack(options,sizeLabel,14);
            android.widget.SeekBar sizeBar=new android.widget.SeekBar(this);
            sizeBar.setContentDescription("Taille des flèches");
            sizeBar.setMax(28);
            sizeBar.setOnSeekBarChangeListener(new android.widget.SeekBar.OnSeekBarChangeListener(){
                public void onProgressChanged(android.widget.SeekBar v,int progress,boolean user){
                    sizeLabel.setText("Flèches · "+(28+progress)+" dp");
                    if(user) prefs.edit().putInt("advance_dp",28+progress).apply();
                }
                public void onStartTrackingTouch(android.widget.SeekBar v){}
                public void onStopTrackingTouch(android.widget.SeekBar v){}
            });
            sizeLabel.setText("Flèches · 28 dp");
            sizeBar.setProgress(prefs.getInt("advance_dp",40)-28);
            stack(options,sizeBar,8);
            android.widget.CheckBox swipe=new android.widget.CheckBox(this);
            swipe.setText("Autoriser le glissement de secours");
            swipe.setTextColor(Color.parseColor(palette.ink));
            swipe.setChecked(prefs.getBoolean("swipe_fallback",false));
            swipe.setOnCheckedChangeListener((v,checked)->prefs.edit().putBoolean("swipe_fallback",checked).apply());
            stack(options,swipe,12);
            stack(options,label("Si la page reste immobile, Vespr Vox peut tenter un seul glissement dans la zone de lecture, sur environ 60 % de sa hauteur.",14,palette.muted),4);
            LinearLayout metrics=card(root,"Diagnostic de lecture");
            android.widget.CheckBox collect=new android.widget.CheckBox(this);
            collect.setText("Mesurer les scans, le défilement et le son");
            collect.setTextColor(Color.parseColor(palette.ink));
            collect.setChecked(prefs.getBoolean(ReaderMetrics.KEY,false));
            stack(metrics,collect,8);
            stack(metrics,label("64 dernières mesures en mémoire, sans texte ni image. Désactive cette option pour les effacer.",14,palette.muted),4);
            TextView report=label(ReaderMetrics.report(),13,palette.ink);
            report.setTextIsSelectable(true);
            collect.setOnCheckedChangeListener((v,on)->{
                prefs.edit().putBoolean(ReaderMetrics.KEY,on).apply();
                ReaderMetrics.enable(on);
                report.setText(ReaderMetrics.report());
            });
            stack(metrics,action("Actualiser les mesures",false,v->report.setText(ReaderMetrics.report())),10);
            stack(metrics,report,8);
            LinearLayout privacy = card(root, "Confidentialité");
            stack(privacy, label("Vespr Vox analyse l’écran sur cet appareil et utilise des voix de synthèse hors ligne. Aucun compte requis.", 15, palette.muted), 8);
            stack(privacy, action("Accès à l’écran", false, v -> openAccessibilitySettings()), 12);
            stack(root, label("Vespr Vox  ·  " + BuildConfig.VERSION_NAME, 13, palette.muted), 20);
        }
        LinearLayout nav = new LinearLayout(this);
        nav.setPadding(dp(12), dp(10), dp(12), dp(10));
        nav.setBackgroundColor(Color.parseColor(palette.surface));
        for (int i = 0; i < tabs.length; i++) {
            final int index = i;
            TextView tab = action(tabs[i], i == selectedSection, v -> {
                if (selectedSection == index) return;
                voiceEngine.stopAndClear();
                selectedSection = index;
                buildUi();
            });
            tab.setSelected(i == selectedSection);
            cell(nav, tab);
        }
        screen.addView(nav);
        setContentView(screen);
        updatePlayback();
    }

    private void adjust(float step) {
        voiceEngine.setSpeedMultiplier(Math.round((voiceEngine.getSpeedMultiplier() + step) * 100f) / 100f);
    }

    private void updatePlayback() {
        if (sample != null) sample.setText(voiceEngine.isPlaying() ? "Arrêter l’exemple" : "Écouter un exemple");
        if (readButton != null) readButton.setText(voiceEngine.isPlaying() ? "Arrêter" : "Lire l’extrait");
        if (speedText != null) speedText.setText(String.format(Locale.FRANCE, "%.2f ×", voiceEngine.getSpeedMultiplier()));
    }

    private final android.os.Handler downloads=new android.os.Handler(android.os.Looper.getMainLooper());
    private TextView downloadStatus;
    private final Runnable refreshDownload=new Runnable() {
        @Override public void run() {
            if (voiceList==null) return;
            if (!VoicePacks.busy()) { renderVoices(); return; }
            if (downloadStatus!=null) downloadStatus.setText(VoicePacks.status(VoicePacks.active(true)));
            downloads.postDelayed(this,500);
        }
    };

    private void renderVoices() {
        downloads.removeCallbacks(refreshDownload);
        downloadStatus=null;
        if (voiceList == null) return;
        voiceList.removeAllViews();
        if (VoicePacks.busy()) downloads.postDelayed(refreshDownload,500);
        boolean installed=VoicePacks.ready(this,false) || VoicePacks.ready(this,true);
        sample.setEnabled(installed);
        sample.setAlpha(installed?1f:0.45f);
        java.util.List<FishVoiceEngine.VoiceSpec> list = voiceEngine.voices();
        for (boolean pocket:new boolean[]{true,false}) {
            TextView heading=label(pocket?"Pocket TTS":"Supertonic 3",19,palette.ink);
            heading.setTypeface(Typeface.SERIF,Typeface.BOLD);
            stack(voiceList,heading,16);
            if (!VoicePacks.ready(this,pocket)) {
                boolean active=VoicePacks.active(pocket);
                String info=pocket?"Estelle et Paul · Hugging Face":"4 voix · GitHub";
                stack(voiceList,label(info,15,palette.muted),6);
                String status=VoicePacks.status(pocket);
                if (active || status!=null) {
                    TextView progress=label(status==null?"Vérification…":status,15,palette.muted);
                    stack(voiceList,progress,6);
                    if (active) downloadStatus=progress;
                }
                String title=active?"Suspendre":(status==null?"Télécharger":"Reprendre")+(pocket?" · 234 Mo":" · 129 Mo");
                TextView button=action(title,!active,v->{
                    if (active) VoicePacks.cancel();
                    else VoicePacks.start(this,pocket);
                    renderVoices();
                });
                button.setEnabled(active || !VoicePacks.busy());
                button.setAlpha(button.isEnabled()?1f:0.45f);
                stack(voiceList,button,10);
                continue;
            }
            stack(voiceList,label("Disponible hors ligne",14,palette.muted),6);
            LinearLayout pair=null;
            for (FishVoiceEngine.VoiceSpec spec:list) {
                if (spec.pocket()!=pocket) continue;
                if (pair==null || pair.getChildCount()==2) {
                    pair=new LinearLayout(this);
                    stack(voiceList,pair,8);
                }
                boolean active=spec.id.equals(voiceEngine.getSelectedVoice().id);
                TextView choice=action((active?"✓  ":"")+spec.label,active,v -> {
                    voiceEngine.setSelectedVoiceById(spec.id);
                    renderVoices();
                });
                choice.setSelected(active);
                cell(pair,choice);
            }
        }
        stack(voiceList,action("Licences et conditions",false,v->showLicenses()),18);
    }

    private void showLicenses() {
        StringBuilder text=new StringBuilder();
        for (String file:new String[]{"notices.txt","openrail.txt","supertone-code.txt","kyutai.txt","apache.txt","ccby.txt"}) {
            try (java.io.BufferedReader in=new java.io.BufferedReader(new java.io.InputStreamReader(getAssets().open(file),java.nio.charset.StandardCharsets.UTF_8))) {
                String line;
                while ((line=in.readLine())!=null) text.append(line).append('\n');
                text.append("\n");
            } catch (java.io.IOException e) {
                text.append("Fichier indisponible ").append(file).append('\n');
            }
        }
        new android.app.AlertDialog.Builder(this).setTitle("Voix de synthèse")
            .setMessage(text).setPositiveButton("Fermer",null).show();
    }

    private void setupEngine() {
        voiceEngine = new FishVoiceEngine(this);

        voiceEngine.setListener(new FishVoiceEngine.PlaybackListener() {
            @Override public void onPlaybackError(String message) {
                Toast.makeText(MainActivity.this, message, Toast.LENGTH_LONG).show();
            }
            @Override public void onStateChanged(boolean playing, boolean loading, int index, int total,
                    String sentence, String voice, float speed, int paragraph) { updatePlayback(); }
        });
    }

    private void requestOverlayPermission() {
        if (Build.VERSION.SDK_INT >= 23 && !Settings.canDrawOverlays(this)) {
            Intent intent = new Intent(
                    Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                    Uri.parse("package:" + getPackageName())
            );
            startActivity(intent);
        } else {
            Toast.makeText(this, "La superposition est déjà autorisée !", Toast.LENGTH_SHORT).show();
        }
    }

    private void openAccessibilitySettings() {
        try {
            startActivity(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS));
            Toast.makeText(
                    this,
                    "Activez le service de lecture correspondant à cette édition dans la liste",
                    Toast.LENGTH_LONG
            ).show();
        } catch (Throwable ignored) {
        }
    }

    private boolean isAccessibilityServiceEnabled() {
        try {
            String enabled = Settings.Secure.getString(
                    getContentResolver(),
                    Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
            );
            if (enabled == null) {
                return false;
            }
            String pkg = getPackageName();
            return enabled.contains(pkg + "/" + FishAccessibilityService.class.getName())
                    || enabled.contains(pkg + "/.FishAccessibilityService");
        } catch (Throwable ignored) {
            return false;
        }
    }

    private void startFloatingBubbleNow(boolean goHome) {
        if (Build.VERSION.SDK_INT >= 23 && !Settings.canDrawOverlays(this)) {
            Toast.makeText(
                    this,
                    "Veuillez d’abord autoriser l’Étape 1 (Afficher par-dessus d’autres applis)",
                    Toast.LENGTH_LONG
            ).show();
            requestOverlayPermission();
            return;
        }
        Intent svc = new Intent(this, FishOverlayService.class);
        svc.setAction(FishOverlayService.ACTION_START_OVERLAY);
        startOverlayServiceCompat(svc);
        Toast.makeText(this, "Bulle activée", Toast.LENGTH_SHORT).show();
        if (goHome) {
            Intent home = new Intent(Intent.ACTION_MAIN);
            home.addCategory(Intent.CATEGORY_HOME);
            home.setFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            startActivity(home);
        }
    }

    private void handleIncomingShareOrProcessText(Intent intent) {
        if (intent == null) {
            return;
        }
        String action = intent.getAction();
        String incomingText = null;
        if (Intent.ACTION_SEND.equals(action)) {
            android.os.Parcelable stream=intent.getParcelableExtra(Intent.EXTRA_STREAM);
            Uri uri=stream instanceof Uri?(Uri)stream:null;
            if(uri==null && intent.getClipData()!=null && intent.getClipData().getItemCount()>0)
                uri=intent.getClipData().getItemAt(0).getUri();
            if(uri!=null && "content".equals(uri.getScheme())){
                startActivity(new Intent(this,BookActivity.class).setData(uri)
                        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION));
                return;
            }
            CharSequence text=intent.getCharSequenceExtra(Intent.EXTRA_TEXT);
            incomingText=text==null?(uri==null?null:uri.toString()):text.toString();
            if(incomingText!=null && WebArticle.link(incomingText)!=null){
                startActivity(new Intent(this,BookActivity.class).putExtra("shared",incomingText));
                return;
            }
        } else if (Intent.ACTION_PROCESS_TEXT.equals(action)) {
            CharSequence cs = intent.getCharSequenceExtra(Intent.EXTRA_PROCESS_TEXT);
            if (cs != null) {
                incomingText = cs.toString();
            }
        }
        if (!TextUtils.isEmpty(incomingText)) {
            FishAccessibilityService.setLastCopiedOrSelectedText(incomingText);
            if (Build.VERSION.SDK_INT < 23 || Settings.canDrawOverlays(this)) {
                Intent svc = new Intent(this, FishOverlayService.class);
                svc.setAction(FishOverlayService.ACTION_SPEAK_TEXT);
                svc.putExtra(FishOverlayService.EXTRA_TEXT, incomingText);
                startOverlayServiceCompat(svc);
                finish();
                return;
            }
            if (quickTextEdit == null) { selectedSection = 0; buildUi(); }
            if (this.quickTextEdit != null) {
                this.quickTextEdit.setText(incomingText);
                this.voiceEngine.speakText(incomingText);
            }
        }
    }

    private void startOverlayServiceCompat(Intent intent) {
        try {
            if (Build.VERSION.SDK_INT >= 26) {
                Context.class.getMethod("startForegroundService", Intent.class).invoke(this, intent);
            } else {
                startService(intent);
            }
        } catch (Throwable ignored) {
            try {
                startService(intent);
            } catch (Throwable ignored2) {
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
    protected void onDestroy() {
        if (this.voiceEngine != null) {
            this.voiceEngine.shutdown();
        }
        super.onDestroy();
    }
}


