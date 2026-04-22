package com.vwo.sdk.fme.openfeature

import android.content.Context
import android.util.Log
import com.vwo.VWO
import com.vwo.interfaces.IVwoInitCallback
import com.vwo.interfaces.IVwoListener
import com.vwo.models.user.GetFlag
import com.vwo.models.user.VWOInitOptions
import com.vwo.models.user.VWOUserContext
import dev.openfeature.kotlin.sdk.EvaluationContext
import dev.openfeature.kotlin.sdk.FeatureProvider
import dev.openfeature.kotlin.sdk.Hook
import dev.openfeature.kotlin.sdk.ProviderEvaluation
import dev.openfeature.kotlin.sdk.ProviderMetadata
import dev.openfeature.kotlin.sdk.Value
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlin.coroutines.suspendCoroutine

class VWOProvider : FeatureProvider {

    private var vwo: VWO? = null

    constructor()

    constructor(vwo: VWO?) : this() {
        this.vwo = vwo
    }

    constructor(vwoOptions: Map<String, Any>) : this() {

        val sdkKey = vwoOptions[Constants.SDK_KEY]?.toString()
            ?: throw IllegalArgumentException("'${Constants.SDK_KEY}' is required to initialize VWO.")
        val accountId = vwoOptions[Constants.ACCOUNT_ID]?.toString()?.toIntOrNull()
            ?: throw IllegalArgumentException("'${Constants.ACCOUNT_ID}' is required to initialize VWO.")

        val vwoInitOptions = VWOInitOptions().apply {
            this.sdkKey = sdkKey
            this.accountId = accountId
            (vwoOptions[Constants.CONTEXT] as? Context)?.let { this.context = it }
                ?: Log.w(
                    VWOProvider::class.java.simpleName,
                    "WARNING: Application context is necessary for SDK to work."
                )
        }

        val latch = CountDownLatch(1)
        val vwoResult = AtomicReference<VWO>()
        val exceptionResult = AtomicReference<Throwable>()

        VWO.init(vwoInitOptions, object : IVwoInitCallback {
            override fun vwoInitSuccess(vwo: VWO, message: String) {
                vwoResult.set(vwo)
                latch.countDown()
            }

            override fun vwoInitFailed(message: String) {
                exceptionResult.set(IllegalStateException("VWO initialization failed: $message"))
                latch.countDown()
            }
        })

        // we need to make sure that
        val complete = latch.await(5, TimeUnit.SECONDS)
        if (!complete) {
            Log.e(
                VWOProvider::class.java.simpleName,
                "Could not initialize VWO SDK, UNKNOWN error occurred."
            )
        }

        with(exceptionResult.get()) {
            if (this != null) {
                Log.e(
                    VWOProvider::class.java.simpleName,
                    "Could not initialize VWO SDK: ${this.message}"
                )
            }
        }

        vwo = vwoResult.get()
    }

    fun getProvider(): VWO? {
        return vwo
    }

    class GetFlagException(message: String) : Exception(message)
    class SDKNotInitialized(message: String = "SDK has not been initialized") : Exception(message)

    override suspend fun initialize(initialContext: EvaluationContext?) {}

    override fun shutdown() {}

    override suspend fun onContextSet(
        oldContext: EvaluationContext?,
        newContext: EvaluationContext
    ) {
    }

    private suspend fun getFlag(featureKey: String, context: EvaluationContext?) =
        suspendCoroutine { cont ->

            val callback = object : IVwoListener {
                override fun onSuccess(p0: Any?) {
                    cont.resume(p0 as? GetFlag)
                }

                override fun onFailure(p0: String) {
                    cont.resumeWithException(GetFlagException(p0))
                }
            }

            val vwoContext = buildVWOUserContext(context)
            vwo?.getFlag(featureKey = featureKey, context = vwoContext, listener = callback)
        }

    override fun getBooleanEvaluation(
        key: String,
        defaultValue: Boolean,
        context: EvaluationContext?
    ): ProviderEvaluation<Boolean> = try {
        runBlocking(Dispatchers.IO) {

            if (vwo == null) throw SDKNotInitialized()

            val flag = getFlag(featureKey = key, context = context)
                ?: throw IllegalStateException("Flag is null.")

            val flagEnabled = flag.isEnabled()
            val variableName = context?.getValue(Constants.KEY)?.asString()
                ?: return@runBlocking buildEvaluation(flagEnabled, "Variable name not provided.")

            val variable = flag.getVariables().find {
                it[Constants.TYPE] == Constants.BOOLEAN && it[Constants.KEY] == variableName
            }

            when {
                (variable == null) -> buildEvaluation(false)
                else -> buildEvaluation(variable[Constants.VALUE] as Boolean)
            }
        }
    } catch (e: Exception) {
        buildEvaluation(defaultValue, errorMessage = e.message)
    }


    override fun getStringEvaluation(
        key: String,
        defaultValue: String,
        context: EvaluationContext?
    ): ProviderEvaluation<String> = try {
        runBlocking {
            if (vwo == null) throw SDKNotInitialized()

            val flag = getFlag(featureKey = key, context = context)
                ?: throw IllegalStateException("Flag is null.")

            val variableName = context?.getValue(Constants.KEY)?.asString()
            val variable = flag.getVariables().find {
                it[Constants.TYPE] == "string" && it[Constants.KEY] == variableName
            }

            when {
                (variable != null) -> buildEvaluation(variable[Constants.VALUE] as String)
                else -> throw IllegalStateException("Variable '$variableName' not found.")
            }
        }
    } catch (e: Exception) {
        buildEvaluation(defaultValue, errorMessage = e.message)
    }

