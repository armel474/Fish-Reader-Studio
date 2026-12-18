package app.fishreadv2;

import android.app.Activity;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.os.Build;
import android.os.Bundle;
import android.provider.Settings;
import android.text.TextUtils;
import android.widget.Toast;

/**
 * Activité transparente, sans interface :
 * - « Fish Reader » dans le menu de sélection de texte (PROCESS_TEXT) ;
 * - « Partager » vers Fish Reader (SEND) ;
 * - « Lire le texte copié » depuis la bulle (Android 10+ n'autorise la lecture du
 *   presse-papiers qu'à l'appli qui a le focus : cette activité le prend un instant).
 */
public class ReadTextActivity extends Activity {
    public static final String ACTION_READ_CLIPBOARD = "app.fishreadv2.READ_CLIPBOARD";

    private boolean waitingForClipboardFocus = false;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        Intent intent = getIntent();
        String action = intent != null ? intent.getAction() : null;
        if (ACTION_READ_CLIPBOARD.equals(action)) {
            this.waitingForClipboardFocus = true;
            return; // on attend le focus (onWindowFocusChanged)
        }
        String text = null;
        if (Intent.ACTION_PROCESS_TEXT.equals(action)) {
            CharSequence cs = intent.getCharSequenceExtra(Intent.EXTRA_PROCESS_TEXT);
            text = cs != null ? cs.toString() : null;
        } else if (Intent.ACTION_SEND.equals(action)) {
            text = intent.getStringExtra(Intent.EXTRA_TEXT);
        }
        deliver(text);
    }

    @Override
    public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        if (hasFocus && this.waitingForClipboardFocus) {
            this.waitingForClipboardFocus = false;
            String text = readClipboard();
            if (TextUtils.isEmpty(text)) {
                text = FishAccessibilityService.getLastCopiedOrSelectedText();
            }
            deliver(text);
        }
    }

    private String readClipboard() {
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
        return null;
    }

    private void deliver(String text) {
        if (TextUtils.isEmpty(text) || text.trim().isEmpty()) {
            Toast.makeText(this, "Aucun texte copié. Copiez un texte, puis réessayez.", Toast.LENGTH_SHORT).show();
            finishQuietly();
            return;
        }
        FishAccessibilityService.setLastCopiedOrSelectedText(text);
        if (Build.VERSION.SDK_INT >= 23 && !Settings.canDrawOverlays(this)) {
            // Sans la bulle, on ouvre l'appli avec le texte.
            Intent main = new Intent(this, MainActivity.class);
            main.setAction(Intent.ACTION_SEND);
            main.setType("text/plain");
            main.putExtra(Intent.EXTRA_TEXT, text);
            main.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            startActivity(main);
            finishQuietly();
            return;
        }
        Intent svc = new Intent(this, FishOverlayService.class);
        svc.setAction(FishOverlayService.ACTION_SPEAK_TEXT);
        svc.putExtra(FishOverlayService.EXTRA_TEXT, text);
        try {
            if (Build.VERSION.SDK_INT >= 26) {
                startForegroundService(svc);
            } else {
                startService(svc);
            }
        } catch (Throwable ignored) {
        }
        finishQuietly();
    }

    private void finishQuietly() {
        finish();
        overridePendingTransition(0, 0);
    }
}
