package com.spaceboy.ridebuddy.core.calls

import android.telecom.Call
import android.telecom.TelecomManager

/** The three call states the cluster can be told about. */
internal enum class TftCallState { Ringing, Answered, Outgoing }

/**
 * One call the cluster is being told about, with the actions the handlebar can take on it.
 *
 * The actions are closures rather than the [Call] itself so the state that reaches the bridge
 * stays free of Telecom types, which keeps the state machine unit-testable and means the
 * bridge never holds a `Call` past the point Telecom has torn it down.
 */
internal data class TrackedCall(
    val id: String,
    val callerName: String?,
    val callerNumber: String?,
    val state: TftCallState,
    val answer: () -> Unit = {},
    val hangUp: () -> Unit = {},
    val restricted: Boolean = false,
)

/** Whether a Telecom call state represents an incoming call still ringing. */
internal fun isTelecomRinging(callState: Int): Boolean =
    callState == Call.STATE_RINGING || callState == Call.STATE_SIMULATED_RINGING

/**
 * Display priority for choosing which call to show when multiple calls exist.
 * Ringing outranks active, which outranks held/dialling.
 */
internal fun telecomCallPriority(callState: Int): Int = when {
    isTelecomRinging(callState) -> 0
    callState == Call.STATE_ACTIVE -> 1
    else -> 2
}

/**
 * Cluster call state for a Telecom call state and direction.
 *
 * Null means the call is over, or not yet worth showing: `STATE_NEW` and
 * `STATE_SELECT_PHONE_ACCOUNT` precede a call the rider has any business seeing, and
 * `AUDIO_PROCESSING` is call screening — putting a screened call on the cluster would
 * announce one the dialler has deliberately not announced.
 *
 * Holding maps to answered rather than to its own state: the cluster's vocabulary has three
 * values and a held call is still a call in progress from the rider's point of view.
 */
internal fun tftCallStateForTelecom(callState: Int, incoming: Boolean): TftCallState? = when {
    isTelecomRinging(callState) -> TftCallState.Ringing
    callState == Call.STATE_DIALING || callState == Call.STATE_CONNECTING || callState == Call.STATE_PULLING_CALL ->
        TftCallState.Outgoing
    callState == Call.STATE_ACTIVE || callState == Call.STATE_HOLDING ->
        // An outgoing call that connects is still outgoing to the cluster; only an incoming
        // one becomes "answered".
        if (incoming) TftCallState.Answered else TftCallState.Outgoing
    else -> null
}

/**
 * The dialable number from a Telecom handle.
 *
 * Telecom hands back a `tel:` URI for an ordinary call and something else entirely for a SIP
 * or app call, so the scheme is checked rather than assumed. Presentation is checked before
 * reading the handle so restricted or placeholder values are never exposed or looked up.
 * RFC 3966 URI parameters (`;phone-context=...`) and post-dial DTMF digits (`,...`) are
 * stripped so neither contact lookup nor the cluster's ten-digit slice sees them.
 */
internal fun telecomCallerNumber(
    scheme: String?,
    schemeSpecificPart: String?,
    presentation: Int = TelecomManager.PRESENTATION_ALLOWED,
): String? {
    if (presentation != TelecomManager.PRESENTATION_ALLOWED) return null
    if (!scheme.equals("tel", ignoreCase = true)) return null
    val cleaned = schemeSpecificPart
        ?.substringBefore(';')
        ?.substringBefore(',')
        ?.trim()
        ?.takeIf { it.isNotEmpty() && it.any { ch -> ch in '0'..'9' } }
    return cleaned
}

/**
 * The network-supplied caller display name when Telecom permits displaying it.
 */
internal fun telecomCallerDisplayName(
    name: String?,
    presentation: Int = TelecomManager.PRESENTATION_ALLOWED,
): String? {
    if (presentation != TelecomManager.PRESENTATION_ALLOWED) return null
    return name?.trim()?.takeIf(String::isNotEmpty)
}
