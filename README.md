# Pixel XSIM

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="docs/images/readme-hero-dark.png">
  <img alt="Pixel XSIM on a Pixel phone: Overview, Activity, and calling SIM screens" src="docs/images/readme-hero-light.png">
</picture>

Pixel XSIM is a Route A, device-local Android tool that helps keep backup calling available across SIMs. It uses no root access and no Shizuku. The project targets Android 16, Android 17, and Android 18 Beta, with Wireless Debugging and local network permissions handled by Android's supported interfaces.

## How it works

The app discovers Android Debug Bridge Wireless Debugging services through mDNS, pairs over TLS using the platform-compatible ADB SPAKE2 flow, and stores its device-local ADB key in app-private storage. The key is excluded from Android backup. With the user's Wireless Debugging authorization, the app starts a UID 2000 `app_process` daemon.

The daemon monitors SIM, IMS, VPN, and `iwlan` state. When required, it asks a separate instrumentation broker to apply CarrierConfig overrides through `UiAutomation`, aligns hidden telephony switches, and can exclude `com.google.android.iwlan` from VPN by Google. The daemon keeps observing while it runs; automatic repair is optional and attempts recovery when the observed state degrades. Automatic repair starts off. The app remembers the confirmed SIM pair and automatic repair choice across USB and wireless daemon launches.

## Usage

1. Install and open Pixel XSIM, then grant the requested local network and notification permissions.
2. Enable Developer options and Wireless debugging. Choose **Pair with code**, open **Pair device with pairing code**, and submit the displayed six-digit code from the pairing notification. The app then locates the ADB connection service and starts the daemon.
3. If notification replies or mDNS are unavailable, use **Pair manually** with the pairing endpoint and code shown in Android Settings. Once paired, select the discovered connection endpoint to start the daemon.
4. For USB activation, connect the phone to a trusted computer, enable USB debugging, and run the copyable `adb shell` command shown in the app. Return to Pixel XSIM and choose **I ran it, connect**.
5. Check the system default data SIM. To change it, use **Change default data SIM** on the SIM's page. In **Backup calling SIMs**, confirm the other active SIM to receive backup calls. If the default data SIM or active subscriptions change, confirm again. Reset conflicting carrier overrides before reversing roles.
6. Review the problems on the Overview and use **Repair now** or, in Settings, **Re-register backup calling** when needed. If a third-party TUN VPN covers system UID 1000, add `com.google.android.iwlan` to that VPN's bypass or exclusion list.
7. Turn on **Automatic repair** for ongoing repair. Stopping the daemon does not undo changes. To undo recorded switch and Google VPN changes, use **Restore recorded changes** in Settings. Review skipped items before continuing to Android’s uninstall confirmation. Direct system uninstall can only restore tracked changes if the daemon survives long enough to detect removal.
8. Carrier reset is separate and lives on each SIM's page. It disables automatic repair and clears **all transient overrides for the selected SIM**, including those from other tools. Persistent overrides remain. Effective values can still come from the carrier. Record any other tool’s settings before resetting so you can reapply them.

Wireless Debugging authorization is controlled by Android and may need to be renewed after pairing records are cleared. The daemon runs only while the device permits its app-process runtime and network access.

## Build and test

The repository uses mise to select the required build tools. From the project root run:

```bash
mise install
mise x -- ./gradlew :core:test :daemon:testDebugUnitTest :app:testDebugUnitTest :app:lintDebug :app:assembleDebug :app:assembleRelease
```

The app unit tests also render the README and social preview images in `docs/images/` from the screenshot fixtures, so commit them together with UI changes.

Kotlin formatting can be checked with:

```bash
mise x -- ktlint "core/src/**/*.kt" "daemon/src/**/*.kt" "app/src/**/*.kt"
```

## Acknowledgments

- [Shizuku](https://github.com/RikkaApps/Shizuku) — ADB-based privileged service architecture.
- [Pixel IMS](https://github.com/kyujin-cho/pixel-volte-patch) — CarrierConfig overrides and IMS feature enablement.
- [kszaq](https://github.com/kyujin-cho/pixel-volte-patch/pull/45#issuecomment-1461755841) — The roaming data SIM workaround for Backup Calling.
- [vbabaytsev](https://github.com/kyujin-cho/pixel-volte-patch/issues/136#issuecomment-1761335550) and [fillwithjoy1](https://github.com/kyujin-cho/pixel-volte-patch/discussions/272) — Early findings and practical guidance on enabling Backup Calling.
- [Backup Calling Fixer for Pixel](https://github.com/KangweiZhu/Backup-Calling-Fixer-for-Pixel) by KangweiZhu — Investigation of Pixel-specific VPN interference with IWLAN and the re-registration workaround.
