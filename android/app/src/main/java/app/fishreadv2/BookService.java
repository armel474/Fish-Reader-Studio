package app.fishreadv2;

import android.app.*;
import android.content.*;
import android.media.AudioManager;
import android.media.AudioFocusRequest;
import android.media.AudioAttributes;
import android.media.session.*;
import android.os.*;
import android.widget.Toast;
import java.util.List;

/** One local reader shared by the activity, notification and lock screen. */
public final class BookService extends Service implements FishVoiceEngine.PlaybackListener {
    private static final String CHANNEL="vespr_documents";
    private static final int ID=4103;
    private final LocalBinder binder=new LocalBinder();
    final class LocalBinder extends Binder { BookService service(){return BookService.this;} }
    private MediaSession media;
    private AudioManager manager;
    private AudioFocusRequest focus;
    private FishVoiceEngine engine;
    private PowerManager.WakeLock wake;
    private boolean foreground;
    private long renewed;
    Book current;
    Runnable refresh;
    private SharedPreferences positions;

    @Override public IBinder onBind(Intent intent){return binder;}
    @Override public void onCreate(){
        super.onCreate();
        positions=getSharedPreferences("book_positions",MODE_PRIVATE);
        engine=new FishVoiceEngine(this);
        engine.setListener(this);
        manager=getSystemService(AudioManager.class);
        focus=new AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
                .setAudioAttributes(new AudioAttributes.Builder().setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                        .setUsage(AudioAttributes.USAGE_MEDIA).build())
                .setOnAudioFocusChangeListener(change->{if(change<0) pause();})
                .setWillPauseWhenDucked(true).build();
        wake=getSystemService(PowerManager.class).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK,"VesprVox:lecture");
        wake.setReferenceCounted(false);
        getSystemService(NotificationManager.class).createNotificationChannel(
                new NotificationChannel(CHANNEL,"Lecture de documents",NotificationManager.IMPORTANCE_LOW));
        media=new MediaSession(this,"Vespr Vox");
        media.setCallback(new MediaSession.Callback(){
            @Override public void onPlay(){play();}
            @Override public void onPause(){pause();}
            @Override public void onSkipToNext(){move(1);}
            @Override public void onSkipToPrevious(){move(-1);}
            @Override public void onStop(){finishBook();}
        });
    }

    @Override public int onStartCommand(Intent intent,int flags,int startId){
        if(current==null){stopSelf();return START_NOT_STICKY;}
        String cmd=intent==null?null:intent.getAction();
        if("toggle".equals(cmd)) {if(playing()) pause(); else play();}
        else if("stop".equals(cmd)) finishBook();
        else if("next".equals(cmd)) move(1);
        else if("previous".equals(cmd)) move(-1);
        return START_NOT_STICKY;
    }

    boolean playing(){return engine.isPlaying();}
    boolean owns(Book book){return current!=null && book!=null && book.file.equals(current.file);}
    int index(){return engine.getCurrentIndex();}
    int saved(Book book){return Math.min(book.lines.size()-1,positions.getInt(book.file.getName(),0));}
    String voice(){return engine.getSelectedVoice().label;}
    float speed(){return engine.getSpeedMultiplier();}
    List<FishVoiceEngine.VoiceSpec> voices(){return engine.voices();}
    void voice(String id){engine.setSelectedVoiceById(id);}
    void speed(float speed){engine.setSpeedMultiplier(speed);}

    void start(Book book,int at){
        if(!VoicePacks.ready(this,true) && !VoicePacks.ready(this,false)){
            Toast.makeText(this,"Télécharge une voix dans l’onglet Voix.",Toast.LENGTH_LONG).show();
            return;
        }
        if(current!=null && !owns(book)) finishBook();
        current=book;
        if(!activate())return;
        engine.readBook(book,at);
    }
    private boolean activate(){
        if(current==null) return false;
        if(!foreground)startForegroundService(new Intent(this,BookService.class));
        startForeground(ID,notification());
        foreground=true;
        if(manager.requestAudioFocus(focus)!=AudioManager.AUDIOFOCUS_REQUEST_GRANTED){
            finishBook();
            Toast.makeText(this,"Une autre application utilise le son.",Toast.LENGTH_SHORT).show();
            return false;
        }
        media.setActive(true);
        return true;
    }
    void play(){if(!playing() && activate())engine.resume();}
    void pause(){if(playing())engine.pause();}
    void move(int delta){if(delta>0)engine.nextSentence();else engine.previousSentence();}
    void finishBook(){
        current=null;
        engine.stopAndClear();
        releasePlayback();
        if(refresh!=null)refresh.run();
    }
    private void releasePlayback(){
        if(wake.isHeld())wake.release();
        manager.abandonAudioFocusRequest(focus);
        media.setActive(false);
        if(foreground){stopForeground(STOP_FOREGROUND_REMOVE); foreground=false;stopSelf();}
    }

    @Override public void onSentenceCompleted(String sentence){
        if(current!=null && index()+1==current.lines.size())
            positions.edit().remove(current.file.getName()).apply();
    }
    @Override public void onPlaybackError(String msg){Toast.makeText(this,msg,Toast.LENGTH_LONG).show();}
    @Override public void onStateChanged(boolean playing,boolean loading,int index,int total,
            String sentence,String voice,float speed,int paragraph){
        if(current==null)return;
        if(total==0){
            current=null;
            releasePlayback();
        }else{
            positions.edit().putInt(current.file.getName(),index).apply();
            if(playing){
                long now=SystemClock.elapsedRealtime();
                if(!wake.isHeld() || now-renewed>4*60*1000L){
                    wake.acquire(10*60*1000L);
                    renewed=now;
                }
            }else{
                if(wake.isHeld())wake.release();
                manager.abandonAudioFocusRequest(focus);
            }
            media.setMetadata(new android.media.MediaMetadata.Builder()
                    .putString(android.media.MediaMetadata.METADATA_KEY_TITLE,current.title)
                    .putString(android.media.MediaMetadata.METADATA_KEY_ARTIST,"Phrase "+(index+1)+" sur "+total).build());
            media.setPlaybackState(new PlaybackState.Builder()
                    .setActions(PlaybackState.ACTION_PLAY|PlaybackState.ACTION_PAUSE|PlaybackState.ACTION_PLAY_PAUSE
                            |PlaybackState.ACTION_SKIP_TO_NEXT|PlaybackState.ACTION_SKIP_TO_PREVIOUS|PlaybackState.ACTION_STOP)
                    .setState(playing?PlaybackState.STATE_PLAYING:PlaybackState.STATE_PAUSED,
                            PlaybackState.PLAYBACK_POSITION_UNKNOWN,playing?speed:0).build());
            if(foreground)startForeground(ID,notification());
        }
        if(refresh!=null)refresh.run();
    }

    private Notification.Action action(String cmd,String label,int image){
        PendingIntent tap=PendingIntent.getService(this,0,new Intent(this,BookService.class).setAction(cmd),
                PendingIntent.FLAG_IMMUTABLE|PendingIntent.FLAG_UPDATE_CURRENT);
        return new Notification.Action.Builder(android.graphics.drawable.Icon.createWithResource(this,image),label,tap).build();
    }
    private Notification notification(){
        Intent open=new Intent(this,BookActivity.class).putExtra("book",current.file.getName())
                .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP|Intent.FLAG_ACTIVITY_CLEAR_TOP);
        return new Notification.Builder(this,CHANNEL)
                .setContentIntent(PendingIntent.getActivity(this,ID,open,PendingIntent.FLAG_IMMUTABLE|PendingIntent.FLAG_UPDATE_CURRENT))
                .setSmallIcon(R.drawable.ic_vespr).setContentTitle(current.title)
                .setContentText("Phrase "+(index()+1)+" sur "+current.lines.size())
                .setOnlyAlertOnce(true).setOngoing(true)
                .addAction(action("previous","Précédente",R.drawable.ic_previous))
                .addAction(action("toggle",playing()?"Pause":"Lire",playing()?R.drawable.ic_pause:R.drawable.ic_play))
                .addAction(action("next","Suivante",R.drawable.ic_next))
                .addAction(action("stop","Arrêter",R.drawable.ic_stop))
                .setStyle(new Notification.MediaStyle().setMediaSession(media.getSessionToken()).setShowActionsInCompactView(0,1,2))
                .build();
    }

    @Override public void onDestroy(){
        current=null;
        refresh=null;
        releasePlayback();
        media.release();
        engine.shutdown();
        super.onDestroy();
    }
}
