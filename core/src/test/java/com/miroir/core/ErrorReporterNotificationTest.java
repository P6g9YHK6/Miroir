package com.miroir.core;


import android.app.Notification;
import android.app.NotificationManager;
import android.content.Context;
import android.content.Intent;
import android.service.notification.StatusBarNotification;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.Shadows;
import org.robolectric.annotation.Config;
import org.robolectric.shadows.ShadowNotificationManager;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertTrue;

/** Error notifications keep the full stack trace (in the text and in Copy), and each error gets its own notification. */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
public class ErrorReporterNotificationTest {

    private static String stackTrace(int frames) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < frames; i++) {
            sb.append("\tat com.screenstream.SomeReallyLongClassName.someMethod")
                .append(i).append("(SomeReallyLongClassName.java:").append(100 + i).append(")\n");
        }
        return sb.toString();
    }

    private static String longStackTrace() {
        return stackTrace(60);
    }

    @Test
    public void notificationBigTextContainsTheEntireDetailUntruncated() {
        Context ctx = RuntimeEnvironment.getApplication();
        ErrorReporter.get().init(ctx);

        // Long enough to catch truncation, below the platform's ~1 KB extra limit
        String detail = stackTrace(9);
        assertTrue("fixture must exceed the old 200-char notification cap", detail.length() > 500);
        assertTrue("fixture must stay under the platform's CharSequence extra limit", detail.length() < 900);

        ErrorReporter.get().report(ErrorReporter.Level.FATAL, ErrorReporter.Source.SYSTEM, "boom", detail);

        Notification notification = latestNotification(ctx);

        CharSequence bigText = notification.extras.getCharSequence(Notification.EXTRA_BIG_TEXT);
        assertTrue("notification body should contain the full stack trace",
            bigText.toString().contains(detail));
        assertFalse("notification body must not be silently truncated with '...'",
            bigText.toString().trim().endsWith("..."));
    }

    @Test
    public void copyActionCarriesTheEntireDetailUntruncated() {
        Context ctx = RuntimeEnvironment.getApplication();
        ErrorReporter.get().init(ctx);

        String detail = longStackTrace();

        ErrorReporter.get().report(ErrorReporter.Level.ERROR, ErrorReporter.Source.SYSTEM, "boom", detail);

        Notification notification = latestNotification(ctx);

        Notification.Action copyAction = notification.actions[0];
        Intent savedIntent = Shadows.shadowOf(copyAction.actionIntent).getSavedIntent();
        String copyText = savedIntent.getStringExtra("error_text");

        assertTrue("copy text should contain the full stack trace", copyText.contains(detail));
        assertFalse(copyText.trim().endsWith("..."));
    }

    @Test
    public void secondErrorDoesNotReplaceTheFirstErrorsNotification() {
        Context ctx = RuntimeEnvironment.getApplication();
        ErrorReporter.get().init(ctx);

        ErrorReporter.get().report(ErrorReporter.Level.ERROR, ErrorReporter.Source.HTTP_SERVER, "first failure");
        ErrorReporter.get().report(ErrorReporter.Level.FATAL, ErrorReporter.Source.SYSTEM, "second failure");

        NotificationManager nm = (NotificationManager) ctx.getSystemService(Context.NOTIFICATION_SERVICE);
        StatusBarNotification[] active = Shadows.shadowOf(nm).getActiveNotifications();

        assertEquals("both errors must still be visible as separate notifications, "
            + "not have the second silently replace the first", 2, active.length);
        assertNotEquals("each error must get its own notification ID",
            active[0].getId(), active[1].getId());
    }

    private static Notification latestNotification(Context ctx) {
        NotificationManager nm = (NotificationManager) ctx.getSystemService(Context.NOTIFICATION_SERVICE);
        ShadowNotificationManager shadowNm = Shadows.shadowOf(nm);
        StatusBarNotification[] active = shadowNm.getActiveNotifications();
        assertTrue("expected at least one active notification", active.length > 0);
        return active[active.length - 1].getNotification();
    }

    @Test
    public void throwableStackTracesAreNeverTruncatedRegardlessOfLength() {
        Throwable deep = null;
        for (int i = 0; i < 40; i++) {
            deep = new RuntimeException("frame " + i, deep);
        }

        java.io.StringWriter sw = new java.io.StringWriter();
        deep.printStackTrace(new java.io.PrintWriter(sw));
        String expected = sw.toString();

        ErrorReporter.AppError err = new ErrorReporter.AppError(
            ErrorReporter.Level.FATAL, ErrorReporter.Source.SYSTEM, "deep chain", expected);

        assertTrue(err.detail.length() > 800);
        assertFalse(err.detail.endsWith("..."));
    }
}
