# FelixVisionPlayer · Android TV (`apps/android-tv`)

Applicazione Android TV nativa di FelixVisionPlayer, in Kotlin e Jetpack Compose for TV.
Copre **progetto, client Xtream, archiviazione sicura, accesso e abbinamento remoto
(PR1), cataloghi, preferiti e impostazioni (PR2), player live/VOD con avanzamento (PR3),
"Continua a guardare", Guida TV segnaposto e ricerca locale (PR4)**.
Dopo l'accesso si apre il catalogo; ogni contenuto avviabile apre il player a tutto
schermo.

- `applicationId`: `it.felixvision.tv`
- nome visualizzato: **FelixVP**
- `minSdk` 26, `compileSdk`/`targetSdk` 37
- modulo unico `:app`, progetto Gradle autonomo (non fa parte della build npm della radice)

---

## 1. Requisiti

- **Android Studio stabile** (con l'SDK Platform 37 installato).
- **JDK incluso in Android Studio**: non serve installare un JDK a parte. Da terminale,
  sul Mac, si usa il JDK di Android Studio tramite `JAVA_HOME` (vedi sotto).
- Per l'installazione: una Android TV con **debug ADB via rete** attivo.

Esempio di `JAVA_HOME` su macOS (adattare la versione di Android Studio installata):

```bash
export JAVA_HOME="/Applications/Android Studio.app/Contents/jbr/Contents/Home"
export PATH="$JAVA_HOME/bin:$PATH"
```

Verifica rapida:

```bash
java -version   # deve stampare la versione del JDK di Android Studio (17 o superiore)
```

---

## 2. Comandi sul Mac

Tutti i comandi vanno eseguiti dalla cartella dell'app:

```bash
cd apps/android-tv
```

Test unitari (JVM, nessun emulatore):

```bash
./gradlew test
```

Build dell'APK di debug:

```bash
./gradlew assembleDebug
```

Controllo statico Android Lint:

```bash
./gradlew lint
```

Tutti e tre insieme, come nella verifica finale:

```bash
./gradlew test assembleDebug lint
```

**Percorso dell'APK prodotto:**

```text
apps/android-tv/app/build/outputs/apk/debug/app-debug.apk
```

Se Gradle non parte per permessi, rendere eseguibile il wrapper:

```bash
chmod +x gradlew
```

---

## 3. Installazione sulla TV con `adb` via rete

1. Sulla TV aprire **Impostazioni → Informazioni / Info** e premere 7 volte su **Build**
   (o **Versione**) per attivare le **Opzioni sviluppatore**.
2. In **Impostazioni → Opzioni sviluppatore** attivare:
   - **Debug ADB** (o "Debug USB");
   - **Debug di rete** / **ADB via rete** (il nome varia per marca: su Google TV è
     "Debug ADB", su Android TV "Debug di rete").
3. Annotare l'indirizzo IP della TV (Impostazioni → Rete e Internet → stato della rete).
4. Dal Mac, sulla stessa rete:

```bash
adb connect 192.168.1.50:5555      # sostituire con l'IP della TV
adb devices                        # la TV deve comparire come "device"

adb install -r apps/android-tv/app/build/outputs/apk/debug/app-debug.apk
```

5. L'app compare nella riga delle app della home TV con il nome **FelixVP**.

Installazione e avvio in un solo passaggio:

```bash
adb install -r app/build/outputs/apk/debug/app-debug.apk &&
adb shell am start -n it.felixvision.tv/.MainActivity
```

Per interrompere la connessione: `adb disconnect 192.168.1.50:5555`.

---

## 4. Cambiare `PAIRING_RELAY_URL`

L'indirizzo del servizio di abbinamento è un campo `BuildConfig`, non una costante
sparsa nel codice. Si modifica in:

```text
apps/android-tv/app/build.gradle.kts
```

```kotlin
defaultConfig {
    buildConfigField(
        "String",
        "PAIRING_RELAY_URL",
        "\"https://felixvision-pairing-relay.manganiellofelice.workers.dev\"",
    )
}
```

Valore attuale: `https://felixvision-pairing-relay.manganiellofelice.workers.dev`.

Per puntare a un altro deployment (per esempio uno staging) basta sostituire la stringa,
**mantenendo le virgolette escapate** `\"…\"` (il valore è un literal Java), poi:

```bash
./gradlew assembleDebug
```

Il QR mostrato dalla TV codifica esattamente `<PAIRING_RELAY_URL>/?code=<PIN>`, quindi
un cambio di indirizzo si riflette subito su QR, chiamate `/api/pair/*`, `/api/rubrica/*`
e `/healthz`.

---

## 5. Come è organizzata l'app

```text
app/src/main/java/it/felixvision/tv/
├── AppContainer.kt            costruzione manuale delle dipendenze (nessun framework DI)
├── FvpApplication.kt          container di processo + health check del relay all'avvio
├── MainActivity.kt            Compose for TV + permesso di rete locale (Android 17)
├── core/                      orologio, JSON, unico OkHttpClient, log
├── data/xtream/               normalizzazione indirizzo, client Xtream, modelli
├── data/pairing/              client del relay, macchina a stati dell'abbinamento
├── data/store/                cifrario Keystore AES-GCM, DataStore, archivio credenziali
├── data/catalog/              modelli tolleranti, client sequenziale, cache 24h
├── data/favorites/            DataStore dei preferiti per server+utente
├── data/archive/              archivi WebDAV, credenziali, elenchi, foto e letture video con Range
├── data/playback/             URL Xtream, redazione credenziali, coda episodi, zapping, formato live, cane da guardia
├── data/progress/             archivio avanzamento e regole 30 s / 90% (DataStore)
├── data/images/               ImageLoader Coil 3 con client dedicato (max 4, 200 MB) e header copertine
├── player/                    solo TV: zapping, preferenze e descrittore video dell’Archivio WebDAV
├── vpn/                       VPN WireGuard: canale cifrato col telefono, relay, parser, archivio, controller
└── ui/                        tema, controlli TV, QR, cataloghi, player e impostazioni
```

### Rete (protezioni anti-blocco)

Un solo `OkHttpClient` per tutta l'app:

- massimo **4 richieste contemporanee per host** e 8 in totale (dispatcher);
- **timeout di connessione 10 s** e **lettura 20 s**;
- **nessun retry automatico** su errori del server (`retryOnConnectionFailure = false`):
  se qualcosa va storto l'utente riprova con il pulsante "Accedi";
- **un solo login alla volta**: un `Mutex` serializza le chiamate di autenticazione, così
  il pannello Xtream non vede mai due login concorrenti;
- i corpi delle risposte vengono sempre chiusi (`use`).

### Credenziali

Server, utente e password vengono salvati in **DataStore** come blob **cifrato AES-GCM**,
con la chiave non esportabile nell'**Android Keystore** (alias dedicato
`fvp_credentials_key`). Se la decifratura fallisce (per esempio la chiave è stata persa
dopo un ripristino) i dati vengono cancellati e l'app torna alla schermata di accesso,
senza crash. All'avvio, se ci sono credenziali valide, l'app esegue il login automatico
con le stesse protezioni del modulo manuale.

Le credenziali non vengono mai scritte nei log, né a mano né dal client di rete.

### Sorgenti: account Xtream (S1, S2, S3) e liste M3U (M1, M2, …)

L'app ha un elenco di sorgenti. L'account Xtream è **S1**: il vecchio blob
singolo (`credentials_blob_v1`) viene convertito alla prima lettura in un elenco
(`sources_blob_v1`, sempre cifrato AES-GCM) con le stesse credenziali, senza
perdere preferiti, avanzamento, PIN o copie del catalogo: le chiavi degli
archivi per server+utente non cambiano.

Le etichette seguono il tipo di sorgente: `S1`…`S3` sono riservate agli account
Xtream (al massimo tre) e non cambiano mai; le liste M3U prendono `M1`, `M2`, …
e **non hanno limite**, e per una lista il numero **è la sua posizione** nella
pagina delle Impostazioni (vedi sotto). Le liste create da una versione
precedente con un'etichetta `S` vengono portate a `M` alla prima lettura.

**Le etichette restano interne**: non compaiono nella sezione Film, in Serie, in
Cerca, nei Preferiti o in Riprendi, né come prefisso di categoria né come badge
sulla card. Servono solo a "I miei canali" e agli archivi su disco (dove sono la
provenienza delle voci, `s2:<id>`); in Impostazioni › Account le liste si
chiamano come il **file dell'indirizzo**, senza estensione e con un numero
quando due liste hanno lo stesso nome (`lista`, `lista 2`, …). L'account resta
"Account Xtream". Le righe d'errore usano lo stesso nome.

Le liste si configurano alla compilazione con la proprietà Gradle o la variabile
d'ambiente `FVP_M3U_URL` (stesso schema di `FVP_VERSION_NAME`), vuota per
impostazione predefinita. La variabile accetta **più indirizzi** separati da
virgola, spazio o a capo:

```bash
FVP_M3U_URL="http://server.esempio/lista1.m3u8,http://server.esempio/lista2.m3u8" ./gradlew assembleDebug
```

In CI gli indirizzi arrivano dalla variabile di repository `FVP_M3U_URL` (`vars`,
non `secret`). Con la variabile vuota le liste non esistono e non compaiono; gli
indirizzi non sono mai scritti nel codice né mostrati in Impostazioni.
**L'indirizzo compilato nell'APK è leggibile da chi estrae l'APK**: non metterci
credenziali, e usa un indice (sotto) se vuoi cambiare le liste senza
ricompilare.

#### Impostazioni › Account: una riga per le liste M3U

Le liste possono essere cento, quindi non hanno una riga ciascuna in Account: ci
sono una riga per ogni account Xtream e **una sola riga per le liste M3U**, con

- l'interruttore **"Mostra" generale**: spento, nessuna lista entra nel catalogo,
  ma le scelte fatte lista per lista restano salvate e tornano riaccendendolo;
  la riga dice quante liste sono attive (`4 attive su 6 liste`);
- il pulsante **"Apri"**, che porta alla pagina **Liste M3U**.

Nella pagina ogni lista ha la posizione (`M1`, `M2`, …), il nome del file e
l'interruttore **"Mostra"** (OK accende o spegne quella lista). La **pressione
lunga** su Mostra avvia il riordino della riga evidenziata: con Su/Giù
(anche tenuti premuti) la sposti nel suo gruppo. OK salva una volta sola,
Indietro annulla. Fuori dal riordino, Indietro torna alla pagina Account.

La riga Novità M3U della Home mostra fino a **150** titoli, la categoria
Film fino a **120**, senza scadenza temporale.

Con i contenuti protetti visibili, **000** (tre pressioni distinte entro 1,5 s)
riblocca la sessione, revoca l'accesso alla gestione e chiude la riproduzione
protetta. Un lucchetto appare in basso a destra per un secondo. La scorciatoia
non sblocca mai e non vale nel PIN o nei campi di testo.

Regole delle posizioni:

1. le liste **accese** stanno davanti, quelle **spente** in coda;
2. la posizione è il numero: portando la lista in quinta riga alla seconda, la
   vecchia seconda diventa terza e tutte le altre scalano di una;
3. una lista nuova (nasce accesa) entra **in coda alle accese**, cioè subito
   prima della prima spenta;
4. spegnendo una lista va **all'ultima posizione disponibile**; riaccendendola
   torna **in coda alle accese**;
5. se una lista sparisce dall'indice, le posizioni si **ricompattano** subito.

#### Storico delle date: le conferme si risolvono in questa pagina

Lo storico delle date di ogni lista non si aggiorna da solo quando la lettura è
dubbia. In fondo alla pagina **Liste M3U** compare la sezione **"Storico delle
date"**, una riga per le liste che aspettano una risposta (quando va tutto bene
la sezione non c'è). Ogni riga dice cosa ferma lo storico e **cosa succederà
prima della conferma**:

- **prima lettura corta**: "Crea la base di riferimento" — le voci diventano la
  base e nessuna entra in Novità;
- **riduzione sospetta**: "Conferma la riduzione" — le voci mai viste entrano in
  Novità, le note restano nello storico come sparite;
