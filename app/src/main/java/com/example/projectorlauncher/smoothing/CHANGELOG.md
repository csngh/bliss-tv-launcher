# Smooth smoothing

The easing in use. Its version numbers are its own: they do not follow the app or the classic smoothing in
`deprecated-smoothing`. Change `SMOOTHING_VERSION` in `Smoothing.kt` together with this file.

## 1.0.4

- Stops and starts take 2.8 s again.

## 1.0.3

- Stops and starts take 2.5 s instead of 3.5 s.
- Videos of 50 and 60 fps at 2x begin to blend a little earlier, so that they never step back at this length.

## 1.0.2

- Stops and starts take 3.5 s instead of 2.8 s.

## 1.0.1

- Fast videos no longer step back by a fraction of a frame while they slow down.

## 1.0.0

- Slows down to a complete stop over 2.8 s and starts again over 2.8 s, on the same curve.
- The colour follows the same curve and time.
- Neighbouring frames are blended at low speed, and the video always stops on one sharp frame.
