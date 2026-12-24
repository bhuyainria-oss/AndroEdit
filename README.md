# AndroEdit

A video editor for Android with an on-device tool for removing logos, date stamps and unwanted objects. Nothing is uploaded: every step runs on the phone.

Needs Android 10 or later. Written in Kotlin with Jetpack Compose, Media3 and a small C++ engine.

## What it does

**Editor:** multi-clip timeline, trim, split, cut out the middle, reorder, speed (0.25x to 8x), volume, crop, turn, flip, 15 colour looks, adjustments, 15 effects, 6 transitions, text, stickers, pictures, motion, music, voice-over, fades, blur or pixelate covers, automatic face blur, canvas shapes, undo and redo, saved drafts, export from 480p to 4K.

**Clean up:** paint over something and it is removed from the whole video or part of it. Works on photos too.

**Quick jobs:** trim without re-encoding, compress, reverse, video to GIF, save the sound (M4A), grab a frame.

**Photos:** collages of up to 9, slideshows, photo editor.

## How the clean-up works

`app/src/main/cpp/region_fill.cpp` follows the approach used by professional tools, without a neural network:

1. Track the motion of the picture around the marked area and carry it smoothly through the inside.
2. Follow each hidden pixel forwards and backwards in time until it comes out from under the mark, and copy the real pixel from there.
3. Synthesise only what no frame ever shows, once, and move it with the scene so it does not flicker.
4. Blend everything in the gradient domain, which hides seams and exposure changes.

So results are best when the camera or the background moves. On a locked-off shot the hidden pixels do not exist anywhere in the file, and the fill is a plausible guess. Painting closely around the mark helps most there.

Only use it on videos you made or have permission to edit. Removing someone else's watermark or credit can break copyright law.

## Build

Open the folder in Android Studio, or run:

```
./gradlew assembleDebug
```

Every push to `main` is built and tested by GitHub Actions. The APK is attached to each run as `AndroEdit-apk`.

The release build is signed with the debug key so that it installs straight away. Use your own key before publishing it.

## Known limits

- Reversed clips have no sound.
- HDR videos are converted to standard range.
- Clean-up works on marks that stay in one place. It does not follow a moving object.
- Transitions darken, blur or slide each clip in turn. Two clips never overlap, because Media3 does not support crossfades yet.
