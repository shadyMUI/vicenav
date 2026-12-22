package com.vicemaps.vicenav.navigation

import java.util.Locale

/** Infinitive style, as German navigators speak: "In 300 Metern rechts abbiegen auf Via Roma." */
internal val GermanManeuverPhrases = ManeuverPhrases(
    locale = Locale.GERMANY,
    ordinal = { n -> "$n." },
    // Always feminine, before "Ausfahrt".
    ordinalSpoken = { n ->
        when (n) {
            1 -> "erste"
            2 -> "zweite"
            3 -> "dritte"
            4 -> "vierte"
            5 -> "fünfte"
            6 -> "sechste"
            7 -> "siebte"
            8 -> "achte"
            9 -> "neunte"
            10 -> "zehnte"
            else -> "$n."
        }
    },

    arriveAt = "Ankunft • {0}",
    destination = "Ziel",
    stopAt = "Stopp • {0}",
    stop = "Zwischenstopp",
    walkTo = "Zu Fuß bis {0}",
    walk = "Zu Fuß weiter",
    onFoot = "Zu Fuß",
    takeLine = "{0} nehmen",
    takeTransit = "Bus oder Bahn nehmen",
    takeExitNumber = "{0} Ausfahrt nehmen",
    exitNumber = "{0} Ausfahrt",
    atRoundabout = "Im Kreisverkehr",
    roundabout = "Kreisverkehr",
    exitOnto = "Ausfahrt auf {0}",
    exitRoundabout = "Kreisverkehr verlassen",
    keepLeft = "Links halten",
    keepRight = "Rechts halten",
    keepStraight = "Geradeaus halten",
    exitLeft = "Ausfahrt links",
    exitRight = "Ausfahrt rechts",
    takeExit = "Ausfahrt nehmen",
    exitCode = "Ausfahrt {0}",
    merge = "Einfädeln",
    takeRamp = "Auffahrt nehmen",
    uTurn = "Wenden",
    makeUTurn = "Bitte wenden",
    onto = "Auf {0}",
    sharpRight = "Scharf rechts abbiegen",
    right = "Rechts abbiegen",
    slightRight = "Leicht rechts abbiegen",
    sharpLeft = "Scharf links abbiegen",
    left = "Links abbiegen",
    slightLeft = "Leicht links abbiegen",
    straight = "Geradeaus weiter",
    getOffAt = "Ausstieg: {0}",
    getOffAfterOne = "Ausstieg: {0} ({1} Haltestelle)",
    getOffAfter = "Ausstieg: {0} ({1} Haltestellen)",
    destinationOnRight = "Das Ziel liegt auf der rechten Seite",
    destinationOnLeft = "Das Ziel liegt auf der linken Seite",

    inMetres = "In {0} Metern",
    inOneKilometre = "In einem Kilometer",
    inKilometres = "In {0} Kilometern",
    metres = "{0} Meter",
    oneKilometre = "Einen Kilometer",
    kilometres = "{0} Kilometer",
    sayInDistance = "{0} {1}.",

    sayWillArrive = "{0} ist das Ziel erreicht.",
    sayArrived = "Das Ziel ist erreicht.",
    sayArrivedRight = "Das Ziel ist erreicht. Es liegt auf der rechten Seite.",
    sayArrivedLeft = "Das Ziel ist erreicht. Es liegt auf der linken Seite.",
    sayWillReachStop = "{0} ist der Zwischenstopp erreicht.",
    sayReachedStop = "Der Zwischenstopp ist erreicht.",
    sayContinueFor = "{0} geradeaus weiter.",
    sayContinueForOn = "{0} geradeaus weiter auf {1}.",
    sayReroute = "Route wird neu berechnet.",
    sayCamera = "Blitzer in {0} Metern.",
    sayCameraLimit = "Blitzer in {0} Metern, Tempolimit {1}.",
    sayFasterOneMinute = "Schnellere Route verfügbar, spart eine Minute.",
    sayFaster = "Schnellere Route verfügbar, spart {0} Minuten.",

    sayOnto = " auf {0}",
    sayWalkTo = "zu Fuß weiter bis {0}",
    sayWalk = "zu Fuß weiter",
    sayTakeLine = "{0} nehmen",
    sayTakeTransit = "Bus oder Bahn nehmen",
    sayTowards = " Richtung {0}",
    sayRoundaboutExit = "im Kreisverkehr die {0} Ausfahrt nehmen",
    sayEnterRoundabout = "in den Kreisverkehr einfahren",
    sayExitRoundabout = "den Kreisverkehr verlassen",
    sayKeepLeft = "links halten",
    sayKeepRight = "rechts halten",
    sayKeepStraight = "geradeaus halten",
    sayExitCode = "Ausfahrt {0} nehmen",
    sayExitLeft = "die Ausfahrt links nehmen",
    sayExitRight = "die Ausfahrt rechts nehmen",
    sayTakeExit = "die Ausfahrt nehmen",
    sayTakeRamp = "die Auffahrt nehmen",
    sayMerge = "einfädeln",
    sayUTurn = "wenden",
    saySharpRight = "scharf rechts abbiegen",
    sayRight = "rechts abbiegen",
    saySlightRight = "leicht rechts abbiegen",
    saySharpLeft = "scharf links abbiegen",
    sayLeft = "links abbiegen",
    saySlightLeft = "leicht links abbiegen",
    sayStraight = "geradeaus weiter",
)
