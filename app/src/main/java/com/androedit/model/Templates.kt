package com.androedit.model

import kotlinx.serialization.Serializable

/** A finished edit with empty places for the user's own clips. */
@Serializable
data class Template(val id: String, val name: String, val about: String, val project: Project, val mine: Boolean = false) {
    val slots get() = project.clips.size

    /** Fills the places in order, repeating clips when there are too few. Each clip keeps the place's length, look and motion. */
    fun fill(media: List<Clip>): Project {
        require(media.isNotEmpty())
        val used = HashMap<String, Int>()
        val clips = project.clips.mapIndexed { i, slot ->
            val m = media[i % media.size]
            val need = slot.durationMs
            if (m.isImage) slot.copy(
                id = newId(), uri = m.uri, isImage = true, width = m.width, height = m.height, sourceMs = m.sourceMs, startMs = 0, endMs = need,
                hasAudio = false, speed = 1f, curve = emptyList(), poses = rebase(slot, need, 0, need),
            ) else {
                val turn = used.merge(m.uri, 1, Int::plus)!! - 1
                val want = minOf(slot.sourceSpanMs, m.sourceMs)
                // A clip used twice shows a different part of the video the second time.
                val room = m.sourceMs - want
                val start = if (room <= 0) 0 else (room * ((turn * 37 + 20) % 100) / 100)
                val speed = if (slot.steady && want < slot.sourceSpanMs) (want.toFloat() / need).coerceIn(0.1f, 8f) else slot.speed
                val short = want.toFloat() / slot.sourceSpanMs
                slot.copy(
                    curve = if (short < 1f) slot.curve.map { it.copy(speed = (it.speed * short).coerceAtLeast(0.1f)) } else slot.curve,
                    id = newId(), uri = m.uri, isImage = false, width = m.width, height = m.height, sourceMs = m.sourceMs, startMs = start, endMs = start + want,
                    hasAudio = m.hasAudio, fps = m.fps, speed = speed, poses = rebase(slot, need, start, want),
                )
            }
        }
        val filled = project.copy(id = newId(), clips = clips, layers = project.layers.map { it.copy(id = newId()) }, sounds = project.sounds.map { it.copy(id = newId()) })
        return filled.tidy()
    }

    /** Moves keyframes from the place's own time to the new clip's source time. */
    private fun rebase(slot: Clip, spanMs: Long, start: Long, length: Long) = slot.poses.map {
        it.copy(atMs = start + (it.atMs - slot.startMs) * length / maxOf(1, if (slot.isImage) spanMs else slot.sourceSpanMs))
    }

