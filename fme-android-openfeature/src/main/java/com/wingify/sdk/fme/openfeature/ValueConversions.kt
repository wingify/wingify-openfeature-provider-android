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

import dev.openfeature.kotlin.sdk.Value
import kotlin.time.ExperimentalTime

/**
 * Converts an arbitrary value from the SDK into an OpenFeature [Value].
 *
 * [Long] has no OpenFeature counterpart, so it maps to [Value.Integer] while it fits an Int and to
 * [Value.Double] beyond that — exact up to 2^53, lossy above it. Anything unrecognized degrades to
 * its string form rather than being dropped.
 *
 * @return [Value.Null] for a null receiver; never null.
 */
internal fun Any?.toValue(): Value = when (this) {
    null -> Value.Null
    is Value -> this
    is String -> Value.String(this)
    is Boolean -> Value.Boolean(this)
    is Int -> Value.Integer(this)
    is Long -> if (this in Int.MIN_VALUE.toLong()..Int.MAX_VALUE.toLong()) {
        Value.Integer(this.toInt())
    } else {
        Value.Double(this.toDouble())
    }
    is Float -> Value.Double(this.toDouble())
    is Double -> Value.Double(this)
    is Number -> Value.Double(this.toDouble())
    is Map<*, *> -> Value.Structure(
        this.entries.associate { it.key.toString() to it.value.toValue() }
    )
    is Iterable<*> -> Value.List(this.map { it.toValue() })
    else -> Value.String(this.toString())
}

/**
 * Converts an OpenFeature [Value] back into a plain Kotlin value.
 *
 * @return null for [Value.Null] and for nested nulls, so callers see absence rather than a sentinel.
 * [Value.Instant] becomes its ISO-8601 string, the only form FME accepts.
 */
internal fun Value.toAny(): Any? = when (this) {
    is Value.String -> string
    is Value.Boolean -> boolean
    is Value.Integer -> integer
    is Value.Double -> double
    is Value.Structure -> {
        val result = mutableMapOf<String, Any>()
        structure.forEach { (key, value) ->
            value.toAny()?.let { result[key] = it }
        }
        result
    }
    is Value.List -> list.mapNotNull { it.toAny() }
    is Value.Instant -> {
        @OptIn(ExperimentalTime::class)
        instant.toString()
    }
    Value.Null -> null
}
