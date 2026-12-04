package com.sophia.noteassistant;

/**
 * Pure-Java left-swipe state machine for list cards (no Android
 * dependencies, unit testable on the JVM). MainActivity's SwipeCardLayout
 * feeds it touch events; it decides when a horizontal swipe takes over
 * from vertical scrolling / taps / press-and-hold recording, tracks the
 * card offset, and snaps open or closed on release.
 *
 * IDLE --down--> TRACKING --horizontal-dominant move--> SWIPING
 * TRACKING --vertical-dominant move / right-swipe on closed card--> REJECTED
 * SWIPING --up--> IDLE (OPEN if past half width, else CLOSE)
 * SWIPING --cancel--> IDLE (snap back to the offset at down)
 * A down while press-and-hold recording is active is rejected outright:
 * recording wins, swipe never starts.
 */
public class SwipeGesture {
    public enum Result { NONE, INTERCEPT, OPEN, CLOSE, TAP }

    private enum Mode { IDLE, TRACKING, SWIPING, REJECTED }

    private final float slopPx;
    private final float openWidthPx;
    private Mode mode = Mode.IDLE;
    private float startX, startY, startOffset, offset;
    private boolean openState;

    public SwipeGesture(float slopPx, float openWidthPx) {
        this.slopPx = slopPx;
        this.openWidthPx = openWidthPx;
    }

    public float offset() { return offset; }
    public boolean isSwiping() { return mode == Mode.SWIPING; }
    public boolean isOpenState() { return openState; }

    /** Begin tracking. Returns false if rejected (hold recording active). */
    public boolean onDown(float x, float y, float currentOffset, boolean holdActive) {
        if (mode != Mode.IDLE) return false;
        if (holdActive) { mode = Mode.REJECTED; return false; }
        mode = Mode.TRACKING;
        startX = x; startY = y;
        startOffset = clamp(currentOffset);
        offset = startOffset;
        return true;
    }

    public Result onMove(float x, float y) {
        float dx = x - startX, dy = y - startY;
        if (mode == Mode.TRACKING) {
            if (Math.abs(dy) > slopPx && Math.abs(dy) >= Math.abs(dx)) {
                mode = Mode.REJECTED; // vertical scroll wins
                return Result.NONE;
            }
            if (Math.abs(dx) > slopPx && Math.abs(dx) > Math.abs(dy)) {
                // Left swipe opens; right swipe only closes an open card.
                if (dx < 0 || startOffset < 0) mode = Mode.SWIPING;
                else { mode = Mode.REJECTED; return Result.NONE; }
            } else {
                return Result.NONE; // undecided yet (tap / hold territory)
            }
        }
        if (mode == Mode.SWIPING) {
            offset = clamp(startOffset + dx);
            return Result.INTERCEPT;
        }
        return Result.NONE;
    }

    /** Release: snap open past half the action width, else closed. */
    public Result onUp() {
        Result r;
        if (mode == Mode.SWIPING) {
            openState = offset <= -openWidthPx / 2f;
            offset = openState ? -openWidthPx : 0f;
            r = openState ? Result.OPEN : Result.CLOSE;
        } else if (mode == Mode.TRACKING) {
            r = Result.TAP;
        } else {
            r = Result.NONE;
        }
        mode = Mode.IDLE;
        return r;
    }

    /** Cancel (scroll takeover, second finger, hold fired): snap back. */
    public Result onCancel() {
        Result r = Result.NONE;
        if (mode == Mode.SWIPING || mode == Mode.TRACKING) {
            offset = startOffset;
            openState = startOffset <= -openWidthPx / 2f;
            r = openState ? Result.OPEN : Result.CLOSE;
        }
        mode = Mode.IDLE;
        return r;
    }

    public void forceClose() {
        mode = Mode.IDLE;
        offset = 0f;
        openState = false;
    }

    private float clamp(float v) {
        return Math.max(-openWidthPx, Math.min(0f, v));
    }

    /**
     * Single-open coordination across cards: opening (or starting to
     * swipe) one card closes whichever was open before; tapping
     * elsewhere closes the open card.
     */
    public static class Coordinator {
        private long openId = -1;

        /** A card started swiping/opened. Returns the id to close, or -1. */
        public long onSwipeStart(long id) {
            long prev = openId;
            openId = id;
            return prev == id ? -1 : prev;
        }

        public void onClosed(long id) {
            if (openId == id) openId = -1;
        }

        /** Tap outside any open card. Returns the id to close, or -1. */
        public long tapElsewhere() {
            long prev = openId;
            openId = -1;
            return prev;
        }

        public long openId() { return openId; }
    }
}
