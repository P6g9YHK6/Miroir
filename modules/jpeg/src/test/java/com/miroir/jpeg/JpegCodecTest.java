package com.miroir.jpeg;

import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Color;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.GraphicsMode;

import java.io.ByteArrayOutputStream;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
public class JpegCodecTest {

    /** A real JPEG comes out, of the picture's size, and a lower quality makes it smaller. */
    @Test
    public void encodesAJpeg() {
        Bitmap b = Bitmap.createBitmap(64, 48, Bitmap.Config.ARGB_8888);
        for (int y = 0; y < 48; y++) for (int x = 0; x < 64; x++) b.setPixel(x, y, Color.rgb(x * 4, y * 5, (x * y) & 0xff));
        JpegCodec codec = new JpegCodec();
        ByteArrayOutputStream high = new ByteArrayOutputStream(), low = new ByteArrayOutputStream();
        assertTrue(codec.encode(b, 95, high));
        assertTrue(codec.encode(b, 10, low));
        byte[] jpeg = high.toByteArray();
        assertEquals((byte) 0xFF, jpeg[0]);
        assertEquals((byte) 0xD8, jpeg[1]);
        Bitmap back = BitmapFactory.decodeByteArray(jpeg, 0, jpeg.length);
        assertEquals(64, back.getWidth());
        assertEquals(48, back.getHeight());
        assertTrue(low.size() < high.size());
    }
}
