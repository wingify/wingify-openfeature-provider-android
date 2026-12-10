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

import android.util.Log
import com.wingify.sdk.fme.openfeature.Constants.USE_DEVICE_ID_WHEN_TARGETING_KEY_EMPTY
import com.wingify.Wingify
import com.wingify.interfaces.IWingifyInitCallback
import com.wingify.models.user.GetFlag
import com.wingify.models.user.WingifyInitOptions
import dev.openfeature.kotlin.sdk.EvaluationContext
import dev.openfeature.kotlin.sdk.FeatureProvider
import dev.openfeature.kotlin.sdk.Hook
import dev.openfeature.kotlin.sdk.ProviderEvaluation
import dev.openfeature.kotlin.sdk.ProviderMetadata
import dev.openfeature.kotlin.sdk.TrackingEventDetails
import dev.openfeature.kotlin.sdk.Value
import dev.openfeature.kotlin.sdk.events.OpenFeatureProviderEvents
import dev.openfeature.kotlin.sdk.exceptions.OpenFeatureError
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

private const val TAG = "WingifyProvider"

/**
 * OpenFeature [FeatureProvider] backed by Wingify FME.
 *
 * Choose one of two modes at construction:
 * - [WingifyProvider] with an options map — [initialize] starts the SDK and [shutdown] releases it;
 * - [WingifyProvider] with an existing client — the client belongs to the caller, so [shutdown] leaves
 *   it running.
 *
 * Evaluations are synchronous and callable from any thread; every field they read is volatile or
 * immutable. A failed read throws, which is what lets OpenFeature run the hook `error` stage; the
 * client converts it back into the caller's default plus the matching error code.
 */
class WingifyProvider : FeatureProvider {

    @Volatile private var client: Wingify? = null
    @Volatile private var providedClient: Wingify? = null
    @Volatile private var initFailure: String? = null
    @Volatile private var ownsClient: Boolean = false
    @Volatile private var useDeviceIdWhenTargetingKeyEmpty: Boolean = true
    @Volatile private var shutDown: Boolean = false
    private var initOptions: Map<String, Any>? = null
    private var initTimeoutMs: Long = INIT_TIMEOUT_MILLIS
    private val initMutex = Mutex()

    /**
     * Guards [client], [initFailure], [ownsClient] and [shutDown] against the late SDK callback, which
     * runs on the SDK's thread after [initialize] has already returned.
     */
    private val stateLock = Any()

    /**
     * Identifies the current init attempt. A late outcome is applied only while its attempt is still
     * the current one, so a callback from a shutdown provider cannot revive a newer init.
     */
    @Volatile private var initAttempt = 0

    /**
     * How the SDK is started. Production uses [Wingify.init]; tests substitute a callback they can
     * fire later, which is the only way to reproduce an SDK that finishes after the wait timed out.
     */
    internal var startSdk: (WingifyInitOptions, IWingifyInitCallback) -> Unit = Wingify::init

    /**
     * Replays the latest event, because OpenFeature can attach its observer after [initialize] has
     * already emitted the ready event.
     */
    private val events = MutableSharedFlow<OpenFeatureProviderEvents>(replay = 1)

    /**
     * All three readers are lazy: property initializers run before every secondary-constructor
     * body, so a captured value would miss the options those constructors assign.
     */
    private val resolver = FlagResolver(
        client = { client },
        initFailure = { initFailure },
        useDeviceIdWhenTargetingKeyEmpty = { useDeviceIdWhenTargetingKeyEmpty }
    )

    constructor()

    /** Wraps a client the caller already initialized; [shutdown] will not clear it. */
    constructor(client: Wingify?, useDeviceIdWhenTargetingKeyEmpty: Boolean = true) : this() {
        this.client = client
        this.providedClient = client
        this.useDeviceIdWhenTargetingKeyEmpty = useDeviceIdWhenTargetingKeyEmpty
    }

    /**
     * Stores the options; the SDK is started by [initialize], which OpenFeature awaits. An invalid
     * `sdkKey` or `accountId` surfaces there as `IllegalArgumentException`, not here.
     */
    constructor(options: Map<String, Any>) : this() {
        useDeviceIdWhenTargetingKeyEmpty =
            options[USE_DEVICE_ID_WHEN_TARGETING_KEY_EMPTY] as? Boolean ?: true
        initTimeoutMs = options.initTimeoutMs()
        initOptions = options
    }

    /** The underlying SDK instance for the FME calls OpenFeature does not define; null until ready. */
    fun getProvider(): Wingify? = client

