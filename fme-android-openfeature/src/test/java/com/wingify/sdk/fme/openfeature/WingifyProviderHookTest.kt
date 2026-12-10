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
import dev.openfeature.kotlin.sdk.FlagEvaluationDetails
import dev.openfeature.kotlin.sdk.FlagEvaluationOptions
import dev.openfeature.kotlin.sdk.Hook
import dev.openfeature.kotlin.sdk.HookContext
import dev.openfeature.kotlin.sdk.ImmutableContext
import dev.openfeature.kotlin.sdk.OpenFeatureAPI
import dev.openfeature.kotlin.sdk.Reason
import dev.openfeature.kotlin.sdk.exceptions.ErrorCode
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The reported bug: OpenFeature runs `error` hooks only when the provider throws, so a provider
 * that returned an `errorCode` reached the hooks as a success and `error` never ran.
 *
 * These go through [OpenFeatureAPI]'s client on purpose — that is where the stage is chosen, so a
 * direct provider call cannot catch a regression here.
 */
class WingifyProviderHookTest {

    private val provider = WingifyProvider(wingifyStub())

    private val stages = mutableListOf<String>()

    private val hook = object : Hook<Boolean> {
        override fun after(
            ctx: HookContext<Boolean>,
            details: FlagEvaluationDetails<Boolean>,
            hints: Map<String, Any>
        ) {
            stages.add("after")
        }

        override fun error(ctx: HookContext<Boolean>, error: Exception, hints: Map<String, Any>) {
            stages.add("error")
        }
    }

    @After
    fun tearDown() = runBlocking { OpenFeatureAPI.clearProvider() }

    @Test
    fun blankFeatureKey_runsErrorStageNotAfter() = runBlocking {
        val details = registerAndRead("  ")

        assertEquals(ErrorCode.FLAG_NOT_FOUND, details.errorCode)
        assertEquals(listOf("error"), stages)
    }

    @Test
    fun missingTargetingKey_runsErrorStageNotAfter() = runBlocking {
        val details = registerAndRead("checkout", ImmutableContext())

        assertEquals(ErrorCode.TARGETING_KEY_MISSING, details.errorCode)
        assertEquals(listOf("error"), stages)
    }

    /**
     * The guard for over-correcting: a flag that resolved to "off" is not a failure, so its hooks
     * must still see `after`. Without this, throwing on every non-match would look fixed.
     */
    @Test
    fun disabledFlag_stillRunsAfterStage() = runBlocking {
        val details = registerAndRead("checkout", ImmutableContext(targetingKey = "user-1"))

        assertEquals(Reason.DISABLED.name, details.reason)
        assertEquals(null, details.errorCode)
        assertEquals(listOf("after"), stages)
    }

    /** Registers the provider the way an app does, then reads through the client that runs hooks. */
    private suspend fun registerAndRead(
        key: String,
        context: ImmutableContext = ImmutableContext(targetingKey = "user-1")
    ): FlagEvaluationDetails<Boolean> {
        OpenFeatureAPI.setProviderAndWait(provider, context)
        assertTrue(OpenFeatureAPI.getStatus() is dev.openfeature.kotlin.sdk.OpenFeatureStatus.Ready)

        return OpenFeatureAPI.getClient()
            .getBooleanDetails(key, false, FlagEvaluationOptions(hooks = listOf(hook)))
    }
}

/**
 * Reflective because every public [Wingify] constructor needs a live SDK; the empty settings make
 * every flag read as disabled, which is exactly the "resolved, not failed" case these tests need.
 */
private fun wingifyStub(): Wingify {
    val options = WingifyInitOptions().apply {
        sdkKey = "key"
        accountId = 900_300
    }
    val constructor = Wingify::class.java.declaredConstructors.first { it.parameterCount == 3 }
    constructor.isAccessible = true
    val settings = """{"features":[],"campaigns":[]}"""
    return constructor.newInstance(settings, options, WingifyBuilder(options)) as Wingify
}
