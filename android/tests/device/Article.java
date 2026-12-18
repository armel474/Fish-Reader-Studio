package org.vespr.fixture;

import android.app.Activity;
import android.os.Bundle;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

/** Isolated, synthetic document. The first upward command succeeds without moving. */
public class Article extends Activity {
    public void onCreate(Bundle state){
        super.onCreate(state);
        ScrollView page=new ScrollView(this);
        page.setAccessibilityDelegate(new View.AccessibilityDelegate(){
            @Override public boolean performAccessibilityAction(View view,int action,Bundle args){
                if(action==android.view.accessibility.AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD
                        || action==android.R.id.accessibilityActionScrollUp){
                    android.util.Log.i("VesprFixture","up");
                    page.scrollBy(0,-720);
                    return true;
                }
                if(action==android.view.accessibility.AccessibilityNodeInfo.ACTION_SCROLL_FORWARD
                        || action==android.R.id.accessibilityActionScrollDown){
                    android.util.Log.i("VesprFixture","down");
                    page.scrollBy(0,720);
                    return true;
                }
                return super.performAccessibilityAction(view,action,args);
            }
        });
        LinearLayout body=new LinearLayout(this);
        body.setOrientation(LinearLayout.VERTICAL);
        for(int i=1;i<=40;i++){
            TextView line=new TextView(this);
            line.setText("Paragraphe "+i+" du document de lecture.");
            if(i==5 && getIntent().getBooleanExtra("selected",false)){
                line.setTextIsSelectable(true);
                android.text.Selection.setSelection((android.text.Spannable)line.getText(),16,24);
            }
            line.setTextSize(15);
            line.setGravity(android.view.Gravity.CENTER_VERTICAL);
            line.setPadding(22,0,0,0);
            body.addView(line,new LinearLayout.LayoutParams(-1,120));
        }
        if(getIntent().getBooleanExtra("visual",false))
            body.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
        page.addView(body);
        setContentView(page);
    }
}
