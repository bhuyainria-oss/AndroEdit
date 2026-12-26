package com.androedit.model

/** A ready-made look for text. Position, timing and words stay as they are. */
data class TextPreset(val label: String, private val change: (Layer) -> Layer) {
    fun on(l: Layer): Layer = change(l.copy(
        color = 0xFFFFFFFF, color2 = 0, background = 0, outline = 0, stroke = 0.14f, glow = 0, shadow = false, spacing = 0f, font = "", face = TypeFace.BOLD,
    ))
}

object TextStyles {
    private const val INK = 0xFF17181C
    val presets = listOf(
        TextPreset("Plain") { it.copy(shadow = true) },
        TextPreset("Outline") { it.copy(outline = INK) },
        TextPreset("Label") { it.copy(background = 0xFFFFFFFF, color = INK) },
        TextPreset("Tag") { it.copy(background = 0xFFFF6A3D, color = 0xFF231008) },
        TextPreset("Poster") { it.copy(font = "asset:anton", spacing = 0.02f, shadow = true) },
        TextPreset("Neon") { it.copy(font = "asset:righteous", glow = 0xFFE84D8A) },
        TextPreset("Ice") { it.copy(font = "asset:righteous", glow = 0xFF4DB6E8, color = 0xFFE8F6FF) },
        TextPreset("Gold") { it.copy(font = "asset:cinzel", color = 0xFFFFE9A8, color2 = 0xFFC98A1B, shadow = true) },
        TextPreset("Sunset") { it.copy(font = "asset:bebas", color = 0xFFFFD166, color2 = 0xFFE84D8A, outline = 0xFF3A1147, stroke = 0.08f) },
        TextPreset("Chrome") { it.copy(font = "asset:archivo", color = 0xFFFFFFFF, color2 = 0xFF7F93A6, outline = INK, stroke = 0.07f) },
        TextPreset("Comic") { it.copy(font = "asset:bangers", color = 0xFFFFC940, outline = INK, stroke = 0.2f) },
        TextPreset("Marker") { it.copy(font = "asset:marker", color = INK, background = 0xFFFFC940) },
        TextPreset("Letter") { it.copy(font = "asset:playfair", color = 0xFFF4DCC0, shadow = true) },
        TextPreset("Sign") { it.copy(font = "asset:pacifico", glow = 0xFFFF6A3D) },
        TextPreset("Note") { it.copy(font = "asset:caveat", color = INK, background = 0xFFF4DCC0) },
        TextPreset("Fashion") { it.copy(font = "asset:abril", shadow = true, spacing = 0.03f) },
        TextPreset("Retro") { it.copy(font = "asset:shrikhand", color = 0xFFFFC940, color2 = 0xFFFF6A3D, outline = 0xFF4A2618, stroke = 0.12f) },
        TextPreset("Tubes") { it.copy(font = "asset:monoton", glow = 0xFF7BD88F, color = 0xFFEFFFF2) },
        TextPreset("Future") { it.copy(font = "asset:orbitron", color = 0xFF9BE7FF, color2 = 0xFF3B4CCA, spacing = 0.05f) },
        TextPreset("Arcade") { it.copy(font = "asset:pixel", color = 0xFF7BD88F, outline = 0xFF0C2A1E, stroke = 0.12f) },
    )

    /** Titles made of several moving pieces, placed from [from] to [to]. */
    data class Title(val label: String, val make: (from: Long, to: Long) -> List<Layer>)

    private fun t(text: String, a: Long, b: Long, y: Float, size: Float, preset: String? = null, more: (Layer) -> Layer = { it }): Layer {
        val l = Layer(kind = LayerKind.TEXT, startMs = a, endMs = b, text = text, y = y, size = size, shadow = false)
        return more(presets.firstOrNull { it.label == preset }?.on(l) ?: l)
    }
    private fun late(a: Long, b: Long, by: Long) = minOf(a + by, b - 200)

