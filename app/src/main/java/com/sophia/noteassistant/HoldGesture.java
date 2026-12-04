package com.sophia.noteassistant;

/**
 * Pure-Java press-and-hold state machine (no Android dependencies, unit
 * testable on the JVM). MainActivity feeds it touch events from anywhere
 * on screen; it decides when recording starts and stops.
 *
 * IDLE --down(eligible)--> ARMED --timer(>=holdMs, still down)--> ACTIVE
 * ARMED --up/cancel/move beyond slop/second finger--> IDLE (no start)
 * ACTIVE --up/cancel/second finger down or up--> IDLE (STOP)
 */
public class HoldGesture {
    public enum Action { NONE, START, STOP }

    private enum State { IDLE, ARMED, ACTIVE }

    private final long holdMs;
    private float slopPx;
    private State state = State.IDLE;
    private float downX, downY;
    private long downTime;

    public HoldGesture(long holdMs, float slopPx) {
        this.holdMs = holdMs;
        this.slopPx = slopPx;
    }

    public void setSlopPx(float slopPx) { this.slopPx = slopPx; }
    public boolean isArmed() { return state == State.ARMED; }
    public boolean isActive() { return state == State.ACTIVE; }

    /** Returns true if the press was armed (caller should start the timer). */
    public boolean onDown(float x, float y, long timeMs, boolean eligible) {
        if (state != State.IDLE || !eligible) return false;
        state = State.ARMED;
        downX = x; downY = y; downTime = timeMs;
        return true;
    }

    /** Timer fired: start only if still armed and the hold time elapsed. */
    public Action onTimer(long timeMs) {
        if (state != State.ARMED) return Action.NONE;
        if (timeMs - downTime < holdMs) return Action.NONE;
        state = State.ACTIVE;
        return Action.START;
    }

    /** Movement beyond slop while armed cancels (it is a scroll/drag). */
    public void onMove(float x, float y) {
        if (state == State.ARMED
                && (Math.abs(x - downX) > slopPx || Math.abs(y - downY) > slopPx)) {
            state = State.IDLE;
        }
    }

    public Action onUp() {
        Action a = state == State.ACTIVE ? Action.STOP : Action.NONE;
        state = State.IDLE;
        return a;
    }

    public Action onCancel() {
        Action a = state == State.ACTIVE ? Action.STOP : Action.NONE;
        state = State.IDLE;
        return a;
    }

    /** Second finger down: cancels arming, or releases an active recording. */
    public Action onPointerDown() {
        Action a = state == State.ACTIVE ? Action.STOP : Action.NONE;
        state = State.IDLE;
        return a;
    }

    /** A non-primary finger lifted while recording also releases it. */
    public Action onPointerUp() {
        Action a = state == State.ACTIVE ? Action.STOP : Action.NONE;
        if (state == State.ACTIVE) state = State.IDLE;
        return a;
    }

    public void reset() { state = State.IDLE; }
}
