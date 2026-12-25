<div align="center">

<img src="branding/bliss-store-icon-512.png" width="120" alt="Bliss Launcher icon">

# Bliss Launcher

**macOS-style video wallpaper for projectors and Android TV.**<br>
A calm, beautiful home screen that moves gently behind your apps.<br>
Made to be used from the couch, with nothing but a remote.

![Android](https://img.shields.io/badge/Android-8.0%2B-3DDC84?style=flat-square&logo=android&logoColor=white)
![Remote friendly](https://img.shields.io/badge/Remote-friendly-5C7CFA?style=flat-square)
![Lightweight](https://img.shields.io/badge/Lightweight-1%20GB%20RAM-FF8FAB?style=flat-square)
![Version](https://img.shields.io/badge/Version-9.12-F4B860?style=flat-square)

<img src="docs/screenshots/home-live.gif" width="100%" alt="Bliss Launcher home screen with a macOS-style video wallpaper">

</div>

---

## Why Bliss?

Most launchers are made for phones. A projector is different: you sit far away, you use a remote, and the screen is a big, quiet wall in a dark room.

Bliss Launcher is built for exactly that. It brings **macOS-style video wallpaper** to the big screen, with a clean clock, five quick buttons and your favourite apps. Then it gets out of the way so the picture can shine.

---

## Highlights

### macOS-style video wallpaper

If you like how the moving wallpapers on a Mac glide to a stop and come back to life, this is that feeling on your wall. **Play your own videos as the home screen background** and make a whole room feel different. After a moment of quiet the icons fade away, and only the picture and a large clock remain.

- **Gentle stops and starts:** the video can pause while the icons show, slowing down smoothly instead of stopping suddenly
- **Colour that rests with it:** the picture can fade to a trace of colour while paused, and return to full colour on play
- **Smooth from screen to screen:** the same picture stays behind the home screen and All apps, and the video goes on where it stopped
- **Your own videos:** use landscape 16:9 files of up to 2 minutes, and select several to play in turn, each one dissolving into the next
- **Your own pace:** choose a speed from 0.25x to 2x, or allow only videos of 60 fps and above

Prefer something simple? Use a picture, or one of the five built-in colours.

<img src="docs/screenshots/quiet.png" width="100%" alt="Quiet mode: only the wallpaper and a large clock">

<p>
  <img src="docs/screenshots/settings-wallpaper.png" width="49%" alt="Wallpaper settings with videos, pictures and colours">
  <img src="docs/screenshots/settings-video.png" width="49%" alt="Playback settings with a live preview of your video">
</p>

Playback shows your own video beside the options, so you can see what each one does before you choose it.

### Everything within reach of your remote

Every part of Bliss is designed around the arrow keys and the OK button. The highlight is large and bright, so you always know where you are, even from the back of the room.

Wi-Fi, Bluetooth, screen casting, system settings and launcher settings are always at the top of the home screen. A mouse or a touch screen works too, with a back button on every main screen.

### Every app, easy to find

All apps shows everything on your device in one tidy grid, from A to Z or with the recently used apps first. Search narrows the list as you type.

<p>
  <img src="docs/screenshots/all-apps.png" width="49%" alt="All apps">
  <img src="docs/screenshots/search.png" width="49%" alt="Searching for an app">
</p>

### Your favourites, in your order

Keep up to six apps in the dock at the bottom of the home screen. Press and hold any app to open it, add it to the dock or remove it, hide it, or see its information page. Hidden apps can be brought back at any time.

<p>
  <img src="docs/screenshots/app-menu.png" width="49%" alt="App options menu">
  <img src="docs/screenshots/arrange-dock.png" width="49%" alt="Arranging the dock">
</p>

### Make it yours

Choose a colour theme (Mist, Sage or Dusk), four sizes for the dock and for the clock and buttons, how long the icons stay visible, and whether Bliss is animated. The preview in Settings shows each change at once.

<img src="docs/screenshots/settings-home.png" width="100%" alt="Home screen settings with a live preview">

---

## More to love

| | |
|---|---|
| **Soft, quick animations** | They work even on projectors that ship with Android's own animations switched off. Set Animations to On in Settings. |
| **Starts by itself** | Bliss can open when the projector starts, and come back when the original launcher appears. |
| **A short first guide** | Three choices, about one minute: wallpaper, dock apps and start-up. |
| **Light on memory** | Tuned for small devices with around 1 GB of memory. |
| **Buttons you can change** | If a quick button opens the wrong page on your projector, choose another one. |
| **Polite and clear** | Every message is written in plain, friendly language. |

---

## Getting started

1. Download the latest `BlissLauncher` file from the **Releases** page of this repository, or build it yourself (see below).
2. Copy it to your projector or TV and open it to install. Your device may ask you to allow installing from this source.
3. Press the **Home** button on your remote and choose **Bliss Launcher** when asked.
4. Follow the short guide to choose a wallpaper, your dock apps and whether Bliss opens at start-up.

Everything can be changed later in **Bliss settings**, the sliders icon at the top right.

**Works with:** Android 8.0 and newer, on projectors and Android TV devices.

### Permissions

All of these are optional. Bliss works as a home screen without them.

| Permission | What it is for |
|---|---|
| **Display over other apps** | Lets Bliss open on its own at start-up |
| **Usage access** | Lets Bliss notice the original launcher, and sort apps by recent use |
| **Nearby devices** | Shows when a Bluetooth device is connected |
| **Notifications** | Shows the notification that Android requires for Return to Bliss |
| **Videos** | Lets you use a video folder of your own as wallpaper |

### Build it yourself

You need JDK 17 and the Android SDK (platform 35).

```sh
git clone https://github.com/csngh/bliss-tv-launcher.git
cd bliss-tv-launcher
./gradlew :app:assembleDebug
```

The app is then at `app/build/outputs/apk/debug/app-debug.apk`.

---

## A small note

Bliss Launcher was designed and developed with care by **Chetan Singh**, first for a Magcubic projector, and shared here in case it makes your own movie nights a little nicer.

If you enjoy it, a star on this repository is always appreciated.