    val titles = listOf(
        Title("Big opener") { a, b -> listOf(
            t("YOUR TITLE", a, b, 0.46f, 0.17f, "Poster") { it.copy(motion = LayerMotion.GROW, motionOut = LayerMotion.FADE) },
            t("a line below it", late(a, b, 300), b, 0.56f, 0.055f, "Plain") { it.copy(motion = LayerMotion.RISE, motionOut = LayerMotion.FADE) },
        ) },
        Title("Lower third") { a, b -> listOf(
            t("Full Name", a, b, 0.78f, 0.07f, "Tag") { it.copy(x = 0.32f, motion = LayerMotion.SLIDE, motionOut = LayerMotion.SLIDE) },
            t("What they do", late(a, b, 180), b, 0.84f, 0.045f, "Label") { it.copy(x = 0.32f, motion = LayerMotion.SLIDE, motionOut = LayerMotion.SLIDE) },
        ) },
        Title("Place and date") { a, b -> listOf(
            t("Somewhere", a, b, 0.45f, 0.15f, "Letter") { it.copy(motion = LayerMotion.FADE, motionOut = LayerMotion.FADE, motionMs = 800) },
            t("JUNE 2026", late(a, b, 400), b, 0.54f, 0.04f, "Plain") { it.copy(spacing = 0.3f, motion = LayerMotion.FADE, motionOut = LayerMotion.FADE, motionMs = 800) },
        ) },
        Title("Countdown") { a, b -> val step = maxOf(250L, (b - a) / 3); (0..2).mapNotNull { i ->
            val s = a + i * step
            if (s >= b) null else t("${3 - i}", s, minOf(b, s + step), 0.5f, 0.4f, "Poster") { it.copy(motion = LayerMotion.SHRINK, motionMs = 250) }
        } },
        Title("Quote") { a, b -> listOf(
            t("“", a, b, 0.36f, 0.3f, "Fashion") { it.copy(color = 0xFFFF6A3D, motion = LayerMotion.POP, motionOut = LayerMotion.FADE) },
            t("Write the words\nworth keeping", a, b, 0.5f, 0.08f, "Letter") { it.copy(motion = LayerMotion.WORDS, motionOut = LayerMotion.FADE) },
        ) },
        Title("Subscribe") { a, b -> listOf(
            t("SUBSCRIBE", a, b, 0.82f, 0.07f, "Tag") { it.copy(background = 0xFFD93025, color = 0xFFFFFFFF, motion = LayerMotion.BOUNCE, motionOut = LayerMotion.DROP, loop = LoopMotion.PULSE) },
            Layer(kind = LayerKind.STICKER, startMs = late(a, b, 400), endMs = b, text = "🔔", x = 0.78f, y = 0.82f, size = 0.09f, shadow = false, motion = LayerMotion.POP, loop = LoopMotion.SWING),
        ) },
        Title("Neon night") { a, b -> listOf(
            t("tonight", a, b, 0.46f, 0.18f, "Sign") { it.copy(motion = LayerMotion.FADE, loop = LoopMotion.FLOAT, motionOut = LayerMotion.FADE) },
            t("ONLY", late(a, b, 300), b, 0.58f, 0.09f, "Neon") { it.copy(spacing = 0.3f, motion = LayerMotion.FADE, loop = LoopMotion.BLINK, motionOut = LayerMotion.FADE) },
        ) },
        Title("Chapter") { a, b -> listOf(
            t("1", a, b, 0.4f, 0.3f, "Gold") { it.copy(motion = LayerMotion.DROP, motionOut = LayerMotion.FADE) },
            t("The beginning", late(a, b, 250), b, 0.56f, 0.075f, "Letter") { it.copy(motion = LayerMotion.RISE, motionOut = LayerMotion.FADE) },
        ) },
    )

    fun title(t: Title, from: Long, to: Long) = t.make(from, to)
}

