package dev.wicolian.boxdecktv;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import java.io.IOException;
import java.io.InputStream;

/** Redistributable anatomical stills. No records or simulated agent lights. */
final class Still {
    static Bitmap read(Context context, String name) {
        try (InputStream in = context.getAssets().open(name + ".webp")) {
            Bitmap image = BitmapFactory.decodeStream(in);
            if (image != null) image.prepareToDraw();
            return image;
        } catch (IOException unavailable) { return null; }
    }
}
