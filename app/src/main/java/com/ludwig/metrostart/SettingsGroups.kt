package com.ludwig.metrostart

/**
 * Groups the settings list into categories (Ludwig, Dec 15: "too much section").
 * The settings page first lists these categories; tapping one shows only its settings.
 * Matching is by the setting's title. A title not listed here falls into the last
 * category, so no setting can ever disappear.
 */
object SettingsGroups {

    class Group(val name: String, val summary: String, val titles: Set<String>)

    @JvmField
    val GROUPS: List<Group> = listOf(
        Group("theme", "accent colour, background, tile style, grid, dock, animations, icons", setOf(
            "colour from album cover", "material you accent", "accent colour", "background",
            "tile style", "tile corners", "app list tiles", "amoled black", "tile transparency", "tile colours",
            "clear custom tile colours", "icons", "line icons", "icon pack", "thin tile font",
            "tiles per row", "grid gap", "dock", "dock style", "app list order", "most used apps", "hidden apps",
            "live tile motion", "live tile animation", "tile turn animation",
            "background parallax", "slide time", "lock start screen", "undo last tile change", "reset start screen")),
        Group("tiles", "photos, people, weather, teams, clock, widgets", setOf(
            "photos tile", "photos folder", "arcade tile", "dot battery tile", "steps tile", "people tile", "weather tile", "my teams tile",
            "clock tile", "clock background", "battery & volume tile", "widget tile", "home assistant", "immich")),
        Group("music", "now playing tile, buttons, album covers, glance", setOf(
            "now playing tile", "music buttons", "album covers", "glance screen")),
        Group("notifications", "notifications tile, on tiles, counts", setOf(
            "notifications tile", "notifications on tiles", "notification counts")),
        Group("weather & calendar", "city, temperature, calendar on the clock", setOf(
            "weather city", "temperature", "calendar on the clock")),
        Group("backup", "back up and restore, google drive", setOf(
            "back up layout", "back up to Google Drive", "restore from Google Drive",
            "share backup", "restore layout")),
        Group("about & updates", "updates, default home app, about", setOf(
            "default home app", "check for updates", "about")),
    )

    /** Shown on the first page too, so a crash note is never hidden in a category. */
    private val ON_TOP = setOf("safe mode", "last error")

    fun groupOf(title: String?): String {
        val t = title ?: return GROUPS.last().name
        return GROUPS.firstOrNull { t in it.titles }?.name ?: GROUPS.last().name
    }

    /** Whether the setting [title] belongs on the page for [category] (null = first page). */
    @JvmStatic
    fun shows(category: String?, title: String?): Boolean {
        if (category == null) return title != null && title in ON_TOP
        if (title != null && title in ON_TOP) return false
        return groupOf(title) == category
    }

    /** A saved category name that still exists, else null (first page). */
    @JvmStatic
    fun valid(category: String?): String? = GROUPS.firstOrNull { it.name == category }?.name
}
