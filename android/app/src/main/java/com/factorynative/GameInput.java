package com.factorynative;

import android.view.MotionEvent;

import org.libsdl.app.SDLActivity;

/**
 * The input every kind of controls sends to the game (touch, the minimal controls, profiles, the stick, the drive
 * keys, the keyboards, the quick bar): keys and mouse events through SDL, in one place. Coordinates are the game's
 * (buffer) pixels: GameSurface.toBufferX / toBufferY.
 */
final class GameInput {
    private GameInput() {}

    /** A key pressed or let go. */
    static void key(int keycode, boolean down) {
        if (down) SDLActivity.onNativeKeyDown(keycode);
        else SDLActivity.onNativeKeyUp(keycode);
    }

    /** A key pressed and let go at once. */
    static void tapKey(int keycode) {
        SDLActivity.onNativeKeyDown(keycode);
        SDLActivity.onNativeKeyUp(keycode);
    }

    /** A mouse button pressed at (x, y) (the mouse moved there first), or let go there. */
    static void button(int button, boolean down, float x, float y) {
        if (down) {
            SDLActivity.onNativeMouse(0, MotionEvent.ACTION_MOVE, x, y, false);
            SDLActivity.onNativeMouse(button, MotionEvent.ACTION_DOWN, x, y, false);
        } else {
            SDLActivity.onNativeMouse(0, MotionEvent.ACTION_UP, x, y, false);
        }
    }

    /** A click of a mouse button at (x, y). */
    static void click(int button, float x, float y) {
        button(button, true, x, y);
        button(button, false, x, y);
    }
}
