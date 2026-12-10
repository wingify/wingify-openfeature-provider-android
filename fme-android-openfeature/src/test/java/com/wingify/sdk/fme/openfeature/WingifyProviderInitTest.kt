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
import com.wingify.WingifyBuilder
import com.wingify.interfaces.IWingifyInitCallback
import com.wingify.models.user.WingifyInitOptions
import dev.openfeature.kotlin.sdk.ImmutableContext
import dev.openfeature.kotlin.sdk.OpenFeatureAPI
import dev.openfeature.kotlin.sdk.OpenFeatureStatus
import dev.openfeature.kotlin.sdk.Reason
import dev.openfeature.kotlin.sdk.events.OpenFeatureProviderEvents
import dev.openfeature.kotlin.sdk.exceptions.OpenFeatureError
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

/**
 * OpenFeature swallows the failed initialize() and only records the status, so a ProviderError
 * emitted here as well raced that record on a separate collector and ended in Fatal.
 */
class WingifyProviderInitTest {

    @Test
    fun failedInit_leavesStatusAtErrorAndEmitsNoEvent() = runBlocking {
        val provider = WingifyProvider(
            mapOf(
                Constants.SDK_KEY to "key",
                Constants.ACCOUNT_ID to 900_200,
                Constants.INIT_TIMEOUT_MS_KEY to 50
            )
        )

        OpenFeatureAPI.setProviderAndWait(provider)

        assertTrue(OpenFeatureAPI.getStatus() is OpenFeatureStatus.Error)
        assertNull("a failed init must not also report an event", withTimeoutOrNull(200) { provider.observe().first() })
    }

    /**
     * Setting the same provider again shuts it down before re-initializing it. That must retry the
     * init, not return early: an early return reports Ready while every flag answers
     * `PROVIDER_NOT_READY`. Here the retry fails again, so the status must stay Error.
     */
    @Test
    fun settingTheSameProviderAgain_retriesInsteadOfReportingReady() = runBlocking {
        val provider = WingifyProvider(
            mapOf(
                Constants.SDK_KEY to "key",
                Constants.ACCOUNT_ID to 900_202,
                Constants.INIT_TIMEOUT_MS_KEY to 50
            )
        )

        OpenFeatureAPI.setProviderAndWait(provider)
        assertTrue(OpenFeatureAPI.getStatus() is OpenFeatureStatus.Error)

        OpenFeatureAPI.setProviderAndWait(provider)

        assertTrue(
            "a re-set provider must not report Ready without a usable client",
            OpenFeatureAPI.getStatus() is OpenFeatureStatus.Error
        )
        assertNull(provider.getProvider())
    }

    @Test
    fun shutdownDuringInit_releasesTheAccountForANewStart() = runBlocking {
        val options = mapOf(
            Constants.SDK_KEY to "key",
            Constants.ACCOUNT_ID to 900_201,
            Constants.INIT_TIMEOUT_MS_KEY to 5_000L
        )
        val provider = WingifyProvider(options)
        val init = async(Dispatchers.Default) {
            runCatching { provider.initialize(null) }
        }
        provider.shutdown()
        init.await()
        assertNull(provider.getProvider())

        val started = AtomicBoolean(false)
        startSharedWingify(options, timeoutMillis = 1_000) { _, callback ->
            started.set(true)
            callback.wingifyInitFailed("unused")
        }
        assertTrue("shutdown must release INITIALIZING so a later init can start", started.get())
    }

    /**
     * The reported bug: the SDK outlives the wait, and the provider used to stay failed forever.
     * Once the launch lands, the provider must adopt its client, answer flags, and report ready.
     */
    @Test
    fun slowInit_beyondTheTimeout_becomesReadyWhenTheSdkLands() = runBlocking {
        val provider = WingifyProvider(
            mapOf(
                Constants.SDK_KEY to "key",
                Constants.ACCOUNT_ID to 900_210,
                Constants.INIT_TIMEOUT_MS_KEY to 50
            )
        )
        val callback = AtomicReference<IWingifyInitCallback>()
        val client = wingifyStub()
        provider.startSdk = { _, cb -> callback.set(cb) }
        val ready = async(Dispatchers.Default) { provider.observe().first() }

        runCatching { provider.initialize(null) }
        assertNull("the wait timed out, so no client yet", provider.getProvider())
        val notReady = runCatching {
            provider.getBooleanEvaluation("flag", true, ImmutableContext(targetingKey = "u"))
        }.exceptionOrNull()
        assertTrue(
            "a read before the client lands must throw so the hook's error stage runs",
            notReady is OpenFeatureError.ProviderNotReadyError
        )

        // The SDK finishes loading after the provider already gave up waiting.
        callback.get().wingifyInitSuccess(client, "ok")

        assertSame("the late client must be adopted", client, provider.getProvider())
        assertEquals(
            "an adopted client must answer flags",
            Reason.DISABLED.name,
            provider.getBooleanEvaluation("flag", true, ImmutableContext(targetingKey = "u")).reason
        )
        assertTrue(
            "a later observer must see ProviderReady",
            withTimeoutOrNull(1_000) { ready.await() } is OpenFeatureProviderEvents.ProviderReady
        )
    }

    /**
     * A client that lands after shutdown belongs to nobody: adopting it would leave the account
     * registered to a provider the caller already dropped.
     */
    @Test
    fun lateClient_afterShutdown_isNotAdopted() = runBlocking {
        val provider = WingifyProvider(
            mapOf(
                Constants.SDK_KEY to "key",
                Constants.ACCOUNT_ID to 900_211,
                Constants.INIT_TIMEOUT_MS_KEY to 50
            )
        )
        val callback = AtomicReference<IWingifyInitCallback>()
        provider.startSdk = { _, cb -> callback.set(cb) }

        runCatching { provider.initialize(null) }
        provider.shutdown()
        callback.get().wingifyInitSuccess(wingifyStub(), "ok")

        assertNull(provider.getProvider())
    }

    @Test
    fun initTimeout_keepsDefaultUnlessPositiveWholeNumber() {
        val base = mapOf(Constants.SDK_KEY to "key", Constants.ACCOUNT_ID to 1)

        assertEquals(INIT_TIMEOUT_MILLIS, base.initTimeoutMs())
        assertEquals(50L, (base + (Constants.INIT_TIMEOUT_MS_KEY to 50)).initTimeoutMs())
        assertEquals(5_000L, (base + (Constants.INIT_TIMEOUT_MS_KEY to 5000.0)).initTimeoutMs())
        assertEquals(INIT_TIMEOUT_MILLIS, (base + (Constants.INIT_TIMEOUT_MS_KEY to 1.5)).initTimeoutMs())
        assertEquals(INIT_TIMEOUT_MILLIS, (base + (Constants.INIT_TIMEOUT_MS_KEY to 0)).initTimeoutMs())
        assertEquals(INIT_TIMEOUT_MILLIS, (base + (Constants.INIT_TIMEOUT_MS_KEY to -1L)).initTimeoutMs())
    }

    /**
     * Reflective because every public [Wingify] constructor needs a live SDK; the provider only reads
     * `settings` through the default usability check, so a hand-built instance is enough.
     */
    private fun wingifyStub(): Wingify {
        val options = WingifyInitOptions().apply {
            sdkKey = "key"
            accountId = 900_210
        }
        val constructor = Wingify::class.java.declaredConstructors.first { it.parameterCount == 3 }
        constructor.isAccessible = true
        val settings = """{"features":[],"campaigns":[]}"""
        return constructor.newInstance(settings, options, WingifyBuilder(options)) as Wingify
    }
}
