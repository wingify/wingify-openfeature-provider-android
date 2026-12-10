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
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference

class SharedWingifyInitTest {

    @Test
    fun timedOutInit_doesNotStartASecondLaunch() = runBlocking {
        val options = mapOf(Constants.SDK_KEY to "key", Constants.ACCOUNT_ID to 900_001)
        val starts = AtomicBoolean(false)

        val first = startSharedWingify(options, timeoutMillis = 50) { _, _ -> starts.set(true) }
        assertNull(first.wingify)
        assertEquals(INIT_TIMEOUT_MESSAGE, first.failure)
        assertTrue("the launcher still owns the instance it started", first.started)
        assertTrue(starts.get())

        // Wingify.init never calls back for an account already initializing, so the second caller
        // must join the launch in flight; a second start would time out too.
        val secondStarts = AtomicBoolean(false)
        val second = startSharedWingify(options, timeoutMillis = 50) { _, _ -> secondStarts.set(true) }
        assertEquals(INIT_TIMEOUT_MESSAGE, second.failure)
        assertFalse("must not call Wingify.init again", secondStarts.get())
        assertFalse("a joining caller owns nothing", second.started)
    }

    @Test
    fun timedOutWaiter_isHandedTheLateClient() = runBlocking {
        val options = mapOf(Constants.SDK_KEY to "key", Constants.ACCOUNT_ID to 900_013)
        val client = wingifyStub()
        val late = AtomicReference<InitOutcome>()
        val callback = AtomicReference<IWingifyInitCallback>()

        val gaveUp = startSharedWingify(
            options,
            timeoutMillis = 50,
            onLateOutcome = { late.set(it) }
        ) { _, cb -> callback.set(cb) }

        assertEquals(INIT_TIMEOUT_MESSAGE, gaveUp.failure)
        assertNull("nothing has loaded yet", late.get())

        callback.get().wingifyInitSuccess(client, "ok")

        val adopted = late.get() ?: error("a late client must be reported, not dropped")
        assertTrue(adopted.wingify === client)
        assertNull(adopted.failure)
        assertTrue("the caller that launched the SDK still owns it", adopted.started)
    }

    @Test
    fun lateClient_afterTheOwnerWasDropped_isNotReported() = runBlocking {
        val options = mapOf(Constants.SDK_KEY to "key", Constants.ACCOUNT_ID to 900_014)
        val late = AtomicReference<InitOutcome>()
        val callback = AtomicReference<IWingifyInitCallback>()

        startSharedWingify(options, timeoutMillis = 50, onLateOutcome = { late.set(it) }) { _, cb ->
            callback.set(cb)
        }
        releaseSharedWingify(options) { _, _ -> }
        callback.get().wingifyInitSuccess(wingifyStub(), "ok")

        assertNull("a dropped launch must not resurrect its provider", late.get()?.wingify)
    }

    @Test
    fun timeout_onlyStopsWaitingAndTheLaunchStillDelivers() = runBlocking {
        val options = mapOf(Constants.SDK_KEY to "key", Constants.ACCOUNT_ID to 900_005)
        val client = wingifyStub()
        val callback = AtomicReference<IWingifyInitCallback>()

        val gaveUp = startSharedWingify(options, timeoutMillis = 50) { _, cb ->
            callback.set(cb)
        }
        assertEquals(INIT_TIMEOUT_MESSAGE, gaveUp.failure)

        val joined = CompletableDeferred<Unit>()
        val waiting = async(Dispatchers.Default) {
            startSharedWingify(options, timeoutMillis = 5_000, onJoined = { joined.complete(Unit) }) { _, _ ->
                error("the in-flight launch should have been joined")
            }
        }
        joined.await()
        callback.get().wingifyInitSuccess(client, "ok")

        val result = waiting.await()
        assertTrue(result.wingify === client)
        assertNull(result.failure)
        assertFalse("a joining caller must not clear the launcher's instance", result.started)
    }

    @Test
    fun callbackAfterEveryoneGaveUp_keepsTheClientForReuse() = runBlocking {
        val options = mapOf(Constants.SDK_KEY to "key", Constants.ACCOUNT_ID to 900_006)
        val client = wingifyStub()
        val callback = AtomicReference<IWingifyInitCallback>()

        assertEquals(
            INIT_TIMEOUT_MESSAGE,
            startSharedWingify(options, timeoutMillis = 50) { _, cb ->
                callback.set(cb)
            }.failure
        )
        callback.get().wingifyInitSuccess(client, "ok")

        val reused = startSharedWingify(options, timeoutMillis = 1_000, findClient = { _, _ -> client }) { _, _ ->
            error("must reuse the cached client")
        }
        assertTrue(reused.wingify === client)
        assertFalse(reused.started)
    }

    @Test
    fun abandon_clearsTheWedgedAccountSoTheNextCallerCanStart() = runBlocking {
        val options = mapOf(Constants.SDK_KEY to "key", Constants.ACCOUNT_ID to 900_010)
        val cleared = AtomicReference<String?>()

        assertEquals(INIT_TIMEOUT_MESSAGE, startSharedWingify(options, timeoutMillis = 50) { _, _ -> }.failure)
        releaseSharedWingify(options) { accountId, sdkKey -> cleared.set("${accountId}_$sdkKey") }
        assertEquals("900010_key", cleared.get())

        val client = wingifyStub()
        val restarted = AtomicBoolean(false)
        val result = startSharedWingify(options, timeoutMillis = 1_000) { _, cb ->
            restarted.set(true)
            cb.wingifyInitSuccess(client, "ok")
        }
        assertTrue("a released account must be startable again", restarted.get())
        assertTrue(result.wingify === client)
        assertTrue(result.started)
    }

