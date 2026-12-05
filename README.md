# USB Media Player
Android 6.0+ offline USB media copier/player. First run: insert USB OTG and grant folder access using Android's picker. Copies files recursively into app-private storage; mixed image/video playback; attempts boot and USB-mount launch. Android background-launch and USB mount broadcast behavior varies by vendor; guaranteed kiosk auto-launch may require device-owner/launcher privileges.

Build: `gradle assembleDebug`. APK is uploaded by GitHub Actions.