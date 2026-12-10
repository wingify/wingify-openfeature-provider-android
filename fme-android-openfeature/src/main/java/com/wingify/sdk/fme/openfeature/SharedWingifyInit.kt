/**
 * Copyright (c) 2026 Wingify Software Pvt. Ltd.
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 * http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package com.wingify.sdk.fme.openfeature

import com.wingify.Wingify
import com.wingify.interfaces.IWingifyInitCallback
import com.wingify.models.user.WingifyInitOptions
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.ConcurrentHashMap
import kotlin.coroutines.cancellation.CancellationException

internal const val INIT_TIMEOUT_MILLIS = 5_000L
internal const val INIT_TIMEOUT_MESSAGE = "Could not initialize Wingify SDK, UNKNOWN error occurred."
internal const val INIT_FAILED_MESSAGE = "Could not initialize Wingify SDK."
internal const val SHUT_DOWN_MESSAGE = "Could not initialize Wingify SDK: the provider was shut down during init."

/**
 * The result of one [startSharedWingify] call.
 *
 * @property wingify the usable client, or null when the init failed or timed out.
 * @property failure a caller-facing message for a failed or timed-out init, or null on success. It
 * never contains the SDK key.
 * @property started true when this caller launched the SDK and is therefore the one that must clear
 * it. Stays true after a wait timeout: the client is still coming and nobody else owns it.
 */
internal data class InitOutcome(
    val wingify: Wingify?,
    val failure: String?,
    val started: Boolean
)

/**
 * One [Wingify.init] per account, with every caller for that account waiting on its result.
 *
 * The SDK never callbacks for a second init of an account that is already INITIALIZING, so a second
 * launch would hang until its timeout; callers join this object instead.
 *
 * @param key the account key this launch is registered under, see [initKey].
 */
private class InFlightInit(private val key: String) {
    private val result = CompletableDeferred<InitOutcome>()
    private val lock = Any()

    /**
     * Volatile, unlike the state [lock] guards, because it is read after [await] returns — outside
     * the lock. The lock only orders who completes the result first.
     */
    @Volatile private var dropped = false

    /** The decided outcome, kept because [CompletableDeferred] cannot be read without suspending. */
    private var decided: InitOutcome? = null

    /**
     * Callers whose wait already timed out but still want the late client; see [whenDecided].
     * Guarded by [lock] and drained on the thread that decides the launch.
     */
    private val lateListeners = mutableListOf<(InitOutcome) -> Unit>()

    /** False once the launch is decided, so a caller knows to retry instead of waiting on it. */
    fun canWait(): Boolean = synchronized(lock) {
        !result.isCompleted && !dropped
    }

    /** True when this launch was abandoned rather than completed by the SDK. */
    fun isDropped(): Boolean = dropped

    /**
     * Runs [listener] with the outcome once this launch is decided, or immediately when it already is.
     *
     * A caller whose wait timed out registers here: the SDK keeps loading after that, and the client
     * it eventually produces is still worth adopting.
     */
    fun whenDecided(listener: (InitOutcome) -> Unit) {
        val already = synchronized(lock) {
            decided.also { if (it == null) lateListeners += listener }
        }
        if (already != null) listener(already)
    }

    /** Completes at most once; a late SDK callback loses to a drop that already decided the outcome. */
    fun publish(outcome: InitOutcome) {
        val listeners = synchronized(lock) {
            if (result.isCompleted) return
            inFlight.remove(key, this)
            decideLocked(outcome)
        }
        listeners.forEach { it(outcome) }
    }

    /**
     * Abandons this launch and unblocks its waiters.
     *
     * @return true when this call dropped it, false when it was already decided, so the caller only
     * clears the account in the former case.
     */
    fun drop(): Boolean {
        val outcome = InitOutcome(null, INIT_TIMEOUT_MESSAGE, started = false)
        val listeners = synchronized(lock) {
            if (result.isCompleted || dropped) return false
            dropped = true
            inFlight.remove(key, this)
            decideLocked(outcome)
        }
        listeners.forEach { it(outcome) }
        return true
    }

