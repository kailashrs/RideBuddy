package com.spaceboy.ridebuddy.core.calls

import android.telecom.Call
import android.telecom.TelecomManager

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CallControlPolicyTest {
    @Test
    fun `a ringing call is ringing whichever way it rang`() {
        assertEquals(TftCallState.Ringing, tftCallStateForTelecom(Call.STATE_RINGING, incoming = true))
        assertEquals(
            TftCallState.Ringing,
            tftCallStateForTelecom(Call.STATE_SIMULATED_RINGING, incoming = true),
        )
    }

    /**
     * The distinction notifications could not make. Telecom states it outright, so an
     * outgoing call that connects never reads as "answered" on the cluster.
     */
    @Test
    fun `only an incoming call becomes answered once it is active`() {
        assertEquals(TftCallState.Answered, tftCallStateForTelecom(Call.STATE_ACTIVE, incoming = true))
        assertEquals(TftCallState.Outgoing, tftCallStateForTelecom(Call.STATE_ACTIVE, incoming = false))
        assertEquals(TftCallState.Answered, tftCallStateForTelecom(Call.STATE_HOLDING, incoming = true))
    }

    @Test
    fun `a call being dialled reads as outgoing`() {
        assertEquals(TftCallState.Outgoing, tftCallStateForTelecom(Call.STATE_DIALING, incoming = false))
        assertEquals(TftCallState.Outgoing, tftCallStateForTelecom(Call.STATE_CONNECTING, incoming = false))
    }

    /** Nothing the rider should see: not yet a call, already over, or being screened. */
    @Test
    fun `states with nothing to show produce no call`() {
        assertNull(tftCallStateForTelecom(Call.STATE_NEW, incoming = true))
        assertNull(tftCallStateForTelecom(Call.STATE_DISCONNECTED, incoming = true))
        assertNull(tftCallStateForTelecom(Call.STATE_DISCONNECTING, incoming = true))
        assertNull(tftCallStateForTelecom(Call.STATE_AUDIO_PROCESSING, incoming = true))
        assertNull(tftCallStateForTelecom(Call.STATE_SELECT_PHONE_ACCOUNT, incoming = true))
    }

    @Test
    fun `only a tel handle yields a dialable number`() {
        assertEquals("+919876543210", telecomCallerNumber("tel", "+919876543210"))
        // A SIP or app call has a handle, but not a phone number.
        assertNull(telecomCallerNumber("sip", "someone@example.com"))
        // A withheld number arrives as an empty handle.
        assertNull(telecomCallerNumber("tel", ""))
        assertNull(telecomCallerNumber(null, null))
    }

    @Test
    fun `ringing helper covers real and simulated ringing only`() {
        assertTrue(isTelecomRinging(Call.STATE_RINGING))
        assertTrue(isTelecomRinging(Call.STATE_SIMULATED_RINGING))
        assertFalse(isTelecomRinging(Call.STATE_ACTIVE))
        assertFalse(isTelecomRinging(Call.STATE_HOLDING))
        assertFalse(isTelecomRinging(Call.STATE_DIALING))
    }

    @Test
    fun `call priority ranks ringing ahead of active and active ahead of holding or dialing`() {
        assertTrue(telecomCallPriority(Call.STATE_RINGING) < telecomCallPriority(Call.STATE_ACTIVE))
        assertTrue(telecomCallPriority(Call.STATE_SIMULATED_RINGING) < telecomCallPriority(Call.STATE_ACTIVE))
        assertTrue(telecomCallPriority(Call.STATE_ACTIVE) < telecomCallPriority(Call.STATE_HOLDING))
        assertTrue(telecomCallPriority(Call.STATE_ACTIVE) < telecomCallPriority(Call.STATE_DIALING))
    }

    @Test
    fun `telecom caller number strips uri parameters and post dial digits and enforces presentation`() {
        assertEquals(
            "9876543210",
            telecomCallerNumber("tel", "9876543210;phone-context=ims.mnc045.mcc404.3gppnetwork.org"),
        )
        assertEquals("+919876543210", telecomCallerNumber("tel", "+919876543210;cpc=ordinary"))
        assertEquals("08012345678", telecomCallerNumber("tel", "08012345678;ext=404"))
        assertEquals("+919876543210", telecomCallerNumber("tel", "+919876543210,1234"))
        assertNull(telecomCallerNumber("tel", "Anonymous"))
        assertNull(telecomCallerNumber("tel", "unknown"))
        assertNull(telecomCallerNumber("tel", "+919876543210", TelecomManager.PRESENTATION_RESTRICTED))
        assertNull(telecomCallerNumber("tel", "+919876543210", TelecomManager.PRESENTATION_UNKNOWN))
        assertNull(telecomCallerNumber("tel", "+919876543210", TelecomManager.PRESENTATION_PAYPHONE))
    }

    @Test
    fun `telecom caller display name enforces presentation and trims blanks`() {
        assertEquals("Acme Desk", telecomCallerDisplayName("  Acme Desk  "))
        assertNull(telecomCallerDisplayName("   "))
        assertNull(telecomCallerDisplayName("Private Caller", TelecomManager.PRESENTATION_RESTRICTED))
        assertNull(telecomCallerDisplayName("Unknown", TelecomManager.PRESENTATION_UNKNOWN))
    }
}
