package app.fishreadv2;

import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.PixelFormat;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.InsetDrawable;
import android.view.*;
import android.widget.ImageView;
import android.widget.LinearLayout;

/** Two independent accessibility targets in one draggable window. */
final class AdvanceButton extends LinearLayout {
    private final WindowManager wm;
    private final WindowManager.LayoutParams params;
    private final SharedPreferences prefs;
    private final ImageView up, down;
    private final int slop;
    private int downX, downY;
    private float x,y;
    private boolean dragging;

    AdvanceButton(Context context, Runnable previous, Runnable next, Runnable toggle) {
        super(context);
        wm=context.getSystemService(WindowManager.class);
        prefs=context.getSharedPreferences("fish_reader_prefs",Context.MODE_PRIVATE);
        slop=ViewConfiguration.get(context).getScaledTouchSlop();
        params=new WindowManager.LayoutParams(dp(48),dp(96),WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE | WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
                PixelFormat.TRANSLUCENT);
        params.gravity=Gravity.TOP|Gravity.START;
        setOrientation(VERTICAL);
        setGravity(Gravity.CENTER_HORIZONTAL);
        up=arrow(previous);
        up.setContentDescription("Remonter et choisir une phrase");
        View divider=new View(context);
        divider.setBackgroundColor(0x88F5F3EB);
        addView(divider,new LayoutParams(dp(18),dp(1)));
        down=arrow(next);
        down.setRotation(180);
        down.setOnLongClickListener(v->{toggle.run();return true;});
    }

    private ImageView arrow(Runnable press){
        ImageView icon=new ImageView(getContext());
        icon.setImageResource(R.drawable.ic_chevron_up);
        icon.setScaleType(ImageView.ScaleType.CENTER);
        icon.setColorFilter(getContext().getColor(R.color.ic_launcher_background));
        icon.setOnClickListener(v->press.run());
        icon.setFocusable(true);
        addView(icon,new LayoutParams(LayoutParams.MATCH_PARENT,0,1));
        return icon;
    }

    private int dp(int dp){return Math.round(dp*getResources().getDisplayMetrics().density);}
    private int maxX(){return Math.max(1,getResources().getDisplayMetrics().widthPixels-params.width);}
    private int maxY(){return Math.max(1,getResources().getDisplayMetrics().heightPixels-params.height-dp(64));}

    void display(boolean show,boolean auto,boolean busy,boolean playing){
        if(!show){
            if(getParent()!=null) wm.removeViewImmediate(this);
            return;
        }
        int diameter=dp(BubbleSize.clamp(prefs.getInt("advance_dp",40)));
        int size=Math.max(diameter,dp(48));
        boolean resized=params.width!=size;
        params.width=size;
        params.height=size*2+dp(1);
        GradientDrawable pill=new GradientDrawable();
        pill.setCornerRadius(diameter/2f);
        pill.setColor(getContext().getColor(R.color.vespr_teal));
        pill.setStroke(dp(auto?2:1),getContext().getColor(R.color.ic_launcher_background));
        setBackground(new InsetDrawable(pill,(size-diameter)/2));
        setPadding(0,0,0,0);
        down.setLongClickable(playing);
        down.setContentDescription(!playing?"Descendre et choisir une phrase":
                auto?"Avancer, maintenir pour désactiver le défilement automatique":
                "Avancer, maintenir pour activer le défilement automatique");
        up.setEnabled(!busy);
        down.setEnabled(!busy);
        setAlpha(busy?.55f:1f);
        if(getParent()==null || resized){
            params.x=Math.round(prefs.getFloat("advance_x",.97f)*maxX());
            params.y=Math.round(prefs.getFloat("advance_y",.90f)*maxY());
            try {
                if(getParent()==null) wm.addView(this,params);
                else wm.updateViewLayout(this,params);
            } catch(WindowManager.BadTokenException|SecurityException ignored){}
        }
    }

    @Override public boolean onInterceptTouchEvent(MotionEvent e){
        if(e.getActionMasked()==MotionEvent.ACTION_DOWN){
            downX=params.x; downY=params.y; x=e.getRawX(); y=e.getRawY();
            dragging=false;
        } else if(e.getActionMasked()==MotionEvent.ACTION_MOVE && Math.hypot(e.getRawX()-x,e.getRawY()-y)>slop){
            dragging=true;
        }
        return dragging;
    }

    @Override public boolean onTouchEvent(MotionEvent e){
        if(!dragging) return super.onTouchEvent(e);
        if(e.getActionMasked()==MotionEvent.ACTION_MOVE || e.getActionMasked()==MotionEvent.ACTION_UP){
            params.x=Math.max(0,Math.min(maxX(),downX+Math.round(e.getRawX()-x)));
            params.y=Math.max(0,Math.min(maxY(),downY+Math.round(e.getRawY()-y)));
            wm.updateViewLayout(this,params);
            if(e.getActionMasked()==MotionEvent.ACTION_UP)
                prefs.edit().putFloat("advance_x",(float)params.x/maxX())
                        .putFloat("advance_y",(float)params.y/maxY()).apply();
        }
        return true;
    }
}
