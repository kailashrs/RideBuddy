package com.spaceboy.ridebuddy

import androidx.lifecycle.SavedStateHandle
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Test

class MainViewModelNavigationStateTest {
    @Test
    fun `a share replaces an earlier failure and resets navigation starting`() {
        val state = MainUiState(
            failedShare = "Old link",
            isNavigationStarting = true,
        )
        val share = PendingShare(3L, "https://maps.app.goo.gl/x")

        val result = state.withPendingShare(share)

        assertEquals(share, result.pendingShare)
        assertNull(result.failedShare)
        assertFalse(result.isNavigationStarting)
    }

    @Test
    fun `completing a share clears it, but only the share it names`() {
        val state = MainUiState(pendingShare = PendingShare(5L, "Current"), isNavigationStarting = true)

        assertSame(state, state.withCompletedShare(4L))
        val completed = state.withCompletedShare(5L)
        assertNull(completed.pendingShare)
        assertFalse(completed.isNavigationStarting)
    }

    @Test
    fun `a failed share is kept for Retry with its reason as the message`() {
        val state = MainUiState(pendingShare = PendingShare(7L, "Unreadable link"), isNavigationStarting = true)

        assertSame(state, state.withFailedShare(6L, "Stale"))
        val failed = state.withFailedShare(7L, "Could not read that destination")
        assertNull(failed.pendingShare)
        assertFalse(failed.isNavigationStarting)
        assertEquals("Unreadable link", failed.failedShare)
        assertEquals("Could not read that destination", failed.transientMessage)
    }

    @Test
    fun `a pending share survives saved state restoration`() {
        val savedStateHandle = SavedStateHandle()
        val share = PendingShare(31L, "Saved destination")

        SharedDestinationStateStore(savedStateHandle).persist(
            MainUiState(pendingShare = share, isNavigationStarting = true),
        )
        val restored = SharedDestinationStateStore(savedStateHandle).restore()

        assertEquals(share, restored.pendingShare)
        assertFalse(restored.isNavigationStarting)
    }

    @Test
    fun `a handled share is gone after restoration`() {
        val savedStateHandle = SavedStateHandle()
        val store = SharedDestinationStateStore(savedStateHandle)
        store.persist(MainUiState(pendingShare = PendingShare(41L, "Old destination")))

        store.persist(MainUiState())

        assertNull(SharedDestinationStateStore(savedStateHandle).restore().pendingShare)
    }
}
