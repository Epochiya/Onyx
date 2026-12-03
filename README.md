# Onyx

A pro camera for Android that gives you the sensor's output untouched — no scene AI, no smeared noise reduction, no oversharpening — plus full manual control. Built first for the Galaxy S23.

## What works in 0.1

- **Unprocessed capture.** Noise reduction, edge sharpening and hot-pixel correction are requested **off** for every lens. Each lens can turn them back on in Settings.
- **RAW (DNG) + JPEG**, RAW only, or JPEG. Lenses that don't hand RAW to other apps fall back to JPEG and say so.
- **All lenses** the phone exposes (ultrawide, main, telephoto, front), with the zoom ratio used where a lens is hidden behind the main camera.
- **PRO mode**: ISO, shutter, white balance (Kelvin), manual focus and EV on spring-snapping dials with haptic ticks.
- Tap to focus (long-press to return to continuous AF), grid, volume-key shutter, resume where you left off.
- Dark / light / system theme with four accent colours.
- Photos go to `DCIM/Onyx`. No location is ever recorded.

## Coming next

- The Onyx editor: curves, HSL, colour grading wheels, LUTs, presets (non-destructive)
- GPU noise reduction and sharpening with Off/Low/Med/High + full sliders
- Video and Cine mode, RAW histogram, focus peaking, zebras
- Layout edit mode and custom modes

## Build

Needs JDK 17 and the Android SDK.

```
./gradlew assembleDebug
```

The APK lands in `app/build/outputs/apk/debug/`. GitHub Actions builds it on every push and attaches it to a release for `v*` tags.
