package app.qincontacts;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Rect;
import android.graphics.drawable.Drawable;
import android.net.Uri;
import android.view.View;

import java.io.InputStream;

/** The initial-letter profile icon: a framed square with the first letter of the name. */
final class Avatar extends View {
    private final Paint ink = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final int size;
    private String letter = "#";

    Avatar(Context c, float sizePx) {
        super(c);
        size = Theme.px(sizePx);
        ink.setColor(Theme.text);
        ink.setShadowLayer(Theme.dp(3), 0, 0, 0x806EFAE1);
        setBackground(Theme.shape(Theme.cardHi, Theme.line, 1, 6));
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
            // The same outline as Frame draws: top-left and bottom-right corners cut off.
            float in = Theme.dp(1) / 2f, far = size - in;
            float cut = Math.min(Theme.dp(12), (far - in) / 3f);
            Path p = new Path();
            p.moveTo(in + cut, in);
            p.lineTo(far, in);
            p.lineTo(far, far - cut);
            p.lineTo(far - cut, far);
            p.lineTo(in, far);
            p.lineTo(in, in + cut);
            p.close();
            c.save();
            c.clipPath(p);
            c.drawBitmap(picture, new Rect(x, y, x + side, y + side), new Rect(0, 0, size, size), null);
            c.restore();
            Drawable edge = Theme.shape(0, Theme.line, 1, 6);
            edge.setBounds(0, 0, size, size);
            edge.draw(c);
            return;
        }
        ink.setTextSize(size * 0.54f);
        c.drawText(letter, r, r - (ink.descent() + ink.ascent()) / 2f, ink);
    }
}
