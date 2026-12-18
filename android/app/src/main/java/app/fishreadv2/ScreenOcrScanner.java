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
    private final FishAccessibilityService service;
    private final TextRecognizer recognizer = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS);
    private boolean closed;

    ScreenOcrScanner(FishAccessibilityService service) {
        this.service = service;
    }

    void capture(List<FishAccessibilityService.ScreenBlock> nativeBlocks,FishAccessibilityService.CaptureCallback callback) {
        if (closed) return;
        if (Build.VERSION.SDK_INT < 30) {
            callback.onFailure("La reconnaissance visuelle nécessite Android 11 ou une version plus récente.");
            return;
        }
        captureApi30(callback,nativeBlocks,service.getDocumentScope(),true);
    }

    @android.annotation.TargetApi(30)
    private void captureApi30(FishAccessibilityService.CaptureCallback callback,
            List<FishAccessibilityService.ScreenBlock> nativeBlocks,String scope,boolean retry) {
        try {
            List<Rect> excluded=service.getNonContentBounds();
            Rect area=service.visibleArea();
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
                    if (closed || service.systemPanelVisible()) {
                        if (!closed) callback.onFailure("Capture interrompue par un volet système.");
                        if (image != null) image.recycle();
                        return;
                    }
                    if (image == null) {
                        callback.onFailure("Impossible de préparer la capture de cet écran.");
                        return;
                    }
                    recognize(image, callback, excluded,area,nativeBlocks);
                }

                @Override
                public void onFailure(int code) {
                    if(!closed && retry && !scope.isEmpty() &&
                            code==AccessibilityService.ERROR_TAKE_SCREENSHOT_INTERVAL_TIME_SHORT){
                        new android.os.Handler(service.getMainLooper()).postDelayed(()->{
                            if(closed) return;
                            if(!service.systemPanelVisible() && scope.equals(service.getDocumentScope()))
                                captureApi30(callback,nativeBlocks,scope,false);
                            else callback.onFailure("La fenêtre a changé. Relance le scan.");
                        },550);
                        return;
                    }
                    if (!closed) callback.onFailure(
                            "Capture indisponible sur cet écran (" + code
                            + "). L’application peut protéger son contenu ; réessayez ou utilisez Partager le texte.");
                }
            });
        } catch (RuntimeException error) {
            callback.onFailure("Impossible de capturer l’écran. Vérifiez puis réactivez le service d’accessibilité Vespr Vox.");
        }
    }

    private void recognize(Bitmap bitmap, FishAccessibilityService.CaptureCallback callback, List<Rect> excluded,
            Rect area,List<FishAccessibilityService.ScreenBlock> nativeBlocks) {
        try {
            recognizer.process(InputImage.fromBitmap(bitmap, 0))
                    .addOnSuccessListener(text -> {
                        if (closed) return;
                        List<FishAccessibilityService.ScreenBlock> blocks = new ArrayList<>();
                        List<SentenceMap.Box> lines=new ArrayList<>();
                        for (Text.TextBlock block : text.getTextBlocks()) {
                            List<Text.Line> pending=new ArrayList<>();
                            for (Text.Line line:block.getLines()) {
                                Rect r=line.getBoundingBox();
                                if(r==null || r.isEmpty() || overlapsControl(r,excluded)
                                        || !area.contains(r.centerX(),r.centerY())
                                        || ScreenPolicy.promotion(line.getText())){
                                    append(blocks,pending);
                                    continue;
                                }
                                FishAccessibilityService.ScreenBlock owner=null;
                                for(FishAccessibilityService.ScreenBlock b:nativeBlocks){
                                    if(!overlaps(r,b.bounds)) continue;
                                    String lineKey=SentenceMap.key(line.getText());
                                    if(!b.cells.isEmpty() || SentenceMap.key(b.text).contains(lineKey)){
                                        owner=b; break;
                                    }
                                }
                                if(owner!=null){
                                    owner.seenWords+=ScreenPolicy.words(line.getText());
                                    append(blocks,pending);
                                    if(!owner.measured) addWords(owner,line);
                                    continue;
                                }
                                lines.add(new SentenceMap.Box(SpokenText.clean(line.getText()),r.left,r.top,r.right,r.bottom));
                                pending.add(line);
                            }
                            append(blocks,pending);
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

    private static void addWords(FishAccessibilityService.ScreenBlock block,Text.Line line){
        for(Text.Element word:line.getElements()){
            Rect r=word.getBoundingBox();
            if(r!=null && !r.isEmpty()) block.words.add(new SentenceMap.Box(
                    word.getText(),r.left,r.top,r.right,r.bottom));
        }
    }

    private static void append(List<FishAccessibilityService.ScreenBlock> blocks,List<Text.Line> pending){
        if(pending.isEmpty()) return;
        Rect bounds=new Rect();
        StringBuilder value=new StringBuilder();
        for(Text.Line line:pending){
            bounds.union(line.getBoundingBox());
            if(value.length()>0) value.append('\n');
            value.append(line.getText());
        }
        String content=FishAccessibilityService.cleanSocialHeaderPrefix(value.toString());
        if(!FishAccessibilityService.isUiNoiseBlock(content)){
            FishAccessibilityService.ScreenBlock block=new FishAccessibilityService.ScreenBlock(
                    content,bounds,FishAccessibilityService.splitIntoSentences(content));
            block.source='O';
            for(Text.Line line:pending) addWords(block,line);
            if(!block.sentences.isEmpty()) blocks.add(block);
        }
        pending.clear();
    }

    private static boolean overlaps(Rect line,Rect other){
        return ScreenPolicy.overlaps(line.width(),line.height(),
                Math.min(line.right,other.right)-Math.max(line.left,other.left),
                Math.min(line.bottom,other.bottom)-Math.max(line.top,other.top));
    }

    private boolean overlapsControl(Rect bounds, List<Rect> excluded) {
        for(Rect control:excluded) if(overlaps(bounds,control)) return true;
        return false;
    }

    void close() {
        closed = true;
        recognizer.close();
    }
}

