# AA Notification Shade: changes

## Version 1.8

- New app icon: a car front with a notification bell on the roof corner, on green. Includes a single-colour version for themed icons

## Version 1.7

- The Open button is removed from the car's button strip (every card is already open). Up, Down and More remain

## Version 1.6

- Car screen: notifications are no longer grouped. One card per notification, strictly newest first, so a new one appears on top and the rest move down
- Every card is shown in full as it arrives: whole text, full-size picture, and the Read aloud / Reply by voice buttons. The chevron is gone; the X stays

## Version 1.5

- Up/Down/Open/More buttons are always shown in the car, and the cards keep clear of them (this also lets the app resize properly in split screen). The phone setting for them is gone
- The "Car problem report" section is removed from the phone app; no report file is kept

## Version 1.4

- Car pop-ups: every new notification gets its own pop-up (no 20-second limit), from every app including Nagram, and each one goes away after 6 seconds
- Notifications already on the phone when Android Auto connects don't pop up; they just appear in the car screen's list
- Quiet updates (an app changing a notification without alerting) don't pop up again

## Version 1.3

- Nagram (and any app that posts separate chats) now groups into one app card in the car, like the widget
- No empty band at the top: cards use the whole screen. The button strip is down to the one small back-to-top button Android Auto requires; it only shows briefly after a touch
- Up/Down/Open/More buttons for dial-controlled cars are now a phone setting, off by default
- Smoother scrolling: eases between Android Auto's touch updates, GPU drawing (plain drawing as fallback), fewer pieces rebuilt each frame
- Text about 9% bigger, and grey text slightly darker (day) or lighter (night) for contrast
- New: pop-ups on the car screen when AA Notification Shade isn't open there (for example over Google Maps). One per app, at most every 20 seconds; apps that already show messages in Android Auto are skipped; quiet on the phone. Needs "Allow notifications" on the phone

## Version 1.2

- Fix for "isn't responding": the app now includes the Car App Library's small built-in files (including `car-app-api.level`, which tells Android Auto which car system version the app speaks). The build had left them out, so the app failed Android Auto's first question.

## Version 1.1

- Fix attempt for "isn't responding" in the car: drawing and loading notifications now run on their own thread, so Android Auto always gets an answer
- Drawing on the car screen uses plain (software) drawing instead of GPU drawing
- Shows "Loading notifications…" straight away while the cards are prepared
- New "Car problem report" on the phone screen: the app notes each start-up step in the car and records exactly where it got stuck if anything stalls, with a Share button

## Version 1.0

- First version: the notification shade on the Android Auto screen, in the widget's style
- Groups, previews, count pills and the chat rule work as in Notification Shade Widget 2.6
- Tap to open a notification in full, with Read aloud, and Reply by voice for chats
- X clears a notification in the car and on the phone
- Up, Down, Open and More buttons for cars with a dial
