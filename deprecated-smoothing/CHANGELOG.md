# Classic smoothing

The easing that Bliss Launcher used up to version 9.12. It is kept for reference and is not part of the build.
Its version numbers are its own: they do not follow the app or the current smoothing.

To bring it back, copy the two `.kt` files over the ones with the same names in
`app/src/main/java/com/example/projectorlauncher/`, and delete the `smoothing` folder there.

## 1.0.0

- Slows down over 2.2 s to a cutoff speed (0.48x at 24 fps), then pauses.
- Starts at the cutoff speed (0.42x at 24 fps) and reaches full speed in 0.6 s.
- The colour fades over 2.2 s and returns over 2 s.
- The code is in `VideoWallpaper.kt` (`applyActive`, `cutoffSpeed`, `startRamp`, `ramp`) and in `Story` in `PlaybackScreen.kt`.
