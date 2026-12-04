import com.sophia.noteassistant.HoldGesture;
import com.sophia.noteassistant.HoldGesture.Action;

/** JVM unit tests for the press-and-hold gesture state machine. */
public class HoldGestureTest {
    static int pass = 0, fail = 0;

    static void ok(String name, boolean cond, String detail) {
        System.out.println((cond ? "PASS" : "FAIL") + " " + name + " " + detail);
        if (cond) pass++; else fail++;
    }

    static HoldGesture g() { return new HoldGesture(300, 24); }

    public static void main(String[] a) {
        // 1. Short tap (<300ms) never starts.
        HoldGesture g1 = g();
        ok("short-tap-arm", g1.onDown(100, 100, 0, true) && g1.isArmed(), "");
        ok("short-tap-no-start", g1.onTimer(150) == Action.NONE && !g1.isActive(), "");
        ok("short-tap-up-none", g1.onUp() == Action.NONE && !g1.isArmed(), "");
        ok("short-tap-late-timer-none", g1.onTimer(400) == Action.NONE, "");

        // 2. Long press starts at 300ms; release stops.
        HoldGesture g2 = g();
        g2.onDown(200, 400, 1000, true);
        ok("long-press-start", g2.onTimer(1300) == Action.START && g2.isActive(), "");
        ok("long-press-timer-again-none", g2.onTimer(1400) == Action.NONE && g2.isActive(), "");
        ok("release-stops", g2.onUp() == Action.STOP && !g2.isActive(), "");
        ok("release-again-none", g2.onUp() == Action.NONE, "");

        // 3. Slide beyond slop while armed cancels; timer must not start.
        HoldGesture g3 = g();
        g3.onDown(100, 100, 0, true);
        g3.onMove(100, 140); // 40px > 24 slop: scroll
        ok("slide-cancels-arm", !g3.isArmed(), "");
        ok("slide-no-start", g3.onTimer(350) == Action.NONE, "");
        ok("slide-up-none", g3.onUp() == Action.NONE, "");

        // 4. Small jitter within slop still starts.
        HoldGesture g4 = g();
        g4.onDown(100, 100, 0, true);
        g4.onMove(110, 108);
        ok("jitter-still-armed", g4.isArmed(), "");
        ok("jitter-starts", g4.onTimer(300) == Action.START, "");
        // Movement while active does not stop recording.
        g4.onMove(300, 600);
        ok("move-while-active-keeps", g4.isActive(), "");
        ok("jitter-release-stops", g4.onUp() == Action.STOP, "");

        // 5. Cancel event while armed: no start. While active: stop.
        HoldGesture g5 = g();
        g5.onDown(0, 0, 0, true);
        ok("cancel-armed-none", g5.onCancel() == Action.NONE && !g5.isArmed(), "");
        ok("cancel-armed-no-start", g5.onTimer(400) == Action.NONE, "");
        HoldGesture g6 = g();
        g6.onDown(0, 0, 0, true);
        g6.onTimer(300);
        ok("cancel-active-stops", g6.onCancel() == Action.STOP && !g6.isActive(), "");

        // 6. Second finger down while armed cancels; while active releases.
        HoldGesture g7 = g();
        g7.onDown(0, 0, 0, true);
        ok("second-finger-armed-none", g7.onPointerDown() == Action.NONE && !g7.isArmed(), "");
        ok("second-finger-no-start", g7.onTimer(400) == Action.NONE, "");
        HoldGesture g8 = g();
        g8.onDown(0, 0, 0, true);
        g8.onTimer(300);
        ok("second-finger-active-stops", g8.onPointerDown() == Action.STOP && !g8.isActive(), "");

        // 7. Non-primary finger up while active releases.
        HoldGesture g9 = g();
        g9.onDown(0, 0, 0, true);
        g9.onTimer(300);
        ok("pointer-up-active-stops", g9.onPointerUp() == Action.STOP && !g9.isActive(), "");
        ok("pointer-up-then-up-none", g9.onUp() == Action.NONE, "");

        // 8. Ineligible area (keyboard/dialog) never arms.
        HoldGesture g10 = g();
        ok("ineligible-no-arm", !g10.onDown(0, 0, 0, false) && !g10.isArmed(), "");
        ok("ineligible-no-start", g10.onTimer(400) == Action.NONE, "");

        // 9. Re-arm after a full cycle works (next press anywhere).
        HoldGesture g11 = g();
        g11.onDown(10, 10, 0, true); g11.onTimer(300); g11.onUp();
        ok("rearm", g11.onDown(500, 900, 1000, true) && g11.onTimer(1300) == Action.START, "");
        ok("rearm-release", g11.onUp() == Action.STOP, "");

        // 10. Double down while armed/active does not re-arm or restart.
        HoldGesture g12 = g();
        g12.onDown(0, 0, 0, true);
        ok("double-down-ignored", !g12.onDown(5, 5, 100, true) && g12.isArmed(), "");
        g12.onTimer(300);
        ok("down-while-active-ignored", !g12.onDown(5, 5, 400, true) && g12.isActive(), "");
        g12.onUp();

        System.out.println(pass + " passed, " + fail + " failed");
        if (fail > 0) System.exit(1);
    }
}
