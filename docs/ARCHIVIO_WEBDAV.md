# Archivio WebDAV (Android TV)

L'app Android TV legge un proprio spazio **WebDAV** e mostra cartelle, video e
foto: si apre dalla voce **Archivio** del menu, fra la Guida TV e Cerca, e
compare solo quando c'è almeno un archivio abilitato.

L'archivio è **in sola lettura**: l'app fa unicamente `PROPFIND` (per elencare le
cartelle) e `GET` (per aprire video e foto, anche con `Range` per il salto di
posizione nei video). Non esiste nel codice una richiesta che scriva sul server:
`PUT`, `DELETE`, `MKCOL`, `MOVE`, `COPY` e `PROPPATCH` non sono rappresentabili.

L'app tablet non ha la sezione Archivio: ignora il nuovo tipo di sorgente e
continua a funzionare come prima.

## Configurazione (Impostazioni → Archivio)

1. **Impostazioni → Archivio → Aggiungi archivio**.
2. **Nome**: un'etichetta libera, per esempio `NAS di casa`.
3. **Indirizzo**: `https://dav.esempio.test` (o la cartella che contiene i
   file, `https://dav.esempio.test/film`).
4. **Utente** e **Password**: le credenziali Basic del server WebDAV. La
   password è mascherata e si digita con il telecomando e la tastiera di
   sistema.
5. **Prova connessione**: manda un `PROPFIND` sulla radice e dice com'è andata.

Si possono configurare **al massimo tre** archivi. Ogni riga ha il suo
interruttore **Mostra**: spento, l'archivio sparisce dal menu e dalle
Impostazioni non si apre finché non lo si riaccende; i suoi dati restano.
**Rimuovi** chiede conferma.

## Indirizzi ammessi

| Indirizzo | Esito |
| --- | --- |
| `https://dav.esempio.test` | ammesso |
| `http://192.168.1.50` | ammesso (rete privata) |
| `http://dav.esempio.test` | **rifiutato**: `http://` vale solo per la rete privata |
| `ftp://…`, `file://…` | **rifiutato** |

`http://` è ammesso solo per gli indirizzi di **rete privata**: `192.168.x.x`,
`10.x.x.x`, `172.16.x.x` … `172.31.x.x`, e i nomi locali (`nas.local`,
`stanza.lan`). Fuori da lì la richiesta non parte e il motivo compare sotto il
campo.

## Uso

- **Cartelle**: si apre sulla radice. Prima le cartelle, poi i file, in ordine
  alfabetico naturale e senza distinzione fra maiuscole (`clip 2` prima di
  `clip 10`).
- **Cosa si vede**: solo cartelle, video (`mp4`, `m4v`, `mkv`, `avi`, `mov`,
  `webm`, `ts`, `mpg`) e foto (`jpg`, `jpeg`, `png`, `webp`, `gif`, `bmp`).
  Documenti e ogni altro tipo restano nascosti.
- **Lista o icone**: i due pulsanti in alto a destra mostrano quattro quadrati
  e tre righe. La lista è la vista iniziale. L'ultima scelta vale per tutti gli
  archivi e resta anche alla riapertura. Per arrivare ai pulsanti usare Su dalla
  prima riga o Destra dal margine destro, anche in fondo alla cartella. Giù
  riporta alla voce selezionata. In griglia ci sono cinque anteprime per riga,
  con il nome sotto, un simbolo per le cartelle e uno per i video.
- **Navigazione**: OK apre una cartella, Indietro risale di un livello e dalla
  radice esce dalla sezione. In alto il breadcrumb con i nomi delle cartelle e
  il numero di elementi.
- **Più archivi**: si apre l'ultimo usato e il pulsante **Cambia archivio**
  (c'è solo con più di un archivio) permette di passare a un altro.
- **Video**: il player usa **LibVLC integrato**, senza installare VLC sulla TV.
  Successivo e Precedente (`MEDIA_NEXT`/`MEDIA_PREVIOUS`) scorrono i video **della stessa cartella**, a
  fine video si passa al successivo e dopo l'ultimo si torna all'elenco. La
  ripresa riparte da dov'era (chiave stabile da archivio + percorso) e le voci
  dell'archivio **non** compaiono in Riprendi, Preferiti, Cerca e Novità.
- **Foto**: nome, posizione (`3/27`) e comandi spariscono dopo 3 secondi.
  Solo Su/Giù li richiamano per altri 3 secondi. A comandi visibili, Su/Giù
  regolano l'intervallo della presentazione (3, 5, 10 o 30 secondi; inizialmente
  5, la scelta viene salvata). Destra/Sinistra cambiano foto; OK avvia o ferma
  la presentazione, che si arresta sull'ultima foto. Con zoom attivo i banner
  restano nascosti e le quattro frecce spostano l'immagine. Su un'immagine
  trasformata OK ripristina la vista.
