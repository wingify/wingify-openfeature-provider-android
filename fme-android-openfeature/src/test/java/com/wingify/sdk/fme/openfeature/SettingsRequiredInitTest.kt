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
import com.wingify.models.user.WingifyInitOptions
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.atomic.AtomicReference

/**
 * The FME SDK calls [com.wingify.interfaces.IWingifyInitCallback.wingifyInitSuccess] even when the
 * settings request was rejected (a bad SDK key answers 400). That client evaluates every flag as
 * DISABLED, which looks identical to a flag that is switched off, so init must fail instead.
 */
class SettingsRequiredInitTest {

    @Test
    fun successCallbackWithoutSettings_isReportedAsFailure() = runBlocking {
        val logged = AtomicReference<Wingify?>()

        val result = startSharedWingify(options(900_300), timeoutMillis = 1_000) { _, callback ->
            val withoutSettings = wingifyStub(settings = null)
            logged.set(withoutSettings)
            callback.wingifyInitSuccess(withoutSettings, "initialized")
        }

        assertNull("a client with no settings cannot evaluate a flag", result.wingify)
        assertEquals(INIT_FAILED_MESSAGE, result.failure)
    }

    @Test
    fun successCallbackWithBlankSettings_isReportedAsFailure() = runBlocking {
        val result = startSharedWingify(options(900_301), timeoutMillis = 1_000) { _, callback ->
            callback.wingifyInitSuccess(wingifyStub(settings = "   "), "initialized")
        }

        assertNull(result.wingify)
        assertEquals(INIT_FAILED_MESSAGE, result.failure)
    }

    @Test
    fun successCallbackWithSettings_returnsTheClientAsStarted() = runBlocking {
        val client = wingifyStub(VALID_SETTINGS)

        val result = startSharedWingify(options(900_302), timeoutMillis = 1_000) { _, callback ->
            callback.wingifyInitSuccess(client, "initialized")
        }

        assertTrue(result.wingify === client)
        assertNull(result.failure)
        assertTrue(result.started)
    }

    /** A rejected launch must not leave the account cached, or Wingify refuses to init it again. */
    @Test
    fun rejectedClient_doesNotBlockTheNextInit() = runBlocking {
        val options = options(900_303)

        assertEquals(
            INIT_FAILED_MESSAGE,
            startSharedWingify(options, timeoutMillis = 1_000) { _, callback ->
                callback.wingifyInitSuccess(wingifyStub(settings = null), "initialized")
            }.failure
        )

        val good = wingifyStub(VALID_SETTINGS)
        val retried = startSharedWingify(options, timeoutMillis = 1_000) { _, callback ->
            callback.wingifyInitSuccess(good, "initialized")
        }
        assertTrue("the account must be startable after a rejected client", retried.wingify === good)
    }

    @Test
    fun cachedClientIsNotRevalidated() = runBlocking {
        // A reused client was approved by the launch that created it; re-checking it here would
        // reject clients whose settings load lazily.
        val cached = wingifyStub(settings = null)
        val result = startSharedWingify(
            options(900_304),
            timeoutMillis = 1_000,
            findClient = { _, _ -> cached }
        ) { _, _ -> error("must reuse the cached client") }

        assertTrue(result.wingify === cached)
        assertFalse(result.started)
    }

    private fun options(accountId: Int) =
        mapOf(Constants.SDK_KEY to "key", Constants.ACCOUNT_ID to accountId)

    /**
     * Reflective because every public [Wingify] constructor needs a live SDK; the init contract only
     * reads `settings`, so a hand-built instance is enough.
     */
    private fun wingifyStub(settings: String?): Wingify {
        val initOptions = WingifyInitOptions().apply {
            sdkKey = "key"
            accountId = 900_302
        }
        val constructor = Wingify::class.java.declaredConstructors.first { it.parameterCount == 3 }
        constructor.isAccessible = true
        return constructor.newInstance(settings, initOptions, WingifyBuilder(initOptions)) as Wingify
    }

    private companion object {
        const val VALID_SETTINGS = """{"features":[],"campaigns":[]}"""
    }
}
