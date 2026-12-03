package com.factorynative;

import android.view.View;
import android.widget.FrameLayout;

import org.libsdl.app.SDLControllerManager;

/**
 * The on-screen gamepad (gear menu → Управление → Геймпад). It is a real gamepad for the game: a virtual SDL
 * joystick (SDLControllerManager.fnAddVirtualPad) with the standard mapping, so Factorio uses its own controller
 * mode. What is on the screen is a layout of profile elements (PadControls, its own file, edited by the profile
 * editor with the gamepad's controls): buttons send GAMEPAD_ bindings, sticks the two sticks' axes. Each element is
 * its own view: a touch past them goes to the game, and several fingers work at once.
 *
 * SDL takes the first value of an Android axis as its rest, so every touch first sends the rest value
 * (0 for a stick, -1 for a trigger) and only then the real one.
 */
final class GamepadView extends FrameLayout {
    /** The joystick's id among the Android devices: far from the real ones. */
    static final int DEVICE_ID = 0x46550001;
    /** The layout's file, in the profiles' folder (not .fnp: not one of the profiles). */
    static final String FILE = "gamepad.fnpad";

    private boolean attached;
    final PadControls pads;

    GamepadView(GameActivity a) {
        super(a);
        setClipChildren(false);
        View anchor = new View(a);  // where the elements go: right above it
        anchor.setVisibility(GONE);
        addView(anchor, new LayoutParams(0, 0));
        pads = new PadControls(a, this, anchor);
        pads.gamepad = this;
        pads.apply(load());
        pads.show(true);  // shown with this view
    }

    /** The layout: the player's file, else the standard one (as the old fixed gamepad). */
    static PadProfile load() {
        java.io.File f = new java.io.File(PadProfile.dir(), FILE);
        if (f.isFile()) try {
            String text = PadProfile.read(f);
            PadProfile p = PadProfile.parse(text);
            p.file = FILE;
            // a layout saved before "Показывать стик" (0.296): its sticks shown, as the gamepad's are by default
            if (!text.contains("\"shown\"")) for (PadProfile.Element e : p.elements)
                if (e.type.equals("STICK")) e.stickShown = true;
            return p;
        } catch (Exception broken) {
            // the standard one instead
        }
        return standard();
    }

    /** The see-through buttons (gear menu): the elements' own see-through (the view's alpha would cut them square). */
    @Override
    public void setAlpha(float al) {
        super.setAlpha(1f);
        if (pads != null) pads.setAlpha(al);
    }

    /** Plugs the gamepad into SDL (once SDL runs); the game sees a gamepad connected. */
    void attachPad() {
        if (attached) return;
        attached = true;
        SDLControllerManager.fnAddVirtualPad(DEVICE_ID, "FNative Gamepad");
    }

    /** Lets everything go and unplugs the gamepad. */
    void detachPad() {
        if (!attached) return;
        pads.releaseAll();
        SDLControllerManager.fnRemoveVirtualPad(DEVICE_ID);
        attached = false;
    }

    boolean isAttached() {
        return attached;
    }

    void axis(int a, float v) {
        if (attached) SDLControllerManager.fnVirtualPadAxis(DEVICE_ID, a, Math.max(-1f, Math.min(1f, v)));
    }

    void button(int keycode, boolean down) {
        if (!attached) return;
        if (down) SDLControllerManager.onNativePadDown(DEVICE_ID, keycode, 0);
        else SDLControllerManager.onNativePadUp(DEVICE_ID, keycode, 0);
    }

    /** A trigger pressed all the way or let go (the rest first on a press: see the class note). */
    void trigger(int axis, boolean down) {
        if (down) axis(axis, -1f);
        axis(axis, down ? 1f : -1f);
    }

    // ---- the standard layout: shoulders on top, Back / Start in the middle, the left stick and A B X Y where the
    // thumbs rest (bottom corners), the d-pad and the right stick above them; the gear (bottom right) stays free