- **orologio indietro**: "Riallinea all'ora della TV" — lo storico riparte, le
  date salvate che risultano nel futuro restano segnalate e non si correggono;
- **storico pieno**: nessuna azione, niente viene scritto e niente viene potato;
- **file corrotto**: il file viene messo da parte (non cancellato) e la lista
  riparte dalla conferma della prima lettura;
- **date nel futuro** dopo il riallineamento: solo un avviso, lo storico continua
  ad aggiornarsi.

La conferma è legata al **contenuto esaminato**: se la lista cambia mentre la
pagina è aperta, la conferma non si applica e la verifica viene rifatta. Ignorare
un avviso non cancella niente: quella lista semplicemente smette di guadagnare
voci nuove finché non si conferma.

L'ordine delle liste è l'ordine del catalogo: nella voce "Liste M3U" di Film le
categorie compaiono nell'ordine di prima comparsa scorrendo le liste, e dentro
una categoria le voci seguono l'ordine delle liste e poi quello del file.

Accendere o spegnere una sorgente, cambiare l'interruttore generale o spostare
una lista **non ricarica il catalogo**: si rilegge l'elenco delle sorgenti e il
catalogo si **ricompone in memoria**, restando a schermo. Le Impostazioni non
vengono smontate (niente schermata "Caricamento catalogo in corso…", niente
focus che salta sul menu laterale) e restano raggiungibili anche con tutte le
sorgenti spente: lo stato vuoto ha il pulsante **"Apri Impostazioni"**.

#### Scelta della sorgente in Film

La sezione Film ha **una sorgente per volta**: "Xtream" (il catalogo
dell'account, con categorie e ordinamento di sempre) oppure "Liste M3U" (tutte le
liste abilitate unite in una sola voce). Le voci del selettore sono solo quelle
che hanno film: Serie e Live sono sempre dell'account, quindi non entrano nella
scelta.

- Con **due** sorgenti con film, la colonna delle categorie ha in testa la riga
  **"Cambia Sorgente"** (sotto Novità): OK apre la finestra **"Scegli la
  sorgente"**, con "Account Xtream" e "Liste M3U", la spunta sulla sorgente in
  uso e il focus lì; OK su una riga la sceglie, Indietro chiude senza cambiare
  nulla. Scegliere una sorgente **non** disattiva niente: le sorgenti restano
  tutte attive nelle Impostazioni e i cataloghi sono già in memoria, quindi il
  cambio è immediato, senza ricaricamenti né rete.
  La scelta vale **per la sessione**: tornando in Film si ritrova la sorgente in
  uso, ma alla riapertura dell'app si riparte sempre da **Xtream** (o dall'unica
  sorgente che ha film): non c'è nessun salvataggio su disco. Se la sorgente
  scelta viene disattivata o resta senza film si apre la prima disponibile. Sopra la griglia, accanto al pulsante di ordinamento, un
  testo non focusabile dice sempre in quale sorgente sei ("Sorgente · Xtream").
  La riga "Cambia Sorgente" non è una categoria: non entra nell'ordinamento
  salvato, nei contenuti protetti né nella griglia.
- Con **una sola** sorgente con film non c'è nessun comando: si entra
  direttamente. Se tutte le sorgenti sono disattivate la schermata mostra
  "Nessuna sorgente attiva" con il rimando a Impostazioni › Account.
