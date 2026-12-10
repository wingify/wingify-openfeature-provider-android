# Wingify FME Android OpenFeature Provider SDK

[![Maven Central](https://img.shields.io/maven-central/v/com.wingify.sdk/wingify-openfeature-provider-android)](https://central.sonatype.com/artifact/com.wingify.sdk/wingify-openfeature-provider-android)
[![CI](https://img.shields.io/github/actions/workflow/status/wingify/wingify-fme-android-openfeature-sdk/android-unit-tests.yml?style=flat&logo=github)](https://github.com/wingify/wingify-fme-android-openfeature-sdk/actions?query=workflow%3ACI)
[![License](https://img.shields.io/badge/License-Apache%202.0-blue.svg)](https://www.apache.org/licenses/LICENSE-2.0)
[![Min SDK](https://img.shields.io/badge/minSdk-21-green)](https://developer.android.com/about/versions/lollipop)

An [OpenFeature](https://openfeature.dev/) provider for [Wingify Feature Management & Experimentation (FME)](https://wingify.com/feature-management/) on Android. It plugs the Wingify FME Android SDK into the OpenFeature API, so flags are read with the standard client and typed `getBooleanValue` / `getStringValue` calls rather than FME-specific ones.

---

## Table of Contents

- [Requirements](#requirements)
- [Installation](#installation)
- [Quick Start](#quick-start)
- [Initialization](#initialization)
  - [Option 1 - Let the provider initialize Wingify](#option-1---let-the-provider-initialize-wingify)
  - [Option 2 - Pass a pre-initialized Wingify instance](#option-2---pass-a-pre-initialized-wingify-instance)
  - [Option 3 - Default constructor](#option-3---default-constructor)
- [Setting the Evaluation Context](#setting-the-evaluation-context)
- [Flag Key Format](#flag-key-format)
- [Evaluating Feature Flags](#evaluating-feature-flags)
  - [Boolean](#boolean)
  - [String](#string)
  - [Integer](#integer)
  - [Double / Float](#double--float)
  - [JSON / Object](#json--object)
  - [Reading Flag Evaluation Details](#reading-flag-evaluation-details)
- [Tracking Events](#tracking-events)
- [FME APIs Outside OpenFeature](#fme-apis-outside-openfeature)
- [API Reference](#api-reference)
  - [WingifyProvider](#wingifyprovider)
  - [EvaluationContext keys](#evaluationcontext-keys)
- [Logging](#logging)
- [Error Handling](#error-handling)
- [Version History](#version-history)
- [Contributing](#contributing)
- [Code of Conduct](#code-of-conduct)
- [License](#license)

---

## Requirements

| Requirement             | Version                                          |
|-------------------------|--------------------------------------------------|
| Android minSdk          | API 21 (Lollipop)                                |
| Kotlin                  | 2.2+                                             |
| Java                    | 11+                                              |
| Wingify FME Android SDK | 1.81.0, pinned by this provider (`com.wingify.sdk:wingify-fme-android-sdk`) |
| OpenFeature Kotlin SDK  | 0.8.0, pinned by this provider (`dev.openfeature:kotlin-sdk`)          |

---

## Installation

Add the dependency to your module-level `build.gradle`:

```groovy
dependencies {
    implementation "com.wingify.sdk:wingify-openfeature-provider-android:1.0.0"
}
```

Make sure `mavenCentral()` is listed in your repositories (it is by default in new Android projects):

```groovy
// settings.gradle
dependencyResolutionManagement {
    repositories {
        google()
        mavenCentral()
    }
}
```

The provider depends on both the Wingify FME Android SDK and the OpenFeature Kotlin SDK through `api`, so their classes are on your compile classpath. You do not need to declare them separately.

---

## Quick Start

```kotlin
import com.wingify.sdk.fme.openfeature.WingifyProvider
import dev.openfeature.kotlin.sdk.ImmutableContext
import dev.openfeature.kotlin.sdk.OpenFeatureAPI
import dev.openfeature.kotlin.sdk.OpenFeatureStatus
import dev.openfeature.kotlin.sdk.Value
import kotlinx.coroutines.launch

// 1. Create the provider with your Wingify credentials. The SDK does not start yet.
val wingifyProvider = WingifyProvider(
    mapOf(
        "sdkKey"    to "YOUR_SDK_KEY",
        "accountId" to 123456,          // your Wingify account ID (Int)
        "context"   to applicationContext
    )
)

lifecycleScope.launch {
    // 2. Register it. The provider starts the Wingify SDK inside initialize().
    OpenFeatureAPI.setProviderAndWait(wingifyProvider)

    // 3. Evaluations are only real once the provider is Ready.
    check(OpenFeatureAPI.getStatus() == OpenFeatureStatus.Ready) { "Wingify init failed" }

    // 4. Set who you are evaluating for. OpenFeature reads this context on every call.
    OpenFeatureAPI.setEvaluationContextAndWait(
        ImmutableContext(
            targetingKey = "user-123",
            attributes = mapOf("plan" to Value.String("premium"))
        )
    )

    // 5. Evaluate. The client takes no context argument.
    val client = OpenFeatureAPI.getClient()
    val isDarkModeOn = client.getBooleanValue("dark_mode_enabled", false)
}
```

`OpenFeatureAPI.setEvaluationContext` returns immediately. Use the suspend `setEvaluationContextAndWait(...)` when the next line evaluates a flag and must see the new user.

---

## Initialization

### Option 1 - Let the provider initialize Wingify

Pass a `Map<String, Any>` with your FME credentials. The Wingify SDK starts inside OpenFeature's `initialize()`, which suspends the coroutine, not the calling thread, for up to **5 seconds** while settings load. A slower start (slow network, or the first launch after install) still succeeds: `initialize()` then reports `Error`, and the provider becomes `Ready` on its own once settings arrive.

```kotlin
val wingifyProvider = WingifyProvider(
    mapOf(
        "sdkKey"    to "YOUR_SDK_KEY",       // String  - your environment SDK key from the Wingify dashboard
        "accountId" to 123456,               // Int     - your Wingify account ID
        "context"   to applicationContext    // Context - required for device-level features
    )
)

lifecycleScope.launch { OpenFeatureAPI.setProviderAndWait(wingifyProvider) }
```

- `setProvider(...)` returns immediately and runs `initialize()` on a background dispatcher. Wait for `OpenFeatureStatus.Ready` through `getStatus()` or `statusFlow` before evaluating flags.
- `setProviderAndWait(...)` suspends until `initialize()` finishes. A failed init does not rethrow: OpenFeature records it in the status, the call returns normally, and you have to check `getStatus()` yourself.

Because the provider only reports `Ready` after the SDK has settings, a flag read after `Ready` is a real evaluation. After a failed init the status is `Error` and every evaluation returns its `defaultValue` with `PROVIDER_NOT_READY`.

> **Note:** the `context` key must be an Android `Application` context. Leaving it out still starts the SDK, logs a warning, and disables device-ID-based bucketing.

The constructor stores the options only. A provider built this way is **not** started until `initialize()` runs, which OpenFeature calls when you register it.

### Option 2 - Pass a pre-initialized Wingify instance

If you already manage the `Wingify` lifecycle (a DI framework, say), hand the instance to the provider:

```kotlin
import com.wingify.Wingify
import com.wingify.interfaces.IWingifyInitCallback
import com.wingify.models.user.WingifyInitOptions

val options = WingifyInitOptions().apply {
    sdkKey = "YOUR_SDK_KEY"
    accountId = 123456
    context = applicationContext
}

Wingify.init(options, object : IWingifyInitCallback {
    override fun wingifyInitSuccess(wingifyClient: Wingify, message: String) {
        val wingifyProvider = WingifyProvider(wingifyClient)
        OpenFeatureAPI.setProvider(wingifyProvider)
    }
    override fun wingifyInitFailed(message: String) { /* handle */ }
})
```

This provider reports `Ready` on the first `initialize()` because the client is already attached, and `shutdown()` leaves that client running since the provider did not create it.

The optional second constructor argument `useDeviceIdWhenTargetingKeyEmpty` (default `true`) controls the device-ID fallback described in [EvaluationContext keys](#evaluationcontext-keys).

### Option 3 - Default constructor

```kotlin
val wingifyProvider = WingifyProvider()
OpenFeatureAPI.setProvider(wingifyProvider)
```

This provider reports `Ready` with no Wingify instance attached, so every evaluation returns its `defaultValue` with `PROVIDER_NOT_READY`. Use it as a stand-in for a provider you will swap in later, or in tests where you want a Ready-but-empty provider.

---

## Setting the Evaluation Context

OpenFeature Kotlin 0.8.0 passes no context argument to evaluation methods. The provider reads the context you set on the global API:

```kotlin
OpenFeatureAPI.setEvaluationContext(
    ImmutableContext(
        targetingKey = "user-123",          // used as the Wingify user id; wins over "id"
        attributes = mapOf(
            "id" to Value.String("user-123"),

            // Optional: override the bucketing seed for deterministic assignment
            "bucketingSeed" to Value.String("some-seed"),

            // Optional: use the device's hardware ID instead of a user ID
            "shouldUseDeviceIdAsUserId" to Value.Boolean(true),

            // Optional: attributes for audience segmentation
            "customVariables" to Value.Structure(
                mapOf(
                    "plan"    to Value.String("premium"),
                    "country" to Value.String("IN")
                )
            ),

            // Optional: variable names to resolve after segmentation
            "postSegmentationVariables" to Value.List(listOf(Value.String("plan"))),

            // Optional: force a variation for QA
            "variationTargetingVariables" to Value.Structure(
                mapOf("wingify_user_id" to Value.String("qa-user-001"))
            )
        )
    )
)
```

| Key | Type | Required | Description |
|-----|------|----------|-------------|
| `targetingKey` | `String` | No (device-ID fallback applies when both `id` and `targetingKey` are empty) | OpenFeature user identifier, used as the Wingify user id. Takes precedence over the `id` attribute. |
| `id` | `Value.String` | No (same fallback as `targetingKey`) | Unique user identifier, used when `targetingKey` is empty |
| `key` | `Value.String` | No | Reserved, not read. A variable is named in the flag key (`featureKey.variableKey`) only. See [Flag Key Format](#flag-key-format). |
| `bucketingSeed` | `Value.String` | No | Custom seed for bucketing, so a user lands in the same variation across experiments |
| `shouldUseDeviceIdAsUserId` | `Value.Boolean` | No | Defaults to `true` when `id` and `targetingKey` are both empty. Set `false` to require a user id (`TARGETING_KEY_MISSING`). |
| `customVariables` | `Value.Structure` | No | User attributes for audience segmentation. When omitted, every non-reserved context attribute is sent as a custom variable. |
| `postSegmentationVariables` | `Value.List` | No | Variable names resolved after segmentation |
| `variationTargetingVariables` | `Value.Structure` | No | Variables that force a specific variation, typically for QA |

An explicit `customVariables` structure replaces the plain-attribute fallback rather than merging with it. With no `customVariables`, every non-reserved attribute is forwarded to FME as a custom variable, so `"plan" to Value.String("premium")` at the top level segments exactly like an entry inside the structure.

---

## Flag Key Format

- **Boolean reads:** the feature key alone
  - `client.getBooleanValue("checkout_redesign", false)`
- **String, integer, double, object reads:** `featureKey.variableKey`
  - `client.getStringValue("checkout_redesign.cta_text", "Buy")`

The provider splits on the **first** dot, so a variable key may contain dots: `checkout.cta.text` reads feature `checkout`, variable `cta.text`.

The flag key is the only way to name a variable. The evaluation context is shared by the whole app, so a variable name placed there would also apply to every other flag's reads — turning an on/off read into a variable read, and an all-variables read into a single-variable read. The `key` context attribute is therefore reserved and ignored; a stale one left in an app's context changes nothing.

---

## Evaluating Feature Flags

Read the client from `OpenFeatureAPI` and call the typed methods. Every method takes a **flag key** and a **default value**, and reads the context you set on the API. The default value is what you get back when the flag is off, the variable is missing, the variable has the wrong type, or an error occurs. The one exception is a boolean read with no variable key, which reports whether the flag is on.

### Boolean

```kotlin
val showNewUI = client.getBooleanValue("checkout_redesign", false)
```

With no dotted variable in the flag key, the provider returns whether the flag itself is on, ignoring the default value. When the flag is off it returns `false`, even if you passed `true` as the default.

### String

```kotlin
val welcomeMessage = client.getStringValue("onboarding_copy.welcome", "Welcome!")
```

### Integer

```kotlin
val maxRetries = client.getIntegerValue("api_retry_config.max_retries", 3)
```

### Double / Float

```kotlin
val discountRate = client.getDoubleValue("pricing_experiment.discount_rate", 0.0)
```

The variable's declared type must match the read. A variable declared as integer and read with `getDoubleValue` returns `TYPE_MISMATCH`, not the numeric value.

### JSON / Object

JSON variables arrive as `Value.Structure`:

```kotlin
val themeConfig: Value = client.getObjectValue("ui_theme.colors", Value.Null)

val primaryColor = themeConfig
    .asStructure()
    ?.get("primaryColor")
    ?.asString()
```

With no variable key and the flag on, `getObjectValue` returns every variable as a `Value.List`. With the flag off, it returns the default value with reason `DISABLED`.

### Reading Flag Evaluation Details

The `*Details` variants return the reason and any error alongside the value:

```kotlin
val details = client.getBooleanDetails("checkout_redesign", false)

Log.d("Wingify", "${details.value} reason=${details.reason} error=${details.errorCode}")
```

---

## Tracking Events

`client.track(...)` maps to FME `trackEvent()`. Properties come from `TrackingEventDetails`; the optional numeric `value` is sent as `"value"`.

```kotlin
import dev.openfeature.kotlin.sdk.ImmutableStructure
import dev.openfeature.kotlin.sdk.TrackingEventDetails
import dev.openfeature.kotlin.sdk.Value

client.track(
    trackingEventName = "purchase_completed",
    details = TrackingEventDetails(
        value = 99,
        structure = ImmutableStructure(
            mapOf("cartvalue" to Value.Integer(10))
        )
    )
)
```

The event uses the current global evaluation context. A structure property named `value` wins over the numeric `value`.

`track` returns nothing, so a dropped event is only visible in the log: no client attached, a missing user id, or an event the SDK rejected each log a `FAIL` line.

---

## FME APIs Outside OpenFeature

`getProvider()` returns the underlying `Wingify` instance for FME calls OpenFeature does not define:

```kotlin
val wingify = wingifyProvider.getProvider() ?: return

wingify.setAttribute(
    mapOf("plan" to "premium"),
    WingifyUserContext().apply { id = "user-123" }
)

wingify.setAlias(WingifyUserContext().apply { id = "user-123" }, "anonymous-42")
```

Aliasing needs `isAliasingEnabled` and a `gatewayService` in the init options.

---

## API Reference

### WingifyProvider

```kotlin
class WingifyProvider : FeatureProvider
```

#### Constructors

| Constructor | Parameters | Description |
|-------------|------------|-------------|
| `WingifyProvider()` | - | No Wingify instance. Reports `Ready`, and every evaluation returns `defaultValue` with `PROVIDER_NOT_READY`. |
| `WingifyProvider(client: Wingify?)` | `client` - a pre-built `Wingify` instance | Wraps an existing instance. Optional second argument `useDeviceIdWhenTargetingKeyEmpty` (default `true`) controls the device-ID fallback. |
| `WingifyProvider(options: Map<String, Any>)` | `options` - see the table below | Stores the options only. `initialize()` starts the SDK and waits up to **5 seconds**, or `initTimeoutMs`, for settings. |

**`options` keys:**

| Key | Type | Required | Description |
|-----|------|----------|-------------|
| `sdkKey` | `String` | Yes | Environment SDK key from the Wingify dashboard |
| `accountId` | `Int` / `Number` | Yes | Your Wingify account ID. Whole `Double` values such as `123456.0` and numeric strings are accepted; any other value throws `IllegalArgumentException` |
| `context` | `android.content.Context` | Strongly recommended | Application context for device-level features |
| `pollInterval` | `Int` | No | Settings poll interval in milliseconds |
| `storage` | `com.wingify.packages.storage.Connector` | No | Custom storage connector |
| `logger` | `Map<String, Any>` | No | FME logger config |
| `integrations` | `com.wingify.interfaces.integration.IntegrationCallback` | No | FME integration callback |
| `cachedSettingsExpiryTime` | `Int` | No | Cached settings TTL in milliseconds |
| `cachedDecisionExpiryTime` | `Int` | No | Cached GetFlag decision TTL in milliseconds |
| `batchMinSize` | `Int` | No | Minimum batch size before upload |
| `batchUploadTimeInterval` | `Long` | No | Batch upload interval in milliseconds |
| `isAliasingEnabled` | `Boolean` | No | Enable user aliasing (`setAlias`) |
| `gatewayService` | `Map<String, Any>` | No | Gateway service config, required for aliasing |
| `shouldTriggerIntegrationCallbackAlways` | `Boolean` | No | Fire the integration callback on every `getFlag` path |
| `isUsageStatsDisabled` | `Boolean` | No | Disable usage stats collection |
| `sdkName` | `String` | No | Name reported for the integrating SDK |
| `sdkVersion` | `String` | No | Version reported for the integrating SDK |
| `useDeviceIdWhenTargetingKeyEmpty` | `Boolean` | No | Allow the device-ID fallback when no user id is available. Default `true`. |
| `initTimeoutMs` | `Long` | No | How long `initialize()` waits for settings before it reports `Error`. Default `5000`; a fractional or non-positive value falls back to the default with a warning. A slower SDK start is still adopted when settings arrive, and the provider then emits `ProviderReady`. |

Optional numeric options (`pollInterval`, `cachedSettingsExpiryTime`, `cachedDecisionExpiryTime`, `batchMinSize`, `batchUploadTimeInterval`) accept whole numbers such as `5000.0`. A fractional or out-of-range number is ignored with a warning, leaving the FME default in place.

#### Methods

| Method | Returns | Description |
|--------|---------|-------------|
| `getProvider()` | `Wingify?` | The underlying `Wingify` instance, or `null` when none is attached |
| `getBooleanEvaluation(key, defaultValue, context)` | `ProviderEvaluation<Boolean>` | Boolean variable, or the flag's enabled state when no variable key is given |
| `getStringEvaluation(key, defaultValue, context)` | `ProviderEvaluation<String>` | String variable |
| `getIntegerEvaluation(key, defaultValue, context)` | `ProviderEvaluation<Int>` | Integer variable |
| `getDoubleEvaluation(key, defaultValue, context)` | `ProviderEvaluation<Double>` | Double variable |
| `getObjectEvaluation(key, defaultValue, context)` | `ProviderEvaluation<Value>` | JSON variable, or every variable as a `Value.List` when no variable key is given |
| `initialize(initialContext)` | `Unit` | Called by OpenFeature on registration. Starts the SDK when the provider was built with options and emits `ProviderReady`, or throws `ProviderFatalError` |
| `shutdown()` | `Unit` | Called by OpenFeature on unregistration. Clears the Wingify instance only if this provider started it |
| `onContextSet(oldContext, newContext)` | `Unit` | Called on a global context change. A no-op: context travels with each evaluation |
| `track(trackingEventName, context, details)` | `Unit` | Maps to FME `trackEvent` |
| `observe()` | `Flow<OpenFeatureProviderEvents>` | Emits `ProviderReady` from `initialize()`. A failed init emits nothing and throws instead |

#### Properties

| Property | Type | Description |
|----------|------|-------------|
| `metadata.name` | `String` | Always `"wingify-openfeature-provider-android"` |
| `hooks` | `MutableList<Hook<*>>` | Add hooks here to intercept the evaluation lifecycle |

### EvaluationContext keys

These keys have dedicated handling in the provider. Everything else becomes a custom variable.

| Constant | String value | Usage |
|----------|--------------|-------|
| `Constants.ID` | `"id"` | User id, used when `targetingKey` is blank |
| `Constants.KEY` | `"key"` | Reserved and ignored. Variables are named in the flag key; see [Flag Key Format](#flag-key-format). |
| `Constants.BUCKETING_SEED` | `"bucketingSeed"` | Custom bucketing seed |
| `Constants.SHOULD_USE_DEVICE_ID` | `"shouldUseDeviceIdAsUserId"` | Use the device hardware ID as the user id |
| `Constants.CUSTOM_VARIABLE` | `"customVariables"` | Audience segmentation attributes |
| `Constants.POST_SEGMENTATION_VARIABLES` | `"postSegmentationVariables"` | Variable names resolved after segmentation |
| `Constants.VARIATION_TARGETING_VARIABLES` | `"variationTargetingVariables"` | Variables that force a variation |

---

## Logging

Every provider call logs one line under the `WingifyProvider` tag, prefixed `OK`, `FALLBACK`, or `FAIL`. A void method such as `track` or `shutdown` reports its outcome this way, and an evaluation that silently returned its default is visible rather than passing as a resolved value.

```
OK       evaluate checkout_redesign → true (TARGETING_MATCH)
FALLBACK evaluate onboarding_copy.welcome (variable 'welcome') → Welcome! (DEFAULT)
FAIL     evaluate api_retry_config.max_retries (variable 'max_retries') → 3 (ERROR/TYPE_MISMATCH: Variable 'max_retries' type mismatch.)
```

`FALLBACK` means the value came from your `defaultValue`, usually because the flag or variable was not found.

---

## Error Handling

`client.get*Details()` never throws: a failed read comes back as a `FlagEvaluationDetails` carrying the `defaultValue`, a `reason` of `ERROR`, and an `errorCode`/`errorMessage`.

Internally the provider signals that failure by throwing an `OpenFeatureError`, because that is the only signal OpenFeature Kotlin turns into the hook `error` stage — a provider that merely returned an `errorCode` was reported to hooks as a success, so `error` never ran. Calling a `get*Evaluation` method on `WingifyProvider` directly therefore throws; go through the client, as the [Quick Start](#quick-start) does.

A flag that resolved but carried no value (`DISABLED`, `DEFAULT`) is not a failure and still runs the `after` stage.

### Initialization and identity

| Scenario | Behaviour |
|----------|-----------|
| Provider built with no credentials and no client | Evaluations return `defaultValue` with `PROVIDER_NOT_READY` |
| Init timed out (5 s by default) | `initialize()` throws `ProviderFatalError`, OpenFeature records `Error` and does not rethrow. Evaluations return `defaultValue` with `PROVIDER_NOT_READY` until the SDK lands. The launch stays in flight: when settings finally arrive, the provider adopts that client by itself and emits `ProviderReady`, so flags start resolving in the same session. `shutdown()` releases the account. |
| Init failed | `initialize()` throws `ProviderFatalError` with a fixed message. The SDK key never appears in the error. |
| SDK key or account ID rejected (HTTP 400) | The SDK still calls back success but has no settings, so init is reported as failed and the status stays `Error`. Otherwise every flag would evaluate as `DISABLED`, indistinguishable from a flag that is off. |
| No `targetingKey` or `id`, fallback disabled | `defaultValue` with `TARGETING_KEY_MISSING` |
| No `targetingKey` or `id`, fallback on, but no `context` in the init options | `defaultValue` with `TARGETING_KEY_MISSING`, since no device id can be derived |
| Blank feature key | `defaultValue` with `FLAG_NOT_FOUND` |
| Provider shut down | `defaultValue` with `PROVIDER_NOT_READY` |

### Evaluation

| Scenario | Value | Reason | errorCode |
|----------|-------|--------|-----------|
| Flag off, boolean read without a variable key | `false` | `DISABLED` | - |
| Flag on, boolean read without a variable key | `true` | `TARGETING_MATCH` | - |
| Flag off, read with a variable key | `defaultValue` | `DISABLED` | - |
| Variable not found on an enabled flag | `defaultValue` | `DEFAULT` | - |
| Variable has a different declared type | `defaultValue` | `ERROR` | `TYPE_MISMATCH` |
| String, integer, or double read without a variable key | `defaultValue` | `ERROR` | `PARSE_ERROR` |
| Object read without a variable key, flag on | every variable as `Value.List` | `TARGETING_MATCH` | - |
| Object read without a variable key, flag off | `defaultValue` | `DISABLED` | - |
| Unknown flag | `false` for a boolean read; `defaultValue` for a read with a variable key | `DISABLED` | - |

An unknown flag is not reported as an error: FME answers it as a disabled flag.

---

## Version History

The version history tracks changes, improvements and bug fixes in each version. For a full history, see the [CHANGELOG.md](CHANGELOG.md).

## Contributing

We welcome contributions to improve this SDK! Please read our [contributing guidelines](CONTRIBUTING.md) before submitting a PR.

## Code of Conduct

[Code of Conduct](CODE_OF_CONDUCT.md)

## License

[Apache License, Version 2.0](LICENSE)

Copyright (c) 2024-2026 Wingify Software Pvt. Ltd.
