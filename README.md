# PhoneBridge

A "Phone Link"-style bridge between a Windows 10/11 PC and an Android 8+ phone. No USB, no developer mode.

**Features:** read and send SMS · phone notifications on PC · place/end calls · file transfer both ways ·
screen share · control the phone from the PC (tap, swipe, Back/Home/Recents) · wake the phone.
Works over the same Wi-Fi, the phone's hotspot, or the PC's hotspot (anything where the PC can reach the phone's IP).

```
windows/   WPF app (.NET 8)         → PhoneBridge.exe
android/   Kotlin app (min SDK 26)  → app-debug.apk
docs/      PROTOCOL.md
```

## Build

**Windows app** (needs the .NET 8 SDK):
```
cd windows/PhoneBridge
dotnet run
```
Single-file exe: `dotnet publish -c Release -r win-x64 --self-contained -p:PublishSingleFile=true`

**Android app:** open the `android/` folder in Android Studio, let it sync, then Run, or Build → Build APK.
Or push to GitHub and download both builds from the Actions tab.

## Use

1. On the phone install the APK and open PhoneBridge. Tap the numbered buttons in order:
   permissions → Start → Notification access → Accessibility → Allow screen sharing → battery optimisation.
2. The phone shows its IP address and a 6-digit pairing code.
3. On the PC enter the IP and code and click **Connect**.
4. On a phone hotspot, the phone's IP is usually `192.168.43.1`.

## Known limits (v0.1)

- **Bluetooth is not implemented yet**, only Wi-Fi/hotspot. Planned: RFCOMM channel for wake and "turn on Wi-Fi".
- **Call audio stays on the phone.** PC mic/speaker calling needs the Bluetooth Hands-Free profile, which is not done.
- **Traffic is not encrypted** (plain `ws://`, guarded by the pairing code). Use on trusted networks only. TLS is a to-do.
- **Wake** turns the screen on but does not unlock it. A fully asleep phone may need battery optimisation off and the
  service running; some brands (Tecno, Infinix, Xiaomi, Samsung) kill background apps aggressively.
- SMS and call permissions are restricted on Google Play, so distribute the APK directly.
- File transfer uses the app's own folder on the phone, so it needs no storage permission.
- Sent SMS are not written into the phone's Sent box.
- Screen share is JPEG frames (about 9 fps), simple but not video-grade. H.264 is a future improvement.
- This code has not been compiled or run on devices yet. Expect to fix small build errors on first build.

## License
MIT
