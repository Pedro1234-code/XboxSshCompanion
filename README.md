# Xbox SSH Companion

Xbox SSH Companion is an Android app for Xbox Developer Mode. It connects to the console over SSH and applies loopback exemptions used by Desktop Mode, Strawfox, and Megler.

## How to use it

1. Connect your Android device and Xbox to the same network.
2. On the Xbox, open **Dev Home** and find its IP address.
3. Select **Show Visual Studio PIN** and keep the PIN visible.
4. In the app, enter the Xbox IP, tap **Connect**, and enter the PIN.
5. Once connected, tap **Enable local app installation in Xbox**.

The app connects on port 22 as `DevToolsUser`, without saving the PIN. It attempts all four commands in order and reports any failures at the end. Run it again after every console reboot.

The app requires Android 10 or later and supports English, Portuguese, and Spanish.

## Build

Run `build.ps1` on Windows with a JDK, Android SDK Platform 29, and Build Tools 29.0.3. Pass your Android SDK directory with `-SdkRoot`. The APK is written to `build/XboxSshCompanion.apk`.

Developed by Pedro Miguel.