    @Test
    fun waiterReleasedByShutdown_startsTheFreshInit() = runBlocking {
        val options = mapOf(Constants.SDK_KEY to "key", Constants.ACCOUNT_ID to 900_011)
        val client = wingifyStub()

        assertEquals(INIT_TIMEOUT_MESSAGE, startSharedWingify(options, timeoutMillis = 50) { _, _ -> }.failure)

        val joined = CompletableDeferred<Unit>()
        val waiting = async(Dispatchers.Default) {
            startSharedWingify(options, timeoutMillis = 10_000, onJoined = { joined.complete(Unit) }) { _, cb ->
                cb.wingifyInitSuccess(client, "ok")
            }
        }
        joined.await()
        releaseSharedWingify(options) { _, _ -> }

        val result = withTimeout(5_000) { waiting.await() }
        assertTrue("a released account must be startable by the waiter", result.wingify === client)
    }

    @Test
    fun launcherAbandonedDuringWait_doesNotStartAgain() = runBlocking {
        val options = mapOf(Constants.SDK_KEY to "key", Constants.ACCOUNT_ID to 900_012)
        val starts = AtomicInteger(0)
        val joined = CompletableDeferred<Unit>()

        val hanging = async(Dispatchers.Default) {
            startSharedWingify(options, timeoutMillis = 10_000, onJoined = { joined.complete(Unit) }) { _, _ ->
                starts.incrementAndGet()
            }
        }
        joined.await()
        releaseSharedWingify(options)

        val result = withTimeout(5_000) { hanging.await() }
        assertEquals(1, starts.get())
        assertNull(result.wingify)
        assertFalse(result.started)
    }

    @Test
    fun abandon_isANoOpOnceTheLaunchIsGone() = runBlocking {
        val options = mapOf(Constants.SDK_KEY to "key", Constants.ACCOUNT_ID to 900_008)

        startSharedWingify(options, timeoutMillis = 50) { _, _ -> }
        releaseSharedWingify(options) { _, _ -> }

        val cleared = AtomicBoolean(false)
        releaseSharedWingify(options) { _, _ -> cleared.set(true) }
        assertFalse("must not clear an account a live launch owns", cleared.get())
    }

    @Test
    fun success_reportsClientAndStarted() = runBlocking {
        val client = wingifyStub()
        val result = startSharedWingify(
            mapOf(Constants.SDK_KEY to "key", Constants.ACCOUNT_ID to 900_002),
            timeoutMillis = 1_000
        ) { _, callback -> callback.wingifyInitSuccess(client, "ok") }

        assertTrue(result.wingify === client)
        assertNull(result.failure)
        assertTrue(result.started)
    }

    @Test
    fun failure_isReportedWithoutTheSdkMessage() = runBlocking {
        val result = startSharedWingify(
            mapOf(Constants.SDK_KEY to "key", Constants.ACCOUNT_ID to 900_009),
            timeoutMillis = 1_000
        ) { _, callback -> callback.wingifyInitFailed("account 900009_key: retry") }

        assertNull(result.wingify)
        assertEquals(INIT_FAILED_MESSAGE, result.failure)
    }

    @Test
    fun slowCallback_doesNotBlockTheTestThread() = runBlocking {
        val result = withTimeout(2_000) {
            startSharedWingify(
                mapOf(Constants.SDK_KEY to "key", Constants.ACCOUNT_ID to 900_003),
                timeoutMillis = 50
            ) { _, _ -> }
        }

        assertEquals(INIT_TIMEOUT_MESSAGE, result.failure)
    }

    @Test
    fun alreadyInitializedAccount_isReusedWithoutStarting() = runBlocking {
        val cached = wingifyStub()
        val started = AtomicBoolean(false)

        val result = startSharedWingify(
            mapOf(Constants.SDK_KEY to "key", Constants.ACCOUNT_ID to 900_004),
            timeoutMillis = 1_000,
            findClient = { _, _ -> cached }
        ) { _, _ -> started.set(true) }

        assertTrue("expected the cached instance to be reused", result.wingify === cached)
        assertFalse("should not have started a second init", started.get())
        assertFalse(result.started)
    }

    /**
     * Reflective because every public [Wingify] constructor needs a live SDK; the init contract only
     * reads `settings`, so a hand-built instance is enough.
     */
    private fun wingifyStub(settings: String? = VALID_SETTINGS): Wingify {
        val options = com.wingify.models.user.WingifyInitOptions().apply {
            sdkKey = "key"
            accountId = 900_002
        }
        val constructor = Wingify::class.java.declaredConstructors.first {
            it.parameterCount == 3
        }
        constructor.isAccessible = true
        return constructor.newInstance(
            settings,
            options,
            com.wingify.WingifyBuilder(options)
        ) as Wingify
    }

    private companion object {
        /** Any non-blank payload; the provider only checks that settings were obtained. */
        const val VALID_SETTINGS = """{"features":[],"campaigns":[]}"""
    }
}
