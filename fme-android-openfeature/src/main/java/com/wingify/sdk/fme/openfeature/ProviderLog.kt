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
import dev.openfeature.kotlin.sdk.ProviderEvaluation
import dev.openfeature.kotlin.sdk.Reason

private const val TAG = "WingifyProvider"

/**
 * One line per provider call, so a caller can tell a resolved value from a silent default.
 *
 * The FME SDK logs its own errors, but a rejected evaluation still returns `defaultValue` with
 * no exception, and an unknown flag is indistinguishable from a disabled one at the call site.
 */
internal object ProviderLog {

    /**
     * Classifies an evaluation and logs it at the matching level.
     *
     * [Reason.DEFAULT] is reported as [Level.FALLBACK], not [Level.OK]: the value came from the
     * caller's `defaultValue`, which usually means the flag or variable was not found.
     *
     * @param key how the caller addressed the evaluation, not the raw flag key; see [evaluationLabel].
     */
    fun evaluation(key: String, result: ProviderEvaluation<*>) {
        val reason = result.reason
        val detail = "$key → ${result.value} ($reason" +
            (result.errorCode?.let { "/$it" } ?: "") +
            (result.errorMessage?.let { ": $it" } ?: "") + ")"

        when (classify(result)) {
            Level.ERROR -> Log.w(TAG, "FAIL     evaluate $detail")
            Level.FALLBACK -> Log.w(TAG, "FALLBACK evaluate $detail")
            Level.OK -> Log.i(TAG, "OK       evaluate $detail")
        }
    }

    /**
     * Maps an evaluation to the level it is logged at.
     *
     * [Reason.DISABLED] stays [Level.OK]: a flag that is genuinely off still resolved, so it is not
     * an error. A null reason means the SDK built the evaluation without one, which is as unusable
     * as [Reason.ERROR].
     */
    fun classify(result: ProviderEvaluation<*>): Level = when (result.reason) {
        Reason.ERROR.name, Reason.UNKNOWN.name, null -> Level.ERROR
        Reason.DEFAULT.name -> Level.FALLBACK
        else -> Level.OK
    }

    /** Logs a provider call that did what it was asked, such as init or shutdown. */
    fun succeeded(call: String, detail: String) = Log.i(TAG, "OK       $call: $detail")

    /** Logs a provider call that could not do what it was asked, and why. */
    fun failed(call: String, detail: String) = Log.w(TAG, "FAIL     $call: $detail")

    enum class Level { OK, FALLBACK, ERROR }
}

/** Returns this evaluation unchanged, after logging it under [key]. */
internal fun <T> ProviderEvaluation<T>.logged(key: String): ProviderEvaluation<T> =
    also { ProviderLog.evaluation(key, it) }

/**
 * Builds the label an evaluation is logged under: `flag (variable 'name')` when the flag key names a
 * variable, the plain key otherwise.
 *
 * @param key the OpenFeature key; its dotted part is the only source of a variable name.
 */
internal fun evaluationLabel(key: String): String {
    val variable = parseKey(key).second ?: return key
    return "$key (variable '$variable')"
}
