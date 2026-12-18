#!/usr/bin/env bash
# Work only on a fresh disposable copy. Never ship or sign this APK with a preview key.
set -euo pipefail
cd "$(dirname "$0")/../.."
dest=$(mktemp -d)
echo "DEVICE_TEST_DIR=$dest" >> "$GITHUB_ENV"
cp -R app gradle gradlew gradle.properties settings.gradle build.gradle "$dest/"
cd "$dest"
python3 - <<'PY'
from pathlib import Path
def edit(path,old,new):
    text=path.read_text()
    assert text.count(old)==1,old
    path.write_text(text.replace(old,new))
j=Path("app/src/main/java/app/fishreadv2")
edit(Path("app/build.gradle"),'"arm64-v8a"','"x86_64"')
edit(Path("app/build.gradle"),'".preview"','".devicecheck"')
edit(j/'MainActivity.java','if(savedInstanceState==null)handleIncomingShareOrProcessText(getIntent());','startFloatingBubbleNow(false);')
edit(j/'VoicePacks.java','return VoiceFiles.ready(dir(c),pocket);','return true;')
p=j/'LocalNarrator.java'
edit(p,'boolean pocket=voice.startsWith("pocket-");','if(token==generation) return new GeneratedAudio(new float[480000],24000); boolean pocket=voice.startsWith("pocket-");')
edit(j/'ReaderMetrics.java','if(!enabled)return;', 'android.util.Log.i("VesprDevice",event.name()+" "+value); if(!enabled)return;')
edit(j/'AdvanceButton.java','down.setEnabled(!busy);',"""down.setEnabled(!busy);
        if(!busy)postDelayed(()->{
            for(ImageView icon:new ImageView[]{up,down}){
                int[] xy=new int[2];
                getLocationOnScreen(xy);
                if(isAttachedToWindow()) android.util.Log.i("VesprDevice",(icon==up?"UP ":"DOWN ")+(xy[0]+getWidth()/2)+" "+(xy[1]+icon.getTop()+icon.getHeight()/2));
            }
        },150);""")
edit(j/'FishOverlayService.java','currentUiState = state;', 'currentUiState = state; android.util.Log.i("VesprDevice","UI "+state);')
edit(j/'FishOverlayService.java','if(follow.waiting()) isPlaying=true;', 'android.util.Log.i("VesprDevice","audio "+isPlaying+" count "+totalSents); if(follow.waiting()) isPlaying=true;')
edit(j/'FishOverlayService.java','activeSentence=local;', 'activeSentence=local; android.util.Log.i("VesprDevice","located "+local);')
edit(j/'FishOverlayService.java','        refreshAdvance();\n    }\n\n    private void failedPage', '        refreshAdvance(); android.util.Log.i("VesprDevice","settled playing="+voiceEngine.isPlaying());\n    }\n\n    private void failedPage')
# Coordinates and queue probes only in the disposable emulator copy.
point='            menu.setY(y);'
edit(j/'FishOverlayService.java',point,point+"""
            if(picking()) {
                for(WordSelection.Word word:selection.words){
                    if(!selection.text.get(word.sentence).contains("Paragraphe 5 du document"))continue;
                    SentenceMap.Box w=word.box;
                    if(w.text.equals("document"))android.util.Log.i("VesprDevice","TARGET "+(w.left+w.right)/2+" "+(w.top+w.bottom)/2);
                    if(w.text.startsWith("lecture"))android.util.Log.i("VesprDevice","END "+(w.left+w.right)/2+" "+(w.top+w.bottom)/2);
                }
                if(hasRange() && !dragging){
                    android.util.Log.i("VesprDevice","HANDLE "+hx(false)+" "+hy(false));
                    android.util.Log.i("VesprDevice","READ "+(int)(origin[0]+menu.getX()+play.getWidth()/2)+" "+(origin[1]+y+menu.getHeight()/2));
                }
            }""")
point="this.currentIndex = Math.max(0, Math.min(startSentenceIdx, this.sentences.length - 1));"
edit(j/'FishVoiceEngine.java',point,point+' android.util.Log.i("VesprDevice","queue "+sentences.length+" ["+currentText()+"]");')
point="String selected=svc.selectedNow(expectedScope);"
edit(j/'FishOverlayService.java',point,point+' android.util.Log.i("VesprDevice","selection ["+selected+"]");')
PY
export FISH_DEBUG_KEY="$dest/ephemeral.keystore"
keytool -genkeypair -keystore "$FISH_DEBUG_KEY" -storepass android -keypass android -alias androiddebugkey -keyalg RSA -keysize 2048 -validity 1 -dname "CN=Disposable Android tests"
sh gradlew assembleDebug --no-daemon
tools="$ANDROID_HOME/build-tools/34.0.0"
jar="$ANDROID_HOME/platforms/android-34/android.jar"
mkdir classes
javac -source 8 -target 8 -cp "$jar" -d classes "$OLDPWD/tests/device/Article.java"
"$tools/d8" --min-api 26 --lib "$jar" --output . classes/org/vespr/fixture/*.class
"$tools/aapt2" link -I "$jar" --manifest "$OLDPWD/tests/device/AndroidManifest.xml" -o fixture.apk
zip -q fixture.apk classes.dex
"$tools/zipalign" -f 4 fixture.apk aligned.apk
"$tools/apksigner" sign --ks "$FISH_DEBUG_KEY" --ks-pass pass:android --out article.apk aligned.apk
