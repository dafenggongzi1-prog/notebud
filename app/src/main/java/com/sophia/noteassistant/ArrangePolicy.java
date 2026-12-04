package com.sophia.noteassistant;

/**
 * Pure arrange decision matrix (no Android deps, unit tested).
 *
 * Dual channel auto-arrange:
 * - reminder + future time -> phone alarm (AlarmManager full-screen).
 * - task with an explicit future time -> phone calendar event
 *   (when calendar sync is on and permission granted).
 * - reminder without a time -> confirm (ask for a time); never silently
 *   stored as a reminder with no alarm.
 * - done / cancelled / deleted -> cancel alarm + delete calendar event.
 * - calendar permission denied or sync off -> degraded: alarm/notice
 *   only, and the UI must say the calendar was not synced.
 */
public class ArrangePolicy {
    public static class Decision {
        public boolean scheduleAlarm;    // reminder + future time
        public boolean writeCalendar;    // task + future time + sync on + permission
        public boolean calendarDegraded; // task + time but calendar not written
        public boolean confirmNoTime;    // reminder without a usable time
        public boolean cancelAlarm;      // done/cancel/delete/leave reminder
        public boolean deleteCalendar;   // done/cancel/delete/leave task
        public String reason = "";
    }

    /**
     * @param type reminder/task/note/research/query
     * @param dueAt epoch millis, 0 = no time recognized
     * @param done item completed or cancelled
     * @param calendarSyncOn user toggle (default on)
     * @param calendarPermission WRITE_CALENDAR granted
     */
    public static Decision decide(String type, long dueAt, long now, boolean done,
                                  boolean calendarSyncOn, boolean calendarPermission) {
        Decision d = new Decision();
        boolean future = dueAt > now;
        if (done) {
            d.cancelAlarm = true;
            d.deleteCalendar = true;
            d.reason = "done-or-cancelled";
            return d;
        }
        if ("reminder".equals(type)) {
            if (future) {
                d.scheduleAlarm = true;
                d.reason = "reminder-with-time";
            } else {
                d.confirmNoTime = true;
                d.cancelAlarm = true;
                d.reason = dueAt > 0 ? "reminder-time-past" : "reminder-no-time";
            }
            return d;
        }
        if ("task".equals(type)) {
            d.cancelAlarm = true; // tasks use calendar, not the alarm channel
            if (future) {
                if (calendarSyncOn && calendarPermission) {
                    d.writeCalendar = true;
                    d.reason = "task-with-time-calendar";
                } else {
                    d.calendarDegraded = true;
                    d.deleteCalendar = true;
                    d.reason = calendarSyncOn ? "calendar-permission-denied" : "calendar-sync-off";
                }
            } else {
                d.deleteCalendar = true;
                d.reason = "task-no-time";
            }
            return d;
        }
        d.cancelAlarm = true;
        d.deleteCalendar = true;
        d.reason = "not-arranged-type";
        return d;
    }

    /** Jev has_time cross-check against local extraction. */
    public enum TimeCheck { AGREE_TIME, AGREE_NONE, JEV_ONLY, LOCAL_ONLY, NO_JEV }

    /**
     * @param jevHasTime Jev noul probability, -1 when Jev not consulted
     * @param localFound local extractor found a mention
     * JEV_ONLY: Jev says there is a time but local extraction found none
     * -> confirm and ask for the time. LOCAL_ONLY: trust local, label it.
     */
    public static TimeCheck crossCheck(double jevHasTime, boolean localFound) {
        if (jevHasTime < 0) return TimeCheck.NO_JEV;
        boolean jevSays = jevHasTime >= 0.7;
        if (jevSays && localFound) return TimeCheck.AGREE_TIME;
        if (!jevSays && !localFound) return TimeCheck.AGREE_NONE;
        return jevSays ? TimeCheck.JEV_ONLY : TimeCheck.LOCAL_ONLY;
    }
}
