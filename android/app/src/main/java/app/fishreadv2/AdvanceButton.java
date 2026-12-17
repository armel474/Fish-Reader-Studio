package app.fishreadv2;

import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.PixelFormat;
import android.graphics.drawable.GradientDrawable;
import android.animation.ValueAnimator;
import android.view.*;
import android.widget.ImageView;

/** A separate small window so the rest of the screen stays touchable. */
final class AdvanceButton extends android.widget.FrameLayout {
    private final WindowManager wm;
    private final WindowManager.LayoutParams params;
    private final SharedPreferences prefs;
    private final int slop;
    private int downX, downY;
    private float x,y;
    private boolean dragging, held;
    private final ValueAnimator busyPulse=ValueAnimator.ofFloat(1f,.5f);
    private final Runnable hold=()->{ held=true; performLongClick(); };

    AdvanceButton(Context context, Runnable next, Runnable toggle) {
        super(context);
        wm=context.getSystemService(WindowManager.class);
        prefs=context.getSharedPreferences("fish_reader_prefs",Context.MODE_PRIVATE);
        busyPulse.setDuration(360);
        busyPulse.setRepeatCount(ValueAnimator.INFINITE);
        busyPulse.setRepeatMode(ValueAnimator.REVERSE);
        busyPulse.addUpdateListener(a->setAlpha((float)a.getAnimatedValue()));
        slop=ViewConfiguration.get(context).getScaledTouchSlop();
        params=new WindowManager.LayoutParams(dp(48),dp(48),WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE | WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
                PixelFormat.TRANSLUCENT);
        params.gravity=Gravity.TOP|Gravity.START;
        ImageView icon=new ImageView(context);
        icon.setImageResource(R.drawable.ic_chevron_up);
        icon.setRotation(180);
        icon.setColorFilter(context.getColor(R.color.ic_launcher_background));
        addView(icon,new LayoutParams(dp(24),dp(24),Gravity.CENTER));
        setOnClickListener(v->next.run());
        setOnLongClickListener(v->{toggle.run();return true;});
    }

    private int dp(int dp){return Math.round(dp*getResources().getDisplayMetrics().density);}
    private int maxX(){return Math.max(1,getResources().getDisplayMetrics().widthPixels-params.width);}
    private int maxY(){return Math.max(1,getResources().getDisplayMetrics().heightPixels-params.height-dp(64));}

    void display(boolean show,boolean auto,boolean busy){
        if(!show){
            busyPulse.cancel();
            removeCallbacks(hold);
            if(getParent()!=null) wm.removeViewImmediate(this);
            return;
        }
        int diameter=dp(BubbleSize.clamp(prefs.getInt("advance_dp",40)));
        int size=Math.max(diameter,dp(48));
        params.width=params.height=size;
        GradientDrawable circle=new GradientDrawable();
        circle.setShape(GradientDrawable.OVAL);
        circle.setColor(getContext().getColor(R.color.vespr_teal));
        circle.setStroke(dp(auto?3:1),getContext().getColor(R.color.ic_launcher_background));
        setBackground(new android.graphics.drawable.InsetDrawable(circle,(size-diameter)/2));
        setContentDescription(auto?"Avancer, appui long pour désactiver le défilement automatique":
                "Avancer, appui long pour activer le défilement automatique");
        setEnabled(!busy);
        if(busy && ValueAnimator.areAnimatorsEnabled()){
            if(!busyPulse.isStarted())busyPulse.start();
        } else {
            busyPulse.cancel();
            setAlpha(busy?.55f:1f);
        }
        if(busy) removeCallbacks(hold);
        if(getParent()==null){
            params.x=Math.round(prefs.getFloat("advance_x",.5f)*maxX());
            params.y=Math.round(prefs.getFloat("advance_y",.96f)*maxY());
            try { wm.addView(this,params); } catch(WindowManager.BadTokenException|SecurityException ignored){}
        }
    }

    @Override public boolean onTouchEvent(MotionEvent e){
        if(!isEnabled()) return true;
        switch(e.getActionMasked()){
            case MotionEvent.ACTION_DOWN:
                downX=params.x; downY=params.y; x=e.getRawX(); y=e.getRawY();
                dragging=held=false;
                postDelayed(hold,ViewConfiguration.getLongPressTimeout());
                break;
            case MotionEvent.ACTION_MOVE:
                float dx=e.getRawX()-x,dy=e.getRawY()-y;
                if(!held && Math.hypot(dx,dy)>slop) dragging=true;
                if(dragging){
                    removeCallbacks(hold);
                    params.x=Math.max(0,Math.min(maxX(),downX+Math.round(dx)));
                    params.y=Math.max(0,Math.min(maxY(),downY+Math.round(dy)));
                    wm.updateViewLayout(this,params);
                }
                break;
            case MotionEvent.ACTION_UP:
                removeCallbacks(hold);
                if(dragging) prefs.edit().putFloat("advance_x",(float)params.x/maxX())
                        .putFloat("advance_y",(float)params.y/maxY()).apply();
                else if(!held) performClick();
                break;
            case MotionEvent.ACTION_CANCEL: removeCallbacks(hold); break;
            default: break;
        }
        return true;
    }

    @Override public boolean performClick(){ return super.performClick(); }
}
