import com.sophia.noteassistant.SwipeGesture;
import com.sophia.noteassistant.SwipeGesture.Result;

/** JVM unit tests for the left-swipe card gesture state machine. */
public class SwipeGestureTest {
    static int pass = 0, fail = 0;

    static void ok(String name, boolean cond, String detail) {
        System.out.println((cond ? "PASS" : "FAIL") + " " + name + " " + detail);
        if (cond) pass++; else fail++;
    }

    static SwipeGesture g() { return new SwipeGesture(10, 192); }

    public static void main(String[] a) {
        // 1. Left swipe past half opens, offset clamps at -openWidth.
        SwipeGesture g1 = g();
        g1.onDown(300, 100, 0, false);
        ok("left-swipe-intercepts", g1.onMove(280, 102) == Result.INTERCEPT && g1.isSwiping(), "");
        ok("offset-follows", g1.offset() == -20, "" + g1.offset());
        g1.onMove(50, 104);
        ok("offset-clamped", g1.offset() == -192, "" + g1.offset());
        ok("release-opens", g1.onUp() == Result.OPEN && g1.isOpenState() && g1.offset() == -192, "");

        // 2. Short left swipe snaps closed.
        SwipeGesture g2 = g();
        g2.onDown(300, 100, 0, false);
        g2.onMove(260, 101);
        ok("short-swipe-closes", g2.onUp() == Result.CLOSE && !g2.isOpenState() && g2.offset() == 0, "");

        // 3. Exactly half opens (threshold inclusive).
        SwipeGesture g3 = g();
        g3.onDown(300, 100, 0, false);
        g3.onMove(204, 100);
        ok("half-opens", g3.onUp() == Result.OPEN, "");

        // 4. Vertical-dominant move never intercepts (scroll wins).
        SwipeGesture g4 = g();
        g4.onDown(300, 100, 0, false);
        ok("vertical-no-intercept", g4.onMove(296, 140) == Result.NONE && !g4.isSwiping(), "");
        ok("vertical-stays-rejected", g4.onMove(200, 160) == Result.NONE && g4.offset() == 0, "");
        ok("vertical-up-none", g4.onUp() == Result.NONE, "");

        // 5. Short tap does not open.
        SwipeGesture g5 = g();
        g5.onDown(300, 100, 0, false);
        ok("tap-small-move-none", g5.onMove(303, 102) == Result.NONE, "");
        ok("tap-result", g5.onUp() == Result.TAP && g5.offset() == 0 && !g5.isOpenState(), "");

        // 6. Right swipe on a closed card does nothing.
        SwipeGesture g6 = g();
        g6.onDown(100, 100, 0, false);
        ok("right-on-closed-none", g6.onMove(160, 101) == Result.NONE && g6.offset() == 0, "");

        // 7. Right swipe closes an open card.
        SwipeGesture g7 = g();
        g7.onDown(300, 100, 0, false);
        g7.onMove(100, 100);
        g7.onUp(); // open at -192
        g7.onDown(150, 100, g7.offset(), false);
        ok("right-swipe-intercepts", g7.onMove(260, 102) == Result.INTERCEPT, "");
        ok("right-swipe-closes", g7.onUp() == Result.CLOSE && g7.offset() == 0 && !g7.isOpenState(), "");

        // 8. Small right drag on open card snaps back open.
        SwipeGesture g8 = g();
        g8.onDown(300, 100, 0, false);
        g8.onMove(100, 100);
        g8.onUp();
        g8.onDown(150, 100, g8.offset(), false);
        g8.onMove(190, 101);
        ok("small-right-reopens", g8.onUp() == Result.OPEN && g8.offset() == -192, "");

        // 9. Hold recording active: swipe never starts (hold wins).
        SwipeGesture g9 = g();
        ok("hold-down-rejected", !g9.onDown(300, 100, 0, true), "");
        ok("hold-move-none", g9.onMove(120, 100) == Result.NONE && g9.offset() == 0 && !g9.isSwiping(), "");
        ok("hold-up-none", g9.onUp() == Result.NONE, "");

        // 10. Cancel mid-swipe snaps back to the down offset.
        SwipeGesture g10 = g();
        g10.onDown(300, 100, 0, false);
        g10.onMove(180, 100);
        ok("cancel-snaps-closed", g10.onCancel() == Result.CLOSE && g10.offset() == 0, "");
        SwipeGesture g10b = g();
        g10b.onDown(300, 100, 0, false);
        g10b.onMove(100, 100);
        g10b.onUp(); // open
        g10b.onDown(150, 100, g10b.offset(), false);
        g10b.onMove(230, 100);
        ok("cancel-snaps-open", g10b.onCancel() == Result.OPEN && g10b.offset() == -192, "");

        // 11. Diagonal but horizontal-dominant still swipes.
        SwipeGesture g11 = g();
        g11.onDown(300, 100, 0, false);
        ok("diagonal-horizontal", g11.onMove(250, 125) == Result.INTERCEPT, "");

        // 12. forceClose resets.
        SwipeGesture g12 = g();
        g12.onDown(300, 100, 0, false);
        g12.onMove(100, 100);
        g12.onUp();
        g12.forceClose();
        ok("force-close", g12.offset() == 0 && !g12.isOpenState() && !g12.isSwiping(), "");

        // 13. Single-open coordinator: opening another closes the previous.
        SwipeGesture.Coordinator c = new SwipeGesture.Coordinator();
        ok("coord-first", c.onSwipeStart(1) == -1 && c.openId() == 1, "");
        ok("coord-second-closes-first", c.onSwipeStart(2) == 1 && c.openId() == 2, "");
        ok("coord-same-no-close", c.onSwipeStart(2) == -1 && c.openId() == 2, "");
        c.onClosed(2);
        ok("coord-closed", c.openId() == -1, "");
        c.onSwipeStart(3);
        ok("coord-tap-elsewhere", c.tapElsewhere() == 3 && c.openId() == -1, "");
        ok("coord-tap-none-open", c.tapElsewhere() == -1, "");

        System.out.println("SwipeGestureTest: " + pass + " passed, " + fail + " failed");
        if (fail > 0) System.exit(1);
    }
}
