package com.vicemaps.vicenav.navigation

import java.util.Locale

/**
 * Road names follow "sur", "direction" or "jusqu'à", which need no article and no elision whatever
 * the name is. Exit numbers are feminine ("la sortie").
 */
internal val FrenchManeuverPhrases = ManeuverPhrases(
    locale = Locale.FRANCE,
    ordinal = { n -> if (n == 1) "1re" else "${n}e" },
    ordinalSpoken = { n ->
        when (n) {
            1 -> "première"
            2 -> "deuxième"
            3 -> "troisième"
            4 -> "quatrième"
            5 -> "cinquième"
            6 -> "sixième"
            7 -> "septième"
            8 -> "huitième"
            9 -> "neuvième"
            10 -> "dixième"
            else -> "${n}e"
        }
    },

    arriveAt = "Arrivée • {0}",
    destination = "Destination",
    stopAt = "Étape • {0}",
    stop = "Étape",
    walkTo = "À pied jusqu'à {0}",
    walk = "Continuez à pied",
    onFoot = "À pied",
    takeLine = "Prenez la ligne {0}",
    takeTransit = "Prenez les transports",
    takeExitNumber = "Prenez la {0} sortie",
    exitNumber = "{0} sortie",
    atRoundabout = "Au rond-point",
    roundabout = "Rond-point",
    exitOnto = "Sortez sur {0}",
    exitRoundabout = "Sortez du rond-point",
    keepLeft = "Serrez à gauche",
    keepRight = "Serrez à droite",
    keepStraight = "Continuez tout droit",
    exitLeft = "Sortez à gauche",
    exitRight = "Sortez à droite",
    takeExit = "Prenez la sortie",
    exitCode = "Sortie {0}",
    merge = "Insérez-vous",
    takeRamp = "Prenez la bretelle",
    uTurn = "Demi-tour",
    makeUTurn = "Faites demi-tour",
    onto = "Sur {0}",
    sharpRight = "Tournez franchement à droite",
    right = "Tournez à droite",
    slightRight = "Tournez légèrement à droite",
    sharpLeft = "Tournez franchement à gauche",
    left = "Tournez à gauche",
    slightLeft = "Tournez légèrement à gauche",
    straight = "Continuez tout droit",
    getOffAt = "Descendez à {0}",
    getOffAfterOne = "Descendez à {0} ({1} arrêt)",
    getOffAfter = "Descendez à {0} ({1} arrêts)",
    destinationOnRight = "Votre destination est sur la droite",
    destinationOnLeft = "Votre destination est sur la gauche",

    inMetres = "Dans {0} mètres",
    inOneKilometre = "Dans 1 kilomètre",
    inKilometres = "Dans {0} kilomètres",
    metres = "{0} mètres",
    oneKilometre = "1 kilomètre",
    kilometres = "{0} kilomètres",
    sayInDistance = "{0}, {1}.",

    sayWillArrive = "{0}, vous arriverez à destination.",
    sayArrived = "Vous êtes arrivé à destination.",
    sayArrivedRight = "Vous êtes arrivé à destination, sur la droite.",
    sayArrivedLeft = "Vous êtes arrivé à destination, sur la gauche.",
    sayWillReachStop = "{0}, vous arriverez à votre étape.",
    sayReachedStop = "Vous êtes arrivé à votre étape.",
    sayContinueFor = "Continuez tout droit pendant {0}.",
    sayContinueForOn = "Continuez tout droit sur {1} pendant {0}.",
    sayReroute = "Recalcul de l'itinéraire.",
    sayCamera = "Radar dans {0} mètres.",
    sayCameraLimit = "Radar dans {0} mètres, vitesse limitée à {1}.",
    sayFasterOneMinute = "Itinéraire plus rapide disponible, vous gagnez une minute.",
    sayFaster = "Itinéraire plus rapide disponible, vous gagnez {0} minutes.",

    sayOnto = " sur {0}",
    sayOn = " sur {0}",
    sayWalkTo = "marchez jusqu'à {0}",
    sayWalk = "continuez à pied",
    sayTakeLine = "prenez la ligne {0}",
    sayTakeTransit = "prenez les transports en commun",
    sayTowards = ", direction {0}",
    sayRoundaboutExit = "au rond-point, prenez la {0} sortie",
    sayEnterRoundabout = "entrez dans le rond-point",
    sayExitRoundabout = "sortez du rond-point",
    sayKeepLeft = "serrez à gauche",
    sayKeepRight = "serrez à droite",
    sayKeepStraight = "continuez tout droit",
    sayExitCode = "prenez la sortie {0}",
    sayExitLeft = "prenez la sortie à gauche",
    sayExitRight = "prenez la sortie à droite",
    sayTakeExit = "prenez la sortie",
    sayTakeRamp = "prenez la bretelle",
    sayMerge = "insérez-vous dans la circulation",
    sayUTurn = "faites demi-tour",
    saySharpRight = "tournez franchement à droite",
    sayRight = "tournez à droite",
    saySlightRight = "tournez légèrement à droite",
    saySharpLeft = "tournez franchement à gauche",
    sayLeft = "tournez à gauche",
    saySlightLeft = "tournez légèrement à gauche",
    sayStraight = "continuez tout droit",
)
