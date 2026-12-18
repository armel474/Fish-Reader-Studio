package app.fishreadv2;

import android.content.Context;
import android.graphics.drawable.GradientDrawable;
import android.view.Gravity;
import android.widget.FrameLayout;
import android.widget.ImageView;

/** The preview and overlay use the same dimensions, border and mark. */
final class BubbleIcon extends FrameLayout {
    BubbleIcon(Context context, int diameter) {
        super(context);
        int size = BubbleSize.clamp(diameter);
        float density = getResources().getDisplayMetrics().density;
        int pixels = Math.round(size * density);
        int glyph = Math.round(BubbleSize.mark(size) * density);
        GradientDrawable bg = new GradientDrawable();
        bg.setShape(GradientDrawable.OVAL);
        bg.setColor(context.getColor(R.color.vespr_teal));
        bg.setStroke(Math.max(1, Math.round(density)), context.getColor(R.color.ic_launcher_background));
        android.view.View disc = new android.view.View(context);
        disc.setBackground(bg);
        addView(disc, new LayoutParams(pixels, pixels, Gravity.CENTER));
        ImageView icon = new ImageView(context);
        icon.setImageResource(R.drawable.ic_vespr);
        icon.setColorFilter(context.getColor(R.color.ic_launcher_background));
        addView(icon, new LayoutParams(glyph, glyph, Gravity.CENTER));
    }
}
