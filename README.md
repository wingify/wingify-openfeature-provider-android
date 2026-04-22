# VWO FME Android OpenFeature Provider SDK

[![Maven Central](https://img.shields.io/maven-central/v/com.vwo.sdk/vwo-fme-android-openfeature-sdk)](https://central.sonatype.com/artifact/com.vwo.sdk/vwo-fme-android-openfeature-sdk)
[![License](https://img.shields.io/badge/License-Apache%202.0-blue.svg)](https://www.apache.org/licenses/LICENSE-2.0)
[![Min SDK](https://img.shields.io/badge/minSdk-21-green)](https://developer.android.com/about/versions/lollipop)

An [OpenFeature](https://openfeature.dev/) provider for [VWO Feature Management & Experimentation (FME)](https://vwo.com/feature-management/) on Android. This library bridges the OpenFeature standard with the VWO Android SDK so you can evaluate feature flags using a vendor-neutral API.

---

## Table of Contents

- [Requirements](#requirements)
- [Installation](#installation)
- [Quick Start](#quick-start)
- [Initialization](#initialization)
  - [Option 1 - Let the provider initialize VWO](#option-1--let-the-provider-initialize-vwo)
  - [Option 2 - Pass a pre-initialized VWO instance](#option-2--pass-a-pre-initialized-vwo-instance)
  - [Option 3 - Default constructor (no-op)](#option-3--default-constructor-no-op)
- [Building the Evaluation Context](#building-the-evaluation-context)
- [Evaluating Feature Flags](#evaluating-feature-flags)
  - [Boolean](#boolean)
  - [String](#string)
  - [Integer](#integer)
  - [Double / Float](#double--float)
  - [JSON / Object](#json--object)
- [API Reference](#api-reference)
  - [VWOProvider](#vwoprovider)
  - [EvaluationContext keys](#evaluationcontext-keys)
- [Error Handling](#error-handling)
- [License](#license)

---

## Requirements

| Requirement          | Version      |
|----------------------|-------------|
| Android minSdk       | API 21 (Lollipop) |
| Kotlin               | 1.8+        |
| VWO FME Android SDK  | 1.13.1+     |
| OpenFeature Kotlin SDK | 0.6.2+    |

---

## Installation

Add the dependency to your module-level `build.gradle`:

```groovy
dependencies {
    implementation "com.vwo.sdk:vwo-fme-android-openfeature-sdk:1.0.0"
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

The provider artifact pulls in both the VWO FME Android SDK and the OpenFeature Kotlin SDK as transitive dependencies, so you do **not** need to add them separately.

---

## Quick Start

```kotlin
import com.vwo.sdk.fme.openfeature.VWOProvider
import dev.openfeature.kotlin.sdk.OpenFeatureAPI
import dev.openfeature.kotlin.sdk.ImmutableContext
import dev.openfeature.kotlin.sdk.Value

// 1. Create the provider with your VWO credentials
val vwoProvider = VWOProvider(
    mapOf(
        "sdkKey"    to "YOUR_VWO_SDK_KEY",
        "accountId" to 123456,          // your VWO account ID (Int)
        "context"   to applicationContext
    )
)

// 2. Register it with the OpenFeature API
OpenFeatureAPI.setProvider(vwoProvider)

// 3. Get a client and evaluate a flag
val client = OpenFeatureAPI.getClient()

val ctx = ImmutableContext(
    targetingKey = "user-123",
    attributes = mapOf(
        "id"  to Value.String("user-123"),
        "key" to Value.String("dark_mode_enabled") // variable name inside the feature flag
    )
)

val isDarkModeOn = client.getBooleanValue("my_feature_flag", false, ctx)
```

---

## Initialization

### Option 1 - Let the provider initialize VWO

Pass a `Map<String, Any>` with your VWO credentials. The provider handles SDK initialization synchronously (with a 5-second timeout) before the first flag evaluation.

```kotlin
val vwoProvider = VWOProvider(
    mapOf(
        "sdkKey"    to "YOUR_VWO_SDK_KEY",  // String - your environment SDK key from VWO app
        "accountId" to 123456,              // Int    - your VWO account ID
        "context"   to applicationContext   // Context - required for the SDK to work correctly
    )
)

OpenFeatureAPI.setProvider(vwoProvider)
```

> **Important:** The `context` key must be an Android `Application` context. Omitting it will still initialize the SDK, but it will log a warning and some features (e.g. device-ID-based bucketing) will not work.

### Option 2 - Pass a pre-initialized VWO instance

If you already manage the `VWO` lifecycle in your app (e.g. via a DI framework), you can hand it directly to the provider:

```kotlin
// Somewhere in your app startup
VWO.init(vwoInitOptions, object : IVwoInitCallback {
    override fun vwoInitSuccess(vwo: VWO, message: String) {
        val vwoProvider = VWOProvider(vwo)
        OpenFeatureAPI.setProvider(vwoProvider)
    }
    override fun vwoInitFailed(message: String) { /* handle */ }
})
```

### Option 3 - Default constructor (no-op)

```kotlin
val vwoProvider = VWOProvider()
OpenFeatureAPI.setProvider(vwoProvider)
```

The provider registers successfully with OpenFeature but every flag evaluation will return the supplied `defaultValue` because no VWO instance is attached. Useful for testing or when you plan to swap the instance later.

---

## Building the Evaluation Context

The `EvaluationContext` carries user identity and targeting information to VWO. Use the OpenFeature `ImmutableContext` builder:

```kotlin
val ctx = ImmutableContext(
    targetingKey = "user-123",   // same value as "id" below; required by OpenFeature spec
    attributes = mapOf(
        "id"                        to Value.String("user-123"),

        // Name of the variable inside the feature flag you want to read
        "key"                       to Value.String("banner_color"),

        // Optional: override the bucketing seed for deterministic assignment
        "bucketingSeed"             to Value.String("some-seed"),

        // Optional: use the device's hardware ID instead of a user ID
        "shouldUseDeviceIdAsUserId" to Value.Boolean(true),

        // Optional: custom attributes for audience segmentation
        "customVariables"           to Value.Structure(
            mapOf(
                "plan"    to Value.String("premium"),
                "country" to Value.String("IN")
            )
        ),

        // Optional: force a variation for QA/testing
        "variationTargetingVariables" to Value.Structure(
            mapOf("_vwo_user_id" to Value.String("qa-user-001"))
        )
    )
)
```

| Key | Type | Required | Description |
|-----|------|----------|-------------|
| `id` | `Value.String` | Yes (unless `shouldUseDeviceIdAsUserId` is `true`) | Unique identifier for the user |
| `key` | `Value.String` | Yes | Name of the variable within the feature flag |
| `bucketingSeed` | `Value.String` | No | Custom seed for bucketing - useful for ensuring consistent assignment across experiments |
| `shouldUseDeviceIdAsUserId` | `Value.Boolean` | No | When `true`, the SDK automatically uses the device's hardware ID as the user ID |
| `customVariables` | `Value.Structure` | No | Key-value map of custom user attributes used for audience segmentation rules |
| `variationTargetingVariables` | `Value.Structure` | No | Key-value map used to force a specific variation, typically for QA |

---

## Evaluating Feature Flags

Obtain a client from `OpenFeatureAPI`, then call the typed evaluation methods. Every method accepts:

- **`key`** - the feature flag key as configured in the VWO dashboard
- **`defaultValue`** - returned when the flag is off, the variable is missing, or an error occurs
- **`context`** - an `EvaluationContext` with user identity and the variable `key`

### Boolean

```kotlin
val showNewUI: Boolean = client.getBooleanValue(
    key          = "checkout_redesign",
    defaultValue = false,
    context      = ctx     // context must contain "key" pointing to a boolean variable
)
```

When the `key` attribute is **omitted** from the context, `getBooleanEvaluation` returns whether the feature flag itself is enabled (`true`/`false`) rather than a specific variable value.

### String

```kotlin
val welcomeMessage: String = client.getStringValue(
    key          = "onboarding_copy",
    defaultValue = "Welcome!",
    context      = ctx     // context "key" must point to a string variable
)
```

### Integer

```kotlin
val maxRetries: Int = client.getIntegerValue(
    key          = "api_retry_config",
    defaultValue = 3,
    context      = ctx     // context "key" must point to an integer variable
)
```

### Double / Float

```kotlin
val discountRate: Double = client.getDoubleValue(
    key          = "pricing_experiment",
    defaultValue = 0.0,
    context      = ctx     // context "key" must point to a double variable
)
```

### JSON / Object

Variable values that are JSON objects are returned as `Value.Structure`:

```kotlin
val themeConfig: Value = client.getObjectValue(
    key          = "ui_theme",
    defaultValue = Value.Null,
    context      = ctx     // context "key" must point to a json variable
)

// Unwrap individual fields
val primaryColor = (themeConfig as? Value.Structure)
    ?.asStructure()
    ?.get("primaryColor")
    ?.asString()
```

---

## API Reference

### VWOProvider

```kotlin
class VWOProvider : FeatureProvider
```

#### Constructors

| Constructor | Parameters | Description |
|-------------|------------|-------------|
| `VWOProvider()` | - | Creates an uninitialized provider. Flag evaluations return `defaultValue`. |
| `VWOProvider(vwo: VWO?)` | `vwo` - a pre-built `VWO` instance | Wraps an existing VWO instance. Gives you full control over initialization lifecycle. |
| `VWOProvider(vwoOptions: Map<String, Any>)` | `vwoOptions` - see table below | Initializes the VWO SDK internally. Blocks for up to **5 seconds** waiting for the SDK to be ready. |

**`vwoOptions` keys:**

| Key | Type | Required | Description |
|-----|------|----------|-------------|
| `sdkKey` | `String` | Yes | Environment SDK key from the VWO dashboard |
| `accountId` | `Int` | Yes | Your VWO account ID |
| `context` | `android.content.Context` | Strongly recommended | Application context needed for device-level features |

#### Methods

| Method | Returns | Description |
|--------|---------|-------------|
| `getProvider(): VWO?` | `VWO?` | Returns the underlying `VWO` instance, or `null` if not initialized |
| `getBooleanEvaluation(key, defaultValue, context)` | `ProviderEvaluation<Boolean>` | Evaluates a boolean variable (or flag enabled state when `key` context attribute is absent) |
| `getStringEvaluation(key, defaultValue, context)` | `ProviderEvaluation<String>` | Evaluates a string variable |
| `getIntegerEvaluation(key, defaultValue, context)` | `ProviderEvaluation<Int>` | Evaluates an integer variable |
| `getDoubleEvaluation(key, defaultValue, context)` | `ProviderEvaluation<Double>` | Evaluates a double variable |
| `getObjectEvaluation(key, defaultValue, context)` | `ProviderEvaluation<Value>` | Evaluates a JSON variable, returned as `Value.Structure` |
| `initialize(initialContext)` | `Unit` | Called by OpenFeature during provider registration (no-op; initialization is handled in the constructor) |
| `shutdown()` | `Unit` | Called by OpenFeature when the provider is unregistered (no-op) |
| `onContextSet(oldContext, newContext)` | `Unit` | Called by OpenFeature when the global evaluation context changes (no-op) |

#### Properties

| Property | Type | Description |
|----------|------|-------------|
| `metadata.name` | `String` | Always `"vwo-openfeature-provider-android"` |
| `hooks` | `MutableList<Hook<*>>` | List of OpenFeature hooks. Add hooks here to intercept evaluation lifecycle events. |

### EvaluationContext keys

These are the keys recognized by `VWOProvider` when it reads an `EvaluationContext`:

| Constant | String value | Usage |
|----------|-------------|-------|
| `Constants.ID` | `"id"` | User ID |
| `Constants.KEY` | `"key"` | Variable name within the feature flag |
| `Constants.BUCKETING_SEED` | `"bucketingSeed"` | Custom bucketing seed |
| `Constants.SHOULD_USE_DEVICE_ID` | `"shouldUseDeviceIdAsUserId"` | Use device hardware ID as user ID |
| `Constants.CUSTOM_VARIABLE` | `"customVariables"` | Audience segmentation attributes |
| `Constants.VARIATION_TARGETING_VARIABLES` | `"variationTargetingVariables"` | Force-variation variables |

---

## Error Handling

The provider never throws from evaluation methods - it always falls back to `defaultValue`. The `ProviderEvaluation` result object contains an `errorMessage` field explaining what went wrong:

```kotlin
val evaluation: ProviderEvaluation<Boolean> = client.getBooleanDetails(
    key          = "my_flag",
    defaultValue = false,
    context      = ctx
)

if (evaluation.errorMessage != null) {
    Log.w("VWO", "Flag evaluation error: ${evaluation.errorMessage}")
}

val value = evaluation.value
```

Common error messages:

| Scenario | Behaviour |
|----------|-----------|
| `VWOProvider` constructed without credentials | Every evaluation returns `defaultValue` with `"SDK has not been initialized"` as the error message |
| VWO SDK initialization timed out (> 5 s) | Provider is registered but `VWO` instance is `null`; evaluations return `defaultValue` |
| Feature flag key not found in VWO | Returns `defaultValue` with an error message |
| Variable name (`key`) not present on the flag | Returns `false` / `defaultValue` depending on the evaluation type |
| Variable type mismatch | Returns `defaultValue` with an error message |

---

## License

Copyright 2024 Wingify Software Pvt. Ltd.

Licensed under the [Apache License, Version 2.0](https://www.apache.org/licenses/LICENSE-2.0).
