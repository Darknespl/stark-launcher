package pl.darknespl.starkhud

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class StarkLockLogicTest {

    private fun show(
        enabled: Boolean = true,
        armed: Boolean = true,
        keyguardLocked: Boolean = false,
        alreadyShown: Boolean = false,
        lockVisible: Boolean = false,
        hudResumed: Boolean = true,
        unlockAtMs: Long = 1_000L,
        nowMs: Long = 2_000L
    ) = StarkLockLogic.shouldShow(
        enabled, armed, keyguardLocked, alreadyShown, lockVisible, hudResumed, unlockAtMs, nowMs
    )

    @Test
    fun `shows once right after system unlock`() {
        assertTrue(show())
    }

    @Test
    fun `never shows before pin or fingerprint`() {
        assertFalse(show(keyguardLocked = true))
    }

    @Test
    fun `never shows without a lock cycle or when disabled`() {
        assertFalse(show(armed = false))
        assertFalse(show(enabled = false))
        assertFalse(show(unlockAtMs = 0L))
    }

    @Test
    fun `does not return after entering hud`() {
        assertFalse(show(alreadyShown = true))
        assertFalse(show(lockVisible = true))
    }

    @Test
    fun `does not resurrect long after unlock`() {
        assertFalse(show(nowMs = 1_000L + StarkLockLogic.UNLOCK_WINDOW_MS + 1L))
        assertTrue(show(nowMs = 1_000L + StarkLockLogic.UNLOCK_WINDOW_MS))
        assertFalse(show(hudResumed = false))
    }

    @Test
    fun `upward swipe dismisses only when deliberate and vertical`() {
        assertTrue(StarkLockLogic.swipeDismisses(10f, -200f, 2f, false, false))
        assertFalse(StarkLockLogic.swipeDismisses(0f, -100f, 2f, false, false))
        assertFalse(StarkLockLogic.swipeDismisses(180f, -200f, 2f, false, false))
        assertFalse(StarkLockLogic.swipeDismisses(0f, 200f, 2f, false, false))
    }

    @Test
    fun `scrolling notifications never dismisses`() {
        assertFalse(StarkLockLogic.swipeDismisses(0f, -300f, 2f, true, true))
        assertTrue(StarkLockLogic.swipeDismisses(0f, -300f, 2f, true, false))
    }
}
