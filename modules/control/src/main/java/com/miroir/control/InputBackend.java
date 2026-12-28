package com.miroir.control;

import java.util.List;

/** Something that can act on the phone for a viewer. Called on the main thread. */
interface InputBackend {

    int DOWN = 0, UP = 1, MOVE = 2, CANCEL = 3;

    // Feature names, also sent to the page so it only offers what works
    String TOUCH = "touch", TEXT = "text", BACK = "back", HOME = "home", RECENTS = "recents",
        NOTIFICATIONS = "notifications", VOLUME_UP = "volume_up", VOLUME_DOWN = "volume_down",
        // Only with wireless debugging
        KEYS = "keys", ROTATE = "rotate", POWER = "power", SCREEN = "screen", CLIPBOARD = "clipboard",
        // A TV remote's keys, offered by every backend when the device is a TV
        DPAD_UP = "up", DPAD_DOWN = "down", DPAD_LEFT = "left", DPAD_RIGHT = "right", SELECT = "select", PLAY_PAUSE = "play_pause";

    /** On a TV: its remote's keys, in place of the touch screen, Recents, the notification shade and rotating. */
    List<String> TV_ADDS = java.util.Arrays.asList(DPAD_UP, DPAD_DOWN, DPAD_LEFT, DPAD_RIGHT, SELECT, PLAY_PAUSE);
    List<String> TV_REMOVES = java.util.Arrays.asList(TOUCH, RECENTS, NOTIFICATIONS, ROTATE);

    List<String> features();

    /** One finger; {@code x} and {@code y} go from 0 to 1 across the screen as it is now turned. */
    void touch(int action, int pointer, float x, float y);

    /** Mouse wheel at a point. Positive {@code dy} shows what's further down; 1 is a screen height. */
    void scroll(float x, float y, float dx, float dy);

    void text(String text);

    /** A key that isn't text by its browser name, after "Control+", "Alt+" or "Shift+" if held. */
    void key(String name);

    /** One of the button features. */
    void button(String name);

    /** Lets go of everything still pressed. */
    void release();
}