- **Ritorno**: sia dalla presentazione sia dallo sfoglio manuale il focus torna
  all'ultima foto o all'ultimo video effettivamente visto, anche fuori schermo.
  La ricerca usa l'URL della voce nella cartella, non l'indice nella coda dei
  soli video o delle sole foto.
- **Foto illeggibili**: un avviso non bloccante e si passa oltre, senza bloccare
  la visione.

## Riproduzione video

Solo `PlaybackSource.Archive` usa LibVLC, per tutti i video della cartella,
compresi MOV, MP4, AVI e MKV. Non è l'estensione a scegliere il motore: Live,
Replay, Film, Serie, M3U e Guida restano su Media3. Le foto continuano ad
aprirsi nel visualizzatore. La possibilità di leggere un singolo file dipende
anche dai codec e dalla risposta del server.

- Al primo avvio effettivo di **ogni video** il titolo in alto a sinistra e la
  barra durano 3 secondi. La pausa, la ripresa e il buffering non ripetono il
  titolo. Su apre il volume, Giù richiama la sola barra: si chiude dopo 5 secondi
  di inattività, non mentre si sceglie in un pannello.
- La legenda è la stessa delle foto: rosso **Z+**, verde **Z−**, giallo rotazione
  antioraria, blu rotazione oraria. Con zoom e barra aperta le frecce spostano il
  video. OK porta alla timeline e da lì Giù ai pulsanti, incluso **Ripristina**.
  A barra chiusa Sinistra/Destra tornano ai salti e OK alla pausa/ripresa.
- **Velocità**: 0,3×, 0,5×, 0,7×, 1×, 1,5× o 2× si applicano subito. In
  **Personalizza**, Sinistra/Destra modificano il valore di 0,1× (da 0,1× a 3×).
  L'anteprima parte 1,5 secondi dopo l'ultima modifica. OK conferma anche subito
  e chiude entrambi i livelli; Indietro annulla e torna alle scelte rapide.
  La conferma vale anche per i successivi video della stessa sessione. Usciti dal
  player, si riparte da 1×.
- Zoom progressivo, rotazione, spostamento e velocità sono **solo dell'Archivio**.
  In Media3 il menu **Formato** conserva Originale, Zoom (ritaglio), 16:9 e 4:3.

## Anteprime e lettura WebDAV

La lista non scarica anteprime. Nella griglia si caricano solo le celle visibili,
con al massimo due decodifiche contemporanee e una cache in RAM da 6 MiB. Non si
salvano foto o fotogrammi su disco. Si campionano le foto sullo stesso GET e
si prova a estrarre un fotogramma con `MediaMetadataRetriever` da un flusso
privato di byte. Le letture per ogni video sono limitate (blocchi da 256 KiB,
massimo 12 richieste di blocco e 2 MiB letti). Se il server non consente il salto,
il codec non è supportato o l'anteprima non è disponibile, resta l'icona del tipo.
Questo non cambia la possibilità di aprire il file con LibVLC.

Il client risolve gli `href` relativi rispetto alla cartella WebDAV, anche se
l'indirizzo salvato non termina con `/`. `ArchiveVideoStream` legge in streaming
senza scaricare prima tutto il file e senza il limite di dimensione delle foto.
LibVLC riceve un descrittore privato in sola lettura, non l'URL o le credenziali.

- Per i salti e la ripresa è preferibile che il server dichiari la dimensione
  (`Content-Length` o `getcontentlength` WebDAV) e supporti `Range` con risposte
  `206` e `Content-Range`. Questo serve anche per gli indici in fondo ai MOV/MP4.
- Se il server ignora `Range` e restituisce `200`, il client salta i byte iniziali:
  l'operazione può essere lenta su file grandi.
- Senza dimensione nota o se Android non offre il descrittore virtuale si tenta
  la lettura sequenziale. In questo caso i salti, la ripresa e i video che
  richiedono accesso all'indice in fondo al file possono non funzionare.

## Credenziali e log

Utente e password sono cifrati con lo **stesso meccanismo** delle credenziali
Xtream (AES-GCM con chiave nel Keystore di Android, Base64 su disco) e non
compaiono mai in chiaro su disco, nei log o nelle righe d'errore.