object Stickers {
    val groups: List<Pair<String, List<String>>> = listOf(
        "Faces" to "😀 😃 😄 😁 😆 😅 😂 🤣 🥹 😊 😇 🙂 🙃 😉 😍 🥰 😘 😋 😜 🤪 😎 🤩 🥳 😏 😴 🤤 🤔 🤨 😐 😬 🙄 😮 😱 😨 😢 😭 😤 😡 🤬 🤯 🥶 🥵 🤢 🤮 🤧 😷 🤠 🤡 👻 💀 👽 🤖 😈 💩 😶 😑 🫠 🫡 🫢 🫣 🤗 🤭 🤫 😲 😳 🥺 😩 😖 😌 😛 🤓 🧐 🤑 🎃",
        "Hands" to "👍 👎 👏 🙌 🙏 🤝 💪 👊 ✊ 🤛 🤜 🤞 ✌️ 🤟 🤘 👌 🤌 🤏 👈 👉 👆 👇 ☝️ ✋ 🖐️ 👋 🤙 ✍️ 💅 👀 👁️ 👄 🧠 🫶 🫰 🫵 🤲 👐 🖖 🦾 👂 👣",
        "Love" to "❤️ 🧡 💛 💚 💙 💜 🖤 🤍 🤎 💔 ❣️ 💕 💞 💓 💗 💖 💘 💝 💌 💋 💯 💢 💥 💫 💦 💨 💬 💭 ❤️‍🔥 💑 👩‍❤️‍👨 💍 💐 🌺",
        "Nature" to "🔥 ✨ ⭐ 🌟 🌈 ☀️ ⛅ 🌧️ ⛈️ ❄️ ☃️ 🌙 🌍 ⚡ 🌊 🌸 🌹 🌻 🌷 🌵 🌴 🍀 🍁 🍂 🐶 🐱 🦊 🐼 🐻 🦁 🐯 🐸 🐵 🐧 🦄 🐢 🐬 🦋 🐝 🐘 🌞 🌛 ☄️ 🌪️ 🌼 🍄 🌿 🐰 🐨 🐮 🐷 🐔 🦉 🦅 🐙 🐠 🦈 🐾 🕊️",
        "Food" to "🍕 🍔 🍟 🌭 🌮 🍣 🍜 🍝 🍛 🍦 🍩 🍪 🎂 🍰 🍫 🍿 🍎 🍌 🍓 🍉 🍇 🥑 🌶️ ☕ 🍵 🥤 🍺 🍷 🍹 🥂 🥐 🥞 🧇 🥗 🍱 🍤 🍗 🥨 🧁 🍭 🧋 🍾 🍍 🥝 🍒",
        "Play" to "🎉 🎊 🎁 🎈 🎵 🎶 🎤 🎧 🎸 🥁 🎬 📸 🎥 📺 🎮 🎲 🎯 ⚽ 🏀 🏈 🎾 🏐 🏏 🏆 🥇 🏋️ 🚴 🏄 🎨 🎭 🎻 🎹 🎷 🪩 🕹️ 🧩 🎳 🏓 🥊 🛹 🎿 🏂 🤸 🧘 🏅",
        "Travel" to "🚗 🏍️ 🚲 🚌 🚆 ✈️ 🚀 🛳️ ⛵ 🚁 🏝️ 🏔️ 🏕️ 🏖️ 🏠 🏙️ 🗼 🗽 🕌 ⛩️ 🧳 🗺️ 🧭 📍 🚕 🚙 🚓 🚑 🛵 🛶 🎡 🎢 🏟️ 🏛️ 🌋 🌅 🌆 ⛺ 🎒",
        "Signs" to "✅ ❌ ❗ ❓ ‼️ ⚠️ 🚫 🔞 🆕 🆓 🆒 🔴 🟠 🟡 🟢 🔵 🟣 ⚪ ⚫ ➡️ ⬅️ ⬆️ ⬇️ ↩️ 🔁 🔔 🔕 🔒 🔑 💡 🔍 ⏰ ⏳ 📅 📌 📎 💰 💸 💳 🛒 📈 📉 📱 💻 ♻️ 1️⃣ 2️⃣ 3️⃣ 4️⃣ 5️⃣ 💮 🆗 🆙 ⭕ ❎ ➕ ➖ ✖️ ♾️ 🔥 📢 🔊 🔇 📷 📝 🗓️ 🏷️ 🛑 🎵 🔝",
    ).map { (n, s) -> n to s.split(" ") }
}
