# FREElink

FREElink is an Android-first research and development project exploring nearby-device communication without relying on mobile data or continuous internet access.

## Current milestone

**Milestone 1 — Android application foundation**

This repository starts with a native Kotlin + Jetpack Compose Android app. The next milestones are:

1. Build and install the starter app.
2. Add nearby-device discovery using supported Android wireless APIs.
3. Implement direct offline text messaging.
4. Add store-and-forward relay across multiple devices.
5. Add end-to-end encryption, delivery acknowledgements, and resilience.
6. Investigate voice communication and cross-platform support.

## Important technical reality

FREElink cannot make every phone communicate over unlimited distance without infrastructure. A message can travel only through compatible devices that are nearby and participating in the network. Bluetooth and Wi-Fi Direct have device, operating-system, range, and background-execution limitations. Internet-free operation and multi-hop relay will be tested incrementally on real devices.

## Build

Open this repository in Android Studio, allow Gradle sync to finish, then run the **app** configuration on an Android device or emulator.

- Android Studio with Android SDK
- JDK 17
- Android SDK Platform 35

## Project structure

- `app/` — Android application
- `docs/` — architecture and development notes

## Status

Early prototype. No messaging, discovery, or mesh relay functionality is implemented yet.
