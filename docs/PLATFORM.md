# Platform policy

**Last updated:** 2026-12-12
**Current:** `minSdk 24`, `compileSdk 36`, `targetSdk 36` (build.gradle:minSdkVersion)
**Decision owner:** project maintainer

## Why this file exists

Android 17 changes how SMS one-time passwords (OTP) are exposed to apps that are not the default SMS handler.
That directly affects a categorizer that reads the inbox. This file
records the decision, the constraints, and the checks to run before
changing `targetSdk`.

## Current decision

**Stay on `targetSdk 36` until Google publishes the next Play requirement, or a dependency forces a bump** (build.gradle:targetSdkVersion).
Test the app on an Android 17 emulator now. Do not bump `targetSdk` as a routine
dependency upgrade.

This is a product decision, not a build limitation: the current AGP
supports Android 17.

Toolchain record, verified against vendor/Maven metadata on
2026-12-12 (patch bumps land one component per commit, Gate L after
each; pre-release tracks are not adopted):

- AGP 9.5.3 (gradle/libs.versions.toml:agp)
- Gradle wrapper: `gradle/wrapper/gradle-wrapper.properties`
  (`distributionUrl` pins the distribution)
- Mockito 5.25.0 (gradle/libs.versions.toml:mockito)
- Robolectric 4.18.1 (gradle/libs.versions.toml:robolectric)
- Lifecycle 2.11.1 (gradle/libs.versions.toml:lifecycle)

Robolectric and Lifecycle had no newer stable patch at verification,
so they were not bumped. JitPack reachability was checked the same
day: colorpicker resolves from JitPack, while simmetrics-core is
served from Maven Central (JitPack answers that it is available
there); see the Task 12 report for statuses.

## Android 17 OTP rules

Two separate official statements apply.

### WebOTP format: all apps

Beginning with Android 17, if an app has permission to read SMS but is
not the intended recipient of a WebOTP message (as determined by domain
verification), the message is not accessible until three hours after
receipt. During that time the `SMS_RECEIVED_ACTION` broadcast is
withheld and SMS provider queries are filtered. This applies to **all
apps, regardless of target API level** (build.gradle:targetSdkVersion).

Source: <https://developer.android.com/about/versions/17/behavior-changes-all>

### Standard SMS OTP: apps targeting Android 17 or later

Android is extending the same protection to standard SMS messages
containing an OTP (messages that do not use the WebOTP or SMS Retriever
formats). For most apps **targeting Android 17 or later**, those
messages do not become
available until three hours after receipt. The `SMS_RECEIVED_ACTION`
broadcast is withheld and SMS provider queries are filtered during the
delay.

Default SMS handlers, connected-device companion apps, and similar apps
are exempt. This app is not exempt.

Source: <https://developer.android.com/about/versions/17/behavior-changes-17>

### What this app must say

- It is a categorizer, not an OTP consumer. SMS Retriever and SMS User
  Consent are not drop-in fixes for reading and grouping the inbox.
- On API 36 (build.gradle:targetSdkVersion), standard bank/OTP SMS are
  not subject to the new standard-SMS delay, but WebOTP-format messages
  may be filtered for three hours.
- On Android 17, standard OTP messages may
  arrive up to three hours late. Do not promise "instant OTP
  categorization" in the README, store listing, or UI.
- A user who needs instant OTP handling should use the default SMS app;
  this app deliberately does not become one.

## Google Play target API timeline

- From **31 August 2026**, new apps and updates must target **API 36** (build.gradle:targetSdkVersion).
  Source: <https://developer.android.com/google/play/requirements/target-sdk>
- No 2027 deadline was published on that page as of 2026-11-21. Do not
  invent a date; re-check before planning that migration.
- The app does not target Google Play (SMS-permission policy). The
  deadline still sets the ecosystem baseline for F-Droid and Izzy
  builds.

## Android 17 smoke checklist

Run these on an Android 17 emulator or device before any target bump:

- [ ] Fresh install, grant `READ_SMS`, import an inbox, open a category.
- [ ] Edge-to-edge: toolbars, lists, FAB, and dialogs do not overlap
  system bars.
- [ ] Predictive back: back gesture leaves the app or returns to the
  previous screen without a black frame or a crash.
- [ ] Large screen / free-form window: the app is usable at widths
  above 600 dp; orientation and resizability restrictions are not
  relied on.
- [ ] If notifications ship: `POST_NOTIFICATIONS` runtime request and
  channels work; denial does not break core flows.
- [ ] OTP behaviour: send a standard OTP-format SMS and a WebOTP-format
  SMS; record when each becomes visible. On an Android 17 target,
  expect the three-hour delay for standard OTP.
- [ ] Existing API 24 (build.gradle:minSdkVersion) and API 36
  (build.gradle:targetSdkVersion) instrumented tests still pass.

Create an Android 17 AVD, then run the instrumented tests via
[README Building](../README.md#building) (sole build-command owner).

## Trigger to revisit

Revisit this decision when any of the following happens:

1. Google publishes a Play deadline that requires Android 17.
2. A dependency or SDK upgrade stops working on `compileSdk 36` (build.gradle:compileSdkVersion).
3. The project decides to accept the OTP delay and document it in the
   store listing and onboarding.

When that happens, update this file, `README.md`, the store
description, and the instrumented matrix in the same change.
