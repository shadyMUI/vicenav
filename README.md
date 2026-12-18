# ViceNav

Navigatore turn-by-turn per Android con estetica Vice City / GTA 6: mappa MapLibre, routing OSRM/Valhalla, mappe offline, navigazione in background con notifica e widget, ricerca Photon, guida vocale in italiano e 26 icone POI personalizzate.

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
- 26 categorie di icone POI (rosa, pittogramma bianco) e scheda dettagli con foto (Wikimedia Commons per nome e nei dintorni, oppure foto di strada Panoramax per negozi e attività), informazioni (Wikipedia e OpenStreetMap: indirizzo, orari, telefono, sito) e recensioni open data (Mangrove).
- Ricerca Photon con chip rapide (carburante, parcheggio, cibo, bar, riparazioni), ricerca vocale e destinazioni recenti.
- Navigazione turn-by-turn: banner manovra, corsie, indicazioni vocali TTS in italiano, soglie 500/200/50 m, reroute automatico.
- Quattro modi di viaggio: auto, mezzi pubblici (bus, metro, treni), a piedi e bici.
- Filtri auto "Evita pedaggi" e "Evita autostrade" nel riepilogo del percorso, prima di partire (routing Valhalla).
- Percorsi alternativi, tappe intermedie e panoramica del percorso.
- Mappe offline solo mappa e POI: scegli un'area col cerchio al centro, sposta la mappa, scegli il raggio (1-10 km) e scarica; senza rete la mappa resta visibile nell'area scaricata.
- Navigazione in background: durante la navigazione resta attiva anche con app chiusa o telefono bloccato, con notifica personalizzata visibile sullo schermo di blocco e widget home (manovra, ETA, distanza).
- Schermo sempre acceso solo durante la navigazione.
- Condivisione dell'ETA tramite link OpenStreetMap.
- GPS reale o guida simulata, impostazioni per tema, voce e icone POI.
- 72 unit test.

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
- Routing auto con filtri pedaggi/autostrade: FOSSGIS Valhalla (`valhalla1.openstreetmap.de`)
- Routing piedi e bici: FOSSGIS (`routing.openstreetmap.de`)
- Mezzi pubblici: Transitous (`api.transitous.org`) per tutta l'Italia
- Dettagli POI: OSM API (`api.openstreetmap.org`)
- Foto POI: Wikimedia Commons (`commons.wikimedia.org`) e Panoramax (`api.panoramax.xyz`)
- Info POI: Wikipedia in italiano (`it.wikipedia.org`)
- Recensioni POI: Mangrove (`api.mangrove.reviews`), open data senza chiave
- Tile offline: le tile passano da un proxy locale (`127.0.0.1`) che serve prima la cache su disco

Sono servizi demo senza garanzia di disponibilita'.

## Struttura

- `app/src/main/java/com/vicemaps/vicenav/` - codice Kotlin (mappa, routing, navigazione, ricerca, UI Compose)
- `app/src/main/assets/themes/` - stili MapLibre giorno/notte
- `app/src/test/` - unit test
- `tools/` - script per generare gli stili mappa e `check_transit_coverage.py` per verificare la copertura Transitous nei capoluoghi di provincia
- `screenshots/` - schermate dell'app e icone POI

## Limitazioni note

- Solo italiano.
- Offline solo per mappa e POI: il calcolo dei percorsi richiede la rete.
- I filtri pedaggi/autostrade valgono solo per l'auto e per tratte fino a 1500 km (limite del server Valhalla pubblico).
- Niente traffico in tempo reale o limite di velocita' strada.
- I mezzi pubblici usano Transitous, senza tappe intermedie: treni e autobus a lunga percorrenza funzionano in tutta Italia, i mezzi urbani solo dove Transitous ha feed locali (copertura variabile tra citta').
- Foto, info Wikipedia e recensioni dipendono dai dati aperti disponibili vicino al POI: molte attivita' non hanno foto o recensioni.
