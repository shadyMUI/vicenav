package com.vicemaps.vicenav.navigation

import java.util.Locale

/** Road names never get an article ("para Via Roma"), because their gender is unknown. */
internal val PortugueseManeuverPhrases = ManeuverPhrases(
    locale = Locale("pt", "BR"),
    ordinal = { n -> "${n}ª" },
    ordinalSpoken = { n ->
        when (n) {
            1 -> "primeira"
            2 -> "segunda"
            3 -> "terceira"
            4 -> "quarta"
            5 -> "quinta"
            6 -> "sexta"
            7 -> "sétima"
            8 -> "oitava"
            9 -> "nona"
            10 -> "décima"
            else -> "${n}ª"
        }
    },

    arriveAt = "Chegada • {0}",
    destination = "Destino",
    stopAt = "Parada • {0}",
    stop = "Parada intermediária",
    walkTo = "A pé até {0}",
    walk = "Siga a pé",
    onFoot = "A pé",
    takeLine = "Pegue {0}",
    takeTransit = "Pegue o transporte",
    takeExitNumber = "Pegue a {0} saída",
    exitNumber = "{0} saída",
    atRoundabout = "Na rotatória",
    roundabout = "Rotatória",
    exitOnto = "Saia para {0}",
    exitRoundabout = "Saia da rotatória",
    keepLeft = "Mantenha-se à esquerda",
    keepRight = "Mantenha-se à direita",
    keepStraight = "Siga em frente",
    exitLeft = "Saia à esquerda",
    exitRight = "Saia à direita",
    takeExit = "Pegue a saída",
    exitCode = "Saída {0}",
    merge = "Junte-se ao trânsito",
    takeRamp = "Pegue o acesso",
    uTurn = "Retorno",
    makeUTurn = "Faça o retorno",
    onto = "Para {0}",
    sharpRight = "Curva acentuada à direita",
    right = "Vire à direita",
    slightRight = "Vire levemente à direita",
    sharpLeft = "Curva acentuada à esquerda",
    left = "Vire à esquerda",
    slightLeft = "Vire levemente à esquerda",
    straight = "Siga em frente",
    getOffAt = "Desça em {0}",
    getOffAfterOne = "Desça em {0} ({1} parada)",
    getOffAfter = "Desça em {0} ({1} paradas)",
    destinationOnRight = "Seu destino está à direita",
    destinationOnLeft = "Seu destino está à esquerda",

    inMetres = "Em {0} metros",
    inOneKilometre = "Em 1 quilômetro",
    inKilometres = "Em {0} quilômetros",
    metres = "{0} metros",
    oneKilometre = "1 quilômetro",
    kilometres = "{0} quilômetros",
    sayInDistance = "{0}, {1}.",

    sayWillArrive = "{0}, você chegará ao seu destino.",
    sayArrived = "Você chegou ao seu destino.",
    sayArrivedRight = "Você chegou ao seu destino, à direita.",
    sayArrivedLeft = "Você chegou ao seu destino, à esquerda.",
    sayWillReachStop = "{0}, você chegará à sua parada.",
    sayReachedStop = "Você chegou à sua parada.",
    sayContinueFor = "Siga em frente por {0}.",
    sayContinueForOn = "Siga em frente por {0} em {1}.",
    sayReroute = "Recalculando a rota.",
    sayCamera = "Radar a {0} metros.",
    sayCameraLimit = "Radar a {0} metros, limite de {1}.",
    sayFasterOneMinute = "Rota mais rápida disponível, economize um minuto.",
    sayFaster = "Rota mais rápida disponível, economize {0} minutos.",

    sayOnto = " para {0}",
    sayOn = " em {0}",
    sayWalkTo = "siga a pé até {0}",
    sayWalk = "siga a pé",
    sayTakeLine = "pegue {0}",
    sayTakeTransit = "pegue o transporte público",
    sayTowards = " em direção a {0}",
    sayRoundaboutExit = "na rotatória, pegue a {0} saída",
    sayEnterRoundabout = "entre na rotatória",
    sayExitRoundabout = "saia da rotatória",
    sayKeepLeft = "mantenha-se à esquerda",
    sayKeepRight = "mantenha-se à direita",
    sayKeepStraight = "siga em frente",
    sayExitCode = "pegue a saída {0}",
    sayExitLeft = "pegue a saída à esquerda",
    sayExitRight = "pegue a saída à direita",
    sayTakeExit = "pegue a saída",
    sayTakeRamp = "pegue o acesso",
    sayMerge = "junte-se ao trânsito",
    sayUTurn = "faça o retorno",
    saySharpRight = "faça uma curva acentuada à direita",
    sayRight = "vire à direita",
    saySlightRight = "vire levemente à direita",
    saySharpLeft = "faça uma curva acentuada à esquerda",
    sayLeft = "vire à esquerda",
    saySlightLeft = "vire levemente à esquerda",
    sayStraight = "siga em frente",
)
