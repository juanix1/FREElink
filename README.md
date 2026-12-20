# FREElink

FREElink is an Android-first research and development project exploring nearby-device communication without relying on mobile data or continuous internet access.

## Current milestone

**Milestone 2 — Bluetooth LE discovery prototype**

The Android app can request the Bluetooth permissions it needs, advertise a FREElink service identifier, and scan for other devices advertising the same identifier. Discovery is a first step only: this milestone does not yet establish a data connection or send messages.

## Development milestones

1. Android application foundation.
2. Nearby-device discovery using Bluetooth Low Energy.
3. Direct offline text messaging.
4. Store-and-forward relay across multiple devices.
5. End-to-end encryption, delivery acknowledgements, and resilience.
6. Investigate voice communication and cross-platform support.

## Testing discovery

- Install the same build on two Android phones with Bluetooth LE support.
- Turn Bluetooth on for both phones.
- Open FREElink on both phones and grant the requested nearby-device permissions.
- Keep both apps open in the foreground and tap **Find nearby devices** on each phone.
- A phone should appear when it is advertising the FREElink service and the other phone is scanning.

Some phones limit BLE advertising or scanning due to hardware, vendor software, or power settings. The first test should be performed with both screens awake and the apps open.

## Important technical reality

FREElink cannot make every phone communicate over unlimited distance without infrastructure. A message can travel only through compatible devices that are nearby and participating in the network. Bluetooth and Wi-Fi Direct have device, operating-system, range, and background-execution limitations. Internet-free operation and multi-hop relay will be tested incrementally on real devices.

## Build

Open this repository in Android Studio, allow Gradle sync to finish, then run the **app** configuration on an Android device or emulator.

- Android Studio with Android SDK Platform 35
- JDK 17

## Project structure

- `app/` — Android application
- `docs/` — architecture and development notes

## Status

Bluetooth LE discovery prototype. Device discovery is implemented in the app; direct connections, messaging, and mesh relay are not implemented yet.
