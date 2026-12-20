# FREElink

FREElink is an Android-first research and development project exploring nearby-device communication without relying on mobile data or continuous internet access.

## Current milestone

**Milestone 2 — Nearby wireless discovery prototype**

The app now has first-pass Bluetooth Low Energy advertise/scan and Android Wi-Fi Direct peer discovery code. It requests the corresponding runtime permissions and displays peers reported by either discovery mechanism.

This is discovery only. It does not yet establish a data connection, exchange messages, or relay traffic. Wi-Fi Direct discovery can report nearby Wi-Fi P2P peers that do not have FREElink installed; the app-level handshake is a later milestone.

## Testing discovery

- Install the same build on two compatible Android phones.
- Turn on Bluetooth and Wi-Fi on both phones. Internet access and mobile data are not required for local discovery.
- Open FREElink on both phones and grant the requested Bluetooth and Nearby devices/location permissions.
- Keep both apps open in the foreground and tap **Find nearby devices** on each phone.
- Bluetooth LE results are filtered by the FREElink service identifier. Wi-Fi Direct results are nearby Wi-Fi P2P peers and are not yet verified as FREElink users.

Some phones limit BLE advertising/scanning or Wi-Fi Direct discovery because of hardware, OS version, vendor software, or power settings. The first test should be performed with both screens awake and the apps open.

## Development milestones

1. Android application foundation.
2. Nearby-device discovery using Bluetooth LE and Wi-Fi Direct.
3. Direct offline text messaging.
4. Store-and-forward relay across multiple devices.
5. End-to-end encryption, delivery acknowledgements, and resilience.
6. Investigate voice communication and cross-platform support.

## Important technical reality

FREElink cannot make every phone communicate over unlimited distance without infrastructure. A message can travel only through compatible devices that are nearby and participating in the network. Bluetooth and Wi-Fi Direct have device, operating-system, range, and background-execution limitations. Internet-free operation and multi-hop relay will be tested incrementally on real devices.

Android does not permit ordinary apps to silently enable Wi-Fi or Bluetooth on modern Android versions. Users may need to enable those radios in system settings.

## Build

Open this repository in Android Studio, sync Gradle, then run the **app** configuration on a compatible Android device.

- Android Studio with Android SDK Platform 35
- JDK 17

## Project structure

- `app/` — Android application
- `docs/` — architecture and development notes

## Status

Bluetooth LE and Wi-Fi Direct discovery prototype. Real-device validation is pending. Direct messaging and mesh relay are not implemented yet.
