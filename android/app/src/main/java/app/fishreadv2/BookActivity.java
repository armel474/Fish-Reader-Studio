package app.fishreadv2;

import android.app.*;
import android.content.*;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.*;
import android.view.*;
import android.widget.*;
import java.io.File;
import java.util.Arrays;
import java.util.Comparator;
import java.util.concurrent.*;

/** Local library and sentence reader. Importing never interrupts an existing session. */
public final class BookActivity extends Activity {
    static boolean visible;
    @Override protected void onStart(){
        super.onStart();
        visible=true;
        FishOverlayService.enterReader();
    }
    @Override protected void onStop(){
        visible=false;
        super.onStop();
    }
    private final ExecutorService io=Executors.newSingleThreadExecutor();
    private final Runnable redraw=this::refresh;
    private ReaderTheme palette;
    private LinearLayout root;
    private BookService service;
    private Book book;
    private volatile int generation;
    private int index=-1;
    private Future<?> pending;
    private ListView list;
    private TextView progress,voice,speed;
    private ImageView play;
    private boolean bound;
    private int requestedIndex=-1;
    private final ServiceConnection connection=new ServiceConnection(){
        @Override public void onServiceConnected(ComponentName name,IBinder binder){
            service=((BookService.LocalBinder)binder).service();
            service.refresh=redraw;
            refresh();
        }
        @Override public void onServiceDisconnected(ComponentName name){service=null;}
    };