    /**
     * Starts the SDK when the provider was built from options, then emits a ready event.
     *
     * @throws OpenFeatureError.ProviderFatalError when the init failed or timed out; every later
     * evaluation then reports `PROVIDER_NOT_READY` and returns its default.
     */
    /**
     * Starts the SDK when the provider was built from options, then emits a ready event.
     *
     * Throwing is the only failure signal: OpenFeature turns it into its Error status. Emitting a
     * `ProviderError` event as well would race that on a separate collector and end in `Fatal`.
     *
     * A [shutdown] that interleaves with this call wins: the client it produced is released and this
     * throws, because returning normally would let OpenFeature report ready for a released provider.
     *
     * @param initialContext unused; FME contexts travel per evaluation, not per provider.
     * @throws OpenFeatureError.ProviderFatalError when the init failed or timed out. Every later
     * evaluation then reports `PROVIDER_NOT_READY` and returns its default.
     */
    override suspend fun initialize(initialContext: EvaluationContext?) {
        runSharedInit()
        if (shutDown) {
            ProviderLog.failed("initialize", SHUT_DOWN_MESSAGE)
            throw OpenFeatureError.ProviderFatalError(SHUT_DOWN_MESSAGE)
        }

        val failure = initFailure
        if (failure != null) {
            ProviderLog.failed("initialize", failure)
            throw OpenFeatureError.ProviderFatalError(failure)
        }
        emit(OpenFeatureProviderEvents.ProviderReady())
        ProviderLog.succeeded("initialize", "ready for flag evaluation")
    }

    /**
     * Starts the SDK once, however many times OpenFeature calls [initialize]; [initMutex] serializes
     * the callers so only the first actually starts anything.
     *
     * `ownsClient` records whether this provider launched the instance: only the caller that launched
     * an init may clear it afterwards, a provider that reused or joined one may not.
     *
     * A [shutdown] that lands while the init is suspended wins: the client it produced is released
     * here instead of being adopted, so the account is not left registered to a dead provider.
     */
    private suspend fun runSharedInit() {
        initMutex.withLock {
            // OpenFeature shuts a provider down before re-initializing it, even when the same instance
            // is set again, so a re-init must re-arm what the previous shutdown or failed init left.
            initFailure = null
            shutDown = false
            // A caller-owned client survives shutdown but loses the field, so a re-init restores it.
            if (client == null) client = providedClient
            val options = initOptions ?: return@withLock
            if (client != null) return@withLock
            val attempt = ++initAttempt
            val result = startSharedWingify(
                options,
                initTimeoutMs,
                onLateOutcome = { adoptLateOutcome(options, attempt, it) },
                start = startSdk
            )
            if (shutDown) {
                if (result.started) {
                    releaseSharedWingify(options)
                    result.wingify?.clearIfCurrent()
                }
                return@withLock
            }
            synchronized(stateLock) {
                // The late callback races this write. When it won, its real client is already here and
                // must not be replaced by the null a timed-out wait reports.
                if (client == null) {
                    client = result.wingify
                    initFailure = result.failure
                    ownsClient = result.started
                }
            }
        }
    }

    /**
     * Adopts the client the SDK produced after [initialize] already gave up waiting, and reports the
     * provider ready.
     *
     * Without this the timed-out init was permanent: the launch stayed registered and its late client
     * was dropped on the floor, so every flag answered `PROVIDER_NOT_READY` for the rest of the
     * session even though the SDK had loaded. A slow first start is normal, not a failure.
     *
     * Runs on the SDK's thread. Outcomes for a superseded attempt are ignored, and a client that
     * arrives after [shutdown] is released instead of being adopted.
     *
     * @param options the options of the init that timed out, used to release the account on shutdown.
     * @param attempt the attempt this callback belongs to; see [initAttempt].
     * @param outcome the late result, whose `started` flag says whether this provider launched it.
     */
    private fun adoptLateOutcome(options: Map<String, Any>, attempt: Int, outcome: InitOutcome) {
        val wingify = outcome.wingify ?: return
        synchronized(stateLock) {
            if (attempt != initAttempt) return
            if (shutDown) {
                releaseSharedWingify(options)
                wingify.clearIfCurrent()
                return
            }
            client = wingify
            initFailure = null
            ownsClient = outcome.started
        }
        emit(OpenFeatureProviderEvents.ProviderReady())
        ProviderLog.succeeded("initialize", "ready for flag evaluation (after the init timeout)")
    }