    static PadProfile standard() {
        PadProfile p = new PadProfile();
        p.name = Tr.t("Геймпад");
        p.file = FILE;
        java.util.List<PadProfile.Element> l = p.elements;
        l.add(stick("GAMEPAD_LSTICK", 0.16f, 0.72f, 0.32f, 0.5f));
        l.add(stick("GAMEPAD_RSTICK", 0.80f, 0.36f, 0.3f, 0.42f));
        l.add(wide("LT", "GAMEPAD_LT", 0.05f, 0.08f));
        l.add(wide("LB", "GAMEPAD_LB", 0.13f, 0.08f));
        l.add(wide("RB", "GAMEPAD_RB", 0.87f, 0.08f));
        l.add(wide("RT", "GAMEPAD_RT", 0.95f, 0.08f));
        PadProfile.Element back = wide("Back", "GAMEPAD_BACK", 0.45f, 0.08f), start = wide("Start", "GAMEPAD_START", 0.55f, 0.08f);
        back.scale = start.scale = 0.65f;
        l.add(back);
        l.add(start);
        l.add(round("▲", "GAMEPAD_DPAD_UP", 0.13f, 0.27f, 0.7f, 0));
        l.add(round("▼", "GAMEPAD_DPAD_DOWN", 0.13f, 0.47f, 0.7f, 0));
        l.add(round("◀", "GAMEPAD_DPAD_LEFT", 0.085f, 0.37f, 0.7f, 0));
        l.add(round("▶", "GAMEPAD_DPAD_RIGHT", 0.175f, 0.37f, 0.7f, 0));
        l.add(round("L3", "GAMEPAD_L3", 0.25f, 0.37f, 0.6f, 0));
        l.add(round("R3", "GAMEPAD_R3", 0.65f, 0.36f, 0.6f, 0));
        // Y on top, B right, A below, X left; the Xbox colours
        l.add(round("Y", "GAMEPAD_Y", 0.83f, 0.62f, 0.8f, 0xE8C030));
        l.add(round("B", "GAMEPAD_B", 0.885f, 0.76f, 0.8f, 0xE04848));
        l.add(round("A", "GAMEPAD_A", 0.83f, 0.90f, 0.8f, 0x60C040));
        l.add(round("X", "GAMEPAD_X", 0.775f, 0.76f, 0.8f, 0x4890E8));
        return p;
    }

    private static PadProfile.Element stick(String b, float x, float y, float zw, float zh) {
        PadProfile.Element e = PadProfile.Element.of("STICK");
        e.bindings = new String[] {b, PadBinding.NONE, PadBinding.NONE, PadBinding.NONE};
        e.x = x;
        e.y = y;
        e.zoneW = zw;
        e.zoneH = zh;
        e.stickShown = true;  // the gamepad's sticks are seen at rest
        e.scale = 0.85f;  // the ring about the stick's travel to full tilt (PadView.analogRadius) on a phone
        return e;
    }

    private static PadProfile.Element button(String text, String b, float x, float y) {
        PadProfile.Element e = PadProfile.Element.of("BUTTON");
        e.bindings[0] = b;
        e.text = text;
        e.x = x;
        e.y = y;
        e.look.rest.alpha = 0.19f;  // a faint fill, a white line (as the old gamepad)
        e.look.rest.lineColor = 0xFFFFFF;
        e.look.rest.lineAlpha = 0.56f;
        e.look.pressed = PadProfile.Look.pressedOf(e.look.rest);
        return e;
    }

    /** A shoulder (and Back / Start): a wide rounded key. */
    private static PadProfile.Element wide(String text, String b, float x, float y) {
        PadProfile.Element e = button(text, b, x, y);
        e.look.rest.corner = 0.35f;
        e.look.rest.aspect = 1.7f;
        e.look.pressed = PadProfile.Look.pressedOf(e.look.rest);
        e.scale = 0.75f;
        return e;
    }

    /** A round button; colour: its line and text colour (0: white). */
    private static PadProfile.Element round(String text, String b, float x, float y, float scale, int colour) {
        PadProfile.Element e = button(text, b, x, y);
        e.look.rest.corner = 1f;
        if (colour != 0) {
            e.look.rest.lineColor = colour;
            e.look.rest.lineAlpha = 0.9f;
            e.style.contentColor = colour;
        }
        e.look.pressed = PadProfile.Look.pressedOf(e.look.rest);
        e.scale = scale;
        return e;
    }
}
