# AndroEdit

A video editor for Android with an on-device tool for removing logos, date stamps and unwanted objects. Nothing is uploaded: every step runs on the phone. The only downloads are the speech models for captions, once each, when you first ask for them.

Needs Android 10 or later. Written in Kotlin with Jetpack Compose, Media3 and a small C++ engine.

## What it does

**Editor:** multi-clip timeline with waveforms, trim, split anything, cut out the middle, hold and drag to reorder, snapping to cuts and beats, speed (0.1x to 20x) and speed curves, freeze frame, volume, crop, turn, flip, 56 filters and your own `.cube` files, 12 adjustments, tone curves, colour ranges, automatic correction, 31 effects, 18 transitions, text with 20 styles and 17 fonts (or your own), 8 title templates, stickers, pictures, motion in, out and looping, music, voice-over, fades, blur, pixelate or solid covers, automatic face blur, canvas shapes, copy and paste looks, undo and redo, saved drafts, backup files, export from 480p to 4K at up to 60 frames per second.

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
| Sounds | 54 effects and 22 pieces of music, all made for this app. |
| Templates | 44 built in, and any project can be saved as one. |
| Protect drafts | Private copies of the originals, so a draft still opens after they are deleted. Can be turned off under Files. |

**Clean up:** paint roughly over a logo, text or object and it is removed. Up to six marks at once, each with its own time range, a preview of any frame, and a mode for objects that move. Works on photos too.

**Templates:** 44 to start from, in shelves by occasion, and any project can become one. Each shows itself on sample pictures with its real cuts, effects, transitions and text (`media/TemplateReel.kt`), and plays in full with music when it is opened. The sample pictures were drawn for this app.

**Original quality:** exports match the originals' size, frame rate and quality unless you choose otherwise. A project that is only cuts and joins of matching videos is copied instead of rebuilt.

**Trimming:** keep a part or cut one out, with zoom, typed times and wheels that move by single frames. The same screen works in Quick trim and on clips in a project.

**Quick jobs:** trim without re-encoding, compress, reverse, video to GIF, save the sound (M4A), grab a frame.

**Photos:** collages of up to 12, slideshows, and a photo editor with 18 tools: crop, straighten and tilt, filters, light, detail (clarity, texture, dehaze, HDR, noise), film (grain, glow, halo), curves, colour bands and tints, clean up, heal, portrait, lens blur, background, effects, brush, reshape, draw, text, 553 stickers (145 drawn for this app), added photos with blend modes, borders and canvas. A look can be copied to other photos or used on up to 30 at once. Saves as JPG, PNG or WebP. The heavy work is native code (`cpp/photo.cpp`).

## How the clean-up works

1. **Find the exact shape** (`cpp/mark.cpp`). About 40 frames from all over the clip show which pixels never change with the picture. Only those are replaced, not everything that was painted. The gaps between letters stay as they are.
2. **See-through marks** are taken off mathematically: their opacity and colour are worked out, and the picture underneath is recovered.
3. **Fill each frame** with a small picture model (MI-GAN, run by ncnn on the phone). The app hides a visible piece of the picture beside the mark to test whether adding real texture from nearby does better, and uses the winner.
4. **Prefer real pixels** (`cpp/region_fill.cpp`). Motion is followed through the marked area in both directions. Where another frame clearly shows what was hidden, that is used instead of the fill.
5. **Blend** in the gradient domain, leaning on the previous frame so that the fill does not shimmer.

"Faster" runs the model on every third frame and carries the result along in between.

Measured on a real dance clip with a mark in the middle, over the dancer: 13.8 dB with version 3.0, 32.5 dB now (higher is closer to the original).

Only use it on videos you made or have permission to edit. Removing someone else's watermark or credit can break copyright law.

## How cutting without loss works

Most pictures in a video only store what changed since an earlier one, so a copy can only begin at a complete picture. `media/Splice.kt` copies everything it can and re-encodes only the pictures between a cut and the next complete one, in the same format and at a high rate. The emulator tests compare the result with the original, picture by picture.

Videos are joined this way when they have the same format, size, frame rate and sound format. Otherwise the project is rendered at the size of the largest one. H.264 and HEVC with AAC sound can be copied. A 10-bit or HDR video can only be copied when the cut is on a complete picture.

## Build

Open the folder in Android Studio, or run:

```
./gradlew assembleDebug
```

Every push to `main` is built and tested by GitHub Actions. The APK is attached to each run as `AndroEdit-apk`.

The release build is signed with the permanent key from the repository secret `SIGNING_KEY`, which holds `password:` followed by the key file (PKCS12, alias `androedit`) in base64. Without that secret, builds get a temporary key and can't update an installed app.

## Known limits

- "Keep people" finds people only, not pets or objects, and fine hair can look rough.
- Captions need a 64-bit phone. They are good in widely spoken languages and weak in smaller ones, so check them before sharing.
- Several overlay videos at once need as many video decoders, which cheaper phones may not have.
- Reversed clips have no sound.
- HDR videos are converted to standard range.
- Clean-up invents what no frame shows. Large marks over fast hands, feet or faces can leave traces, and faint see-through marks can leave a slight shadow.
- Clean-up takes time: with "Best quality", expect several times the length of the video.
- In transitions that mix two clips, the clip on its way out or in is a still picture for that moment, because Media3 does not play two clips over each other yet.
- Taking out or keeping the singing only works on stereo music with the voice in the middle, and some always leaks through.
- Smooth slow motion can smear where things pass in front of each other.
- Text to speech depends on the voices the phone has.
- There is no generated video and no cloud sync, because both need a paid server. Projects can be backed up to a file instead.

## Third-party code

RNNoise (BSD 3-clause) is included in `app/src/main/cpp/rnnoise`, the MI-GAN model (MIT) in `app/src/main/assets/eraser`, and the Figtree typeface (OFL) in `res/font`. ncnn (BSD 3-clause) is fetched when building. whisper.cpp and ggml (MIT) are fetched when building. Their licences ship in the app as `assets/licences.txt`. ML Kit and Media3 come from Google's Maven repository.