- Nei **film delle liste M3U** le categorie sono i `group-title` di tutte le
  liste abilitate: quelle con lo stesso nome (maiuscole e spazi ai bordi non
  contano) diventano **una sola** categoria, con le voci in ordine di lista (come
  nell'indice) e poi di comparsa nel file; "Senza categoria" resta una sola.
  L'ordinamento della categoria (file o A-Z) è quello di sempre.
- **Cerca, Preferiti, Riprendi e Novità** continuano a guardare tutte le sorgenti
  abilitate e non portano etichette. Un contenuto presente in due liste compare
  due volte e ognuna apre la propria: la provenienza resta nell'identificativo
  della voce. Novità resta del solo account Xtream.

#### Una lista M3U

Il formato è quello esteso, un indirizzo per voce:

```
#EXTM3U
#EXTINF:-1 tvg-id="p1v1" tvg-logo="http://server.esempio/copertina1.jpg" group-title="Scaletta",Puntata 1
http://server.esempio/puntata-01.mp4
#EXTINF:-1 tvg-id="p1v2" tvg-logo="http://server.esempio/copertina2.jpg" group-title="Scaletta",Puntata 2
http://server.esempio/puntata-02.mp4
```

- ogni voce è un **Film**; le categorie sono i `group-title` nell'ordine del
  file, chi non ne ha finisce in "Senza categoria";
- il titolo è il testo dopo la virgola; se manca si usa `tvg-name`, poi
  `Video N` (posizione nella lista);
- l'identificativo della voce è l'hash del `tvg-id`, altrimenti dell'indirizzo:
  **scrivi `tvg-id` quando gli indirizzi possono cambiare**, altrimenti
  preferiti e avanzamento restano attaccati agli indirizzi vecchi;
- le copertine arrivano da `tvg-logo`: JPEG, PNG o WebP, rapporto **2:3** (per
  esempio 400×600), sotto i 200 KB, indirizzo pubblico **senza login**. Niente
  SVG né GIF animate: non vengono lette. Se l'immagine manca resta il
  segnaposto;
- gli indirizzi relativi vengono scartati e una playlist **HLS** (`#EXT-X-STREAM-INF`,
  `#EXT-X-TARGETDURATION`) viene rifiutata con un errore: le voci devono puntare
  a un video (`.mp4`, `.mkv`, oppure a un `.m3u8` servito come stream);
- le copertine possono avere **header propri** (vedi [Header delle
  copertine](#header-delle-copertine));
- le voci possono dichiarare **due date** (vedi [Date dichiarate dalla
  lista](#date-dichiarate-dalla-lista-tvg-published-tvg-added)); non sono
  standard e l'app funziona anche senza;
- il file può pesare al massimo 5 MB.

#### Header delle copertine

Alcuni server servono le copertine solo a una richiesta che sembra arrivare dal
loro sito: senza `Referer` (e a volte senza l'`User-Agent` di un browser)
rispondono **403**, quindi nella griglia resta il segnaposto con le iniziali.
Succede per server diversi da lista a lista, quindi la lista lo dichiara voce
per voce — non c'è niente da configurare nell'app, e una lista nuova non richiede
una nuova versione dell'app:

```
#EXTM3U
#EXTINF:-1 tvg-id="p1v1" tvg-logo="https://cdn.esempio/cover1.jpg" group-title="Scaletta",Puntata 1
#EXTVLCOPT:http-referrer=https://sito.esempio/video/809445/
#EXTVLCOPT:http-logo-referrer=https://www.sito.esempio/
#EXTVLCOPT:http-logo-user-agent=Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0.0.0 Safari/537.36
https://sito.esempio/get_file/809445/809445_360p.mp4
```

`http-logo-referrer` e `http-logo-user-agent` sono un'estensione di questa app:
non sono direttive VLC (VLC non scarica le copertine), quindi gli altri player
le ignorano come tutte le `#EXTVLCOPT` che non conoscono — la stessa lista resta
valida per loro.

Regole precise:

- `#EXTVLCOPT:http-logo-referrer=<valore>` (accettato anche `http-logo-referer`)
  è il **`Referer` della copertina**;
- `#EXTVLCOPT:http-logo-user-agent=<valore>` è l'**`User-Agent` della copertina**;
- valgono **per la copertina della voce che segue**, come tutte le `#EXTVLCOPT`
  (prima o dopo l'`#EXTINF`, prima dell'indirizzo del video), e **solo per
  quella**: la voce dopo riparte da zero;
- **non c'entrano con il video**: `http-referrer` e `http-user-agent` restano gli
  header della riproduzione e non vengono mai usati per la copertina. Una voce
  che dichiara solo quelli scarica la copertina **come sempre**, senza nessun
  header in più;
- una voce senza `http-logo-*` non cambia niente: le liste che funzionano oggi
  continuano a fare richieste identiche;
- il valore è tutto quello che segue il **primo** `=` (un Referer con `?q=1&r=2`
  si prende intero); una direttiva senza `=` o con valore vuoto viene ignorata;
- si può dichiarare **uno solo** dei due header: se basta il `Referer`, scrivi
  solo quello (e viceversa). Non c'è un User-Agent "di riserva" aggiunto
  dall'app: senza `http-logo-user-agent` parte quello predefinito di OkHttp
  (`okhttp/<versione>`), che non è un browser;
- gli header viaggiano **solo** verso l'host dell'indirizzo del `tvg-logo`: se
  quel server risponde con un redirect verso un **altro** host, la richiesta
  successiva parte **senza** quegli header. Sullo stesso host (anche con
  percorso diverso) restano, come per una qualunque immagine;
- i nomi sono quelli HTTP: `Referer` (un solo `r`, la grafia dello standard) e
  `User-Agent`. Maiuscole e minuscole non contano;
- gli header valgono per **tutti** i punti in cui compare quella copertina —
  griglia Film, scheda del film, Preferiti, Continua a guardare, Cerca, Novità,
  loghi dei canali, guida TV, "I miei canali" — perché sono legati
  all'**indirizzo** dell'immagine, non alla schermata, e sopravvivono al
  salvataggio su disco di preferiti e avanzamento.

Gli header del **video** restano un'altra cosa: vedi
[Riproduzione e contenuti protetti](#riproduzione-e-contenuti-protetti).

#### Date dichiarate dalla lista (`tvg-published`, `tvg-added`)

**Non fanno parte del formato M3U esteso**: nessuna specifica le prevede, come
non prevede `tvg-id` o `tvg-logo`. Sono un'**estensione concordata** con chi
prepara le liste di prova, e servono solo a due cose: ordinare i contenuti
dentro la categoria e decidere cosa mostra Novità. Una lista che non le ha
funziona esattamente come prima.

```
#EXTINF:-1 tvg-id="p1v1" group-title="Film" tvg-published="1764547200" tvg-added="1764633600",Puntata 1
http://server.esempio/puntata-01.mp4
```

- `tvg-published`: data di pubblicazione sul sito, **epoch UTC in secondi**;
- `tvg-added`: data in cui la voce è entrata nella lista, **epoch UTC in
  secondi**;
- stanno sulla riga `#EXTINF`, sono facoltativi e valgono per la voce che
  segue. **Non** si mettono in `#EXTVLCOPT`: quelle direttive servono al player
  (header HTTP) e nessun altro client le legge come date.
- Un valore illeggibile (`ieri`, `0`, vuoto) o troppo avanti nel futuro (oltre
  30 giorni) viene **ignorato**: la voce resta senza data, il parsing non
  fallisce. Un numero di 13 cifre viene letto come millisecondi e riportato a
  secondi. Una data di un anno lontano (1999, 2030) **non** viene scartata per
  l'anno: se è un numero di secondi plausibile si usa così com'è.
- Le due date si usano separatamente: dentro la categoria ordina la
  pubblicazione, poi l'inserimento dichiarato; Novità guarda solo l'inserimento
  e il primo avvistamento locale (vedi `docs/M3U_NOVITA.md`).
- Le categorie delle liste hanno **due** ordini, "Ordina: Data" (predefinito) e
  "Ordina: Ordine del file": le voci senza data vanno in fondo, senza date
  inventate, e la scelta è salvata per categoria in `fvp_sort` con la chiave
  `vod_m3u_<sourceId>_<categoria>`, distinta da quella Xtream.
- La categoria **NOVITÀ** di Film, con la sorgente "Liste M3U", raccoglie le
  voci comparse dopo la baseline di tutte le liste e di tutte le categorie,
  ordinate per primo inserimento; la Home ha la riga separata **NOVITÀ LISTE
  M3U**. Le voci restano anche nelle loro categorie.
- **Dopo un avvio** la lista arriva dalla copia su disco e l'indice delle date
  viene ricostruito **dallo storico** già salvato, in sola lettura: Novità e
  "Ordina: Data" ci sono subito, anche senza rete, e lo storico non viene
  riscritto (nessuna baseline nuova). Senza storico, o con lo storico
  illeggibile, le voci restano senza data fino alla prima lettura.

Limiti noti, da tenere presenti quando si scrive una lista:

- la voce è riconosciuta dal `tvg-id` e, se manca, dall'indirizzo: se il server
  cambia host o token la voce risulta nuova;
- due voci con lo stesso `tvg-id` ricevono i suffissi `-2`, `-3`… secondo
  l'ordine del file: dopo un riordino i suffissi possono scambiarsi, e con loro
  le date;
- le voci presenti alla prima lettura della lista non hanno data: è
  voluto, così non sembrano tutte nuove.

#### Indice delle liste

L'indirizzo compilato può essere un **indice**: un file di testo con una lista
per riga (righe vuote e righe che iniziano con `#` ignorate, massimo 64 KB).

```
# liste del mese
http://server.esempio/lista1.m3u8
http://server.esempio/lista2.m3u8
```

Il riconoscimento è automatico: se il contenuto inizia con `#EXTM3U` è una
lista, altrimenti è un indice. Ogni riga diventa una sorgente `M<n>`, con
l'identificativo ricavato dal solo indirizzo: **riordinare l'indice non cambia le
etichette**. Una lista tolta dall'indice sparisce dall'elenco; al primo
aggiornamento utile la sua riga viene **eliminata** se non ha dati utente
(preferiti, avanzamento, contenuti nascosti), mentre se ne ha resta su disco —
quindi nascosta — e riprendendo la stessa lista riprende lo stesso `M` con i
suoi dati. La riga della lista **resta salvata** anche senza dati da conservare
(al massimo 32 righe, le liste configurate per prime): è quella che permette al
Log di dire perché la lista è sparita e, se il file tornasse nell'indice, di
ritrovare etichetta, preferiti e avanzamento.

#### Aggiornamento

Le liste e l'indice vengono riletti alle **08:30, 14:30, 18:30 e 22:30** (ora
locale del dispositivo): la copia salvata vale fino al primo di questi orari
successivo al download, e "Aggiorna catalogo" riscarica subito. Le liste si
scaricano in parallelo (massimo tre richieste alla volta), quindi una lista lenta
non blocca le altre. Se una lista non risponde si usa la copia salvata: nessuna riga d'errore
compare più né in Home né in Impostazioni › Account, e le altre sorgenti restano
disponibili. I tentativi successivi sono in silenzio, con attese crescenti (30 s,
2 min, 5 min); solo quando l'ultimo tentativo è andato a vuoto l'errore è
**definitivo** ed entra nel **Log** (vedi sotto). Se non risponde l'indice si usano
le liste dell'ultima risoluzione buona, e anche questo entra nel Log perché
l'app non ritenta da sola.

#### Log dei problemi permanenti

Nel **Log** (Impostazioni › Log) finiscono solo i problemi che non si risolvono da
soli, **uno per problema**, con data e ora:

```
23/11 18:42 — lista.m3u: non presente nell'indice
23/11 18:47 — Indice delle liste: non raggiungibile
```

1. una lista salvata che non è più nell'indice: esce dall'elenco delle liste, i
   suoi dati restano, e il Log dice perché;
2. l'indice delle liste non raggiungibile o non valido: finché è così l'app usa
   l'ultima copia buona e non ritenta da sola;
3. una lista che non risponde **dopo** tutti i tentativi automatici.

Gli errori passeggeri non entrano: un tentativo fallito e poi riuscito non lascia
righe. Quando un problema rientra la sua riga **esce** dal Log; se si ripresenta è
una riga nuova, con data e ora nuove. La stessa riga non si duplica mai: il
messaggio si aggiorna, la data resta quella in cui il problema è comparso.

La card **Log** dice quanti problemi ci sono (`Nessun problema`, `1 problema`,
`3 problemi`) e mostra un pallino rosso in alto a destra quando ce ne sono. La
pagina elenca le righe e ha **"Svuota log"**: è definitivo, il problema svuotato
non torna finché resta in corso (se rientra e si ripresenta, torna con una data
nuova). A Log vuoto resta il solo pulsante **"Torna alle card"**, così il tasto
Indietro non esce mai dalle Impostazioni.

All'apertura dell'app, se il Log ha messaggi, nello spazio dei messaggi brevi in
basso al centro compare **"Ci sono messaggi di errore da verificare"**: sparisce
dopo 10 secondi oppure con OK, e OK **non consuma il tasto** (la pressione arriva
comunque all'elemento focalizzato).

Il Log è salvato nelle preferenze (`fvp_log`, chiave `issues`): sopravvive al
riavvio, non contiene né indirizzi di lista né credenziali.

#### Connessione remota e card "In arrivo"

La configurazione da remoto ha una card sua, **Connessione remota**: QR, PIN,
indirizzo breve e tempo residuo, più il pulsante sempre presente **"Mostra un
nuovo codice"**. La pagina Account non la contiene più e resta corta.

Le due card **"In arrivo"** sono segnaposto: titolo, riga `Prossimamente` e icona
a scintille, con il fondo spento. Non sono cliccabili e **non prendono il focus**:
con il telecomando si passa oltre, come se non ci fossero, e non promettono
nessuna funzione.

La griglia ha così **dodici card, quattro per riga e tre righe piene** (nessuno
spazio vuoto in fondo): Account, Aspetto, Contenuti protetti, VPN / Catalogo,
Player, App, Backup / Log, Connessione remota, In arrivo, In arrivo. **Aggiornamenti
resta dentro la card App**, come sempre.

#### Vetro medio

Fuori dal player i riquadri sono a **vetro medio**: fondo `Surface` al 60% e bordo
bianco al 10% (`FvpColors.GlassSurface` e `GlassBorder`, un solo idioma in
`Modifier.fvpGlassPanel`). Vale per le card della griglia delle Impostazioni, per i
riquadri delle pagine (Account, Aspetto, Contenuti protetti, VPN, Catalogo, Player,
App, Backup, Liste M3U, Log, Connessione remota, pannello del QR), per il messaggio
breve in basso e per il **menu laterale**, il cui fondo è traslucido (`Background`
al 60%) e la cui voce selezionata o a fuoco è a vetro, compatto come esteso. Il
**player resta com'è** e le finestre sopra i contenuti (dialoghi, conferme,
documenti sovrapposti) restano piene, per leggibilità.

### Menu laterale come la colonna delle categorie Live

Le voci del menu laterale seguono la grafica della **colonna delle categorie**
(Live, Film, Serie), non quella dei riquadri:

- **niente contorno a riposo**: il bordo verde da 2 dp esiste solo sulla voce con
  il focus. Prima ogni voce aveva un riquadro bianco al 10% sempre visibile e,
  con otto voci impilate, il segno del focus doveva competere con otto cornici;
- **voce piatta** su un solo piano (il fondo traslucido del menu); la voce scelta
  o a fuoco prende il fondo a vetro, come nella colonna `SurfaceElevated` per la
  categoria scelta;
- **stesso ritmo**: 4 dp fra una voce e l'altra, angoli da 8 dp, ingrandimento
  1.04 con il focus, etichetta primaria quando la voce è scelta e secondaria
  altrimenti. Il colore della sezione resta **sull'icona**, che è l'identità del
  menu, non sull'etichetta.

Pallino degli aggiornamenti sull'icona Impostazioni, orologio in fondo, menu
chiuso con le sole icone e freccia destra che chiude e porta il focus ai
contenuti restano come prima.

#### Riproduzione e contenuti protetti

Le voci delle liste si riproducono dall'indirizzo diretto, senza pannello
Xtream. OK su una card **avvia subito** il video (nessuna scheda di dettaglio),
con la coda della categoria: Successivo/Precedente scorrono le voci in ordine di
file, a fine video si passa da solo alla successiva e dopo l'ultima si torna al
catalogo. La pressione lunga di OK apre il **menù dei comandi** della card: la
riga Preferiti ("★ Aggiungi ai Preferiti" / "★ Rimuovi dai Preferiti") e la riga
del visto ("Segna come visto" / "Segna come non visto"), ciascuna con lo stato di
adesso; Indietro chiude senza cambiare nulla. Serve perché qui OK avvia subito il
video e la scheda di dettaglio non si apre mai: senza il menù i due comandi
sarebbero irraggiungibili. Le voci dell'account Xtream non cambiano: la loro
scheda ha già i due pulsanti e la pressione lunga resta il Preferiti immediato.

Ogni voce delle liste può portare le direttive `#EXTVLCOPT` che i player di
riferimento usano per farsi riconoscere dal server (`http-user-agent`,
`http-referrer`): si leggono e si mandano come header HTTP della voce, senza
niente da configurare. Molte voci restano così `mp4` nell'indirizzo ma sono
playlist HLS servite dopo un redirect: in quel caso il player riapre la voce
dichiarandola HLS, una volta sola.

Le voci delle liste seguono gli **stessi contenuti protetti** dell'account
Xtream: le categorie e i titoli nascosti in Impostazioni › Contenuti protetti
vengono filtrati anche per le liste, perché il filtro lavora sul catalogo già
unito (identificativi compresi). Non ci sono liste nascoste separate per
sorgente: il PIN e l'elenco dei contenuti nascosti restano quelli dell'account.

Nella vista **Film › Liste M3U** le liste stanno in un solo catalogo con le
categorie omonime fuse, quindi un film ha due identificativi di categoria:
quello della categoria fusa (`m3u_all:…`, che si vede in Film) e quello della
categoria della **sua** lista (`s2:m3u_cat_…`, quello su cui si sceglie nei
Contenuti protetti). La voce porta tutti e due: nascondere una categoria toglie
il film sia da Film sia da Preferiti, Cerca e Continua a guardare, senza
distinguere da dove passa la richiesta. Se in una categoria fusa non resta
nessun film visibile (tutti protetti, o tutte le liste che la riempivano
spente) la categoria sparisce dalla colonna invece di restare vuota; il
catalogo dell'account non cambia, lì le categorie hanno già il loro
identificativo.

### Traffico in chiaro

`res/xml/network_security_config.xml` consente esplicitamente il traffico HTTP: molti
pannelli Xtream servono gli elenchi su `http://` (porte 8080/25461) o su indirizzi della
rete di casa. Il motivo è documentato nel file stesso.

Da Android 17 (API 37) l'accesso alla rete locale richiede il permesso runtime
`ACCESS_LOCAL_NETWORK`: è dichiarato nel manifest e richiesto all'avvio, altrimenti i
server Xtream raggiunti con indirizzo privato non risponderebbero.

### Abbinamento remoto (Roma → Napoli)

1. All'apertura della schermata di accesso il pannello crea subito una sessione
   (`POST /api/pair/create`) e mostra QR (generato in locale con zxing, correzione M,
   bordo bianco), PIN con le cifre separate, indirizzo breve del servizio e tempo residuo.
2. Lo stato viene interrogato ogni **2 secondi** con `Authorization: Bearer <pollToken>`,
   solo mentre la schermata è visibile: si ferma in pausa e riprende al ritorno.
3. Alla scadenza la sessione viene rigenerata da sola (nuovo PIN, nuovo QR).
4. In caso di errore di rete si riprova dopo **5, 10 e poi 30 secondi**.
5. All'arrivo delle credenziali parte un login immediato: se riesce, le credenziali sono
   salvate in forma cifrata, compare il messaggio **"Configurato da remoto"** e si passa
   alla schermata successiva; se fallisce, i campi vengono compilati con i dati ricevuti,
   l'errore è mostrato e una nuova sessione è già pronta.
6. Prima della prima creazione una richiesta a `/healthz` gira in sottofondo all'avvio.

### Catalogo (PR2)

- **Caricamento sequenziale**: `get_live_categories → get_live_streams → get_vod_categories → get_vod_streams → get_series_categories → get_series`. Ogni richiesta parte solo dopo la precedente; parsing JSON su dispatcher di background con modelli tolleranti; nessun retry automatico, errore con "Riprova".
- **Cache su disco** legata a `server+utente` con timestamp: all'avvio si mostra subito la cache; nessun auto-refresh più di una volta ogni 24h; manuale da Impostazioni; durante l'aggiornamento resta disponibile la versione precedente.
- **Immagini con Coil 3** su client dedicato: max 4 download simultanei, nessun retry, cache 200 MB, solo visibili + immediate vicine; placeholder con iniziali se fallisce. È lo **stesso** `ImageLoader` in tutta l'app: `FvpApplication` lo espone come singleton di Coil (`SingletonImageLoader.Factory`), quindi le `AsyncImage` che ricevono solo la stringa dell'indirizzo usano il client e la cache dell'app — quelli che "Svuota cache immagini" misura — e non un loader predefinito a parte. Su questo client ci sono gli interceptor degli [header delle copertine](#header-delle-copertine).
- **Navigazione a cassetto**: a riposo colonna di icone, si espande al focus; voci nell'ordine Novità, Preferiti, Live, Film, Serie, Guida TV, Cerca, Impostazioni; colori attivi Live #FF9F0A, Film #10B981, Serie #2DD4BF, Novità #A3E635, Guida TV #38BDF8, Preferiti #FBBF24, Cerca #A78BFA, Impostazioni bianco; inattive #AEAEB2; focus con bordo #34D399 e leggero ingrandimento; sfondi #1C1C1E/#2C2C2E/#3A3A3C. Guida TV usa l'icona vettoriale `ic_nav_tv_guide`; la larghezza aperta è misurata sulla voce più lunga, "Impostazioni". Indietro: sezione → voce attiva del menu → Novità → finestra di uscita.
- **Sezioni**: Novità con la riga orizzontale "Continua a guardare" (nascosta quando non ci sono voci) sopra gli ultimi film e le ultime serie; ultimi film per `added`, ultime serie per `last_modified`, 40 ciascuna; la voce Guida TV apre il segnaposto "disponibile nel prossimo aggiornamento". Live con categorie a sinistra e debounce 300 ms; Film/Serie con griglia 5 colonne e dettaglio on-demand (`get_vod_info`/`get_series_info`); nella colonna delle categorie la voce locale è "NOVITÀ" (il menu laterale resta "Novità") e OK su una categoria la conferma subito, senza attendere il debounce, portando il focus al primo canale o alla prima copertina (con la categoria vuota il focus resta sulla voce e la colonna resta aperta); Preferiti con pressione lunga OK e DataStore per account; liste con `LazyColumn`/`LazyVerticalGrid` e chiavi stabili fino a 20k elementi.
- **Freccia sinistra nella griglia (Film e Serie)**: dalla **prima** colonna apre la colonna delle categorie e vi porta il focus; da qualsiasi altra colonna sposta solo di una colonna. Conta la **pressione** del tasto, non il rilascio: i rami `onPreviewKeyEvent` del bordo sinistro controllano `KeyEventType.KeyDown`, altrimenti il rilascio dello stesso tocco arriverebbe alla card su cui il focus è appena arrivato (prima colonna, quindi bordo) e salterebbe alla colonna con un tocco solo. Lo stesso controllo c'è ora anche nella lista canali di Live, dove il sintomo non si vedeva (una sola colonna).
- **Ordine delle categorie di Film e Serie** (come l'app Black): ogni categoria del provider parte dalla data di aggiunta, dal più recente (Film: `added`; Serie: `last_modified`, in mancanza `releaseDate`; a parità l'identificativo numerico decrescente). Il Live resta nell'ordine del server, legato alla numerazione dei canali, e NOVITÀ resta l'elenco dei recenti (40 elementi). Sopra la griglia, sulla riga del contatore "N / Totale", c'è un pulsante `FvpCompactButton` basso (margine verticale 4 dp e altezza massima 32 dp, così scavalca i 40 dp minimi di tv-material e non copre la prima riga di copertine) con tre ordini a ciclo — "Ordina: Aggiunti di recente", "Ordina: A-Z" (`java.text.Collator` italiano, forza PRIMARY: maiuscole e accenti non contano), "Ordina: Anno" (campo `year` o anno tra parentesi nel titolo, dal più recente, senza anno in fondo). Dalla prima riga la Freccia su porta al pulsante, la Freccia giù torna alla prima copertina, e OK sul pulsante lascia il focus lì riportando la lista in cima. La scelta vale **per categoria** e resta al riavvio: SharedPreferences `fvp_sort`, chiave `vod_<categoryId>` o `series_<categoryId>`, valori `added`/`az`/`year` (assente o non valido = `added`). Tag dei pulsanti: `film_sort_button`, `series_sort_button`; i bounds non ritagliati del pulsante non intersecano quelli della prima copertina, con e senza focus.
- **Impostazioni**: griglia di **dodici card, quattro per riga e tre righe piene**, non in una lista scorrevole, nell'ordine Account, Aspetto, Contenuti protetti, VPN / Catalogo, Player, App, Backup / Log, Connessione remota, In arrivo, In arrivo; le due card "In arrivo" sono segnaposto spenti, non cliccabili e non focalizzabili (il telecomando le salta), e **Aggiornamenti resta dentro la card App**. La card Player mostra "Zapping ogni N s" (sempre il valore attuale) e apre la pagina con "Durata zapping" (da 5 a 120 s, predefinita 10, salvata in SharedPreferences `fvp_player` e letta dallo zapping automatico all'avvio) e "Formato live" (Automatico = il formato dichiarato dal pannello, di norma MPEG-TS; MPEG-TS e HLS forzano il formato se ammesso: le tre scelte con il "✓" sull'attiva, salvate in `fvp_player` chiave `live_format` e lette alla creazione di ogni sessione del player, mini-player della Guida compreso); la card Log dice quanti problemi ci sono ("Nessun problema", "1 problema", "3 problemi") con un pallino rosso in alto a destra quando ce ne sono, e la card Connessione remota dice "QR e codice". Ogni card è alta 150 dp (scalati), con angoli da 18 dp uguali per fondo e bordi, **vetro medio** (fondo Surface al 60%) in ogni stato, bordo bianco al 10% a riposo e #34D399 da 2 dp con il focus, icona sopra il titolo e una riga di stato: "demo · scade 12/03/2026" (solo l'utente se non c'è scadenza), "Interfaccia compatta|media|grande", "PIN impostato" o "PIN non impostato", "Connessa · server" in verde, "VPN non connessa" in rosso, "Spenta", "Nessuna configurazione", "Aggiornato alle hh:mm" o "Aggiornamento in corso…", "Versione x" o "Disponibile la versione y" in verde, "Esporta e importa", "Prossimamente". Il pallino arancione degli aggiornamenti resta solo sull'icona Impostazioni del menu, mai sulle card; con un aggiornamento disponibile, in scaricamento o in installazione l'icona della card App si colora di arancione (#FF9F0A). Dall'ingresso del menu il focus va sulla prima card; OK apre la pagina della card, Indietro torna alla griglia con il focus sulla card da cui si era entrati; la card "Contenuti protetti" apre direttamente la schermata con il PIN, senza pagina intermediaria; la card Log apre la pagina del Log ("Svuota log" oppure "Torna alle card" a Log vuoto).
- **Pagine delle Impostazioni**: a tutto schermo nell'area dei contenuti, con il titolo "Impostazioni › <Nome>" e una sola colonna scorrevole (nessun rientro automatico delle righe nelle pagine con più pulsanti). Dati account riletti dal server a ogni apertura con orario "Dati account aggiornati alle hh:mm" e "Aggiornamento dati account…" durante la lettura (utente, stato, scadenza con giorni rimanenti, "Connessioni in uso (tutti i dispositivi)"), avviso "L'account è in uso su un altro dispositivo" quando le connessioni attive raggiungono il massimo e questa TV non sta riproducendo, "Aggiorna catalogo" che apre una finestra con le righe Live, Film, Serie con barra di avanzamento e stato a destra ("In attesa", "62% · 14,8 di 23,9 MB" con totale noto, "14,8 MB" con barra indeterminata senza totale, "Elaborazione…", "Completato · 21.277 elementi", "Errore"; ordine e sequenzialità delle richieste invariati), "Chiudi" attivo a fine aggiornamento con focus; durante lo scaricamento Indietro chiude la finestra senza interrompere il lavoro, "Cache immagini" con lo spazio occupato e il pulsante "Svuota cache immagini" (cache su disco di Coil in `cacheDir/fvp_images`, cache in memoria dell'`ImageLoader` e file di `cacheDir/updates` tranne l'APK di un aggiornamento in corso; il catalogo salvato in `filesDir` non viene toccato) che dopo la pulizia mostra "Cache svuotata · liberati N MB", "Esci" con conferma che cancella credenziali, cache, preferiti, avanzamento e archivio "Continua a guardare".
- **Correzioni abbinamento**: nessuna sessione durante verifica credenziali salvate; dopo 3 scadenze consecutive (30 min) si ferma con "Codice scaduto" e pulsante "Mostra un nuovo codice"; pannello Impostazioni attivo solo quando visibile.

### Player (PR3)

- **LibVLC 3.7.8** (`org.videolan.android:libvlc-all`) è incorporato solo nell'app
  TV. `PlayerEngine` sceglie `ArchiveVlcPlayer` per `PlaybackSource.Archive` prima di
  costruire ExoPlayer. Il client WebDAV gestisce autenticazione e letture `Range`;
  LibVLC riceve un descrittore in sola lettura. Vedi [Archivio WebDAV](../../docs/ARCHIVIO_WEBDAV.md).
- **Media3 1.9.0** (`media3-exoplayer`, `media3-exoplayer-hls`, `media3-ui`) con
  `org.jellyfin.media3:media3-ffmpeg-decoder:1.9.0+1`: decodifica di sistema preferita,
  FFmpeg solo come ripiego audio per AC3/EAC3/DTS (`EXTENSION_RENDERER_MODE_ON`).
  Resta il motore di Live, Replay, Film, Serie, liste M3U e anteprima della Guida TV.
  Rete in `PlayerNetworkConfig`: connessione 20 s, lettura 30 s, redirect anche tra http
  e https, User-Agent di sistema (o quello che chiede la lista, vedi sotto); errori di
  rete, timeout e risposte HTTP 500/502/503/504 ritentati fino a 3 volte (dopo 1, 2 e 4 s),
  nessun nuovo tentativo per HTTP 401/403/404, per gli altri codici HTTP e per gli altri
  errori.
- **Header della lista (`#EXTVLCOPT`)**: le voci M3U possono dichiarare
  `http-user-agent` e `http-referrer` (o `http-referer`) prima dell'indirizzo. Il parser
  li legge (`M3uEntry.userAgent` / `referer`), viaggiano fino al player con l'indirizzo
  (`M3uPlaybackTarget`) e finiscono sulla richiesta HTTP dell'`ExoPlayer`
  (`PlayerNetworkConfig.httpDataSourceFactory(headers)`): l'User-Agent sulla factory,
  il Referer fra le proprietà predefinite, che Media3 riapplica a ogni richiesta —
  redirect compresi. Senza, i server che filtrano per player rispondono 403 e la voce
  non parte anche con l'indirizzo giusto. Valgono **solo per il video**: le copertine
  hanno header propri (`http-logo-referrer`, `http-logo-user-agent`, vedi
  [Header delle copertine](#header-delle-copertine)) e non ereditano mai questi.
- **Contenuto che si rivela HLS**: capita che un `.mp4` (o un indirizzo senza estensione)
  rimandi con un redirect a una playlist HLS con un percorso che non finisce in `.m3u8`.
  Media3 sceglie la sorgente dall'indirizzo e sbaglia (`UnrecognizedInputFormat`), quindi
  al primo errore di analisi il player riapre la stessa voce — alla stessa posizione —
  dichiarando `MimeTypes.APPLICATION_M3U8`, **una volta sola** per indirizzo
  (`MaskedHls`). Live escluso: lì il ripiego è lo scambio `.ts` ↔ `.m3u8`.
- **URL** in `StreamUrls`: live `/live/{utente}/{password}/{id}.ts`, con `.m3u8` solo se
  l'account non ammette `ts` ma ammette `m3u8`; film `/movie/…`; episodi `/series/…`;
  estensione da `container_extension`, default `mp4`; credenziali codificate per il
  percorso. Ogni log passa da `StreamUrls.redactStreamUrl` (`***` al posto di utente e
  password): nessun URL con credenziali in log, errori o report.
- **Schermata** a tutto schermo: Media3 usa la `SurfaceView` predefinita di
  `PlayerView` (`useController = false`) come nella Guida TV, anche per Replay,
  Film e Serie, sia M3U sia Xtream. Il menu Formato conserva Originale, Zoom
  (ritaglio), 16:9 e 4:3. Solo l'[Archivio WebDAV](../../docs/ARCHIVIO_WEBDAV.md)
  usa `VLCVideoLayout` con `TextureView` trasformabile, zoom progressivo,
  rotazione, spostamento, Velocità e Ripristina. Schermo sempre acceso; il
  motore viene rilasciato in `onStop` e all'uscita, salvando la posizione.
- **Live**: Su/Giù cambiano canale nella categoria di partenza (circolare) con banner di
  4 s (numero, nome, categoria, logo); OK mostra/nasconde il banner; Sinistra apre la
  lista canali della categoria con focus sul canale in onda; Indietro chiude banner/lista
  o torna alla lista Live con focus sull'ultimo canale guardato.
- **Zapping automatico** (solo Live): il pulsante "Zapping" nella barra info del canale
  (quella che compare con OK; il focus iniziale va già sul pulsante e Destra ce lo riporta)
  chiude la barra e, dopo l'intervallo scelto, passa al canale successivo della lista
  corrente del player — la
  stessa dello zapping con Su/Giù: la categoria di partenza o "I miei canali", con i
  contenuti protetti già esclusi. In alto a destra compare "Zapping · N" con i secondi
  che mancano, aggiornato ogni secondo (fondo `FvpColors.PlayerOverlay`). Intervallo
  predefinito 10 s, salvato in SharedPreferences `fvp_player` chiave `zapping_seconds`
  (da 5 a 120 s compresi; un valore fuori dall'intervallo vale 10, e i vecchi 5/10/15/30
  restano validi senza migrazione), letto e scritto da `PlayerPreferences` nel pacchetto
  solo TV `player/`, scelto nella pagina Player delle Impostazioni. Un canale che entro 5 s
  dall'avvio è in errore o ancora in caricamento iniziale (non un buffering a metà
  visione) si salta subito, senza aspettare l'intervallo, e il conto riparte dal canale
  nuovo. Qualsiasi tasto del telecomando ferma lo zapping e viene consumato: si resta sul
  canale in visione, senza cambi canale, barre o uscite. Dopo l'ultimo canale compare
  "Fine della lista: vuoi ripartire dal primo canale?" con "Sì" (focus iniziale) e "No":
  "Sì" riparte dal primo canale, "No", Indietro o 15 s senza risposta tornano al canale
  da cui era partito lo zapping. Uscita dal player o cambio canale manuale fermano lo
  zapping, che non si riattiva da solo alla riapertura. Avvio, passi, canale non partito,
  fine lista e risposta sono in `ZappingController`, classe pura con orologio iniettabile.
  La barra info si apre con OK mentre il tasto è ancora giù e il focus passa subito su
  "Zapping": il contenitore della barra usa `ignoreHeldOkUntilReleased()`, quindi le
  ripetizioni e il rilascio di quell'OK vengono consumati e lo zapping parte solo con un
  OK nuovo e completo. Lo stato del blocco vive quanto la barra, quindi riparte a ogni
  apertura; frecce, Indietro e gli altri tasti non vengono mai bloccati.
- **Formato audio**: nella barra dei comandi e nel banner Live, etichetta ricavata dal
  `Format` della traccia selezionata (`sampleMimeType` + `channelCount`): Dolby Digital,
  Dolby Digital Plus, Dolby Atmos, Dolby AC-4, DTS/DTS-HD, AAC, MP3 e canali `2.0`/`5.1`/
  `7.1`; accanto, il contrassegno "FFmpeg" quando l'audio passa dal decoder
  dell'estensione (`AnalyticsListener.onAudioDecoderInitialized`). Mappatura in
  `AudioFormatLabels`, funzione pura coperta da test.
- **Film/episodi**: OK pausa/riprende e mostra la barra (titolo, tempi, avanzamento); Giù
  mostra la barra senza mettere in pausa e porta il focus sulla barra di avanzamento, Su
  apre il pannello del volume (poi Su/Giù regolano il livello finché il focus resta sul
  volume); la barra si nasconde dopo 5 s senza tasti;
  Sinistra/Destra −10/+10 s con etichetta "+10 s"/"−10 s" per 1,5 s sul lato del tasto e
  somme delle pressioni ravvicinate ("+30 s"); tenendo premuto resta l'accelerazione
  10→30→60 s con la barra visibile; pulsanti Audio e Sottotitoli (voce "Disattivati");
  Indietro chiude la barra o torna alla scheda di origine con focus sul contenuto.
- **Errori**: messaggio comprensibile senza URL; per 401/403/409/429/456 "Connessioni
  esaurite o accesso negato: l'account potrebbe essere in uso su un altro dispositivo";
  pulsanti Riprova e Indietro. Solo sui canali live, se dopo i tentativi resta un errore
  di rete la sorgente riparte in silenzio (stesso canale, caricamento visibile) **tre
  volte**, le prime due **immediate** e la terza dopo 1 s, prima del messaggio: ogni
  attesa è tempo con il video fermo e il riavvio ricostruisce comunque la sorgente da
  capo, quindi non c'è niente da aspettare. Il conteggio torna a zero solo dopo 30 s di
  riproduzione continua, così un canale che si strozza di continuo arriva all'errore
  invece di riprovare per sempre.
- **Stallo senza errore** (solo Live): Media3 non segnala niente quando il flusso si
  strozza a metà visione: resta in caricamento, o "pronto" con la riproduzione ferma.
  `LiveStallDetector` (classe pura, `data/playback/`) misura da quanto dura la stessa
  condizione — 5 s con il buffer pronto ma fermo, 25 s in caricamento (8 s se il Live è
  un `.ts` progressivo, dove aspettare costa più che riaprire) — e il cane da guardia in
  `PlayerEngine` passa dallo stesso riavvio silenzioso degli errori di rete. Lo zapping
  salta un canale che non è ancora partito dopo 5 s, che diventano 8 s quando il canale
  in onda è in HLS, dove l'avvio è più lento,
  quindi con lo stesso limite; esauriti i tentativi compare l'errore con Riprova. Mai in
  pausa, mai nel replay/VOD, mai per un flusso che avanza.
- **Formato live: quello dichiarato dal pannello** (`.ts` quando è ammesso, `.m3u8`
  altrimenti), come il pannello di riferimento, che costruisce l'indirizzo con
  `streamType` del server e non con una preferenza propria. Non è una scelta estetica:
  un `.ts` si apre con **una** richiesta e il primo fotogramma arriva in 2-3 s; un HLS
  deve leggere la playlist e scaricare prima i segmenti interi che coprono l'avvio (in
  Media3 l'avvio è a `3 × TARGETDURATION` dal bordo del live), impiegando sul campo
  5-12 s, con più richieste in parallelo che su un pannello che conta le connessioni
  pesano come più sessioni. `HLS (.m3u8)` resta scegliibile in Impostazioni → Player.
  Con un errore che non è una risposta HTTP il player riapre comunque una volta l'altro
  formato; le risposte 404/403/5xx non vengono scambiate.
- **Risposte di sessione (456 e 429)**: non sono un divieto ma un "riprova fra un
  attimo" — il server non ha ancora liberato la linea precedente. Hanno **due riavvii
  dedicati** (immediato, poi 1,5 s) che non consumano i tre riavvii degli errori di
  rete, e il messaggio "Connessioni esaurite…" arriva solo a budget davvero esaurito.
  Su un 456/429 scatta anche il passaggio all'altro formato, perché un HLS apre più
  richieste in parallelo ed è proprio l'HLS a farsi rifiutare su questi pannelli.
- **Nessun tentativo interno sul Live progressivo** (`PROGRESSIVE_LIVE_MIN_LOADABLE_RETRY_COUNT
  = 0`): su un `.ts` ogni retry interno costa uno `skipFully` dell'offset. L'errore
  arriva subito al player, che ricostruisce la sorgente **da zero** e quindi non ha
  nulla da scartare. Gli altri contenuti (film, episodi, replay, HLS) tengono i 3
  tentativi con 1/2/4 s.
- **Sorgente rigenerata dopo due riavvii**: al secondo riavvio consecutivo si ricostruisce
  l'indirizzo (catena di redirect e token nuovi) e, se l'account lo ammette, si passa
  all'altro formato. È il "refresh" che nei pannelli Xtream rimedia ai token e alle
  sessioni appese — di fatto quello che il pannello di riferimento ottiene ricostruendo
  l'indirizzo a ogni `prepare()`.
- **Buffer** (`PlayerNetworkConfig.loadControl()`): 50 s di buffer minimo e massimo,
  avvio con 2,5 s, ripresa dopo un'interruzione con 5 s, tempo prioritario sulla
  dimensione in byte e nessun buffer all'indietro. Sono i valori del pannello di
  riferimento, applicati sia al player a tutto schermo sia all'anteprima della Guida.
- **Fine stream Live**: il player resta in `REPEAT_MODE_ONE` (solo Live diretto, mai
  replay o VOD) e, se il provider chiude il flusso, rientra nella diretta con lo stesso
  meccanismo dei riavvii invece di restare sull'ultimo fotogramma.
- **Avanzamento**: archivio per server+utente (`vod_<id>`/`ep_<id>`), salvataggio ogni
  10 s, in pausa e all'uscita, posizioni sotto 30 s ignorate, visto al 90%; icona occhio
  (Lucide) in alto a sinistra della copertina e a destra nella riga episodio, barra verde
  sottile tra 30 s e 90%; riprendendo un contenuto iniziato compare "Riprendi da mm:ss" /
  "Dall'inizio" con focus su Riprendi.
- **Visto/non visto a mano**: nella scheda film il pulsante "Segna come visto"/"Segna come
  non visto" dopo Preferiti; per le voci delle **liste M3U**, che non aprono la scheda, la
  stessa voce sta nel menù della pressione lunga sulla card; negli episodi la pressione lunga
  su OK alterna lo stato con il
  messaggio "Segnato come visto"/"Segnato come non visto". "Visto" salva la posizione alla
  durata nota (solo il contrassegno se la durata è ignota), "non visto" cancella la voce:
  occhio, barra e "Riprendi" spariscono subito.
- **Prossimo episodio**: riquadro tre minuti prima della fine (per gli episodi sotto i
  10 minuti nell'ultimo 10%) con titolo, "Guarda ora" (focus), "Posticipa" e "Annulla".
  "Posticipa" lo nasconde e lo fa tornare dopo 60 s di riproduzione effettiva (conta la
  posizione nel video: la pausa non avanza e un salto sposta il riferimento), con gli
  stessi pulsanti e la possibilità di posticipare più volte; se al rinvio mancano meno di
  75 s ricompare negli ultimi 15 s con il conto alla rovescia e allo scadere parte il
  successivo; "Annulla" lo nasconde per questo episodio e a fine video si torna alla
  scheda; se il video finisce mentre il riquadro è nascosto per "Posticipa" parte il
  successivo. La riproduzione continua mentre il riquadro è visibile. Tempi e rinvio in
  `NextEpisodeRules`, funzione pura coperta da test.
- **Riscontro strutturale APK**: del riferimento sono state considerate solo le
  responsabilità ad alto livello (schermata di riproduzione separata dal catalogo,
  gestione del ciclo di vita e del focus da telecomando, banner canale, barra comandi e
  selezione tracce), senza riuso di codice, stringhe, layout o risorse.

### "Continua a guardare", Guida TV e Cerca (PR4)

- **Archivio "Continua a guardare"** in DataStore per server+utente
  (`fvp_continue_watching.preferences_pb`), separato da preferiti e avanzamento e
  compatibile con archivi assenti o parziali: una voce per film (`vod_<id>` con titolo,
  copertina, `categoryId`, `container_extension`, ultimo aggiornamento) e una sola per
  serie (`series_<seriesId>` con copertina della serie e l'episodio da riprendere:
  id, stagione, numero, titolo, estensione). Al massimo 30 voci, dalla più recente.
  Il player aggiorna l'archivio quando salva l'avanzamento (posizione ≥ 30 s): oltre il
  90% la voce film sparisce, la voce serie passa all'episodio successivo della coda
  (`EpisodeQueue`) o sparisce se era l'ultimo. "Segna come visto" su un film toglie la
  voce; "Segna come non visto" non la ricrea. Regole pure in `ContinueWatchingRules`.
- **Riga Continua a guardare in Novità**: riga orizzontale di copertine 2:3 e titoli,
  nascosta (senza titolo né stato vuoto) quando non ci sono voci; per i film mostra la
  barra verde dell'avanzamento, per le serie "S2 E5" e la barra dell'episodio. OK avvia
  subito il player dal punto salvato, senza finestra "Riprendi": per le serie le
  informazioni si caricano al momento (indicatore "Caricamento…" sulla copertina, errore
  senza URL) e la coda parte dall'episodio salvato. Pressione lunga: "Apri scheda" oppure
  "Rimuovi da Continua a guardare"; la rimozione nasconde la voce finché il contenuto non
  viene riprodotto e non modifica i preferiti. Al ritorno dal player il focus torna sulla
  voce (o passa alla prima card di Novità se la voce è uscita). Nella riga compaiono solo le
  voci **riproducibili adesso**: se la lista è spenta, uscita dall'indice o nascosta
  dall'interruttore generale, la sua card non compare (con l'indirizzo diretto il player non
  avrebbe potuto avviare niente). I dati restano archiviati: riaccendendo la lista la card
  torna con il suo punto di ripresa. Le voci dell'account Xtream restano sempre.
- **Sezione Cerca**: campo in alto con la tastiera di sistema del TV (dettatura vocale
  se il TV la offre) e focus sul campo all'ingresso; freccia giù porta ai risultati. La
  ricerca è locale sul catalogo in memoria, senza richieste al server: da 2 caratteri,
  300 ms dopo l'ultima digitazione, confronto senza maiuscole e senza accenti
  (Normalizer NFD) su canali, film e serie. Risultati in tre righe Live, Film, Serie
  (nascoste se vuote), massimo 50 per riga, prima i nomi che iniziano con il testo poi
  quelli che lo contengono poi ordine alfabetico, con il contatore "N risultati". OK su
  un canale riproduce con lo zapping della sua categoria; su un film o una serie apre la
  scheda e al ritorno il focus è sul risultato; pressione lunga aggiunge/toglie dai
  preferiti; stelle, occhio e barra come nelle altre sezioni. Nessun risultato: "Nessun
  risultato per «testo»"; il testo cercato resta tornando nella sezione nella stessa
  sessione. Regole pure in `CatalogSearch`.
- **Riscontro strutturale APK**: delle schermate nuove sono state considerate solo le
  responsabilità ad alto livello (archivio dei contenuti iniziati con ripresa immediata,
  campo di ricerca con tastiera di sistema e risultati per tipo), senza riuso di codice,
  stringhe, layout o risorse.

### "I miei canali" e contenuti protetti: scelta multipla

- **Aggiungi/Rimuovi canali dal telecomando**: la pressione lunga sulla scheda
  "I miei canali" apre un menu con "Aggiungi canali" e "Rimuovi canali"; con la lista
  personale vuota resta solo l'aggiunta. Lo stesso menu a tre voci (Modifica numero,
  Aggiungi canali, Rimuovi canali) è sulla pressione lunga di un canale, in Live, nella
  ricerca e nella sezione Preferiti; sopra il player le due voci in più non compaiono,
  perché lì la pagina di scelta non esiste.
- **Due livelli, non una lista unica**: la pagina di scelta (aggiunta e rimozione, nella
  stessa finestra a schermo intero delle altre schermate) apre sull'**elenco delle
  categorie**, non sui canali. Così da una categoria all'altra bastano poche frecce invece
  di attraversare centinaia di canali. I canali senza categoria finiscono in "Altri canali",
  così nessuno resta fuori dalla selezione; in aggiunta i canali che sono già nella lista
  personale non vengono mostrati (il numero sul tasto conta solo quelli che entrano davvero).
- **Gesti, livello 1 (categorie)**: **pressione breve (OK)** su una categoria **entra** nei
  suoi canali; **pressione lunga** spunta o toglie **tutta** la categoria senza entrare, come
  nei Contenuti protetti, con "✓" quando è tutta scelta o "•" e "3/12" quando è parziale.
  La riga mostra sempre il conteggio: con nessuna scelta il totale della categoria, con una
  scelta parziale quanti sono presi. Con più di una categoria compare anche "Tutti i canali",
  che spunta o azzera l'intera selezione.
- **Gesti, livello 2 (dentro una categoria)**: in cima c'è "Tutta la categoria" (✓ se è
  tutta scelta), che spunta o toglie il gruppo con OK o con la pressione lunga; sotto ci
  sono **solo i canali di quella categoria**, e OK su un canale spunta o toglie il singolo.
  Entrando il focus va sul **primo canale**, non sulla riga del gruppo: un OK dato subito
  non deve spuntare tutta la categoria.
  **Indietro** torna all'elenco delle categorie con il focus sulla categoria da cui si è
  usciti (il secondo Indietro chiude la pagina): la selezione resta, e si vede subito il
  conteggio aggiornato sulla riga della categoria.
- **Canali già in I miei canali (aggiunta)**: non spariscono più dalla pagina. In fondo alla
  categoria compaiono in grigio, con il **simbolo della TV** e la scritta "Già in I miei
  canali"; la riga della categoria mostra anche quanti sono ("· 3 📺"), così si vede a colpo
  d'occhio dove sono finiti e non si aggiunge due volte lo stesso canale. Quelle righe non
  prendono il focus e non rispondono a OK: non c'è niente da scegliere, restano solo da
  leggere. In rimozione non compaiono (lì i canali sono già tutti tuoi).
- **Indietro a due livelli**: **Indietro del telecomando** dentro una categoria torna
  all'elenco delle categorie (non chiude più la pagina) con il focus **sulla categoria da cui
  si è usciti**, anche se è fuori schermo: la lista scorre fino a lì e poi prende il focus.
  Dall'elenco, Indietro chiude la pagina. Vale sia per il tasto del telecomando sia per il
  pulsante in alto.
- **Conferma unica**: il tasto in fondo c'è in entrambi i livelli, solo con almeno una
  scelta, e dice quanti canali muoverà ("Aggiungi (12)", "Rimuovi (3)"); una sola finestra di
  conferma per tutta la selezione, con il focus iniziale su "No" e Indietro che non modifica
  nulla. Una sola scrittura sull'archivio, come nella rimozione multipla dei Contenuti
  protetti.
- **Ordine e numerazione**: i canali scelti si aggiungono **in fondo**, nell'ordine di
  scelta, e la numerazione personale continua dopo l'ultimo esistente (1..N, nessun buco);
  un canale già presente resta dov'è e non viene duplicato. Togliendo, i numeri si
  ricompattano. La selezione non è salvata: si azzera uscendo dalla pagina o con Indietro.
- **Contenuti protetti — pressione lunga sulla categoria**: nell'elenco delle categorie del
  flusso "Aggiungi" la pressione lunga su una riga nasconde (o mostra di nuovo) subito tutta
  la categoria, con la stessa scrittura e lo stesso interruttore della riga "Tutta la
  categoria" dentro la categoria; quella riga resta al suo posto per chi preferisce
  entrare. Regole pure in `MyChannelSelection`, `MyChannelBulk`, `myChannelPickerGroups` e
  `myChannelRemovalGroups`, coperte da `MyChannelBulkEditTest`.

### Ora, volume unico e "Stai ancora guardando?"

- **Ora nel player**: sopra il video compare l'ora corrente `HH:mm`, la stessa
  dell'orologio del menu laterale (stesso formato italiano, stesso font Sora,
  cifre a larghezza fissa, aggiornamento allo scatto del minuto). Nel **Live**
  sta dentro il banner del canale, sopra `#numero · nome`; in **film e serie**
  sta **in basso a destra** della barra comandi, sulla riga dei pulsanti
  Audio/Sottotitoli/Volume/Formato: separata dalla durata (che sta sulla barra di
  avanzamento, sopra) così non si confonde con il minutaggio, e invisibile quando
  la barra è chiusa.
- **Volume unico dell'app**: il livello 0–15 è uno solo per Live, film, serie, Archivio e
  mini-player della **Guida TV**, salvato in `fvp_player_volume.preferences_pb`.
  Il mini-player parte dal livello salvato (mai più a palla dopo che è stato
  abbassato) e i **tasti Volume del telecomando** funzionano anche in Guida TV:
  cambiano il livello, lo salvano e l'anteprima lo segue subito.
  Nel player il pannello del volume si apre con **Su** (film, serie e Archivio; nel Live le
  frecce verticali restano il cambio canale) e **Su/Giù cambiano il livello solo
  finché il focus è sul volume** (radice del player o pulsante "Volume"): appena
  il focus va su un altro comando il pannello si chiude e le frecce tornano ai
  pulsanti, così **Giù** apre di nuovo la barra con la timeline.
  Il pannello si chiude comunque dopo **3 s** senza tasti che agiscano sul
  volume, anche con il focus sul volume: gli altri tasti non rinnovano il
  conteggio.
- **"Stai ancora guardando?"**: avviso a schermo nello stesso stile dei pannelli
  del player (superficie al 60% di nero, angoli 14 dp, bordo bianco al 10%,
  pulsanti compatti), con "Sì, sto guardando" (focus iniziale) e "No, esci".
  - **Serie**: scatta quando parte il **terzo episodio** senza che sia stato
    premuto alcun tasto — i due precedenti sono passati per intero da soli.
    Contano solo gli avvii **automatici** della coda; l'episodio scelto a mano
    non conta e il conto riparte.
  - **Live, film e singolo episodio**: dopo **due ore di riproduzione
    effettiva** (la pausa non conta, un salto avanti non accelera il conto).
  - Qualsiasi tasto azzera il conto degli episodi; il conto del tempo non si
    azzera, perché per queste sorgenti la soglia è "due ore di visione".
  - "Sì, sto guardando" azzera anche il conto del tempo, così l'avviso non torna
    subito dopo; senza risposta entro 60 s il player si chiude e si torna alla
    scheda o alla lista dei canali.
  - Regole pure in `StillWatchingMonitor`, coperte da `StillWatchingTest`.
- **Standby**: fuori dal player lo standby è quello del televisore (nessun
  wakelock nell'app); con il player aperto lo schermo resta accesso e l'avviso
  sopra si occupa delle visioni lunghe.

### VPN WireGuard (solo traffico di FelixVP)

- **Libreria**: `com.wireguard.android:tunnel` (Apache-2.0, vedi `THIRD_PARTY_NOTICES.md`),
  solo nell'app TV; il codice VPN sta in `vpn/` e mai in `data/` o `core/`, compilati
  anche dall'app mobile. Il tunnel ammette **solo il pacchetto di FelixVP**
  (`IncludedApplications`): le altre app della TV restano fuori, qualunque cosa dica il
  file `.conf`.
- **Configurazione dal telefono**: Impostazioni → VPN → "Configura" apre una sessione sul
  relay (`POST /api/vpn/create`) e mostra QR, codice a 6 cifre e tempo residuo. Il QR
  porta alla pagina `/vpn` con la chiave AES-256 nel frammento `#k=` (il browser non la
  manda mai al server): il telefono cifra il file `.conf` (AES-GCM, dati associati
  `felixvp-vpn-v1:<codice>`) e il relay vede solo dati cifrati. La TV controlla
  `GET /api/vpn/status/{codice}` ogni 2 secondi con `Bearer <pollToken>`, decifra,
  verifica il file e azzera la chiave.
- **Archivio**: configurazione cifrata con una chiave dell'Android Keystore
  (`fvp_vpn_config_key`) nelle preferenze `fvp_vpn`, con l'interruttore e il nome del
  server; il testo in chiaro non va mai su disco né nei log.
- **Accensione**: "Accendi" chiede il consenso di Android solo la prima volta (o se un'altra
  VPN l'ha revocato); se viene negato la VPN resta spenta. Se entro 10 secondi non arriva
  l'handshake il tunnel si chiude e FelixVP prosegue senza VPN con un avviso in basso;
  l'interruttore resta acceso e si riprova al prossimo avvio. All'avvio dell'app la VPN
  riparte solo se l'interruttore è acceso e il permesso c'è già: non chiede mai nulla e
  non scavalca un'altra VPN. Dopo ogni cambio le connessioni aperte si chiudono, così le
  richieste seguono il nuovo percorso.

---

## 6. Test

```bash
./gradlew test
```

I test girano in JVM (niente emulatore) e usano OkHttp `MockWebServer`, un orologio
simulato e implementazioni finte per cifrario e preferenze:

| Area | Copertura |
| --- | --- |
| `XtreamClientTest` | login riuscito, `auth` 0, account scaduto, timeout, normalizzazione del server, limite di 4 richieste per host, login mai in parallelo |
| `PairingClientTest` | create, waiting, ready, 404, header `Authorization`, errori di rete, `healthz` |
| `PairingCoordinatorTest` | sequenza dei ritardi 5/10/30 s con orologio simulato, rigenerazione alla scadenza, contenuto del QR |
| `ServerAddressTest`, `ServerInputTest` | regola "codice o indirizzo" e normalizzazione dell'indirizzo |
| `QrMatrixTest` | il QR decodifica in `<PAIRING_RELAY_URL>/?code=<PIN>` |
| `EncryptedCredentialStoreTest` | cifratura dietro interfaccia, nessun dato in chiaro, cancellazione quando la decifratura fallisce |
| `PlayerArrowKeysTest` | frecce verticali del player: su film ed episodi Su apre il pannello del volume e Giù la barra comandi, nel Live restano il cambio canale, il replay di un programma Live si comporta come un film |
| `PlayerVolumeKeysTest` | Su/Giù a volume solo con pannello aperto e focus sul volume, chiusura del pannello appena il focus lascia il volume |
| `SectionSourceSelectionTest`, `FilmSourcePickerTest` | voci della scelta della sorgente solo per le sorgenti con film, apertura sull'ultima usata, ripiego sulla prima se la ricordata non c'è più, riga "Cambia Sorgente" solo con due sorgenti, finestra di scelta con spunta sull'attiva, testo della sorgente non focusabile, nessun badge di sorgente sulle card |
| `SourceRepositoryCleanupTest` | righe orfane eliminate solo senza dati utente, righe con dati utente conservate e nascoste |
| `AggregatedCatalogTest` | catalogo unito senza etichette, categorie omonime delle liste M3U fuse in una, voci in ordine di lista e di file, provenienza negli identificativi, categoria della lista conservata accanto a quella fusa |
| `M3uProtectedContentTest` | contenuti protetti delle liste M3U in Film: categoria nascosta di una lista che toglie i suoi film anche dalla vista unita, categoria fusa rimasta senza film che sparisce, comportamento invariato senza la richiesta esplicita, film nascosto singolarmente, film senza categoria che resta visibile |
| `CatalogModelsTest` | JSON reali tipici con stream_id numerico/testuale, added testuale, campi null, ordine Novità |
| `CatalogClientSequentialTest` | nessuna richiesta concorrente, errore interrompe sequenza senza retry |
| `CatalogCacheTest` | lettura all'avvio, regola 24h, separazione per server+utente, clear su Esci |
| `FavoritesStoreTest` | aggiunta/rimozione, separazione per account, cancellazione con Esci |
| `PairingExpiryTest` | niente sessione durante verifica credenziali salvate, stop dopo 3 scadenze, ripartenza con nuovo codice, riconfigurazione da Impostazioni |
| `ImageClientLimitTest` | limite 4 immagini contemporanee, nessun retry, placeholder iniziali |
| `ImageHeadersTest` | registro degli header delle copertine senza Android: nessun header senza direttiva, un indirizzo con header non ne dà agli altri, forma canonica dell'indirizzo (`https://host` = `https://host/`), sostituzione in blocco per lista, liste diverse che convivono, rimozione |
| `CoverHeadersRequestTest` | richieste vere su `MockWebServer`: la copertina dichiarata riceve Referer e User-Agent, una senza direttive resta identica (niente Referer, User-Agent di OkHttp), le direttive del video non arrivano alla copertina, il percorso completo testo M3U → parser → registro → richiesta, redirect sullo stesso host che conserva gli header, redirect verso un altro host che li toglie, header già presente non sovrascritto |
| `M3uCoverHeadersTest` | propagazione dalla lista scaricata al registro: la lista che dichiara `http-logo-*` riempie il registro, una senza direttive non registra niente, l'aggiornamento che toglie le direttive toglie anche gli header |
| `StreamUrlsTest` | live con **il formato dichiarato dal pannello** (`.ts` se ammesso, `m3u8` solo se `ts` manca), preferenze TS/HLS che forzano solo se ammesse, formato alternativo per il ripiego, film/episodio con e senza estensione, codifica credenziali, `redactStreamUrl` |
| `WatchRulesTest`, `ProgressStoreInMemoryTest`, `ProgressStoreTest` | soglia 30 s, visto al 90%, ripresa, durata mantenuta, separazione per account, archivio vuoto |
| `EpisodeQueueTest` | ordine stagioni/episodi, episodio successivo nella stessa stagione e nella seguente, ultimo episodio |
| `LiveZappingTest`, `PlaybackFormattingTest` | zapping circolare, accelerazione 10/30/60 s, tempi `mm:ss` e `h:mm:ss` |
| `LiveStallDetectorTest` | cane da guardia del Live con tempo simulato: 5 s con il buffer pronto ma fermo, 25 s in caricamento, azzeramento dopo un segnale o un cambio di stato, mai in pausa, mai senza player o a fine stream, soglie sotto il read timeout di rete |
| `LiveAutoRestartTest` | tre riavvii silenziosi (immediati, immediati, 1 s) per gli errori di rete, **due riavvii dedicati** per 456/429 (immediato, poi 1,5 s) con budget separato, mai per le altre risposte HTTP o stream malformati, rigenerazione della sorgente dopo due riavvii consecutivi, azzeramento con un nuovo avvio |
| `MaskedHlsTest` | contenuto che si rivela HLS: `.mp4` e indirizzi senza estensione da riprovare, playlist già dichiarata da lasciare stare, secondo tentativo mai ripetuto, errori di rete e HTTP esclusi, riconoscimento di `.m3u8` con parametri e maiuscole |
| `PlayerArchiveRoutingTest`, `ArchiveVideoStreamTest` | solo LibVLC per la cartella WebDAV, stop e riapertura, letture e seek, errori e origine delle credenziali |
| `PlayerControlsBarTest` | comandi e focus, legenda assente nel VOD e presente nel Replay |
| `PlayerNetworkConfigTest` | valori di rete in un solo posto, sorgente HTTP che li usa, redirect da http a https seguito (dove la sorgente predefinita lo rifiuta), User-Agent invariato, **header della lista sulla richiesta** e 403 senza Referer che diventa 200 con quello della voce |
| `PlayerLoadControlTest` | valori del buffer in `PlayerNetworkConfig` (50 s minimo e massimo, avvio 2,5 s, ripresa 5 s, tempo prima dei byte) e `DefaultLoadControl` che li usa davvero: nessun buffer all'indietro |
| `PlayerLoadErrorPolicyTest` | 3 tentativi 1/2/4 s per film, episodi e manifest; **zero** tentativi interni sul Live progressivo (`.ts`), riconosciuto dall'URL, così l'errore arriva subito e la sorgente si ricostruisce da zero |
| `PlaybackErrorsTest` | ogni risposta HTTP di errore riconosciuta come tale (quindi niente scambio di formato), errori di rete distinti, codici di accesso negato (401/403/409/429/456) e messaggi senza indirizzi né credenziali |
| `ZappingControllerTest` | zapping automatico con orologio finto: intervallo e conto nuovo, canale in errore o in caricamento saltato dopo 5 s, fine lista, "Sì"/"No"/15 s, arresto, durate fuori da 5..120 → 10 (4, 0, 121, null) e vecchi 5/10/15/30 ancora validi |
| `PlayerZappingTest` | Robolectric, un solo `setContent` per test: con OK la barra info del Live si apre con il focus iniziale sul pulsante "Zapping" e un secondo OK avvia lo zapping (solo Live), indicatore dopo l'attivazione, un tasto qualsiasi lo ferma senza cambiare canale, domanda di fine lista con Indietro che torna al canale di partenza; l'OK che apre la barra non avvia lo zapping al rilascio né con le ripetizioni (`repeatCount` 1 e 2), solo un OK nuovo e completo lo fa, e il blocco riparte a ogni apertura della barra |
| `ConnectionsAdvisoryTest` | avviso solo a connessioni piene e TV non in riproduzione |
| `AudioFormatLabelsTest` | mappatura dei mime audio, varianti DTS, canali `2.0`/`5.1`/`7.1`, riconoscimento del decoder FFmpeg |
| `SeekFeedbackTest` | etichette `+10 s`/`−10 s`, somma entro 1,5 s, ripartenza al cambio di verso, passo accelerato |
| `WatchToggleRulesTest`, `ProgressStoreWatchedTest` | visto/non visto sull'archivio in memoria e su DataStore, durata nota e ignota, altre voci intatte |
| `NextEpisodeRulesTest` | tre minuti, episodio corto, durata ignota, rinvio di 60 s e rinvio ripetuto, rinvio sotto i 75 s con conto alla rovescia, salto indietro dopo il rinvio |
| `CatalogRefreshTest`, `CatalogClientTest` | righe Live/Film/Serie, ordine, avanzamento streaming con e senza `Content-Length`, limite emissioni (200 ms / 1%), "In attesa"/"62% · 14,8 di 23,9 MB"/"14,8 MB"/"Elaborazione…"/"Completato · 21.277 elementi"/"Errore", fine aggiornamento |
| `SettingsCatalogProgressDialogTest` | finestra di avanzamento del catalogo con barra per ogni sezione Live/Film/Serie e stati con totale noto, senza totale, in elaborazione, completato ed errore (Robolectric, un solo `setContent` per test) |
| `CatalogSearchTest` | normalizzazione (maiuscole, accenti, spazi), prefisso prima di contiene poi alfabetico, limite 50 per riga, soglia 2 caratteri, catalogo assente |
| `ContinueWatchingRulesTest` | inserimento, ordine per ultimo aggiornamento, soglia 30 s, rimozione del film al 90%, passaggio all'episodio successivo, rimozione all'ultimo episodio, nascondi/ricompari, limite 30, archivio vuoto e voci incomplete |
| `PlayableContinueEntriesTest` | riga Continua a guardare delle liste: voci di lista accesa che restano, lista spenta e lista sparita dall'indice che non compaiono, voce dell'account Xtream sempre presente, ordine dell'archivio conservato, serie filtrata con la sua lista, archivio vuoto |
| `ContinueWatchingStoreTest` | archivio DataStore vuoto, film salvato e riletto, nessuna scrittura sotto 30 s, rimozione al 90%, avanzamento al prossimo episodio, rimozione all'ultimo episodio, nascosta e di nuovo visibile, separazione per account, "Segna come visto" |
| `DrawerSectionsOrderTest` | ordine delle otto voci del menu, etichette delle nuove voci, icone distinte (senza simulazione D-pad) |
| `FocusMarqueeTextTest` | titoli con ellissi e fermi senza focus, marquee su una sola riga, nessuno scorrimento su più righe (Robolectric, senza D-pad) |
| `VpnTransferCryptoTest` | vettore della pagina `/vpn` decifrato, codice diverso e byte alterato rifiutati, IV di 12 byte, limite di 8192 byte, URL del QR, chiave nuova a ogni sessione |
| `VpnConfigParserTest` | file di esempio valido con nome del server dal commento o dall'Endpoint, applicazioni del file sostituite dal solo pacchetto dell'app, file senza `[Peer]` o con chiave non valida rifiutati con il messaggio generico |
| `VpnStoreTest` | cifrario finto: configurazione salvata e riletta, nessun testo in chiaro nelle preferenze, interruttore, cancellazione, configurazione non più decifrabile |
| `VpnRelayClientTest` | create, troppe sessioni, codice non valido, waiting con `Bearer`, ready con IV e testo cifrato, 404 come scaduta |
| `VpnControllerTest` | backend finto (mai il GoBackend nativo): permesso da chiedere all'avvio, connessione con handshake, chiusura senza handshake con avviso, Spegni anche durante la connessione, Rimuovi, nuova configurazione con riavvio, tunnel chiuso dal sistema |
| `VpnSettingsSectionTest` | riquadro VPN con stato finto: solo "Configura" senza configurazione, "Connessa · server" con tre pulsanti, Accendi/Spegni, callback dei pulsanti, riga di stato dentro la pagina "Impostazioni › VPN" |
| `InterfaceSizeSettingsTest`, `SettingsExitButtonTest`, `SettingsUpdateAndExitTest` | pagina Aspetto con la scelta della dimensione dell'interfaccia e le relative etichette, pagina Account con il pulsante di uscita e il riquadro dell'abbinamento da remoto, pagina App con versione, stato dell'aggiornamento, pulsante sempre presente ("Aggiorna" con una versione disponibile, altrimenti "Controlla aggiornamenti") e conferma di uscita |
| `SettingsPagesFocusTest` | focus d'ingresso di ogni pagina sul suo primo elemento focalizzabile (App → pulsante dell'aggiornamento, Catalogo → "Aggiorna catalogo", Account → "Esci dall'account", Aspetto → dimensione attiva, VPN → "Configura"), pagina App senza aggiornamento con "Controlla aggiornamenti" focalizzato che rilancia il controllo manuale, e ogni pagina vera dentro la navigazione con Indietro che torna sulla card |
| `SettingsCardsGridTest` | griglia con dati finti: **dodici card** nell'ordine Account, Aspetto, Contenuti protetti, VPN, Catalogo, Player, App, Backup, Log, Connessione remota, In arrivo, In arrivo; quattro per riga, tre righe piene, con altezze e larghezze uguali; i segnaposto non si aprono e non prendono il focus; la card Log mostra il numero dei problemi e il pallino solo se ci sono; righe di stato con e senza scadenza, per ogni dimensione dell'interfaccia, PIN impostato o no, tutti gli stati della VPN, catalogo aggiornato o in corso, "Zapping ogni N s", versione installata e aggiornamento disponibile; icona della card App arancione (chiave semantica `SettingsCardIconTintKey`) con aggiornamento disponibile e al colore normale senza; nessun pallino degli aggiornamenti dentro le Impostazioni |
| `IssueLogTest`, `IssueLogStoreTest` | regole del Log senza Android: una riga per problema con data e ora, nessun duplicato, la data resta quella in cui è comparso, il messaggio si aggiorna; un problema rientrato esce e, se si ripresenta, torna con data nuova; "Svuota log" tacita le righe e il problema svuotato non torna finché è in corso, mentre un problema nuovo si vede |
| `M3uIssuesTest` | problemi delle liste M3U che finiscono nel Log: lista non più nell'indice (con il nome del file ricordato), indice non raggiungibile, errore definitivo di una lista; nessun messaggio quando l'indice non è ancora stato letto |
| `SettingsLogPageTest`, `SettingsRemotePageTest` | pagina Log con le righe formattate, "Svuota log" come primo elemento e, a Log vuoto, il solo "Torna alle card"; pagina Connessione remota con il pannello del QR e "Mostra un nuovo codice" focalizzato |
| `SettingsPlayerPageTest` | pagina Player con le voci "Durata zapping" e "Formato live": valore al centro tra "−" e "+" (un secondo per OK, pressione prolungata: 500 ms di attesa e poi un secondo ogni 100 ms, con i cambi contati sul `mainClock`), valori salvati in `fvp_player` (10 → 11, 5 fermo al limite con "−" disattivato, 120 fermo al limite con "+" disattivato), scelte rapide 5/10/15/30 con il "✓" solo sul valore attivo e nessuno con 12, valore usato dallo zapping (a 11 s nessun cambio, a 12 s cambio; regola dei 5 s invariata) e Indietro che torna alla griglia con il focus sulla card Player e la riga già aggiornata; "Formato live" parte su Automatico con le tre scelte e il "✓" sull'attiva, scegliere HLS sposta il segno e salva `live_format` (un valore sconosciuto torna ad Automatico) |
| `SettingsNavigationTest` | navigazione con pagine finte: OK su ogni card apre la pagina giusta, Indietro torna alla griglia con il focus sulla card di ingresso, ogni pagina riceve il focus d'ingresso, Indietro da una pagina senza elementi focalizzabili torna alla griglia e non al menu laterale, "Contenuti protetti" apre la schermata con il PIN, la pagina VPN apre la configurazione con il QR, durante lo scaricamento di un aggiornamento Indietro resta sulla pagina; all'ingresso c'è solo la griglia |
| `CacheCleanupTest` | cartelle vere senza Robolectric: conteggio di immagini, aggiornamenti e cache in memoria, APK in uso escluso, cartelle mancanti, arrotondamento dei megabyte |
| `SettingsCacheCleanupTest` | "Svuota cache immagini" con file finti nelle due cartelle: si svuotano tranne l'APK in uso, il messaggio riporta i MB liberati, il catalogo salvato in `filesDir` resta intatto e si rilegge |
| `CategoryConfirmFocusTest` | OK su una categoria di Film, Serie e Live, con l'orologio fermo sotto i 300 ms del debounce: la categoria cambia subito, il focus va alla prima copertina o al primo canale, la voce risulta selezionata finché la colonna resta aperta; con la categoria vuota il focus resta sulla voce e la colonna resta aperta (Robolectric, un solo `setContent` per test) |
| `FilmCardMenuTest` | menù della pressione lunga sulle card film: sulle voci delle liste apre Preferiti e Visto/non visto con l'etichetta dello stato attuale, "Segna come non visto" toglie il segno e l'occhio, la riga Preferiti chiama il preferito, sulle voci Xtream la pressione lunga resta il preferito immediato senza menù |
| `GridLeftEdgeFocusTest` | freccia sinistra nella griglia di Film e Serie: la pressione sposta di una colonna (dalla seconda alla prima), il rilascio dello stesso tocco non sposta più il focus sulla colonna delle categorie, il tocco unico si ferma sulla prima colonna e dal bordo sinistro la colonna delle categorie si apre ancora |
| `NovitaCategoryTest` | la categoria locale è "NOVITÀ" (maiuscola accentata) e il menu laterale resta "Novità", oltre a ordine e filtro delle categorie |
| `CatalogSortingTest` | ordinamento puro delle categorie: data di aggiunta in secondi e millisecondi, data assente in fondo, parità per identificativo decrescente, A-Z con maiuscole e accenti ("Èlite", "elite", "Zorro", "àmbito"), Anno dal campo `year`, dall'anno tra parentesi nel titolo e senza anno, serie con `lastModified` e `releaseDate`, ciclo dei tre ordini e preferenza per categoria con valore non valido che vale "aggiunta" (JVM, nessun emulatore) |
| `CategorySortStoreTest` | preferenze `fvp_sort` vere in Robolectric: valore assente e valore non valido valgono "aggiunta", scelta riletta da una nuova istanza, chiavi `vod_<categoria>` e `series_<categoria>` distinte, ordine delle categorie M3U su chiave sua (`vod_m3u_<sourceId>_<categoria>`) che non tocca quella Xtream, ciclo a due valori date ↔ ordine del file |
| `CatalogSortButtonTest` | pulsante di ordinamento in una categoria di Film e assente in NOVITÀ, OK che passa ad A-Z cambiando il primo titolo e lasciando il focus sul pulsante, ordine che resta uscendo e rientrando nella categoria mentre un'altra resta su "Aggiunti di recente", Freccia su dalla prima riga e Freccia giù dal pulsante, pulsante e preferenza distinti per le Serie (Robolectric, un solo `setContent` per test) |
| `M3uDateIndexSetTest` | ordinamento e Novità con lo storico vero (JVM): pubblicazione in categoria, voce senza data in fondo, ordine del file sempre disponibile, primo inserimento che vince sulla pubblicazione, baseline mai nuova, due liste che non si contaminano, lista aggiunta oggi che non rende nuovi i film noti, lista senza storico che non produce novità |
| `FilmSectionM3uOrderTest` | categorie M3U in Film (Robolectric): pulsante "Ordina: Data" che passa a "Ordina: Ordine del file" cambiando il primo titolo e salvando la scelta sulla chiave M3U, NOVITÀ delle liste senza pulsante e nell'ordine ricevuto, ordine Xtream della stessa categoria che non viene ereditato |
| `NovitaM3uRowTest` | riga **NOVITÀ LISTE M3U** in Home (Robolectric): titolo e riga separati da quelli Xtream, ordine ricevuto, OK che riproduce subito senza scheda, stella e segno "visto", riga assente senza novità |
| `VisibleContentM3uNoveltyTest` | filtro dei contenuti protetti **prima** del taglio (massimo 150 in Home e 120 in Film), ordine di primo inserimento non ricalcolato, sessione bloccata e archivio non letto senza novità, stesse istanze quando non c'è nulla di nascosto |
| `MyChannelBulkEditTest` | selezione multipla pura: aggiunta in fondo nell'ordine di scelta con numerazione che continua dopo l'ultimo, canale già presente non duplicato, rimozione in blocco che ricompatta i numeri, interruttore per canale, per gruppo e per l'intero elenco, gruppi per categoria nell'ordine del catalogo con le categorie vuote saltate e i canali senza categoria in "Altri canali", spunte piena/parziale/assente del gruppo, pagina di rimozione che tiene l'ordine personale e lascia rimovibili i canali spariti dal catalogo (JVM, nessun emulatore) |
| `StillWatchingTest` | "Stai ancora guardando?" puro: silenzio iniziale, avviso al via del terzo episodio automatico e non al secondo, tasto che azzera il conto degli episodi, due ore di riproduzione effettiva che chiedono una volta sola, pausa che non avanza, tasti sparsi che non azzerano le due ore, nuovo contenuto e chiusura del player che ripartono puliti, avanzamenti negativi ignorati (JVM, nessun emulatore) |

---

## 7. Come provare con il server Xtream finto dalla TV

Il repository include un mock Xtream che simula le API senza account reali (`tools/xtream-mock/server.ts`):

Sul Mac, nella radice del repository:

```bash
npm run mock:xtream:visual
```

Il server ascolta su `0.0.0.0:3333` (porta configurabile con `XTREAM_MOCK_PORT`). Dalla TV, sulla stessa rete Wi-Fi/LAN del Mac:

- **Server:** `http://IP-DEL-MAC:3333` (sostituisci `IP-DEL-MAC` con l'indirizzo LAN del Mac, es. `192.168.1.50:3333` — non usare `localhost`, che per la TV è se stessa)
- **Utente:** `demo`
- **Password:** `demo`

Per trovare l'IP del Mac:

```bash
ifconfig | grep 192.
# oppure su macOS 13+: ipconfig getifaddr en0
```

Sulla TV inserisci `http://192.168.1.XX:3333` (esempio) e premi Accedi. Il catalogo visuale contiene 144 film, 220 canali e 42 serie con copertine generate localmente; i profili `small` e `stress` sono disponibili con `npm run mock:xtream:small` e `npm run mock:xtream:stress`.

---

## 8. Note di conformità

- Progetto e codice sono originali: del materiale di riferimento dell'APK sono stati
  considerati solo responsabilità, flussi di focus e proporzioni (vedi
  `docs/APK_STRUCTURE_REFERENCE.md`), senza riuso di codice, stringhe o risorse.
- Logo, banner 320×180 e icona dell'app sono generati da `public/brand/fvp-icon-large.png`
  con fondo `#1C1C1E` e glifo centrato.
- Media3 1.9.0 è usata dal player (Apache 2.0). L'estensione FFmpeg
  `org.jellyfin.media3:media3-ffmpeg-decoder:1.9.0+1` è distribuita con licenza GPL-3.0:
  la sua inclusione nell'APK comporta gli obblighi della licenza, descritti in
  `THIRD_PARTY_NOTICES.md`.
