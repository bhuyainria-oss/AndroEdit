package com.androedit.model

/** Which sample pictures show a template before the user has chosen any. The first letter says what shape they were drawn in. */
object Samples {
    private val own = mapOf(
        "beat-cuts" to "t_stage t_city t_skate t_leap t_road",
        "slow-diary" to "p_coffee p_meadow p_lake p_forest p_balloons",
        "hero-shot" to "t_bike t_peaks",
        "travel-log" to "w_balloons w_street w_beach w_dunes w_lake w_peaks",
        "product" to "t_product t_product2 t_product3 t_product4",
        "glitch-drop" to "t_leap t_city t_road t_stage t_road t_leap t_city t_stage",
        "before-after" to "q_before q_after",
        "photo-story" to "t_balloons t_meadow t_lake t_coffee t_beach t_dunes t_aurora t_peaks",
        "title-sequence" to "c_peaks c_aurora c_forest c_dunes c_lake",
        "neon-run" to "t_city t_road t_stage t_leap",
        "sunny-day" to "t_fruit t_beach t_balloons t_meadow",
        "sports-hype" to "w_track w_hoop w_bike w_skate w_hoop w_track w_skate w_bike w_hoop",
        "recipe" to "p_pasta p_board p_pan p_ramen p_pasta",
        "old-reel" to "r_train r_ship r_street",
    ).plus(MoreTemplates.scenes).mapValues { it.value.split(' ') }
    private val tall = listOf("t_peaks", "t_beach", "t_balloons", "t_city", "t_lake", "t_dunes")
    private val near = listOf("p_balloons", "p_lake", "p_coffee", "p_meadow", "p_forest")
    private val wide = listOf("w_peaks", "w_beach", "w_balloons", "w_lake", "w_dunes")

    fun scenes(t: Template): List<String> = own[t.id] ?: t.project.aspect.let { if (it < 0.7f) tall else if (it < 1.2f) near else wide }

    /** Every picture that is used, so that a test can check they are all there. */
    val all get() = (own.values.flatten() + tall + near + wide).toSet()

    /** The template filled with samples. Places that would stand still get a slow zoom, as real clips move by themselves. */
    fun fill(t: Template, picture: (String) -> Clip): Project {
        val names = scenes(t)
        val known = HashMap<String, Clip>()
        val filled = t.fill(List(t.slots) { i -> known.getOrPut(names[i % names.size]) { picture(names[i % names.size]) } })
        return filled.copy(clips = filled.clips.mapIndexed { i, c ->
            if (c.poses.isNotEmpty() || c.place != null) c
            else c.copy(poses = listOf(1f, 1.1f).let { if (i % 2 == 0) it else it.reversed() }.mapIndexed { k, z -> Pose(if (k == 0) c.startMs else c.endMs, size = z) })
        })
    }
}
