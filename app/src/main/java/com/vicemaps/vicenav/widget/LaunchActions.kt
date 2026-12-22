package com.vicemaps.vicenav.widget

/**
 * Actions of the widget buttons and of the launcher shortcuts (`res/xml/shortcuts.xml`), handled
 * by MainActivity: open the search, or start a route to the saved Home / Work place.
 */
object LaunchActions {
    const val SEARCH = "com.vicemaps.vicenav.action.SEARCH"
    const val HOME = "com.vicemaps.vicenav.action.HOME"
    const val WORK = "com.vicemaps.vicenav.action.WORK"

    val ALL = setOf(SEARCH, HOME, WORK)
}
