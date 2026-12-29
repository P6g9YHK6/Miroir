package com.miroir.camera;

import android.content.Context;
import android.graphics.Rect;
import android.hardware.camera2.CameraCharacteristics;
import android.hardware.camera2.CameraManager;
import android.hardware.camera2.CaptureRequest;
import android.os.Handler;
import android.os.Looper;
import android.util.Range;

import com.miroir.core.Camera;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;
import org.robolectric.shadow.api.Shadow;
import org.robolectric.shadows.ShadowCameraCharacteristics;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.robolectric.Shadows.shadowOf;

/** What a lens offers for light, focus and zoom, read from fake Camera2 characteristics. */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
public class CameraFeedControlsTest {
    private static int next;

    /** A feed of a new camera with these characteristics. */
    private static CameraFeed feed(CameraCharacteristics c) {
        Context context = RuntimeEnvironment.getApplication();
        String id = String.valueOf(next++);
        shadowOf(context.getSystemService(CameraManager.class)).addCamera(id, c);
        Camera.Lens lens = new Camera.Lens(id, null, false, 12, 1.8f, 26);
        return new CameraFeed(context, lens, null, new Handler(Looper.getMainLooper()));
    }

    private static <T> CameraCharacteristics with(CameraCharacteristics.Key<T> key, T value) {
        CameraCharacteristics c = ShadowCameraCharacteristics.newCameraCharacteristics();
        if (key != null) ((ShadowCameraCharacteristics) Shadow.extract(c)).set(key, value);
        return c;
    }

    @Test
    public void theLightIsThereOnlyWhenTheLensSaysSo() {
        assertTrue(feed(with(CameraCharacteristics.FLASH_INFO_AVAILABLE, true)).hasTorch());
        assertFalse(feed(with(CameraCharacteristics.FLASH_INFO_AVAILABLE, false)).hasTorch());
        assertFalse(feed(with(null, null)).hasTorch());
    }

    @Test
    public void theZoomRangeStartsAtTheLensAsChosen() {
        // An ultra wide below 1x still starts at 1x: zoom 0 is the lens picked in the app
        assertArrayEquals(new float[]{1, 10},
            feed(with(CameraCharacteristics.CONTROL_ZOOM_RATIO_RANGE, new Range<>(.6f, 10f))).zoomRange(), 0);
        assertArrayEquals(new float[]{2, 8},
            feed(with(CameraCharacteristics.CONTROL_ZOOM_RATIO_RANGE, new Range<>(2f, 8f))).zoomRange(), 0);
        assertArrayEquals(new float[]{1, 1}, feed(with(null, null)).zoomRange(), 0);
    }

    @Test
    @Config(sdk = 29)
    public void beforeAndroid11TheZoomIsADigitalCrop() {
        assertArrayEquals(new float[]{1, 4},
            feed(with(CameraCharacteristics.SCALER_AVAILABLE_MAX_DIGITAL_ZOOM, 4f)).zoomRange(), 0);
        assertArrayEquals(new float[]{1, 1},
            feed(with(CameraCharacteristics.SCALER_AVAILABLE_MAX_DIGITAL_ZOOM, .5f)).zoomRange(), 0);
    }

    @Test
    public void zoomIsARatioWithinTheRange() {
        assertEquals(1f, CameraFeed.zoomRatio(1, 10, -1), 1e-6);
        assertEquals(10f, CameraFeed.zoomRatio(1, 10, 5), 1e-4);
        assertEquals((float) Math.sqrt(10), CameraFeed.zoomRatio(1, 10, .5f), 1e-4);
        assertEquals(4f, CameraFeed.zoomRatio(2, 8, .5f), 1e-4);
    }

    @Test
    public void theCropIsTheMiddleOfTheSensor() {
        assertEquals(new Rect(0, 0, 4000, 3000), CameraFeed.cropFor(4000, 3000, 1));
        assertEquals(new Rect(1000, 750, 3000, 2250), CameraFeed.cropFor(4000, 3000, 2));
        // Never wider than the sensor
        assertEquals(new Rect(0, 0, 4000, 3000), CameraFeed.cropFor(4000, 3000, .5f));
    }

    @Test
    public void autofocusOnlyWhenAskedAndTheLensHasIt() {
        int[] modes = {CaptureRequest.CONTROL_AF_MODE_OFF, CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_VIDEO};
        assertEquals(CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_VIDEO, CameraFeed.afMode(true, modes));
        assertEquals(CaptureRequest.CONTROL_AF_MODE_OFF, CameraFeed.afMode(false, modes));
        // A fixed focus lens
        assertEquals(CaptureRequest.CONTROL_AF_MODE_OFF, CameraFeed.afMode(true, new int[]{CaptureRequest.CONTROL_AF_MODE_OFF}));
        assertEquals(CaptureRequest.CONTROL_AF_MODE_OFF, CameraFeed.afMode(true, null));
    }
}
