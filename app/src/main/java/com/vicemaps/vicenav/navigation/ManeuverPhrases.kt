package com.vicemaps.vicenav.navigation

import java.util.Locale

/**
 * Words used by [PhraseManeuverFormatter] in one language. `{0}` and `{1}` are filled at runtime.
 * Banner texts start with a capital letter and are short; `say…` texts are spoken, start with a
 * small letter (they follow "In 300 metres, ") and have no final full stop.
 */
internal class ManeuverPhrases(
    val locale: Locale,
    /** Exit number shown on screen: 3 → "3rd". */
    val ordinal: (Int) -> String,
    /** Exit number read aloud: 3 → "3rd" or "third". */
    val ordinalSpoken: (Int) -> String = ordinal,

    // Banner
    val arriveAt: String,
    val destination: String,
    val stopAt: String,
    val stop: String,
    val walkTo: String,
    val walk: String,
    val onFoot: String,
    val takeLine: String,
    val takeTransit: String,
    val takeExitNumber: String,
    val exitNumber: String,
    val atRoundabout: String,
    val roundabout: String,
    val exitOnto: String,
    val exitRoundabout: String,
    val keepLeft: String,
    val keepRight: String,
    val keepStraight: String,
    val exitLeft: String,
    val exitRight: String,
    val takeExit: String,
    /** Motorway exit code, "Exit 12B". */
    val exitCode: String,
    val merge: String,
    val takeRamp: String,
    val uTurn: String,
    val makeUTurn: String,
    /** The road to take, when the arrow already shows the direction: "Onto Via Roma". */
    val onto: String,
    val sharpRight: String,
    val right: String,
    val slightRight: String,
    val sharpLeft: String,
    val left: String,
    val slightLeft: String,
    val straight: String,
    val getOffAt: String,
    /** Stop name and number of stops, for one stop and for more. */
    val getOffAfterOne: String,
    val getOffAfter: String,
    val destinationOnRight: String,
    val destinationOnLeft: String,

    // Voice: distances
    val inMetres: String,
    val inOneKilometre: String,
    val inKilometres: String,
    val metres: String,
    val oneKilometre: String,
    val kilometres: String,
    /** Distance as from [inMetres], then the action. */
    val sayInDistance: String,

    // Voice: whole sentences
    val sayWillArrive: String,
    val sayArrived: String,
    val sayArrivedRight: String,
    val sayArrivedLeft: String,
    val sayWillReachStop: String,
    val sayReachedStop: String,
    /** Distance as from [metres], then the road. */
    val sayContinueFor: String,
    val sayContinueForOn: String,
    val sayReroute: String,
    val sayCamera: String,
    val sayCameraLimit: String,
    val sayFasterOneMinute: String,
    val sayFaster: String,

    // Voice: actions
    /** Added after an action, with its leading space: " onto Via Roma". */
    val sayOnto: String,
    /** Same after "keep left / right / straight" , "merge", "U-turn" and "continue straight", when the language needs other words. */
    val sayOn: String = sayOnto,
    val sayWalkTo: String,
    val sayWalk: String,
    val sayTakeLine: String,
    val sayTakeTransit: String,
    /** Added after a line, with its leading space: " towards Porta Nuova". */
    val sayTowards: String,
    val sayRoundaboutExit: String,
    val sayEnterRoundabout: String,
    val sayExitRoundabout: String,
    val sayKeepLeft: String,
    val sayKeepRight: String,
    val sayKeepStraight: String,
    val sayExitCode: String,
    val sayExitLeft: String,
    val sayExitRight: String,
    val sayTakeExit: String,
    val sayTakeRamp: String,
    val sayMerge: String,
    val sayUTurn: String,
    val saySharpRight: String,
    val sayRight: String,
    val saySlightRight: String,
    val saySharpLeft: String,
    val sayLeft: String,
    val saySlightLeft: String,
    val sayStraight: String,
)
