# AA Notification Shade

Your phone's notification shade, on your car's Android Auto screen.

Works on Android 14 and newer. Built for Android 17 and tested on a Pixel 10 Pro with Android Auto 18.1.

[Download the latest version](https://github.com/Greek-Toga/AA-Notification-Shade/releases/latest) · [All releases](https://github.com/Greek-Toga/AA-Notification-Shade/releases) · [What's changed](CHANGELOG.md)

Tapping the APK isn't enough to get this app into the car. Follow the steps under [Install](#install).

Android Auto shows a handful of messaging apps and hides everything else. A delivery update, a calendar reminder, a smart-home alert, a message from an app Google never approved for cars: none of it reaches the dashboard. You either ignore it until you park or you pick up the phone. AA Notification Shade fixes that by putting every notification on the car screen as a large, readable card, newest first, with buttons to hear it read aloud, reply by voice, or clear it.

## Pictures

<p align="center"><img src="docs/images/hero.png" alt="A car dashboard with the notification shade on its Android Auto screen" width="800"></p>

<p align="center"><img src="docs/images/car-split.png" alt="A wide car screen at night with the notification cards on the left and a music player on the right" width="400">&nbsp;&nbsp;<img src="docs/images/car-split-day.png" alt="A smaller car screen in day mode with the notification cards on the left and a music player on the right" width="375"><br>Side by side with a media player, on a wide screen and a smaller one</p>

| | | |
|:-:|:-:|:-:|
| <img src="docs/images/car-list.png" width="230" alt="The car screen with a chat message from Marco on top and a bank alert below it, each with a Read aloud button"> | <img src="docs/images/car-picture.png" width="230" alt="A delivery notification on the car screen with its full text and a large picture of a package by a door"> | <img src="docs/images/car-voice.png" width="230" alt="The Reply to Marco screen showing the words the app heard, with Send and Try again buttons"> |
| One card per notification,<br>newest first | Pictures at full size | Check your spoken reply,<br>then tap Send |
| <img src="docs/images/car-popup.png" width="230" alt="A doorbell notification popping up at the top of the car screen while a map is open"> | <img src="docs/images/car-day.png" width="230" alt="The car screen in light colors with a long forum reply shown in full and a Stop reading button"> | <img src="docs/images/car-dial.png" width="230" alt="The car screen with a green outline around the selected notification"> |
| A pop-up over another app | Day mode, reading aloud | The highlight for cars<br>with a dial |

<p align="center"><img src="docs/images/phone-setup.png" alt="The setup screen on the phone from top to bottom, shown on three phones" width="560">&nbsp;&nbsp;<img src="docs/images/phone-choose-apps.png" alt="The Choose apps screen with a search box and a checkbox for each app" width="186"><br>On the phone: setup from top to bottom, and choosing which apps appear in the car</p>

These pictures are drawings of the app made for this page. The apps, people and messages in them are made up. Android Auto draws its own bar and buttons, so they can look different in your car.

## What it does

- One card per notification, strictly newest first. A new one lands on top and the rest move down. Nothing is grouped or truncated.
- Every card shows the whole notification as it arrived: the full text, any picture at full size, and the app's icon and name. A chat with one person shows all of its unread messages. A group or channel shows its newest message.
- Read aloud on every card, through the car speakers, with the music ducked while it speaks.
- Reply by voice on chat notifications. You speak, the words appear on screen to check, and you tap Send. The reply goes through the source app's own reply action, so it arrives exactly as if you had replied from the phone.
- An X on every card clears the notification in the car and on the phone at once. This can be turned off.
- Pop-ups over other apps. While you're in Google Maps or a music app, each new notification pops up on the car screen for six seconds. Notifications that were already on the phone when you connected stay quiet, so you aren't buried in old alerts when you get in the car. Tap a pop-up to open the full list.
- Material You colors taken from your wallpaper, on a solid background, switching with the car's day and night mode.
- Touch and dial. Drag and flick to scroll on a touchscreen. Cars with a rotary dial or buttons get Up, Down and More in Android Auto's button strip: Up and Down move a highlight between cards, More lists the actions for the highlighted one.
- Works in Android Auto's split-screen layout. The cards resize to whatever space the car gives them.
- Choose which apps appear. Music and video players are left out by default because their notifications are controls, not news.

## Why it exists

It started as a companion to [Notification Shade Widget](https://github.com/Greek-Toga/Notification-Shade-Widget), a home-screen widget that shows the notification shade in Material You style. The widget was useful enough on the phone that the obvious gap was the car. Android Auto's own notification support only covers apps that ship a car version, and some of those (Telegram forks like Nagram, for one) show messages in the car unreliably or not at all. So this app reads the phone's notifications itself and draws them on the car screen, with no dependence on whether each app bothered to support Android Auto.

## Who it's for

- Drivers who use messaging apps Android Auto doesn't support, or supports badly: Telegram forks such as Nagram, community chat, work chat, anything without a car version.
- People whose day runs on notifications that aren't messages: delivery drivers watching dispatch and order apps, contractors and field techs waiting on job alerts, parents watching school and location apps, anyone with a home-security or doorbell app.
- Anyone who wants to glance at what just arrived without touching the phone, and have it read aloud instead of reading it.
- Owners of older cars with small screens. The text is sized for an 800×480 head unit, which is where most factory Android Auto screens from the last decade sit.

## Requirements

- An Android phone on Android 14 or newer. Developed and used daily on a Pixel 10 Pro with Android 17 and Android Auto 18.1.
- A car or head unit with Android Auto, wired or wireless.
- A Wi-Fi connection on the phone during installation (Shizuku starts through Wireless debugging, which needs Wi-Fi).

## Install

This app isn't on the Play Store, and Android Auto refuses to show apps it thinks didn't come from the Play Store. Tapping the APK in your file manager installs it, but it will never appear in the car. The fix is [UnknownAuto](https://github.com/GitMag/UnknownAuto), a free, open-source installer that records the install as coming from Google Play so Android Auto accepts it. UnknownAuto in turn needs [Shizuku](https://shizuku.rikka.app/), which gives it the system permission to do that without root.

Do the setup steps first, in order. Each one is needed.

### Setup on the phone (once)

1. Turn on Developer options. Open Settings, go to About phone, and tap Build number seven times until it says you're a developer. Enter your PIN if asked.
2. Turn on Wireless debugging. Open Settings, go to System, then Developer options, and turn on Wireless debugging. Allow it on your current Wi-Fi network when asked.
3. Install Shizuku from [Google Play](https://play.google.com/store/apps/details?id=moe.shizuku.privileged.api), or download the APK from its [GitHub releases](https://github.com/RikkaApps/Shizuku/releases).
4. Start Shizuku. Open Shizuku and, under "Start via Wireless debugging", tap Pairing. Allow its notification if asked. Then go back to Settings, Developer options, Wireless debugging, and tap "Pair device with pairing code". Type the six-digit code into the Shizuku notification. Return to Shizuku and tap Start. It should say Shizuku is running.
5. Install UnknownAuto. Download `UnknownAuto-x.x.apk` from its [latest release](https://github.com/GitMag/UnknownAuto/releases/latest) and open it. If Android asks, allow your browser or file manager to install unknown apps, then tap Install.
6. Turn on Android Auto's developer settings. Open Settings, search for Android Auto and open it. Scroll to the bottom and tap Version about ten times until it offers to turn on developer settings, then tap OK.
7. In Android Auto settings, tap the ⋮ menu in the top right, open Developer settings, and turn on "Unknown sources".

### Installing AA Notification Shade

1. Download the APK from the [latest release](https://github.com/Greek-Toga/AA-Notification-Shade/releases/latest). Its SHA-256 is listed there if you want to check the file.
2. Open UnknownAuto. Tap Load APK and choose the APK you downloaded.
3. Tap Install and confirm the system prompt. When Shizuku asks UnknownAuto for permission the first time, choose "Allow all the time".

### First run

1. Open AA Notification Shade on the phone and tap "Open notification access". Turn it on for AA Notification Shade.
2. If that switch is greyed out, Android is blocking it because the app was sideloaded. Go back, tap "Open App info", tap ⋮ in the top right, choose "Allow restricted settings", confirm, and repeat step 1.
3. Tap "Allow microphone" so Reply by voice can hear you.
4. Under "Pop-ups in the car", tap "Allow notifications" so the app can show pop-ups on the car screen.
5. Optional: tap "Choose apps" to hide apps you never want in the car, and use the "Delete in the car" switch to turn the X on or off.
6. Connect to the car, open the app launcher on the car screen and tap AA Notification Shade. If it isn't there, open Android Auto settings, then Customize launcher, and make sure it's ticked.

### After installing

Shizuku and Wireless debugging are only needed while installing or updating. You can turn Wireless debugging off afterwards, and Shizuku stops by itself when the phone restarts. Leave Android Auto's "Unknown sources" on.

### Updating

Every update has to go through UnknownAuto too, or the app disappears from the car again. Start Shizuku (setup step 4; once paired, you only need to turn Wireless debugging on and tap Start), open UnknownAuto, tap Load APK, choose the new APK, and tap Update. Your settings are kept.

## Good to know

- Tapping a card doesn't open the app it came from. Most apps have no car version, so there is nothing for Android Auto to open.
- No typed replies. Android Auto doesn't allow a keyboard while driving.
- No swipe to dismiss. Android Auto doesn't tell an app where a swipe started, so the X is how you clear a card.
- Android Auto treats the app as a navigation app, because that is the only kind allowed to draw freely on the car screen. It doesn't give directions.

## Privacy

The app has no internet permission, so it cannot send your notifications anywhere. It reads them only to draw them on the car screen. Reply by voice uses your phone's own speech recognition. There are no ads, no analytics and no account.

## Building from source

`build.sh` builds the APK with Android build-tools 37 (`aapt2`, `d8`, `zipalign`, `apksigner`) and `javac`, without Gradle. It expects:

- build-tools in `/opt/asdk/bt/` and the Android 17 platform jar at `/opt/asdk/android-37.jar`, both from dl.google.com/android/repository
- a signing keystore, given through the `SIGN_KS`, `SIGN_PASS` and `SIGN_ALIAS` environment variables. The release key isn't in this repository. A build signed with a different key can't update the release APK; uninstall it first.

On the first build, `tools/resolve.py` downloads the Android for Cars App Library (`androidx.car.app:app:1.7.0`) and its dependencies from Google's Maven and Maven Central into `libs/`.

## How it works

The app is a Car App Library navigation app that draws its own cards on the map surface with a `Canvas`, on a dedicated render thread, so scrolling stays smooth on slow head units.

- `NotifListener` hears every notification change and tells the car screen to update.
- `ShadeModel` decides which notifications show, following the same rules as the phone's shade and your choices in Choose apps.
- `ShadeScreen` is the car screen. It answers Android Auto on one thread and draws on another.
- `ShadeView` lays the cards out for the space the car gives it and works out what a tap landed on.
- `VoiceReply` listens, and `VoiceScreen` shows what it heard and sends it through the original app's own Reply button.
- `Speaker` reads notifications aloud.
- `CarPopups` posts the six-second pop-ups while another app is on the car screen.

## My other apps

- [Notification Shade Widget](https://github.com/Greek-Toga/Notification-Shade-Widget): your notification shade on your phone's home screen.
- [AA Notification Pop-Ups](https://github.com/Greek-Toga/AA-Notification-Pop-Ups): every notification as a message in Android Auto's own pop-ups and list.

## Credits

- [UnknownAuto](https://github.com/GitMag/UnknownAuto) (MIT) and [Shizuku](https://github.com/RikkaApps/Shizuku) (Apache-2.0) make installation possible. This project isn't affiliated with either.
- Android for Cars App Library by Google (Apache-2.0).

AA Notification Shade is an independent project and isn't affiliated with or endorsed by Google. Android and Android Auto are trademarks of Google LLC.
