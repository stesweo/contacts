package app.qincontacts;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Rect;
import android.net.Uri;
import android.view.View;

import java.io.InputStream;

/** The initial-letter profile icon: a grey circle with the first letter of the name. */
final class Avatar extends View {
    private final Paint ink = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final int size;
    private String letter = "#";

    Avatar(Context c, float sizePx) {
        super(c);
        size = Theme.px(sizePx);
        ink.setColor(Theme.text);
        setBackground(new android.graphics.drawable.ShapeDrawable(new android.graphics.drawable.shapes.OvalShape()));
        ((android.graphics.drawable.ShapeDrawable) getBackground()).getPaint().setColor(0xFF636366);
        ink.setTextAlign(Paint.Align.CENTER);
        ink.setTypeface(Theme.bold);
    }

    private Bitmap picture;

    /** A photo instead of the letter; null goes back to the letter. */
    void setPhoto(Uri uri) {
        picture = null;
        if (uri != null) {
            try (InputStream in = getContext().getContentResolver().openInputStream(uri)) {
                picture = BitmapFactory.decodeStream(in);
            } catch (Exception e) {
                picture = null;
            }
        }
        invalidate();
    }

    /** [name] may be null or a bare number: those show "#". */
    void setName(String name) {
        letter = letterFor(name);
        invalidate();
    }

    static String letterFor(String name) {
        if (name != null) {
            for (int i = 0; i < name.length(); i++) {
                char ch = name.charAt(i);
                if (Character.isLetter(ch)) return String.valueOf(Character.toUpperCase(ch));
            }
        }
        return "#";
    }

    @Override
    protected void onMeasure(int w, int h) {
        setMeasuredDimension(size, size);
    }

    @Override
    protected void onDraw(Canvas c) {
        float r = size / 2f;
        if (picture != null) {
            int side = Math.min(picture.getWidth(), picture.getHeight());
            int x = (picture.getWidth() - side) / 2, y = (picture.getHeight() - side) / 2;
            Path p = new Path();
            p.addCircle(size / 2f, size / 2f, size / 2f, Path.Direction.CW);
            c.save();
            c.clipPath(p);
            c.drawBitmap(picture, new Rect(x, y, x + side, y + side), new Rect(0, 0, size, size), null);
            c.restore();
            return;
        }
        ink.setTextSize(size * 0.54f);
        c.drawText(letter, r, r - (ink.descent() + ink.ascent()) / 2f, ink);
    }
}
