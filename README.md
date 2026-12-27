<p align="center"><img src="docs/brand/lipi-icon.png" width="96" alt="Lipi"></p>

<h1 align="center">Lipi for Android</h1>

<p align="center"><b>Talk instead of typing, in any app on your phone.</b><br>Free, open source, no account, no ads. It works offline, or with your own Lipi server.</p>

Lipi for Linux and Mac, which is also the server, is at [craftpip/lipi](https://github.com/craftpip/lipi).

## What it does

- **A bubble in every app.** Hold it and talk, or tap it to start and tap again to stop. Your words are typed where the cursor is.
- **Buttons around it.** Double tap the bubble for Delete, Write (type what you said so far and keep listening), Enter (type it, send it and keep listening), and where your words go.
- **Volume keys.** With the buttons showing, volume up works as the bubble and volume down as Enter. While it listens, hold volume up to close it without typing. Hold volume down to talk and send in one go.
- **On the phone, or on your computer.** The phone has its own models and needs no internet. Connect it to your own Lipi server to use that computer's bigger models, with the phone as backup when the server can't be reached.
- **Types on your computers too.** Talk to the phone and have the words appear on a computer connected to your server.
- **More languages through the server.** The phone's models know English and 24 other European languages. For others, such as Hindi, pick a model on your server.
- **Yours to set up.** Bubble size, theme and animation, start and stop sounds, a dictionary for names, and a history you can search.

## Install

Lipi isn't on Google Play. Build it as below and install it on a phone with **Android 13 or newer**.

The first time you open it, Lipi downloads a speech model (about 731 MB for English, over Wi-Fi unless you allow mobile data), then asks for the microphone and for **Accessibility**, which lets the bubble show over other apps and type your words. If the Accessibility switch is greyed out, open Lipi's App info, tap the three dots and choose **Allow restricted settings**.

## Connect it to your computer

1. In Lipi on the computer that stays on, open **Settings > Devices**, turn on **Run the server**, and add your phone to get its key.
2. On the phone, open **Settings > Your server**, enter the address (such as `http://192.168.1.10:8350`) and the key, and tap **Save and connect**.
3. Under **Speech**, choose where your words are turned into text: the server, one of your computers, or this phone.

The connection is plain HTTP, so use it at home or over a VPN.

## Privacy

- With **This phone** chosen, your voice becomes text on the phone and never leaves it. The internet is used only to download models.
- With a server chosen, your recordings go to **your own server**, and from there to the computer you picked. Nothing goes to us or to any company.
- The accessibility service reads the field you're typing in, to place your words. With no field selected, it looks for one on the screen. It never types into password fields.
- History stays on the phone for as long as you choose.

## Build it

You need JDK 21, Android SDK 37, NDK 30.0.16248370 and CMake 4.1.2; Android Studio can install them all. Get the speech engine first:

```sh
git submodule update --init
cd android
./gradlew :app:assembleDebug
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

Tests: `./gradlew :app:testDebugUnitTest`. More in [CONTRIBUTING.md](CONTRIBUTING.md) and [android/AGENTS.md](android/AGENTS.md).

| Folder | What is there |
| --- | --- |
| `android/` | The app |
| `third_party/` | The speech engine, [transcribe.cpp](https://github.com/handy-computer/transcribe.cpp), and the patches for it |
| `testdata/` | Public test recordings |
| `docs/` | Measurements and design decisions, most of them from ThumbFree |
| `ios/` | ThumbFree's iPhone app, unchanged. There is no Lipi for iPhone |

## Thanks

Lipi for Android is a changed version of **[ThumbFree](https://github.com/kabrapratik28/ThumbFree)** by Pratik Kabra, who built the bubble, the recorder and the engine it stands on. Lipi is a separate project: please don't report its problems to ThumbFree. To support the original work, visit ThumbFree's page.

Lipi's desktop app is a fork of [Handy](https://github.com/cjpais/Handy) by CJ Pais. The Handy and ThumbFree start and stop sounds are named after the project each came from; Pop is from Handy too.

## License

[Apache License 2.0](LICENSE), as ThumbFree; see [NOTICE](NOTICE). The engines, models and test recordings keep their own licenses, listed in [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md).