    companion object {
        /** Keeps the edit but forgets the footage. */
        fun from(p: Project, name: String) = Template(
            newId(), name, "Your template",
            p.copy(
                clips = p.clips.map { it.copy(uri = "", lut = "", before = null, steadied = false, smooth = false, cutout = it.cutout.copy(backUri = "", back = if (it.cutout.back == KeyBack.PICTURE) KeyBack.BLUR else it.cutout.back)) },
                layers = p.layers.filter { it.kind == LayerKind.TEXT && !it.caption || it.kind == LayerKind.STICKER },
                sounds = p.sounds.filter { it.uri.startsWith(BUILT_IN) },
            ), mine = true,
        )

        const val BUILT_IN = "androedit://sound/"

        private fun slot(ms: Long, change: (Clip) -> Clip = { it }) = change(Clip(uri = "", sourceMs = 60_000, width = 1080, height = 1920, endMs = ms, volume = 0f))
        private fun zoom(c: Clip, from: Float, to: Float, x: Float = 0.5f, y: Float = 0.5f) = c.copy(poses = listOf(Pose(c.startMs, size = from), Pose(c.endMs, x = x, y = y, size = to)))
        private fun text(t: String, from: Long, to: Long, change: (Layer) -> Layer = { it }) = change(Layer(kind = LayerKind.TEXT, startMs = from, endMs = to, text = t))
        private fun sound(id: String, name: String, ms: Long, at: Long = 0, volume: Float = 0.8f, loop: Boolean = true) =
            Sound(uri = BUILT_IN + id, name = name, sourceMs = ms, atMs = at, volume = volume, loop = loop, fadeOutMs = if (loop) 700 else 0)

        /** How the templates are grouped on the home screen, the most wanted first. */
        val shelves: List<Pair<String, List<String>>> = listOf(
            "Popular" to listOf("photo-dump", "beat-cuts", "velocity", "glow-up", "get-ready", "year-review", "outfit-check", "slow-motion"),
            "Everyday" to listOf("mini-vlog", "slow-diary", "slow-morning", "best-friend", "sunny-day", "food-diary", "recipe", "study-session"),
            "On the beat" to listOf("beat-drop", "party-night", "night-ride", "neon-run", "glitch-drop", "hero-shot"),
            "Celebrations" to listOf("birthday", "our-day", "winter-lights", "midnight", "family-album"),
            "Trips" to listOf("weekend-away", "travel-log", "photo-story", "home-video", "old-reel"),
            "Sport and games" to listOf("workout", "sports-hype", "top-five", "game-montage"),
            "Words" to listOf("lyric-lines", "quote", "title-sequence", "movie-trailer"),
            "Showing and selling" to listOf("new-arrival", "product", "home-tour", "before-after"),
        )

        val builtIn: List<Template> by lazy {
            val beat = 500L  // 120 beats a minute
            val trap = 60_000.0 / 140
            listOf(
                Template("beat-cuts", "Beat cuts", "Fast cuts on every beat", Project(
                    ratio = Ratio.TALL, backdrop = Backdrop.FILL,
                    clips = listOf(4, 2, 2, 1, 1, 2, 2, 1, 1, 4).mapIndexed { i, b ->
                        zoom(slot(b * beat), if (i % 2 == 0) 1f else 1.16f, if (i % 2 == 0) 1.12f else 1f).copy(look = "vivid", fx = if (i == 9) VideoFx.PULSE else VideoFx.NONE, transition = if (i % 3 == 2) Transition.FLASH else Transition.NONE, transitionMs = 200)
                    },
                    layers = listOf(text("LET'S GO", 0, 2000) { it.copy(motion = LayerMotion.POP, size = 0.15f, outline = 0xFF17181C) }),
                    sounds = listOf(sound("night_drive", "Night drive", 16_000)),
                )),
                Template("slow-diary", "Slow diary", "Warm, unhurried moments", Project(
                    ratio = Ratio.PORTRAIT, backdrop = Backdrop.BLUR,
                    clips = List(5) { i -> zoom(slot(3000), 1f, 1.1f, 0.5f + 0.02f * (i % 3 - 1)).copy(look = "faded", fx = VideoFx.GRAIN, fxStrength = 0.35f, transition = Transition.FADE, transitionMs = 900) },
                    layers = listOf(text("a small\ngood day", 400, 3400) { it.copy(face = TypeFace.SERIF, motion = LayerMotion.FADE, size = 0.1f) }),
                    sounds = listOf(sound("slow_sunday", "Slow Sunday", 12_000)),
                )),
                Template("hero-shot", "One big moment", "Rush in, slow down, hold", Project(
                    ratio = Ratio.TALL, backdrop = Backdrop.FILL,
                    clips = listOf(
                        slot(4000) { it.copy(curve = SpeedShape.MOMENT.points, look = "teal", transition = Transition.ZOOM, transitionMs = 300) },
                        zoom(slot(2500), 1.25f, 1f).copy(speed = 0.6f, look = "teal"),
                    ),
                    sounds = listOf(sound("riser", "Riser", 2_400, loop = false), sound("street_light", "Street light", 13_714, at = 2_400), sound("boom", "Boom", 2_440, at = 2_400, volume = 1f, loop = false)),
                )),
                Template("travel-log", "Travel log", "Wide shots with place names", Project(
                    ratio = Ratio.WIDE, backdrop = Backdrop.BLUR,
                    clips = List(6) { i -> zoom(slot(2500), if (i % 2 == 0) 1.12f else 1f, if (i % 2 == 0) 1f else 1.12f, if (i % 2 == 0) 0.47f else 0.53f).copy(look = "harbour", transition = if (i % 2 == 0) Transition.SLIDE else Transition.BLUR, transitionMs = 500) },
                    layers = listOf(text("SOMEWHERE NEW", 300, 2500) { it.copy(face = TypeFace.CONDENSED, motion = LayerMotion.RISE, size = 0.09f) }, text("the end", 13_000, 15_000) { it.copy(face = TypeFace.SCRIPT, motion = LayerMotion.FADE, size = 0.1f) }),
                    sounds = listOf(sound("open_sky", "Open sky", 20_000)),
                )),
                Template("product", "Product spotlight", "Three features and a call to action", Project(
                    ratio = Ratio.TALL, backdrop = Backdrop.FILL,
                    clips = List(4) { zoom(slot(2000), 1f, 1.15f).copy(transition = Transition.ZOOM, transitionMs = 300) },
                    layers = listOf("Your product", "First reason", "Second reason", "Get yours today").mapIndexed { i, t ->
                        text(t, i * 2000L + 150, i * 2000L + 2000) { it.copy(background = if (i == 3) 0xFFFF6A3D else 0xFFFFFFFF, color = 0xFF17181C, motion = LayerMotion.SLIDE, y = 0.8f, size = 0.075f) }
                    },
                    sounds = listOf(sound("night_drive", "Night drive", 16_000, volume = 0.6f)) + List(3) { sound("swish", "Swish", 280, at = (it + 1) * 2000L - 140, loop = false) },
                )),
                Template("glitch-drop", "Glitch drop", "Dark, sharp and loud", Project(
                    ratio = Ratio.TALL, backdrop = Backdrop.FILL,
                    clips = listOf(4, 2, 2, 1, 1, 1, 1, 4).mapIndexed { i, b -> slot((b * trap).toLong()) { it.copy(look = "night", fx = listOf(VideoFx.GLITCH, VideoFx.SPLIT, VideoFx.VHS)[i % 3], fxStrength = 0.7f, transition = if (i == 6) Transition.FLASH else Transition.NONE, transitionMs = 200) } },
                    sounds = listOf(sound("street_light", "Street light", 13_714)),
                )),
                Template("before-after", "Before and after", "Two shots, one reveal", Project(
                    ratio = Ratio.SQUARE, backdrop = Backdrop.BLUR,
                    clips = listOf(slot(2600) { it.copy(look = "silver", transition = Transition.FLASH, transitionMs = 400) }, zoom(slot(3400), 1.2f, 1f).copy(look = "vivid")),
                    layers = listOf(text("BEFORE", 100, 2500) { it.copy(y = 0.86f, face = TypeFace.CONDENSED, background = 0xFF17181C) }, text("AFTER", 2700, 6000) { it.copy(y = 0.86f, face = TypeFace.CONDENSED, background = 0xFFFF6A3D, color = 0xFF231008, motion = LayerMotion.POP) }),
                    sounds = listOf(sound("riser", "Riser", 2_400, at = 200, volume = 0.6f, loop = false), sound("sparkle", "Sparkle", 2_020, at = 2_600, loop = false)),
                )),
                Template("photo-story", "Photo story", "Eight photos with gentle motion", Project(
                    ratio = Ratio.TALL, backdrop = Backdrop.BLUR,
                    clips = List(8) { i -> zoom(slot(2250), if (i % 2 == 0) 1f else 1.14f, if (i % 2 == 0) 1.14f else 1f, y = if (i % 3 == 0) 0.53f else 0.48f).copy(look = "rose", transition = Transition.FADE, transitionMs = 600) },
                    layers = listOf(text("our story", 300, 2200) { it.copy(face = TypeFace.SCRIPT, motion = LayerMotion.FADE, size = 0.13f) }),
                    sounds = listOf(sound("open_sky", "Open sky", 20_000)),
                )),
                Template("title-sequence", "Title sequence", "Opening titles with a slow build", Project(
                    ratio = Ratio.CINEMA, backdrop = Backdrop.FILL,
                    clips = List(5) { i -> zoom(slot(60_000L / 90 * 4), if (i % 2 == 0) 1f else 1.12f, if (i % 2 == 0) 1.12f else 1f).copy(look = "slate", fx = VideoFx.VIGNETTE, fxStrength = 0.5f, transition = Transition.DISSOLVE, transitionMs = 900) },
                    layers = listOf(text("A FILM BY YOU", 500, 4600) { it.copy(font = "asset:cinzel", spacing = 0.2f, size = 0.045f, motion = LayerMotion.FADE, motionOut = LayerMotion.FADE, motionMs = 900) },
                        text("THE TITLE", 6000, 12_500) { it.copy(font = "asset:cinzel", spacing = 0.15f, size = 0.09f, color = 0xFFFFE9A8, color2 = 0xFFC98A1B, motion = LayerMotion.SHRINK, motionOut = LayerMotion.FADE, motionMs = 1200) }),
                    sounds = listOf(sound("big_reveal", "Big reveal", 21_333)),
                )),
                Template("neon-run", "Neon run", "Night footage, glowing edges", Project(
                    ratio = Ratio.TALL, backdrop = Backdrop.FILL,
                    clips = listOf(4, 2, 2, 4, 2, 2, 4).mapIndexed { i, b -> slot(b * 600L) { it.copy(look = "night", fx = listOf(VideoFx.NEON, VideoFx.NONE, VideoFx.RUSH, VideoFx.SPLIT)[i % 4], fxStrength = 0.5f, transition = listOf(Transition.WARP, Transition.NONE, Transition.PUSH)[i % 3], transitionMs = 400) } },
                    layers = listOf(text("after dark", 300, 2400) { it.copy(font = "asset:pacifico", glow = 0xFFE84D8A, shadow = false, size = 0.15f, motion = LayerMotion.FADE, loop = LoopMotion.FLOAT) }),
                    sounds = listOf(sound("neon_mile", "Neon mile", 19_200)),
                )),
                Template("sunny-day", "Sunny day", "Bright, bouncy and light", Project(
                    ratio = Ratio.TALL, backdrop = Backdrop.COLOUR, backColor = 0xFFFFC940,
                    clips = List(6) { i -> zoom(slot(2143), 0.86f, 0.92f).copy(look = "honey", mask = Mask(MaskShape.RECT, size = 1f, feather = 0f), transition = listOf(Transition.PUSH, Transition.IRIS, Transition.PUSH_UP)[i % 3], transitionMs = 500) },
                    layers = listOf(text("good times", 200, 2100) { it.copy(font = "asset:shrikhand", outline = 0xFF4A2618, size = 0.14f, y = 0.16f, motion = LayerMotion.BOUNCE, motionOut = LayerMotion.DROP) }),
                    sounds = listOf(sound("sunny_walk", "Sunny walk", 17_143)),
                )),
                Template("sports-hype", "Sports hype", "Quick cuts at 170 beats a minute", Project(
                    ratio = Ratio.WIDE, backdrop = Backdrop.FILL,
                    clips = listOf(8, 4, 2, 2, 4, 4, 2, 2, 8).mapIndexed { i, b -> slot(b * 60_000L / 170) { it.copy(look = "brick", curve = if (b == 8) SpeedShape.BULLET.points else emptyList(), fx = if (b == 2) VideoFx.SHAKE else VideoFx.NONE, fxStrength = 0.5f, transition = if (b == 4) Transition.ZOOM else Transition.NONE, transitionMs = 250) } },
                    layers = listOf(text("GAME DAY", 100, 2700) { it.copy(font = "asset:anton", size = 0.16f, motion = LayerMotion.SHRINK, motionMs = 250, motionOut = LayerMotion.SLIDE_RIGHT) }),
                    sounds = listOf(sound("rush_hour", "Rush hour", 11_294), sound("whip", "Whip", 300, at = 2_650, loop = false)),
                )),
                Template("recipe", "Recipe steps", "Four steps with captions", Project(
                    ratio = Ratio.PORTRAIT, backdrop = Backdrop.BLUR,
                    clips = List(5) { i -> zoom(slot(3000), 1f, 1.06f).copy(look = "market", transition = Transition.WIPE, transitionMs = 400) },
                    layers = listOf("Dish name", "1. First step", "2. Second step", "3. Third step", "Enjoy!").mapIndexed { i, t ->
                        text(t, i * 3000L + 200, i * 3000L + 2900) { it.copy(font = "asset:baloo", y = if (i == 0) 0.5f else 0.86f, size = if (i == 0) 0.13f else 0.07f, background = if (i == 0) 0 else 0xFFFFFFFF, color = if (i == 0) 0xFFFFFFFF else 0xFF17181C, motion = LayerMotion.RISE, motionOut = LayerMotion.FADE) } },
                    sounds = listOf(sound("sunny_walk", "Sunny walk", 17_143, volume = 0.5f)),
                )),
                Template("old-reel", "Old reel", "A silent film, scratches and all", Project(
                    ratio = Ratio.CLASSIC, backdrop = Backdrop.BLACK,
                    clips = List(5) { slot(2800) { it.copy(look = "sepia", fx = VideoFx.OLD_FILM, fxStrength = 0.7f, transition = Transition.IRIS, transitionMs = 700) } },
                    layers = listOf(text("The Adventure\nBegins", 200, 2500) { it.copy(font = "asset:playfair", size = 0.1f, color = 0xFFF4DCC0, motion = LayerMotion.FADE, motionOut = LayerMotion.FADE) }),
                    sounds = listOf(sound("slow_sunday", "Slow Sunday", 12_000)),
                )),
            ) + MoreTemplates.all
        }
    }
}