    /** Suspends until the SDK callbacks or [drop] is called. */
    suspend fun await(): InitOutcome = result.await()

    /**
     * Records the outcome and returns the listeners waiting for it.
     *
     * Must run under [lock]: [whenDecided] relies on it never seeing the completion without the
     * outcome, or the outcome without the completion.
     */
    private fun decideLocked(outcome: InitOutcome): List<(InitOutcome) -> Unit> {
        decided = outcome
        result.complete(outcome)
        return lateListeners.toList().also { lateListeners.clear() }
    }
}

/** Launches currently in flight, keyed by account; see [initKey]. */
private val inFlight = ConcurrentHashMap<String, InFlightInit>()

/** Account scoped, not provider scoped: two providers for one account share the single init. */
private fun initKey(options: WingifyInitOptions) = "${options.accountId}_${options.sdkKey}"

/**
 * Clears the SDK's cached instance for this client's account, but only if it is still this one.
 *
 * A second provider for the same account may have replaced it; clearing then would leave that
 * provider holding a dropped client. A client without options has no account to clear.
 */
internal fun Wingify.clearIfCurrent() {
    val options = options ?: return
    if (Wingify.getInstance(options.accountId, options.sdkKey) === this) {
        Wingify.clearInstance(options.accountId, options.sdkKey)
    }
}

/**
 * Initializes the SDK for the account in [options], or joins the init already in flight for it.
 *
 * Suspends until the SDK callbacks or [timeoutMillis] elapses. A timeout does not cancel the SDK call:
 * the launch stays registered, and a later caller for the same account adopts its result instead of
 * starting a second, doomed init.
 *
 * Safe from any coroutine context; cancellation of the caller that launched the init abandons it.
 *
 * Two races are handled by retrying instead of returning: a launch dropped between the lookup and
 * the registration, and a launch that was dropped after this caller joined it. In both cases the
 * loop registers a fresh launch rather than waiting on a result that is already decided.
 *
 * @param options the provider options; a missing `sdkKey` or `accountId` throws
 * [IllegalArgumentException] before anything is started.
 * @param timeoutMillis how long this caller waits. A wait limit only, never a deadline on the SDK.
 * @param findClient finds an already-initialized client; the default reads the SDK's own cache.
 * @param onJoined invoked once this caller is queued behind an in-flight launch, so a test can
 * trigger the callback deterministically.
 * @param onLateOutcome invoked on the SDK's thread when the launch is decided after this caller
 * already timed out. That late client is the whole point of the timeout being a wait limit: on a
 * slow start the SDK still finishes, and a caller that gave up can still become usable.
 * @param isUsable decides whether a callback actually produced a working client. Defaults to the
 * settings check described on [initOutcomeFrom].
 * @param start performs the init; the default calls [Wingify.init].
 * @return the outcome; see [InitOutcome] for which callers own the client.
 */
internal suspend fun startSharedWingify(
    options: Map<String, Any>,
    timeoutMillis: Long = INIT_TIMEOUT_MILLIS,
    findClient: (Int?, String?) -> Wingify? = Wingify::getInstance,
    onJoined: () -> Unit = {},
    onLateOutcome: (InitOutcome) -> Unit = {},
    isUsable: (Wingify) -> Boolean = { !it.settings.isNullOrBlank() },
    start: (WingifyInitOptions, IWingifyInitCallback) -> Unit = Wingify::init
): InitOutcome {
    val initOptions = options.toWingifyInitOptions()
    val key = initKey(initOptions)
    while (true) {
        findClient(initOptions.accountId, initOptions.sdkKey)
            ?.let { return InitOutcome(it, null, started = false) }

        val candidate = InFlightInit(key)
        val launch = inFlight.putIfAbsent(key, candidate) ?: candidate
        val isOwner = launch === candidate
        if (!launch.canWait()) continue

        try {
            if (isOwner) startOnce(launch, initOptions, isUsable, start)
            onJoined()
            return launch.awaitResult(isOwner, timeoutMillis, onLateOutcome) ?: continue
        } catch (e: CancellationException) {
            if (isOwner) releaseSharedWingify(options)
            throw e
        }
    }
}

