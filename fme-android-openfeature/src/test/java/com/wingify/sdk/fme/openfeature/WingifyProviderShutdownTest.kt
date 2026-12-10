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
import dev.openfeature.kotlin.sdk.ImmutableContext
import dev.openfeature.kotlin.sdk.exceptions.OpenFeatureError
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * OpenFeature calls [WingifyProvider.shutdown] when a provider is unregistered, and an app may call it
 * again. A second shutdown must stay safe: no SDK instance is attached, so no release happens.
 */
class WingifyProviderShutdownTest {

    @Test
    fun shutdownIsIdempotent() {
        val provider = WingifyProvider()

        provider.shutdown()
        provider.shutdown()

        assertEquals(null, provider.getProvider())
    }

    @Test
    fun evaluationAfterShutdown_throwsProviderNotReady() {
        val provider = WingifyProvider()
        provider.shutdown()

        val thrown = runCatching {
            provider.getBooleanEvaluation("flag", true, ImmutableContext(targetingKey = "u"))
        }.exceptionOrNull()

        assertTrue(
            "OpenFeature only runs error hooks when the provider throws",
            thrown is OpenFeatureError.ProviderNotReadyError
        )
    }

    /**
     * OpenFeature shuts a provider down before re-setting it, so re-setting the same one clears the
     * client field. A caller-owned client is never released, so the re-init must hand it back
     * instead of reporting Ready with nothing to evaluate against.
     */
    @Test
    fun reSettingAfterShutdown_keepsTheCallerOwnedClient() = runBlocking {
        val client = wingifyStub()
        val provider = WingifyProvider(client)

        provider.shutdown()
        assertNull("shutdown must detach the client", provider.getProvider())

        provider.initialize(null)

        assertTrue(
            "a re-init must restore the caller-owned client, not report Ready without it",
            provider.getProvider() === client
        )
    }

    private fun wingifyStub(): Wingify {
        val options = WingifyInitOptions().apply {
            sdkKey = "key"
            accountId = 900_203
        }
        val constructor = Wingify::class.java.declaredConstructors.first { it.parameterCount == 3 }
        constructor.isAccessible = true
        return constructor.newInstance(null, options, WingifyBuilder(options)) as Wingify
    }
}
