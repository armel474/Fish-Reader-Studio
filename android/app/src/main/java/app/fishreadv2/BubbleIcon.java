package app.fishreadv2;

import android.content.Context;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.view.Gravity;
import android.widget.FrameLayout;
import android.widget.ImageView;

/** The preview and overlay use the same dimensions, border and speaker. */
final class BubbleIcon extends FrameLayout {
    BubbleIcon(Context context, ReaderTheme palette, int diameter) {
        super(context);
        int size = BubbleSize.clamp(diameter);
        float density = getResources().getDisplayMetrics().density;
        int pixels = Math.round(size * density);
        int glyph = Math.round(BubbleSize.glyph(size) * density);
        GradientDrawable bg = new GradientDrawable();
        bg.setShape(GradientDrawable.OVAL);
        bg.setColor(Color.parseColor(palette.accent));
        bg.setStroke(Math.round(size * density * 3f / 56f), Color.parseColor(palette.surface));
        android.view.View disc = new android.view.View(context);
        disc.setBackground(bg);
        addView(disc, new LayoutParams(pixels, pixels, Gravity.CENTER));
        ImageView icon = new ImageView(context);
        icon.setImageResource(R.drawable.ic_speaker);
        icon.setColorFilter(Color.parseColor(palette.onAccent));
        addView(icon, new LayoutParams(glyph, glyph, Gravity.CENTER));
    }
}
