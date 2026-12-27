package app.danielthemaniel.patches.applemusic.extension;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapShader;
import android.graphics.Canvas;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.text.TextPaint;
import java.util.HashMap;
import java.util.Map;

/** Apple Music's own fonts and icons, looked up by name in its resources. */
final class Style {
    private static final String APP = "com.apple.android.music";

    private final Context context;
    private final Map<String, Drawable> icons = new HashMap<>();
    private final Paint picture = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
    private final Matrix matrix = new Matrix();

    Style(Context context) { this.context = context; }

    static int resource(Context context, String name, String type) {
        int id = context.getResources().getIdentifier(name, type, APP);
        return id != 0 ? id : context.getResources().getIdentifier(name, type, context.getPackageName());
    }

    static Typeface bold(Context context) { return font(context, "bold", Typeface.BOLD); }
    static Typeface medium(Context context) { return font(context, "medium", Typeface.NORMAL); }

    private static Typeface font(Context context, String name, int fallback) {
        try {
            int id = resource(context, name, "font");
            if (id != 0) return context.getResources().getFont(id);
        } catch (RuntimeException missing) { CarLog.w("Apple Music font unavailable", missing); }
        return Typeface.create(Typeface.SANS_SERIF, fallback);
    }

    static TextPaint text(Typeface font) {
        TextPaint paint = new TextPaint(Paint.ANTI_ALIAS_FLAG);
        paint.setTypeface(font);
        paint.setColor(0xffffffff);
        return paint;
    }

    /** Draws one of the app's icons in white, as large as fits a square around (x, y). */
    void icon(Canvas canvas, String name, float x, float y, float size, int alpha) {
        Drawable icon = icons.get(name);
        if (icon == null) {
            if (icons.containsKey(name)) return;
            int id = resource(context, name, "drawable");
            icon = id == 0 ? null : context.getDrawable(id);
            if (icon == null) CarLog.i("icon missing: " + name);
            else { icon = icon.mutate(); icon.setTint(0xffffffff); }
            icons.put(name, icon);
            if (icon == null) return;
        }
        float w = Math.max(1, icon.getIntrinsicWidth()), h = Math.max(1, icon.getIntrinsicHeight()), scale = size / Math.max(w, h);
        icon.setBounds(Math.round(x - w * scale / 2), Math.round(y - h * scale / 2), Math.round(x + w * scale / 2), Math.round(y + h * scale / 2));
        icon.setAlpha(alpha);
        icon.draw(canvas);
    }

    void picture(Canvas canvas, Bitmap bitmap, RectF at, float corner) {
        BitmapShader shader = new BitmapShader(bitmap, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP);
        matrix.setRectToRect(new RectF(0, 0, bitmap.getWidth(), bitmap.getHeight()), at, Matrix.ScaleToFit.FILL);
        shader.setLocalMatrix(matrix);
        picture.setShader(shader);
        canvas.drawRoundRect(at, corner, corner, picture);
    }
}