    @Override protected void onCreate(Bundle state){
        super.onCreate(state);
        palette=ReaderTheme.forId(getSharedPreferences("fish_reader_prefs",MODE_PRIVATE).getString("theme","papier"));
        bound=bindService(new Intent(this,BookService.class),connection,BIND_AUTO_CREATE);
        if(state!=null && state.getString("book")!=null) open(state.getString("book"));
        else handle(getIntent());
    }
    @Override protected void onNewIntent(Intent intent){
        super.onNewIntent(intent);
        setIntent(intent);
        handle(intent);
    }
    @Override protected void onResume(){
        super.onResume();
        if(service!=null)service.refresh=redraw;
        refresh();
    }
    @Override protected void onSaveInstanceState(Bundle out){
        super.onSaveInstanceState(out);
        if(book!=null)out.putString("book",book.file.getName());
    }
    @Override protected void onDestroy(){
        generation++;
        io.shutdownNow();
        if(service!=null && service.refresh==redraw)service.refresh=null;
        if(bound)unbindService(connection);
        super.onDestroy();
    }
    private File library(){return ImportBook.root(this);}
    private int dp(int v){return Math.round(v*getResources().getDisplayMetrics().density);}
    private int color(String hex){return Color.parseColor(hex);}
    private GradientDrawable tile(String hex){
        GradientDrawable d=new GradientDrawable();
        d.setColor(color(hex));d.setCornerRadius(dp(15));return d;
    }
    private LinearLayout row(){
        LinearLayout l=new LinearLayout(this);
        l.setGravity(Gravity.CENTER_VERTICAL);
        root.addView(l,new LinearLayout.LayoutParams(-1,-2));
        return l;
    }
    private TextView label(String text,int size){
        TextView v=new TextView(this);
        v.setText(text);v.setTextSize(size);v.setTextColor(color(palette.ink));
        v.setPadding(dp(8),dp(8),dp(8),dp(8));
        v.setLineSpacing(dp(3),1);
        return v;
    }
    private void add(LinearLayout parent,View v,boolean active,Runnable action){
        v.setBackground(tile(active?palette.accent:palette.surface));
        v.setOnClickListener(t->action.run());
        LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(0,-2,1);
        lp.setMargins(dp(3),dp(4),dp(3),dp(4));
        v.setMinimumHeight(dp(50));parent.addView(v,lp);
    }
    private TextView button(LinearLayout parent,String text,boolean active,Runnable action){
        TextView v=label(text,15);
        v.setGravity(Gravity.CENTER);
        v.setTextColor(color(active?palette.onAccent:palette.accent));
        add(parent,v,active,action);
        return v;
    }
    private ImageView icon(LinearLayout parent,int res,String name,boolean active,Runnable action){
        ImageView v=new ImageView(this);
        v.setImageResource(res);v.setScaleType(ImageView.ScaleType.CENTER);
        v.setColorFilter(color(active?palette.onAccent:palette.accent));
        v.setContentDescription(name);v.setTooltipText(name);
        add(parent,v,active,action);
        return v;
    }
    private void screen(String title,boolean reader){
        generation++;
        if(pending!=null)pending.cancel(true);
        book=null;
        requestedIndex=-1;
        index=-1;
        root=new LinearLayout(this);root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(13),dp(12),dp(13),dp(14));
        root.setBackgroundColor(color(palette.paper));
        if(reader)setContentView(root);
        else{
            ScrollView scroll=new ScrollView(this);
            scroll.setFillViewport(true);scroll.addView(root);setContentView(scroll);
        }
        TextView name=label("VESPR VOX    /    "+(reader?"LECTURE":"BIBLIOTHÈQUE"),12);
        name.setLetterSpacing(.12f);name.setTextColor(color(palette.accent));root.addView(name);
        TextView h=label(title,reader?23:30);
        h.setTypeface(Typeface.SERIF);h.setMaxLines(2);h.setEllipsize(android.text.TextUtils.TruncateAt.END);
        root.addView(h);
    }

    private void handle(Intent intent){
        String name=intent.getStringExtra("book");
        Uri uri=intent.getData();
        String shared=intent.getStringExtra("shared");
        if(name!=null)open(name);
        else if(uri!=null)importFile(uri);
        else if(shared!=null)confirmLink(shared);
        else shelf();
    }
    private void shelf(){
        screen("Mes lectures",false);
        setIntent(new Intent(this,BookActivity.class));
        button(row(),"Ouvrir un fichier",true,()->{
            Intent pick=new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
                    .setType("*/*").putExtra(Intent.EXTRA_MIME_TYPES,Book.TYPES);
            startActivityForResult(pick,42);
        });
        root.addView(label("PDF, Word (.docx) et texte UTF-8. Pour un article, utilise Partager depuis ton navigateur.",15));
        if(!VoicePacks.ready(this,true) && !VoicePacks.ready(this,false)){
            root.addView(label("Télécharge une voix dans l’onglet Voix avant ta première écoute.",14));
        }
        root.addView(label("Les textes importés et la phrase de reprise restent sur cet appareil.",14));
        int token=generation;
        pending=io.submit(()->{
            File[] files=library().listFiles((dir,n)->n.endsWith(".txt"));
            if(files==null)return;
            Arrays.sort(files,Comparator.comparingLong(File::lastModified).reversed());
            for(File file:files){
                if(Thread.currentThread().isInterrupted())return;
                String title;
                try{title=Book.title(file);}catch(Exception e){title="Lecture indisponible";}
                String caption=title;
                runOnUiThread(()->{
                    if(token!=generation)return;
                    LinearLayout line=row();
                    TextView entry=button(line,caption,false,()->open(file.getName()));
                    entry.setGravity(Gravity.START|Gravity.CENTER_VERTICAL);
                    entry.setMaxLines(3);
                    ImageView remove=icon(line,R.drawable.ic_close,"Supprimer "+caption,false,()->delete(file,caption));
                    LinearLayout.LayoutParams lp=(LinearLayout.LayoutParams)remove.getLayoutParams();
                    lp.weight=0;lp.width=dp(50);
                });
            }
        });
    }
    private void delete(File file,String title){
        new AlertDialog.Builder(this).setTitle("Supprimer cette lecture ?").setMessage(title)
                .setNegativeButton("Annuler",null).setPositiveButton("Supprimer",(d,i)->{
                    if(service!=null && service.current!=null && service.current.file.equals(file))service.finishBook();
                    if(file.delete())getSharedPreferences("book_positions",MODE_PRIVATE).edit().remove(file.getName()).apply();
                    else Toast.makeText(this,"Suppression impossible.",Toast.LENGTH_SHORT).show();
                    shelf();
                }).show();
    }
    @Override protected void onActivityResult(int request,int result,Intent data){
        super.onActivityResult(request,result,data);
        if(request==42 && result==RESULT_OK && data!=null && data.getData()!=null)importFile(data.getData());
    }
    private void importFile(Uri uri){
        int token=generation+1;
        load("Importation locale",()->ImportBook.read(this,uri,msg->page(token,msg)),null);
    }
    private void page(int token,String message){
        runOnUiThread(()->{if(token==generation && book==null && progress!=null)progress.setText(message);});
    }
    private void open(String name){load("Ouverture",()->Book.load(library(),name),null);}
    private void confirmLink(String shared){
        String url=WebArticle.link(shared);
        screen("Article partagé",false);
        try{
            String host=WebArticle.target(url).host();
            root.addView(label(host,21));
            root.addView(label("En chargeant l’article, tu contactes ce site. Seul le texte extrait sera conservé localement.",16));
            button(row(),"Charger l’article",true,()->load("Chargement de l’article",()->WebArticle.fetch(library(),url),shared));
        }catch(Exception e){
            root.addView(label("Utilise un lien HTTPS public ou partage directement le texte.",16));
        }
        fallback(shared);
    }
    private void fallback(String shared){
        if(shared!=null){
            String url=WebArticle.link(shared);
            String plain=url==null?shared:shared.replace(url,"").trim();
            if(!plain.isEmpty())button(row(),"Lire le texte partagé",false,()->
                    load("Texte partagé",()->Book.save(library(),"Texte partagé",plain),null));
        }
        button(row(),"Mes lectures",false,this::shelf);
    }
    private void load(String title,Callable<Book> task,String shared){
        screen(title,false);
        progress=label("Préparation…",16);root.addView(progress);
        button(row(),"Annuler",false,this::shelf);
        int token=generation;
        pending=io.submit(()->{
            try{
                Book ready=task.call();
                runOnUiThread(()->{if(token==generation)reader(ready);});
            }catch(Exception ex){
                runOnUiThread(()->{
                    if(token!=generation)return;
                    screen("Lecture indisponible",false);
                    root.addView(label(shared!=null?"Le site n’a pas fourni un article accessible. Partage le texte depuis ton navigateur.":
                            "Vérifie le format et les autorisations. Les fichiers protégés ou trop volumineux ne sont pas pris en charge.",16));
                    fallback(shared);
                });
            }
        });
    }

    private void reader(Book ready){
        screen(ready.title,true);
        book=ready;
        setIntent(new Intent(this,BookActivity.class).putExtra("book",ready.file.getName()));
        progress=label("",14);root.addView(progress);
        list=new ListView(this);
        list.setDivider(null);
        list.setAdapter(new BaseAdapter(){
            public int getCount(){return ready.lines.size();}
            public Object getItem(int pos){return ready.lines.get(pos);}
            public long getItemId(int pos){return pos;}
            public View getView(int pos,View recycled,ViewGroup parent){
                TextView t=recycled==null?label("",19):(TextView)recycled;
                boolean active=pos==index;
                t.setText(ready.lines.get(pos));
                t.setTypeface(Typeface.SERIF);
                t.setTextColor(color(active?palette.onAccent:palette.ink));
                t.setBackground(tile(active?palette.accent:palette.paper));
                t.setPadding(dp(13),dp(12),dp(13),dp(12));
                t.setSelected(active);
                return t;
            }
        });
        list.setOnItemClickListener((p,v,i,id)->startAt(i));
        root.addView(list,new LinearLayout.LayoutParams(-1,0,1));
        LinearLayout controls=row();
        icon(controls,R.drawable.ic_previous,"Phrase précédente",false,()->move(-1));
        play=icon(controls,R.drawable.ic_play,"Lire",true,()->{
            if(service==null)return;
            if(!service.owns(book))startAt(service.saved(book));
            else if(service.playing())service.pause();
            else service.play();
        });
        icon(controls,R.drawable.ic_next,"Phrase suivante",false,()->move(1));
        icon(controls,R.drawable.ic_stop,"Arrêter",false,()->{if(service!=null && service.owns(book))service.finishBook();});
        LinearLayout options=row();
        voice=button(options,"Voix",false,this::chooseVoice);
        speed=button(options,"Vitesse",false,this::chooseSpeed);
        button(options,"Bibliothèque",false,this::shelf);
        refresh();
    }

    private void startAt(int at){
        if(service==null)return;
        if(Build.VERSION.SDK_INT>=33 && checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS)
                !=android.content.pm.PackageManager.PERMISSION_GRANTED && !getPreferences(MODE_PRIVATE).getBoolean("asked",false)){
            getPreferences(MODE_PRIVATE).edit().putBoolean("asked",true).apply();
            requestedIndex=at;
            requestPermissions(new String[]{android.Manifest.permission.POST_NOTIFICATIONS},7);
            return;
        }
        service.start(book,at);
    }
    @Override public void onRequestPermissionsResult(int code,String[] names,int[] grants){
        super.onRequestPermissionsResult(code,names,grants);
        if(code==7 && requestedIndex>=0 && book!=null && service!=null){
            int at=requestedIndex;
            requestedIndex=-1;
            service.start(book,at);
        }
    }
    private void move(int delta){
        if(service==null)return;
        if(service.owns(book))service.move(delta);
        else startAt(Math.max(0,Math.min(book.lines.size()-1,service.saved(book)+delta)));
    }
    private void chooseVoice(){
        if(service==null)return;
        if(!VoicePacks.ready(this,true) && !VoicePacks.ready(this,false)){
            Toast.makeText(this,"Télécharge une voix dans l’onglet Voix.",Toast.LENGTH_LONG).show();
            return;
        }
        PopupMenu menu=new PopupMenu(this,voice);
        for(FishVoiceEngine.VoiceSpec v:service.voices()){
            if(VoicePacks.ready(this,v.pocket()))menu.getMenu().add(v.label).setOnMenuItemClickListener(item->{
                service.voice(v.id);refresh();return true;
            });
        }
        menu.show();
    }
    private void chooseSpeed(){
        if(service==null)return;
        PopupMenu menu=new PopupMenu(this,speed);
        for(float v:new float[]{.85f,1,1.25f,1.5f,1.75f,2}){
            menu.getMenu().add(Float.toString(v).replace('.',',')+"×").setOnMenuItemClickListener(item->{
                service.speed(v);refresh();return true;
            });
        }
        menu.show();
    }
    private void refresh(){
        if(book==null || service==null)return;
        boolean owned=service.owns(book), running=owned && service.playing();
        int position=owned?service.index():service.saved(book);
        if(index!=position){
            index=position;
            list.invalidateViews();
            list.setSelectionFromTop(index,dp(20));
        }
        progress.setText("Phrase "+(index+1)+" sur "+book.lines.size()+"   ·   "+(100L*(index+1)/book.lines.size())+" %");
        play.setImageResource(running?R.drawable.ic_pause:R.drawable.ic_play);
        play.setContentDescription(running?"Pause":"Lire");
        play.setTooltipText(play.getContentDescription());
        voice.setText(service.voice());
        speed.setText(Float.toString(service.speed()).replace('.',',')+"×");
    }
}
