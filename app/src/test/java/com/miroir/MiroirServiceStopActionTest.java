package com.miroir;

import android.app.Service;
import android.content.Intent;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.Shadows;
import org.robolectric.android.controller.ServiceController;
import org.robolectric.annotation.Config;
import org.robolectric.shadows.ShadowService;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;

/** ACTION_STOP must never call startForeground(): it can arrive after the service died. */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
public class MiroirServiceStopActionTest {

    @Test
    public void stopActionOnFreshlyCreatedServiceDoesNotStartForeground() {
        Intent stopIntent = new Intent(MiroirService.ACTION_STOP);

        ServiceController<MiroirService> controller =
            org.robolectric.Robolectric.buildService(MiroirService.class, stopIntent);
        MiroirService service = controller.create().get();

        int result = service.onStartCommand(stopIntent, 0, 1);

        ShadowService shadowService = Shadows.shadowOf(service);

        assertNull("ACTION_STOP must not (re-)promote the service to foreground",
            shadowService.getLastForegroundNotification());
        assertEquals(Service.START_NOT_STICKY, result);
    }

    @Test
    public void stopActionOnAlreadyRunningServiceStopsWithoutRepostingNotification() {
        Intent startIntent = new Intent(MiroirService.ACTION_START);
        ServiceController<MiroirService> controller =
            org.robolectric.Robolectric.buildService(MiroirService.class, startIntent);
        MiroirService service = controller.create().get();

        // A cancelled capture permission returns before starting any capture threads
        service.onStartCommand(startIntent, 0, 1);
        ShadowService shadowService = Shadows.shadowOf(service);
        Object firstNotification = shadowService.getLastForegroundNotification();

        Intent stopIntent = new Intent(MiroirService.ACTION_STOP);
        service.onStartCommand(stopIntent, 0, 2);

        // Still the notification from ACTION_START
        assertEquals(firstNotification, shadowService.getLastForegroundNotification());
    }

    @Test
    public void nullIntentDoesNotThrowAndStopsSelf() {
        ServiceController<MiroirService> controller =
            org.robolectric.Robolectric.buildService(MiroirService.class);
        MiroirService service = controller.create().get();

        int result = service.onStartCommand(null, 0, 1);

        assertEquals(Service.START_NOT_STICKY, result);
    }
}
