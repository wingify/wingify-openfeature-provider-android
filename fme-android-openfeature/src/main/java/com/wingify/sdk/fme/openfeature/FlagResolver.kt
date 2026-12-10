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
import com.wingify.models.user.GetFlag
import com.wingify.models.user.WingifyUserContext
import dev.openfeature.kotlin.sdk.EvaluationContext
import dev.openfeature.kotlin.sdk.ProviderEvaluation
import dev.openfeature.kotlin.sdk.Reason
import dev.openfeature.kotlin.sdk.exceptions.ErrorCode
import dev.openfeature.kotlin.sdk.exceptions.OpenFeatureError

/**
 * Resolves one evaluation against the SDK, mapping every reason a value cannot be produced to a
 * typed [ErrorCode] instead of the default that the SDK itself returns.
 *
 * Kept out of [WingifyProvider] so that class holds only the OpenFeature lifecycle contract.
 */
/**
 * Resolves one evaluation against the SDK, mapping every reason a value cannot be produced to a
 * typed [ErrorCode] instead of the default that the SDK itself returns.
 *
 * Kept out of [WingifyProvider] so that class holds only the OpenFeature lifecycle contract.
 *
 * @param client supplies the current SDK instance, or null while the provider is not ready. Read on
 * every call, never captured, so a provider still initializing sees the latest value.
 * @param initFailure supplies the init error message, or null when the init has not failed.
 * @param useDeviceIdWhenTargetingKeyEmpty supplies the provider option that allows the device-id
 * fallback. Read per call for the same reason as [client].
 * @param readFlag how one flag is read from the SDK. Production passes `Wingify.getFlag`; a test
 * substitutes a flag it built itself, which is the only way to assert on a flag with variables
 * without a live settings fetch.
 */
internal class FlagResolver(
    private val client: () -> Wingify?,
    private val initFailure: () -> String?,
    private val useDeviceIdWhenTargetingKeyEmpty: () -> Boolean,
    private val readFlag: (Wingify, String, WingifyUserContext) -> GetFlag =
        { wingify, featureKey, userContext -> wingify.getFlag(featureKey, userContext) }
) {

    /**
     * Evaluates [key], logs the outcome, and throws when it failed.
     *
     * A failure is thrown, not returned: OpenFeature runs `error` hooks only when the provider
     * throws, so a returned [ErrorCode] reaches the hooks as a success and its `error` stage never
     * runs. The client turns the thrown error back into the caller's [defaultValue] plus that same
     * [ErrorCode], so nothing else about the result changes.
     *
     * [Reason.DISABLED] and [Reason.DEFAULT] still return normally: the flag resolved, it just had
     * no value to hand back.
     *
     * @param key `featureKey` or `featureKey.variableKey`; see [parseKey].
     * @param context may be null, in which case the device-id fallback is the only identity.
     * @param resolve applies the type-specific extraction once the flag is available.
     */
    fun <T> evaluate(
        key: String,
        defaultValue: T,
        context: EvaluationContext?,
        resolve: (GetFlag, String?) -> ProviderEvaluation<T>
    ): ProviderEvaluation<T> {
        val result = evaluateRaw(key, defaultValue, context, resolve).logged(evaluationLabel(key))
        result.errorCode?.let { throw it.asError(result.errorMessage) }
        return result
    }

    /**
     * The unlogged evaluation. Checks run cheapest and most actionable first: provider state, then
     * the key, then the identity, so the returned [ErrorCode] names what the caller must fix.
     *
     * The null-Context check is needed because `getFlag` catches an unusable context itself and
     * returns a disabled flag; without it the caller would see a flag that is merely off.
     *
     * The catch is broad on purpose: this is the provider's public entry point, whose contract is to
     * answer every evaluation. Nothing here suspends, so there is no cancellation to swallow.
     *
     * shortcut: a Context whose device id comes back empty still degrades to a disabled flag,
     * because the SDK's device-id lookup is internal; upgrade if that path becomes observable.
     */
    private fun <T> evaluateRaw(
        key: String,
        defaultValue: T,
        context: EvaluationContext?,
        resolve: (GetFlag, String?) -> ProviderEvaluation<T>
    ): ProviderEvaluation<T> {
        initFailure()?.let { return notReady(defaultValue, it) }
        val wingify = client() ?: return notReady(
            defaultValue,
            "The value was resolved before the provider was ready"
        )

        val (featureKey, variableKey) = parseKey(key)
        if (featureKey.isBlank()) {
            return evaluation(defaultValue, Reason.ERROR, ErrorCode.FLAG_NOT_FOUND, "Feature key is blank")
        }

        val userContext =
            context.toWingifyUserContext(useDeviceIdWhenTargetingKeyEmpty())
        if (!userContext.hasTargetingIdentity()) {
            return evaluation(
                defaultValue,
                Reason.ERROR,
                ErrorCode.TARGETING_KEY_MISSING,
                "Targeting key missing in evaluation context"
            )
        }
        if (userContext.id.isNullOrBlank() && wingify.options.context == null) {
            return evaluation(
                defaultValue,
                Reason.ERROR,
                ErrorCode.TARGETING_KEY_MISSING,
                "Targeting key missing and no Android Context to derive a device id"
            )
        }

        return try {
            // Only the dotted flag key names a variable. A context attribute cannot: the context is
            // app-wide, so one read's variable name would be applied to every other flag's read —
            // turning on/off reads into variable reads and all-variables reads into single ones.
            val variable = variableKey?.takeIf { it.isNotEmpty() }
            resolve(readFlag(wingify, featureKey, userContext), variable)
        } catch (e: Exception) {
            evaluation(defaultValue, Reason.ERROR, ErrorCode.GENERAL, e.message)
        }
    }

    /** Reports an evaluation that was attempted before the provider was ready. */
    private fun <T> notReady(defaultValue: T, message: String) =
        evaluation(defaultValue, Reason.ERROR, ErrorCode.PROVIDER_NOT_READY, message)
}

/**
 * Builds the exception that carries [errorCode] out of an evaluation.
 *
 * Codes this provider never produces share [OpenFeatureError.GeneralError] rather than each getting
 * an unreachable branch.
 */
private fun ErrorCode.asError(message: String?): OpenFeatureError = when (this) {
    ErrorCode.PROVIDER_NOT_READY -> OpenFeatureError.ProviderNotReadyError(message.orEmpty())
    ErrorCode.FLAG_NOT_FOUND -> OpenFeatureError.FlagNotFoundError(flagKey = null, message.orEmpty())
    ErrorCode.PARSE_ERROR -> OpenFeatureError.ParseError(message.orEmpty())
    ErrorCode.TYPE_MISMATCH -> OpenFeatureError.TypeMismatchError(message.orEmpty())
    ErrorCode.TARGETING_KEY_MISSING -> OpenFeatureError.TargetingKeyMissingError(message.orEmpty())
    else -> OpenFeatureError.GeneralError(message.orEmpty())
}