    /**
     * Releases the SDK instance this provider started.
     *
     * A client supplied by the caller is left running, because the provider does not own it. Calling
     * this twice, or on a provider that never initialized, is a no-op — a second call must not
     * report a release that already happened.
     *
     * An init still waiting in [runSharedInit] is abandoned rather than left registered: without that
     * the account stays INITIALIZING and Wingify refuses to start it again.
     *
     * Safe from any thread, including while [initialize] is suspended.
     */
    override fun shutdown() {
        val wingify: Wingify?
        val owned: Boolean
        synchronized(stateLock) {
            if (shutDown) return
            shutDown = true
            wingify = client
            owned = ownsClient
            client = null
            ownsClient = false
        }
        if (owned) {
            releaseSharedWingify(initOptions)
            wingify?.clearIfCurrent()
            ProviderLog.succeeded("shutdown", "released the SDK instance this provider started")
            return
        }
        if (wingify == null) releaseSharedWingify(initOptions)
        ProviderLog.succeeded(
            "shutdown",
            if (wingify == null) "nothing to release" else "left the caller-owned SDK instance running"
        )
    }

    /**
     * Accepts a new default context.
     *
     * Nothing is pushed: FME contexts travel with each evaluation, so there is no provider-side state
     * to update. Overridden only to report that the callback was received.
     */
    override suspend fun onContextSet(
        oldContext: EvaluationContext?,
        newContext: EvaluationContext
    ) {
        ProviderLog.succeeded("onContextSet", "context applied per evaluation, no push needed")
    }

    /** Emits the latest provider event and replays it to observers that attach later. */
    override fun observe(): Flow<OpenFeatureProviderEvents> = events.asSharedFlow()

    /**
     * Reports an event to FME.
     *
     * The event is dropped rather than queued when the provider is not ready or the context carries
     * no identity; the reason is logged. A queued event would need a replay policy and could be
     * attributed to a stale user, so the contract is best-effort.
     *
     * @param trackingEventName the event name configured in FME.
     * @param details extra properties; see [toEventProperties].
     */
    override fun track(
        trackingEventName: String,
        context: EvaluationContext?,
        details: TrackingEventDetails?
    ) {
        val wingify = client
        if (wingify == null) {
            ProviderLog.failed("track '$trackingEventName'", "provider not ready")
            return
        }
        val userContext = context.toWingifyUserContext(useDeviceIdWhenTargetingKeyEmpty)
        if (!userContext.hasTargetingIdentity()) {
            ProviderLog.failed("track '$trackingEventName'", "targeting key missing")
            return
        }
        val result = wingify.trackEvent(trackingEventName, userContext, details.toEventProperties())
        if (result.isEmpty() || result.values.any { !it }) {
            ProviderLog.failed("track '$trackingEventName'", "SDK rejected the event: $result")
        } else {
            ProviderLog.succeeded("track '$trackingEventName'", "accepted: $result")
        }
    }

    override fun getBooleanEvaluation(
        key: String,
        defaultValue: Boolean,
        context: EvaluationContext?
    ): ProviderEvaluation<Boolean> = evaluate(key, defaultValue, context) { flag, variable ->
        evaluateBoolean(flag, variable, defaultValue)
    }

    override fun getStringEvaluation(
        key: String,
        defaultValue: String,
        context: EvaluationContext?
    ): ProviderEvaluation<String> = evaluate(key, defaultValue, context) { flag, variable ->
        evaluateString(flag, variable, defaultValue)
    }

    override fun getIntegerEvaluation(
        key: String,
        defaultValue: Int,
        context: EvaluationContext?
    ): ProviderEvaluation<Int> = evaluate(key, defaultValue, context) { flag, variable ->
        evaluateInteger(flag, variable, defaultValue)
    }

    override fun getDoubleEvaluation(
        key: String,
        defaultValue: Double,
        context: EvaluationContext?
    ): ProviderEvaluation<Double> = evaluate(key, defaultValue, context) { flag, variable ->
        evaluateDouble(flag, variable, defaultValue)
    }

    override fun getObjectEvaluation(
        key: String,
        defaultValue: Value,
        context: EvaluationContext?
    ): ProviderEvaluation<Value> = evaluate(key, defaultValue, context) { flag, variable ->
        evaluateObject(flag, variable, defaultValue)
    }

    /**
     * Evaluates a flag key.
     *
     * [key] is `featureKey` or `featureKey.variableKey`. See [FlagResolver.evaluate] for the full
     * contract.
     */
    private fun <T> evaluate(
        key: String,
        defaultValue: T,
        context: EvaluationContext?,
        resolve: (GetFlag, String?) -> ProviderEvaluation<T>
    ): ProviderEvaluation<T> = resolver.evaluate(key, defaultValue, context, resolve)

    /** Emits an event to observers; a dropped event is logged, since `tryEmit` cannot block. */
    private fun emit(event: OpenFeatureProviderEvents) {
        if (!events.tryEmit(event)) Log.w(TAG, "Dropped provider event: $event")
    }

    override val hooks: MutableList<Hook<*>> = mutableListOf()

    override val metadata: ProviderMetadata = object : ProviderMetadata {
        override val name: String = "wingify-openfeature-provider-android"
    }
}
