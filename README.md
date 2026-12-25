# AndroEdit

A video editor for Android with an on-device tool for removing logos, date stamps and unwanted objects. Nothing is uploaded: every step runs on the phone. The only downloads are the speech models for captions, once each, when you first ask for them.

Needs Android 10 or later. Written in Kotlin with Jetpack Compose, Media3 and a small C++ engine.

## What it does

**Editor:** multi-clip timeline with waveforms, trim, split anything, cut out the middle, hold and drag to reorder, snapping to cuts and beats, speed (0.1x to 20x) and speed curves, freeze frame, volume, crop, turn, flip, 30 filters and your own `.cube` files, 12 adjustments, tone curves, colour ranges, automatic correction, 31 effects, 18 transitions, text with 20 styles and 17 fonts (or your own), 8 title templates, stickers, pictures, motion in, out and looping, music, voice-over, fades, blur, pixelate or solid covers, automatic face blur, canvas shapes, copy and paste looks, undo and redo, saved drafts, backup files, export from 480p to 4K at up to 60 frames per second.

**Studio tools**

| Tool | How it works |
| --- | --- |
| Overlay video | Decoded straight to the GPU and drawn by the same code in the preview and the export. Size, corners, nine blending modes, sound. |
| Keyframes | The diamond next to undo. Position, size, rotation and opacity of overlays, text and pictures; zoom, pan and turn of clips. |
| Steady | Finds the camera's path, smooths it and moves each frame to match (`cpp/motion.cpp`). |
| Smooth slow motion | Works out how everything moves between two frames and makes the ones in between. |
| Follow | Text, stickers, pictures and covers stick to something that moves. |
| Masks | Eight shapes with soft edges, for clips and overlays. |
| Effect and filter layers | Effects with their own place on the timeline. |
| Captions | whisper.cpp on the phone, with a fast and a more accurate model, 100 languages and translation to English. Word timing, ten styles, `.srt` in and out, `.vtt` in. |
| Background | Keep people (ML Kit), or remove a plain colour. Replace it with a blur, a colour or a picture. |
| Sound | RNNoise against noise, a voice changer with 14 voices, less or only singing, beat detection, cutting to the beat. |
| Text to speech | The voices installed on the phone. |
| Sounds | 33 effects and 8 music loops, all made for this app. |
| Templates | 14 built in, and any project can be saved as one. |
| Protect drafts | Private copies of the originals, so a draft still opens after they are deleted. Can be turned off under Files. |

**Clean up:** paint over something and it is removed from the whole video or part of it. Works on photos too.

**Quick jobs:** trim without re-encoding, compress, reverse, video to GIF, save the sound (M4A), grab a frame.

**Photos:** collages of up to 12, slideshows, photo editor with the same colour and text tools as the video editor.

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

- "Keep people" finds people only, not pets or objects, and fine hair can look rough.
- Captions need a 64-bit phone. They are good in widely spoken languages and weak in smaller ones, so check them before sharing.
- Several overlay videos at once need as many video decoders, which cheaper phones may not have.
- Reversed clips have no sound.
- HDR videos are converted to standard range.
- Clean-up works on marks that stay in one place. It does not follow a moving object.
- In transitions that mix two clips, the clip on its way out or in is a still picture for that moment, because Media3 does not play two clips over each other yet.
- Taking out or keeping the singing only works on stereo music with the voice in the middle, and some always leaks through.
- Smooth slow motion can smear where things pass in front of each other.
- Text to speech depends on the voices the phone has.
- There is no generated video and no cloud sync, because both need a paid server. Projects can be backed up to a file instead.

## Third-party code

RNNoise (BSD 3-clause) is included in `app/src/main/cpp/rnnoise`. whisper.cpp and ggml (MIT) are fetched when building. Their licences ship in the app as `assets/licences.txt`. ML Kit and Media3 come from Google's Maven repository.
