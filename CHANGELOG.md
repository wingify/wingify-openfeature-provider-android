# Changelog

All notable changes to this project will be documented in this file.

The format is based on [Keep a Changelog](https://keepachangelog.com/en/1.0.0/),
and this project adheres to [Semantic Versioning](https://semver.org/spec/v2.0.0.html).

## [1.0.0] - 2026-12-04

### Added

- First public release of the Wingify FME Android OpenFeature provider (`com.wingify.sdk:wingify-openfeature-provider-android`).
- `WingifyProvider` implements the OpenFeature Kotlin `FeatureProvider` API: typed boolean / string / integer / double / object evaluations, tracking, and hooks.
- Three constructors: options map (provider starts Wingify), wrap a pre-initialized `Wingify` client, or an empty Ready stand-in for tests.
- Flag keys: boolean reads use the feature key; other types use `featureKey.variableKey`.
- Evaluation context maps OpenFeature `targetingKey` plus FME attributes (`customVariables`, `bucketingSeed`, device-id fallback).
- `client.track(...)` maps to FME `trackEvent()`. `getProvider()` exposes the underlying `Wingify` client for APIs OpenFeature does not define.
