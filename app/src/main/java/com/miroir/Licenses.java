package com.miroir;

import android.app.AlertDialog;
import android.content.Context;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;

/** The libraries in the app and their licence texts, which have to come with it. */
final class Licenses {

    // Name, copyright and source, licence text in assets/licenses. Same list as THIRD_PARTY.md
    static final String[][] LIBRARIES = {
        {"AndroidX, Material Components", "Copyright The Android Open Source Project\nhttps://github.com/androidx/androidx\nhttps://github.com/material-components/material-components-android", "Apache-2.0"},
        {"ZXing core", "Copyright ZXing authors\nhttps://github.com/zxing/zxing", "Apache-2.0"},
        {"libadb-android", "Copyright 2021 Muntashir Al-Islam\nhttps://github.com/MuntashirAkon/libadb-android", "Apache-2.0"},
        {"spake2-java", "Copyright 2021 Muntashir Al-Islam\nhttps://github.com/MuntashirAkon/spake2-java", "LGPL-3.0"},
        {"Bouncy Castle", "https://www.bouncycastle.org", "BouncyCastle"},
        {"Conscrypt", "Copyright 2016 The Android Open Source Project\nhttps://github.com/google/conscrypt\n\nContains modified portions of Netty (https://netty.io) and Apache Harmony (https://harmony.apache.org), both under the Apache License 2.0.", "Apache-2.0"},
    };

    private Licenses() {}

    static void show(Context ctx) {
        String[] names = new String[LIBRARIES.length];
        for (int i = 0; i < names.length; i++) names[i] = LIBRARIES[i][0];
        new AlertDialog.Builder(ctx)
            .setTitle(R.string.licenses)
            .setItems(names, (d, i) -> new AlertDialog.Builder(ctx)
                .setTitle(names[i])
                .setMessage(LIBRARIES[i][1] + "\n\n" + text(ctx, LIBRARIES[i][2]))
                .setPositiveButton(android.R.string.ok, null)
                .show())
            .setNegativeButton(android.R.string.cancel, null)
            .show();
    }

    static String text(Context ctx, String license) {
        try (InputStream in = ctx.getAssets().open("licenses/" + license + ".txt")) {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            for (int n; (n = in.read(buf)) > 0; ) out.write(buf, 0, n);
            return out.toString("UTF-8");
        } catch (IOException e) {
            return "";
        }
    }
}