L'intestazione `Authorization` viaggia **solo** verso l'origine dell'archivio
(stessi schema, host e porta). Un redirect verso un'altra origine viene
rifiutato, anche durante un salto nel video.
Negli indirizzi stampati nei log resta solo lo schema (`https://…`).

## Errori

| Caso | Messaggio |
| --- | --- |
| 401 / 403 | Credenziali non valide |
| 404 | Cartella non trovata / Video non trovato |
| Errore del decoder | Impossibile riprodurre il contenuto |
| Timeout | Il server non ha risposto in tempo |
| Rete assente | Nessuna connessione di rete |
| Indirizzo rifiutato | Indirizzo non consentito |

Ogni errore ha **Riprova**: non ci sono tentativi automatici a raffica.

## Contenuti protetti

La sezione Archivio **non** è integrata con "Contenuti protetti" di questa
versione, e questa PR non la modifica. Oggi funziona così: il PIN protegge
catalogo Xtream, liste M3U e Guide, cioè i dati che l'app scarica dai server
Xtream; le cartelle WebDAV sono un altro insieme di dati, lette una alla volta e
mai salvate, e per questo non passano dal filtro dei contenuti nascosti.

Per portare la stessa protezione all'Archivio servirà:

1. una regola di filtro per **percorso** (`sourceId` + percorso canonico, le
   stesse chiavi `arc_…` già usate per la ripresa), calcolata sull'elenco appena
   letto prima di mostrarlo;
2. l'aggiunta di quella regola all'elenco delle impostazioni di "Contenuti
   protetti", con la stessa sessione bloccata già usata per il catalogo;
3. nessuna modifica al player né al client WebDAV: il filtro sta fra la risposta
   e l'elenco, come oggi per il catalogo.

## Fuori perimetro (versioni successive)

Inserimento dell'archivio dal telefono e relay, documenti e PDF,
integrazione con Riprendi/Preferiti/Cerca, backup dell'archivio.

## Test

- `data/archive/WebDavClientTest`: risposta 207 con `href` codificati e
  relativi, cartelle e file, ordine naturale, estensioni ammesse, 401 e 404,
  `Range` sul `GET`, redirect verso un altro host rifiutato, metodi di scrittura
  non rappresentabili.
- `data/archive/ArchiveVideoStreamTest`: GET autenticati, letture contigue,
  salti avanti e indietro, file oltre 4 GiB, risposte parziali, redirect,
  errori, cancellazione e chiusura.
- `ui/player/PlayerArchiveRoutingTest`: scelta di LibVLC, coda, stop e riapertura
  senza far partire il decoder nativo; nessun ripiego su Media3 se manca
  la configurazione dell'archivio.
- `data/archive/ArchiveAddressTest`: solo `https://`, `http://` solo su rete
  privata, normalizzazione, origine e porta.
- `data/archive/EncryptedArchiveStoreTest`: blob cifrato senza password in
  chiaro, massimo tre archivi, interruttore "Mostra", archivio in uso,
  intervallo della presentazione.
- `ui/archive/ArchiveNavigationTest`: percorso e breadcrumb, separazione di
  video e foto, passi della presentazione, posizione delle foto.
- `ui/archive/ArchiveBrowserTest` e `ui/archive/ArchivePhotoViewerTest`
  (Robolectric): elenco e conteggio, apertura cartella, Indietro che risale e
  che esce, pulsante "Cambia archivio" solo con più archivi, video che apre il
  player con la coda, passaggio lista/griglia, focus per URL, foto avanti/indietro,
  presentazione e timer dei banner con il tempo simulato.
- `ui/archive/ArchiveThumbnailLoaderTest`: preferenza della vista, lettura di una
  foto, cache in memoria. Le letture del video sono in `ArchiveVideoStreamTest`.
- `ui/player/PlayerControlsBarTest`, `PlayerSpeedPanelTest` e `PlaybackSpeedTest`:
  SurfaceView Media3, comandi distinti, conferma e ritardo dell'anteprima.
- `ui/main/VisibleSectionsTest`: la voce del menu c'è solo con almeno un
  archivio abilitato.

I test automatici usano `MockWebServer` e archivi finti. Per verificare la
riproduzione nativa su TV, provare un file per formato, saltare verso la fine e
poi indietro, uscire dopo almeno 30 secondi e verificare la ripresa. Controllare
anche il passaggio al video successivo e il ritorno all'elenco dopo l'ultimo.
