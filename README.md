# ViceNav

Navigatore turn-by-turn per Android con estetica Vice City / GTA 6: mappa MapLibre, percorsi in auto, a piedi, in bici e con i mezzi, mappe, ricerca e percorsi offline, guida in background con notifica e widget, interfaccia e voce in italiano, inglese, spagnolo, francese, tedesco e portoghese. Gratis, senza account, senza chiavi API e senza tracciamento.

![Navigazione](screenshots/app/04_navigazione.png)

## Scaricare l'APK

- Sito: <https://shadymui.github.io/vicenav/>
- File diretto: [`vicenav-debug.apk`](https://github.com/shadyMUI/vicenav/releases/download/v1.0.0-debug/vicenav-debug.apk) (versione 1.4.0, circa 58 MB)

Serve Android 8.0 o superiore. È una build debug per installazione manuale: sul telefono va consentita l'installazione da origini sconosciute.

## Funzioni

**Mappa**
- Temi giorno, notte e automatico in base all'ora; livelli standard, satellite, trasporti e bici; edifici 3D alla loro altezza reale (disattivabili).
- 26 categorie di icone POI, scala metrica, bussola, animazione della camera attivabile o meno.

**Ricerca**
- Risultati mentre scrivi, anche con errori di battitura, per nome o per categoria ("cibo", "farmacia"), con pin sulla mappa e "Cerca in questa zona".
- Filtri "Più vicini" e "Aperto ora", ricerca vocale, ricerche e destinazioni recenti, Casa, Lavoro e luoghi salvati (rinominabili).
- Scheda luogo con foto, Wikipedia, indirizzo, orari, telefono, sito e recensioni open data.
- Le categorie si cercano nella lingua dell'app: "Apotheke", "boulangerie", "gasolinera".
- Apre link `geo:`, `google.navigation:`, OpenStreetMap e Google Maps, coordinate e testi condivisi da altre app. I link brevi `maps.app.goo.gl` non contengono la posizione e non sono supportati.

**Percorsi**
- Auto, mezzi pubblici, piedi e bici; alternative, tappe intermedie, panoramica, filtri "Evita pedaggi" e "Evita autostrade".
- Salita e discesa per piedi e bici, meteo previsto all'arrivo.

**Guida**
- Banner con manovra, corsie, uscite e manovra successiva; voce completa, breve o muta, con volume regolabile.
- Limite di velocità con avviso, autovelox, ricalcolo automatico, proposta di un percorso più veloce, parcheggi vicino alla destinazione, ricerca lungo il percorso.
- Avviso se il segnale GPS si perde; un viaggio interrotto si può riprendere.
- Continua in background con notifica, schermata di blocco e widget; scorciatoie per Cerca, Casa e Lavoro.
- Cronologia viaggi con statistiche, salvata solo sul telefono; condivisione dell'arrivo previsto.
- GPS reale oppure guida simulata.

**Lingue**
- Italiano, inglese, spagnolo, francese, tedesco e portoghese (brasiliano): testi, frasi della voce, orari, numeri e date. Di base segue la lingua del telefono; si cambia dalle impostazioni. Con un telefono in un'altra lingua l'app è in inglese.

**Offline**
- Scarichi un'area da 1 a 10 km di raggio: senza rete restano mappa, POI, ricerca nell'area e calcolo del percorso (approssimato, segnalato in app).

## Compilare

Requisiti: JDK 17, Android SDK 36.

```bash
./gradlew testDebugUnitTest lintDebug assembleDebug
```

L'APK viene creato in `app/build/outputs/apk/debug/app-debug.apk`. I test unitari sono 326.

## Servizi esterni

Nessuna chiave API. L'app contatta solo questi servizi pubblici e gratuiti, inviando ciò che serve alla richiesta (testo cercato, coordinate, tratto di percorso):

| Uso | Servizio |
| --- | --- |
| Mappa e POI | OpenFreeMap (`tiles.openfreemap.org`) |
| Satellite | Esri World Imagery (`server.arcgisonline.com`) |
| Livello trasporti | OpenRailwayMap (`tiles.openrailwaymap.org`) |
| Livello bici | CyclOSM (`tile-cyclosm.openstreetmap.fr`) |
| Ricerca | Photon (`photon.komoot.io`) |
| Ricerca di riserva, autovelox | Nominatim (`nominatim.openstreetmap.org`), massimo una richiesta al secondo, con cache |
| Percorsi auto | OSRM (`router.project-osrm.org`) |
| Filtri pedaggi/autostrade, limiti di velocità | Valhalla FOSSGIS (`valhalla1.openstreetmap.de`) |
| Percorsi a piedi e in bici | FOSSGIS (`routing.openstreetmap.de`) |
| Mezzi pubblici | Transitous (`api.transitous.org`) |
| Dettagli e orari dei luoghi | OSM API (`api.openstreetmap.org`) |
| Foto | Wikimedia Commons (`commons.wikimedia.org`), Panoramax (`api.panoramax.xyz`) |
| Informazioni | Wikipedia nella lingua dell'app, con quella italiana di riserva (`it.wikipedia.org`, `en.wikipedia.org`...) |
| Recensioni | Mangrove (`api.mangrove.reviews`) |
| Altitudine e meteo | Open-Meteo (`api.open-meteo.com`) |

Sono servizi senza garanzia di disponibilità. Le tile passano da un proxy locale (`127.0.0.1`) che usa prima la cache su disco. La ricerca vocale e la voce usano i motori installati sul telefono.

## Limitazioni note

- Niente traffico in tempo reale: non esiste una fonte gratuita e senza chiave. Il "percorso più veloce" confronta tempi stimati, non il traffico.
- Autovelox: solo quelli restituiti da Nominatim, che è una parte di quelli presenti in OpenStreetMap. L'assenza di un avviso non significa che non ci siano controlli.
- Limiti di velocità, orari, foto e recensioni dipendono dai dati aperti disponibili e possono mancare o essere vecchi.
- Il percorso offline è approssimato: non conosce tutti i divieti di svolta e funziona solo dentro l'area scaricata.
- Filtri pedaggi/autostrade solo in auto, fino a 1500 km.
- Mezzi pubblici senza tappe intermedie; la copertura urbana varia da città a città.
- Le informazioni Wikipedia possono essere in italiano se l'articolo non esiste nella lingua scelta.
- La voce parla nella lingua scelta solo se il telefono ha quella voce installata.
- Da Android 14 la guida simulata senza permesso di posizione non continua in background (regola di sistema).

## Struttura

- `app/src/main/java/com/vicemaps/vicenav/` - codice Kotlin (mappa, routing, navigazione, ricerca, offline, UI Compose)
- `app/src/main/assets/themes/` - stili MapLibre giorno/notte
- `app/src/test/` - unit test
- `download-site/` - sito di download
- `tools/site-i18n/` - testi del sito nelle sei lingue; le pagine si generano con `python tools/site-i18n/build.py`
- `tools/site-art/` - illustrazioni del sito, disegnate in codice (`python tools/site-art/build.py`)
- `tools/` - script per gli stili mappa e per la copertura Transitous
- `screenshots/` - schermate dell'app e icone POI