    override fun getIntegerEvaluation(
        key: String,
        defaultValue: Int,
        context: EvaluationContext?
    ): ProviderEvaluation<Int> = try {
        runBlocking {
            if (vwo == null) throw SDKNotInitialized()

            val flag = getFlag(featureKey = key, context = context)
                ?: throw IllegalStateException("Flag is null.")

            val variableName = context?.getValue(Constants.KEY)?.asString()
            val variable = flag.getVariables().find {
                it[Constants.TYPE] == Constants.INTEGER && it[Constants.KEY] == variableName
            }

            when {
                (variable != null) -> buildEvaluation((variable[Constants.VALUE] as Long).toInt())
                else -> throw IllegalStateException("Variable '$variableName' not found.")
            }
        }
    } catch (e: Exception) {
        buildEvaluation(defaultValue, e.message)
    }

    override fun getDoubleEvaluation(
        key: String,
        defaultValue: Double,
        context: EvaluationContext?
    ): ProviderEvaluation<Double> = try {
        runBlocking {
            if (vwo == null) throw SDKNotInitialized()

            val flag = getFlag(featureKey = key, context = context)
                ?: throw IllegalStateException("Flag is null.")

            val variableName = context?.getValue(Constants.KEY)?.asString()
            val variable = flag.getVariables().find {
                it[Constants.TYPE] == Constants.DOUBLE && it[Constants.KEY] == variableName
            }

            when {
                (variable != null) -> buildEvaluation(variable[Constants.VALUE] as Double)
                else -> throw IllegalStateException("Variable '$variableName' not found.")
            }
        }
    } catch (e: Exception) {
        buildEvaluation(defaultValue, e.message)
    }

    override fun getObjectEvaluation(
        key: String,
        defaultValue: Value,
        context: EvaluationContext?
    ): ProviderEvaluation<Value> = try {
        runBlocking {
            if (vwo == null) throw SDKNotInitialized()

            val flag = getFlag(featureKey = key, context = context)
                ?: throw IllegalStateException("Flag is null.")

            val variableName = context?.getValue(Constants.KEY)?.asString()

            val variable = flag.getVariables().find {
                it[Constants.TYPE] == Constants.JSON && it[Constants.KEY] == variableName
            }

            when {
                (variable != null) -> buildEvaluation(buildValue(variable[Constants.VALUE]))
                else -> throw IllegalStateException("Variable '$variableName' not found.")
            }
        }
    } catch (e: Exception) {
        buildEvaluation(Value.Null, e.message)
    }

    private fun buildValue(value: Any?): Value {
        if (value == null) return Value.Null
        val structure = Value.Structure(
            (value as Map<*, *>).entries.associate { entry ->
                entry.key.toString() to entry.value.toValue()
            }
        )
        return structure
    }

    private fun <T> buildEvaluation(value: T, errorMessage: String? = null): ProviderEvaluation<T> {
        return ProviderEvaluation(value, errorMessage = errorMessage)
    }

    private fun buildVWOUserContext(context: EvaluationContext?): VWOUserContext {

        val vwoUserContext = VWOUserContext()

        if (context == null) return vwoUserContext

        vwoUserContext.id = context.getValue(Constants.ID)?.asString()
        vwoUserContext.bucketingSeed = context.getValue(Constants.BUCKETING_SEED)?.asString()

        vwoUserContext.shouldUseDeviceIdAsUserId =
            context.getValue(Constants.SHOULD_USE_DEVICE_ID)?.asBoolean() ?: false

        vwoUserContext.postSegmentationVariables = context.getValue(Constants.CUSTOM_VARIABLE)
            ?.asList()
            ?.map { (it.asString() ?: Constants.EMPTY) }
            ?.filter { it.isNotBlank() }

        vwoUserContext.customVariables =
            context.getValue(Constants.CUSTOM_VARIABLE)?.asStructure()?.toMutableMap()
                ?: mutableMapOf()
        vwoUserContext.variationTargetingVariables =
            context.getValue(Constants.VARIATION_TARGETING_VARIABLES)
                ?.asStructure()?.toMutableMap() ?: mutableMapOf()

        return vwoUserContext
    }

    override val hooks: MutableList<Hook<*>> = mutableListOf()

    override val metadata: ProviderMetadata = object : ProviderMetadata {
        override val name: String = "vwo-openfeature-provider-android"
    }

}

fun Any?.toValue(): Value {
    return when (this) {
        null -> Value.Null
        is Value -> this
        is String -> Value.String(this)
        is Boolean -> Value.Boolean(this)
        is Int -> Value.Integer(this)
        is Double -> Value.Double(this)

        // Handle the Map/TreeMap case
        is Map<*, *> -> Value.Structure(
            this.entries.associate { it.key.toString() to it.value.toValue() }
        )

        is Iterable<*> -> Value.List(
            this.map { it.toValue() }
        )

        else -> Value.String(this.toString())
    }
}