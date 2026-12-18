package app.fishreadv2;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.media.AudioAttributes;
import android.media.AudioFocusRequest;
import android.media.AudioManager;
import android.media.MediaMetadata;
import android.media.session.MediaSession;
import android.media.session.PlaybackState;
import android.os.PowerManager;
import android.os.SystemClock;

/**
 * Headset buttons, lock-screen controls and screen-off playback for screen reading.
 * Earbuds send play/pause, next and previous; a wired headset hook sends one key that
 * Android turns into play/pause (one press) or next (two presses).
 */
final class ScreenMedia {
    interface Controls {
        /** Pause when playing, resume when a reading is loaded. Never starts a new scan. */
        void toggle();
        void next();
        void previous();
        /** Ends the session, like the bubble's stop button. */
        void close();
        /** The player left the shade after a long pause; the reading stays loaded. */
        void hidden();
    }

    private static final String CLOSE="fermer";
    // A reading left paused this long no longer occupies the shade and lock screen.
    private static final long IDLE_MS=15*60*1000L;

    private final Context context;
    private final Controls controls;
    private final MediaSession session;
    private final AudioManager audio;
    private final AudioFocusRequest focus;
    private final PowerManager.WakeLock wake;
    private boolean playing, noisyRegistered, released, dormant;
    private long renewed;
    private final android.os.Handler main=new android.os.Handler(android.os.Looper.getMainLooper());
    private final Runnable idle;

    // Headphones unplugged or Bluetooth disconnected: pause before the speaker takes over.
    private final BroadcastReceiver noisy=new BroadcastReceiver(){
        @Override public void onReceive(Context c,Intent intent){
            if(AudioManager.ACTION_AUDIO_BECOMING_NOISY.equals(intent.getAction()) && playing) controls.toggle();
        }
    };

    ScreenMedia(Context context,Controls controls){
        this.context=context;
        this.controls=controls;
        idle=()->{ release(false); dormant=true; controls.hidden(); };
        audio=context.getSystemService(AudioManager.class);
        focus=new AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
                .setAudioAttributes(new AudioAttributes.Builder().setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                        .setUsage(AudioAttributes.USAGE_MEDIA).build())
                // A call or another player takes the sound: pause, the reader resumes by hand.
                .setOnAudioFocusChangeListener(change->{ if(change<0 && playing) controls.toggle(); })
                .setWillPauseWhenDucked(true).build();
        wake=context.getSystemService(PowerManager.class)
                .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK,"VesprVox:ecran");
        wake.setReferenceCounted(false);
        session=new MediaSession(context,"Vespr Vox écran");
        session.setCallback(new MediaSession.Callback(){
            @Override public void onPlay(){ if(!playing) controls.toggle(); }
            @Override public void onPause(){ if(playing) controls.toggle(); }
            @Override public void onStop(){ controls.close(); }
            @Override public void onCustomAction(String action,android.os.Bundle extras){
                if(CLOSE.equals(action)) controls.close();
            }
            @Override public void onSkipToNext(){ controls.next(); }
            @Override public void onSkipToPrevious(){ controls.previous(); }
        });
        publish(false);
    }

    MediaSession.Token token(){ return session.getSessionToken(); }

    /**
     * Mirrors the voice engine. A loaded reading keeps the session active so the headset
     * play button resumes it; an empty queue releases everything.
     */
    void update(boolean active,boolean loaded,String sentence,int index,int total){
        if(released) return;
        playing=active;
        main.removeCallbacks(idle);
        if(!loaded){ dormant=false; release(false); return; }
        if(active) dormant=false;
        else if(dormant) return;
        else main.postDelayed(idle,IDLE_MS);
        if(active){
            audio.requestAudioFocus(focus);
            long now=SystemClock.elapsedRealtime();
            // Synthesis between sentences needs the processor while the screen is off.
            if(!wake.isHeld() || now-renewed>4*60*1000L){
                wake.acquire(10*60*1000L);
                renewed=now;
            }
            if(!noisyRegistered){
                IntentFilter filter=new IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY);
                if(android.os.Build.VERSION.SDK_INT>=33) context.registerReceiver(noisy,filter,Context.RECEIVER_NOT_EXPORTED);
                else context.registerReceiver(noisy,filter);
                noisyRegistered=true;
            }
        } else if(wake.isHeld()) wake.release();
        session.setMetadata(new MediaMetadata.Builder()
                .putString(MediaMetadata.METADATA_KEY_TITLE,sentence==null || sentence.isEmpty()?"Lecture d’écran":sentence)
                .putString(MediaMetadata.METADATA_KEY_ARTIST,"Vespr Vox · phrase "+(index+1)+" sur "+total).build());
        publish(active);
        session.setActive(true);
    }

    private void publish(boolean active){
        session.setPlaybackState(new PlaybackState.Builder()
                .setActions(PlaybackState.ACTION_PLAY|PlaybackState.ACTION_PAUSE|PlaybackState.ACTION_PLAY_PAUSE
                        |PlaybackState.ACTION_STOP|PlaybackState.ACTION_SKIP_TO_NEXT|PlaybackState.ACTION_SKIP_TO_PREVIOUS)
                .addCustomAction(new PlaybackState.CustomAction.Builder(CLOSE,"Fermer",R.drawable.ic_close).build())
                .setState(active?PlaybackState.STATE_PLAYING:PlaybackState.STATE_PAUSED,
                        PlaybackState.PLAYBACK_POSITION_UNKNOWN,1f).build());
    }

    boolean active(){ return !released && session.isActive(); }

    /** Ends the reading's media presence; with destroy, the session itself. */
    void release(boolean destroy){
        playing=false;
        main.removeCallbacks(idle);
        if(wake.isHeld()) wake.release();
        audio.abandonAudioFocusRequest(focus);
        if(noisyRegistered){
            try { context.unregisterReceiver(noisy); } catch(IllegalArgumentException ignored) {}
            noisyRegistered=false;
        }
        if(session.isActive()) session.setActive(false);
        if(destroy && !released){
            released=true;
            session.release();
        }
    }
}
