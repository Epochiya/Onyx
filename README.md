# Onyx

A pro camera for Android that gives you the sensor's output untouched — no scene AI, no smeared noise reduction, no oversharpening — plus full manual control and a Lightroom-style editor. Built first for the Galaxy S23.

## Camera

- **Unprocessed capture.** Noise reduction, edge sharpening and hot-pixel correction are requested **off** for every lens. Each lens can turn them back on in Settings.
- **RAW (DNG) + JPEG**, RAW only, or JPEG. Lenses that don't hand RAW to other apps fall back to JPEG and say so.
- **All lenses** the phone exposes (ultrawide, main, telephoto, front).
- **PRO mode**: ISO, shutter, white balance (Kelvin), manual focus and EV on spring-snapping dials with haptic ticks.
- Tap to focus, grid, volume-key shutter, resume where you left off. Photos go to `DCIM/Onyx` with no location.

## Editor

Every adjustment runs live on the GPU (Android 13+) and is non-destructive: the original file is never changed, and the edit is saved beside it.

- **Light**: exposure, contrast, highlights, shadows, whites, blacks
- **Color**: temperature, tint, vibrance, saturation, black & white, imported **.cube LUTs** with strength
- **Detail**: clarity, texture, dehaze
- **Curves**: RGB and per channel
- **HSL**: eight colour bands
- **Grading**: shadow / midtone / highlight wheels, blending, balance
- **Effects**: vignette, grain
- **Crop**: free or fixed aspect, rotate, flip, straighten
- **Presets**: built-in looks plus your own
- Undo/redo, hold to compare, open any photo from the gallery, full-resolution export

## Build

Needs JDK 17 and the Android SDK.

```
./gradlew assembleDebug
```

GitHub Actions runs the unit tests, builds the APK, and runs on-device tests on an Android 14 emulator on every push. `v*` tags publish a release.
