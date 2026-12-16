package app.fishreadv2;

import android.accessibilityservice.AccessibilityService;
import android.graphics.Bitmap;
import android.graphics.Rect;
import android.hardware.HardwareBuffer;
import android.os.Build;
import android.view.Display;
import com.google.mlkit.vision.common.InputImage;
import com.google.mlkit.vision.text.Text;
import com.google.mlkit.vision.text.TextRecognition;
import com.google.mlkit.vision.text.TextRecognizer;
import com.google.mlkit.vision.text.latin.TextRecognizerOptions;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/** On-device OCR. Captures are held in memory and never saved or uploaded. */
final class ScreenOcrScanner {
    private final AccessibilityService service;
    private final TextRecognizer recognizer = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS);
    private boolean closed;

    ScreenOcrScanner(AccessibilityService service) {
        this.service = service;
    }

    void capture(FishAccessibilityService.CaptureCallback callback) {
        if (closed) return;
        if (Build.VERSION.SDK_INT < 30) {
            callback.onFailure("La reconnaissance visuelle nécessite Android 11 ou une version plus récente.");
            return;
        }
        List<Rect> excluded = ((FishAccessibilityService) service).getNonContentBounds();
        captureApi30(callback, excluded);
    }

    @android.annotation.TargetApi(30)
    private void captureApi30(FishAccessibilityService.CaptureCallback callback, List<Rect> excluded) {
        try {
            service.takeScreenshot(Display.DEFAULT_DISPLAY, service.getMainExecutor(),
                    new AccessibilityService.TakeScreenshotCallback() {
                @Override
                public void onSuccess(AccessibilityService.ScreenshotResult result) {
                    Bitmap image = null;
                    HardwareBuffer buffer = result.getHardwareBuffer();
                    Bitmap hardware = null;
                    try {
                        hardware = Bitmap.wrapHardwareBuffer(buffer, result.getColorSpace());
                        if (hardware != null) image = hardware.copy(Bitmap.Config.ARGB_8888, false);
                    } catch (RuntimeException error) {
                        // Report below after releasing the hardware buffer.
                    } finally {
                        if (hardware != null) hardware.recycle();
                        buffer.close();
                    }
                    if (closed || ((FishAccessibilityService) service).systemPanelVisible()) {
                        if (!closed) callback.onFailure("Capture interrompue par un volet système.");
                        if (image != null) image.recycle();
                        return;
                    }
                    if (image == null) {
                        callback.onFailure("Impossible de préparer la capture de cet écran.");
                        return;
                    }
                    recognize(image, callback, excluded);
                }

                @Override
                public void onFailure(int code) {
                    if (!closed) callback.onFailure(
                            "Capture indisponible sur cet écran (" + code
                            + "). L’application peut protéger son contenu ; réessayez ou utilisez Partager le texte.");
                }
            });
        } catch (RuntimeException error) {
            callback.onFailure("Impossible de capturer l’écran. Vérifiez puis réactivez le service d’accessibilité FishReader.");
        }
    }

    private void recognize(Bitmap bitmap, FishAccessibilityService.CaptureCallback callback, List<Rect> excluded) {
        try {
            recognizer.process(InputImage.fromBitmap(bitmap, 0))
                    .addOnSuccessListener(text -> {
                        if (closed) return;
                        List<FishAccessibilityService.ScreenBlock> blocks = new ArrayList<>();
                        List<SentenceMap.Box> lines=new ArrayList<>();
                        for (Text.TextBlock block : text.getTextBlocks()) {
                            for (Text.Line line:block.getLines()) {
                                Rect r=line.getBoundingBox();
                                if (r!=null && !r.isEmpty() && !overlapsControl(r,excluded))
                                    lines.add(new SentenceMap.Box(SpokenText.clean(line.getText()),r.left,r.top,r.right,r.bottom));
                            }
                            Rect bounds = block.getBoundingBox();
                            String content = FishAccessibilityService.cleanSocialHeaderPrefix(block.getText());
                            if (bounds != null && !bounds.isEmpty() && !overlapsControl(bounds, excluded)
                                    && !FishAccessibilityService.isUiNoiseBlock(content)) {
                                FishAccessibilityService.ScreenBlock found = new FishAccessibilityService.ScreenBlock(
                                        content, bounds, FishAccessibilityService.splitIntoSentences(content));
                                for (Text.Line line : block.getLines()) for (Text.Element word : line.getElements()) {
                                    Rect r = word.getBoundingBox();
                                    if (r != null && !r.isEmpty()) found.words.add(new SentenceMap.Box(
                                            word.getText(), r.left, r.top, r.right, r.bottom));
                                }
                                if (!found.sentences.isEmpty()) blocks.add(found);
                            }
                        }
                        FishAccessibilityService.applyGrid(blocks,lines,service.getResources().getDisplayMetrics().density);
                        blocks.sort(Comparator.comparingInt((FishAccessibilityService.ScreenBlock b) -> b.bounds.top)
                                .thenComparingInt(b -> b.bounds.left));
                        if (blocks.isEmpty()) callback.onFailure("Aucun texte lisible détecté sur cet écran.");
                        else callback.onCaptured(FishAccessibilityService.reflow(blocks, service.getResources().getDisplayMetrics().density));
                    })
                    .addOnFailureListener(error -> {
                        if (!closed) callback.onFailure("La reconnaissance du texte a échoué. Réessayez le scan.");
                    })
                    .addOnCompleteListener(task -> bitmap.recycle());
        } catch (RuntimeException error) {
            bitmap.recycle();
            if (!closed) callback.onFailure("Impossible de démarrer la reconnaissance du texte.");
        }
    }

    private boolean overlapsControl(Rect bounds, List<Rect> excluded) {
        for (Rect control : excluded) {
            Rect overlap = new Rect(bounds);
            if (overlap.intersect(control) && (long) overlap.width() * overlap.height()
                    > (long) bounds.width() * bounds.height() / 3) return true;
        }
        return false;
    }

    void close() {
        closed = true;
        recognizer.close();
    }
}

