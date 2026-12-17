# ViceNav

Navigatore turn-by-turn per Android con estetica Vice City / GTA 6: mappa MapLibre, routing OSRM, ricerca Photon, guida vocale in italiano e 26 icone POI personalizzate.

![Navigazione](screenshots/app/04_navigazione.png)

## Download APK

L'APK pronto da installare e' nella sezione [Releases](../../releases/latest):

- `ViceNav-v1.1.0.apk` (build debug, Android 8.0 o superiore)
- Sul telefono va abilitata l'installazione da origini sconosciute.

## Funzioni

- Mappa MapLibre con temi Vice Day / Vice Night e tema automatico in base all'ora.
- Nomi di citta', quartieri e vie con gerarchia e comparsa progressiva in base allo zoom.
- Bussola con lancetta rosa (nord) / bianca che ruota in tempo reale e pallino posizione orientato come il telefono da fermo.
- Navigazione bloccata sul veicolo: pallino sempre rivolto in avanti e mappa che segue; puoi spostarti liberamente e riagganciare con il pulsante della posizione.
- 26 categorie di icone POI (rosa, pittogramma bianco) e scheda dettagli con telefono, sito e orari da OpenStreetMap.
- Ricerca Photon con chip rapide (carburante, parcheggio, cibo, bar, riparazioni), ricerca vocale e destinazioni recenti.
- Navigazione turn-by-turn: banner manovra, corsie, indicazioni vocali TTS in italiano, soglie 500/200/50 m, reroute automatico.
- Quattro modi di viaggio: auto, mezzi pubblici (bus, metro, treni), a piedi e bici.
- Percorsi alternativi, tappe intermedie e panoramica del percorso.
- Condivisione dell'ETA tramite link OpenStreetMap.
- GPS reale o guida simulata, impostazioni per tema, voce e icone POI.
- 56 unit test.

## Compilare

Requisiti: JDK 17, Android SDK 36.

```bash
./gradlew testDebugUnitTest assembleDebug
```

L'APK viene creato in `app/build/outputs/apk/debug/app-debug.apk`. In alternativa aprire il progetto in Android Studio.

## Servizi esterni

L'app non richiede chiavi API. Usa servizi pubblici e gratuiti:

- Tile mappa: OpenFreeMap (`tiles.openfreemap.org`)
- Ricerca e geocodifica: Photon (`photon.komoot.io`)
- Routing auto: OSRM demo (`router.project-osrm.org`)
- Routing piedi e bici: FOSSGIS (`routing.openstreetmap.de`)
- Mezzi pubblici: Transitous (`api.transitous.org`)
- Dettagli POI: OSM API (`api.openstreetmap.org`)

Sono servizi demo senza garanzia di disponibilita'.

## Struttura

- `app/src/main/java/com/vicemaps/vicenav/` - codice Kotlin (mappa, routing, navigazione, ricerca, UI Compose)
- `app/src/main/assets/themes/` - stili MapLibre giorno/notte
- `app/src/test/` - unit test
- `tools/` - script per generare gli stili mappa
- `screenshots/` - schermate dell'app e icone POI

## Limitazioni note

- Solo italiano.
- Nessun funzionamento offline, nessun servizio in background.
- Niente traffico in tempo reale, limite di velocita' strada o opzioni evita pedaggi/autostrade.
- I mezzi pubblici funzionano solo dove Transitous ha orari aperti, senza tappe intermedie.