/**
 * Drops the in-flight launch for [options], and clears the account when this call was the one that
 * dropped it.
 *
 * Without this, Wingify refuses to init an account stuck in INITIALIZING and the account stays
 * wedged forever. A no-op when no launch is registered or the launch is already decided.
 *
 * @param options the provider options of the launch to drop; null or unparseable options are a
 * no-op, so a caller cleaning up never throws.
 * @param clear releases the account; the default is [Wingify.clearInstance].
 */
internal fun releaseSharedWingify(
    options: Map<String, Any>?,
    clear: (Int?, String?) -> Unit = Wingify::clearInstance
) {
    val initOptions = options?.let { runCatching { it.toWingifyInitOptions() }.getOrNull() } ?: return
    val launch = inFlight[initKey(initOptions)] ?: return
    if (launch.drop()) clear(initOptions.accountId, initOptions.sdkKey)
}

/**
 * Waits for the launch result, downgrading the ownership flag for a caller that did not launch it.
 *
 * A timeout only ends this wait: [onLateOutcome] is registered so the client the SDK eventually
 * produces is handed back to the caller that already returned, instead of being lost in [inFlight].
 *
 * @return null when the launch was dropped after this caller joined it: the loop then registers a
 * fresh launch instead of adopting a dead one. An owner never gets null, because retrying as owner
 * would start a second SDK for the account it just released; it gets the failure instead.
 */
private suspend fun InFlightInit.awaitResult(
    isOwner: Boolean,
    timeoutMillis: Long,
    onLateOutcome: (InitOutcome) -> Unit
): InitOutcome? {
    val outcome = withTimeoutOrNull(timeoutMillis) { await() }
    if (outcome == null) {
        whenDecided { late ->
            // Ownership is the launcher's: only it may clear the client this late result produced.
            onLateOutcome(if (isOwner) late else late.copy(started = false))
        }
        return InitOutcome(null, INIT_TIMEOUT_MESSAGE, started = isOwner)
    }
    if (isDropped()) {
        return if (isOwner) InitOutcome(null, outcome.failure, started = false) else null
    }
    return if (isOwner) outcome else outcome.copy(started = false)
}

/**
 * Starts one init and publishes whatever the SDK reports into [launch].
 *
 * A throwing [start] publishes a failure too: otherwise the launch would stay registered forever and
 * every later caller for the account would wait on a callback that never comes.
 */
private fun startOnce(
    launch: InFlightInit,
    initOptions: WingifyInitOptions,
    isUsable: (Wingify) -> Boolean,
    start: (WingifyInitOptions, IWingifyInitCallback) -> Unit
) {
    val callback = object : IWingifyInitCallback {
        override fun wingifyInitSuccess(wingifyClient: Wingify, message: String) =
            launch.publish(initOutcomeFrom(wingifyClient, isUsable))

        override fun wingifyInitFailed(message: String) =
            launch.publish(InitOutcome(null, INIT_FAILED_MESSAGE, started = false))
    }
    runCatching { start(initOptions, callback) }.onFailure {
        launch.publish(InitOutcome(null, INIT_FAILED_MESSAGE, started = false))
    }
}

/**
 * Builds the outcome for a client the SDK reported as initialized.
 *
 * The SDK calls back success even when it never obtained settings, e.g. an invalid SDK key or
 * account id answers 400 and still initializes. Such a client answers every flag as DISABLED, which
 * a caller cannot tell from a flag that is off, so it is reported as a failed init instead.
 *
 * The rejected client is cleared here rather than by the caller: nothing owns a client that was
 * never usable, and leaving it cached would make Wingify refuse to init the account again.
 *
 * @param isUsable the check that distinguishes a working client from a settings-less one.
 */
internal fun initOutcomeFrom(wingifyClient: Wingify, isUsable: (Wingify) -> Boolean): InitOutcome {
    if (isUsable(wingifyClient)) return InitOutcome(wingifyClient, null, started = true)
    wingifyClient.clearIfCurrent()
    return InitOutcome(null, INIT_FAILED_MESSAGE, started = false)
}
