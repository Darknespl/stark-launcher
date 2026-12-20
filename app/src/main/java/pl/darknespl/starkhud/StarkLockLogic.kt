package pl.darknespl.starkhud

import kotlin.math.abs

/**
 * Pure decisions for the optional Stark screen after Android unlock.
 *
 * The screen is armed only by a real screen-off / locked-keyguard cycle and
 * is consumed the moment it is launched, so returning to the HUD can never
 * show it a second time for the same unlock. Keeping this free of Android
 * types makes the show-once and swipe rules directly unit-testable.
 */
object StarkLockLogic {

    /** How long after ACTION_USER_PRESENT the screen may still appear. */
    const val UNLOCK_WINDOW_MS = 30_000L

    /** Minimum upward travel for the dismiss swipe, in dp. */
    const val SWIPE_THRESHOLD_DP = 90f

    /**
     * True only when every gate passes: feature enabled, armed by a lock
     * cycle, Android keyguard already unlocked, not shown yet for this
     * unlock, lock screen not already visible, HUD in the foreground and
     * still inside the short window after the user-present broadcast
     * (so coming home hours later never resurrects it).
     */
    fun shouldShow(
        enabled: Boolean,
        armedByLockCycle: Boolean,
        keyguardLocked: Boolean,
        alreadyShownForUnlock: Boolean,
        lockVisible: Boolean,
        hudResumed: Boolean,
        unlockAtMs: Long,
        nowMs: Long
    ): Boolean {
        if (!enabled || !armedByLockCycle || keyguardLocked) return false
        if (alreadyShownForUnlock || lockVisible || !hudResumed) return false
        if (unlockAtMs <= 0L) return false
        val age = nowMs - unlockAtMs
        return age in 0..UNLOCK_WINDOW_MS
    }

    /**
     * Upward dismiss swipe. Requires a mostly vertical, deliberate travel.
     * A touch that started on the notification list while that list can
     * actually scroll is left to scrolling and never dismisses the screen.
     */
    fun swipeDismisses(
        dxPx: Float,
        dyPx: Float,
        density: Float,
        startedOnNotifications: Boolean,
        notificationsScrollable: Boolean
    ): Boolean {
        if (density <= 0f) return false
        if (startedOnNotifications && notificationsScrollable) return false
        val travel = -dyPx
        if (travel < SWIPE_THRESHOLD_DP * density) return false
        return abs(dxPx) <= travel * 0.6f
    }
}
