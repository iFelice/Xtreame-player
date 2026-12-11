# Novità per le liste M3U (analisi e piano)

Stato: **analisi**, nessuna modifica al comportamento dell'app. Questo
documento accompagna il primo passo di codice (lettura delle date) e raccoglie
le decisioni già prese e quelle ancora aperte.

L'app non ha ancora Novità per le liste M3U: la sezione guarda il solo account
Xtream. L'obiettivo è far comparire lì le voci comparse **dopo** la prima
lettura di una lista, senza spostarle dalle loro categorie.

## 1. Perché oggi le voci M3U non possono essere Novità

| Punto | Stato | Dove |
|---|---|---|
| Elenco dei recenti | solo account Xtream: le voci legate a una sorgente sono escluse | `ui/catalog/CatalogViewModel.kt` (`catalogRecentItems`) |
| Film | con la sorgente "Liste M3U" l'elenco dei recenti è vuoto per scelta | `ui/main/FvpMainScreen.kt` |
| Catalogo | la voce M3U non ha `added`: il campo resta `null` | `data/m3u/M3uLibrary.kt` |
| Parser | nessun attributo di data letto | `data/m3u/M3uParser.kt` |

Nessuna delle tre esclusioni riguarda l'estensione del file: anche una lista
`.m3u8` letta come lista estesa non produce recenti. Il blocco è nel codice.

## 2. Formato delle date (concordato)

`tvg-published` e `tvg-added`, facoltativi, sulla stessa riga `#EXTINF`, epoch
UTC in secondi. **Non sono standard**: sono l'estensione concordata con chi
prepara le liste di prova, e il parser funziona anche senza. Nessun alias non
concordato (`published`, `added`, date testuali) e nessuna data presa da
`#EXTVLCOPT`. Dettagli e valori non validi: `data/m3u/M3uDates.kt` e
`apps/android-tv/README.md`.

## 3. Regole decise

### 3.1 Ordinamento dentro le categorie
1. `tvg-published`, se valida;
2. altrimenti `tvg-added`, se valida;
3. altrimenti, **solo per una voce comparsa dopo la prima lettura della
   lista**, il primo avvistamento locale;
4. altrimenti nessuna data.

Le voci già presenti alla prima lettura (la **baseline**) senza date restano
senza data: stanno in fondo all'ordine "dal più recente" e non ricevono una
data inventata. Non si usa `min(published, added)` né `fetchedAtMillis` come
ripiego: sarebbero date finte, uguali per tutte, e creerebbero una falsa ondata
di novità.

### 3.2 Novità
- L'idoneità viene dal confronto con la baseline, **non** dal solo valore di una
  data: una voce è nuova se è comparsa dopo la prima lettura completa e
  riuscita della lista. Un confronto di soli timestamp al secondo non basta,
  perché due operazioni possono cadere nello stesso secondo.
- L'ordine dentro Novità usa il **primo inserimento** (`tvg-added`, altrimenti
  primo avvistamento locale), **non** la data di pubblicazione sul sito: un film
  del 1994 inserito ieri è una novità, uno pubblicato ieri ma presente da mesi
  non lo è.
- La baseline si crea solo dopo un caricamento **completo e riuscito**: errore,
  risposta parziale o lista vuota sospetta non aggiornano né baseline né
  storico.

### 3.2.1 Baseline e voci comparse dopo

`M3uNoveltyEntry` ha un campo `baseline: Boolean` (predefinito `false`, così i
file già scritti restano leggibili). È `true` per le voci viste alla prima
lettura completa e per quelle del riallineamento dopo una prima lettura corta,
`false` per le voci scoperte in una lettura normale.

Serve perché una voce della baseline ha comunque una data di primo avvistamento
scritta nello storico, ma **non è comparsa davanti all'utente**: senza il campo,
data grezza e "comparsa dopo" sarebbero indistinguibili e l'ordinamento
riceverebbe una data inventata. `M3uDateIndex` legge solo le voci con
`baseline = false`.

### 3.3 Identità
- La chiave resta `M3uLibrary.stableId` (hash del `tvg-id`, altrimenti
  dell'indirizzo): è quella già usata da preferiti, avanzamento e contenuti
  protetti, e non va cambiata.
- **Nessuna associazione automatica** per `tvg-name` o per il solo percorso
  dell'indirizzo: sono ambigue e unirebbero contenuti diversi.
- Se cambia l'indirizzo della lista cambia il `sourceId` (`m3u_<hash(url)>`):
  per quella lista si crea una **nuova baseline**, senza tentare di riconoscerla
  dal nome del file.

### 3.4 Storico
- Una voce conosciuta che scompare e ritorna **non** torna nuova, indipendentemente
  da quanto tempo è passata: nessuna finestra di 30 giorni.
- Lo storico **non viene potato automaticamente per anzianità**: una rimozione per
  tempo riporterebbe come nuove voci conosciute. Al tetto di
  `M3uNoveltyRules.MAX_TRACKED_ENTRIES` (20 000 voci per lista) **non si scrive**:
  resta lo stato precedente e la lista mostra il problema nel Log.
- La prima lettura crea la baseline solo con almeno **3** voci. Con 1-2 voci o
  lista vuota serve una conferma esplicita e nel frattempo non si scrive nulla.
- Una riduzione **sotto la metà** delle voci note è sospetta: niente aggiornamento
  automatico, si chiede conferma. La conferma vale **solo** per il contenuto
  esaminato (impronta SHA-256 degli identificativi): se la lista cambia nel
  frattempo, la verifica va ripetuta.
- Riduzione confermata: le voci note mantengono identità e date; le voci **mai
  viste** entrano in Novità con la data della lettura confermata. La conferma
  dice "la riduzione è voluta", non "tutto dentro è vecchio".
- Primo caricamento fallito, vuoto o parziale: nessuna baseline, nessun storico
  scritto. Un caricamento troncato senza errore è l'unico caso non rilevabile:
  la lettura dopo entra nella regola della metà.
- File dello storico illeggibile: rinominato in `<nome>.corrotto` e **mai**
  sovrascritto; lo storico riparte dalla conferma del primo caricamento.

### 3.5 Orologio della TV
- Se l'ora è **indietro** di oltre 60 s rispetto all'ultimo salvataggio dello
  storico, non si scrive e la lista viene segnalata.
- Il **riallineamento** non cancella nulla e non tocca le date precedenti: mostra
  prima quante voci nuove entrerebbero, registra quelle mai viste con la data del
  riallineamento e segnala le date salvate che, con l'ora corretta, risultano nel
  futuro.
- Con la TV indietro le date dichiarate oltre 30 giorni vengono ignorate e
  l'ordinamento di categoria ripiega sull'ordine del file. **Nessuna falsa
  novità**: l'idoneità è insiemistica, non temporale.

### 3.6 Duplicati con lo stesso `tvg-id`
I suffissi `-2`, `-3`… dipendono dall'ordine del file: dopo un riordino possono
scambiarsi, e con loro le date. È un limite accettato e documentato; l'unica
difesa è scrivere `tvg-id` distinti.

### 3.7 UI
- In **Film**, Novità mostra le novità della sorgente selezionata; con "Liste
  M3U" aggrega tutte le liste abilitate (`CatalogUiState.m3uNovelties`), con il
  tetto di 120 voci della categoria. Con "Xtream" la stessa categoria resta
  quella dell'account, con i suoi recenti: le due viste non si mescolano mai.
- **Ordinamento delle categorie M3U**: due soli valori, "Data" e "Ordine del
  file" (`M3uCategoryOrder`, predefinito "Data"). Le date seguono la regola di
  `M3uDates`: pubblicazione → inserimento dichiarato → primo avvistamento dopo
  la baseline; le voci senza data vanno in fondo, mai con una data inventata.
  La scelta è salvata **per categoria** con una chiave `fvp_sort` separata
  (`vod_m3u_<sourceId>_<categoria>`), quindi non viene mai letta come l'ordine
  di una categoria Xtream con lo stesso nome. La NOVITÀ non si riordina: resta
  sul primo inserimento/avvistamento.
- In **Home** le novità Xtream e quelle M3U restano **separate**: la riga
  "NOVITÀ LISTE M3U" ha il suo titolo, compare solo quando c'è almeno una
  novità e mostra 60 voci al massimo.
- **Filtro dei contenuti protetti prima del taglio**: `visibleContent` toglie le
  voci nascoste e solo dopo si applica il tetto (60 in Home, 120 in Film), quindi
  una voce nascosta non consuma un posto visibile.
- La novità di una voce è spiegata dalla lista della voce stessa
  (`M3uDateIndexSet`): una lista aggiunta oggi non rende nuova la sua baseline,
  e la data di una voce non viene presa dallo storico di un'altra lista.
- OK su una voce M3U avvia il player direttamente, come oggi. Anche la riga
  NOVITÀ M3U della Home apre subito la riproduzione.
- Le voci non escono dalle loro categorie: Novità è una vista in più.

### 3.4.1 Dove si risolvono le conferme

Le conferme si risolvono in **Impostazioni › Account › Liste M3U**, dove c'è già
l'elenco delle liste: in fondo alla pagina compare la sezione **"Storico delle
date"**, solo quando almeno una lista ha qualcosa da chiedere. Ogni riga dice
cosa ferma lo storico, **cosa succederà prima della conferma** (con i numeri:
quante voci entrano in Novità, quante restano come "sparite", quante date sono
nel futuro) e offre solo le azioni che portano da qualche parte:

| Stato | Azione offerta | Cosa succede |
|---|---|---|
| Prima lettura corta | "Crea la base di riferimento" | Le voci diventano la base: **nessuna** entra in Novità |
| Riduzione sospetta | "Conferma la riduzione" | Le voci mai viste entrano in Novità, le note restano nello storico come sparite |
| Orologio indietro | "Riallinea all'ora della TV" | Lo storico si sblocca; le date nel futuro **non** si toccano |
| Storico pieno | nessuna | Niente viene scritto, niente viene potato |
| File corrotto | "Verifica di nuovo la lista" | La copia rotta resta accanto a quella nuova; la lista riparte dalla conferma della prima lettura |
| Date nel futuro (sbloccato) | nessuna | Solo un avviso: spariranno quando l'orologio le raggiungerà |

Regole che il pannello non viola mai:

- la conferma è legata all'**impronta** del contenuto esaminato: se la lista
  cambia mentre il pannello è aperto, la conferma non si applica e la verifica
  viene rifatta (l'azione dice "La lista è cambiata: la verifica è stata
  rifatta");
- **niente cancellazioni**: lo storico non si svuota e le voci sparite restano
  registrate, quindi se tornano non diventano nuove;
- **nessuna associazione automatica**: le azioni non uniscono voci con
  identificativi diversi, né usano titoli o percorsi degli indirizzi;
- le date nel futuro si calcolano sul **primo** avvistamento, l'unica data che
  nessuna lettura riscrive: l'ultimo avvistamento cambia a ogni lettura e non
  direbbe niente di stabile.

Se l'utente **ignora** l'avviso non succede niente di distruttivo: lo storico
resta fermo com'è, la lista continua a comparire nel catalogo con le date
dichiarate e le voci già note, e nessuna data viene inventata. L'unico effetto è
che quella lista smette di guadagnare voci nuove finché la conferma non arriva;
la riga resta lì, quindi il problema non sparisce da solo.

## 4. Piano a passi

1. **Fatto**: `M3uDates` (lettura e regole delle date), due campi su `M3uEntry`,
   lettura nel parser, documentazione. Nessun cambiamento visibile.
2. **Fatto**: storico (`M3uNoveltyRules` + `M3uNoveltyStore`): baseline solo dopo
   una lettura completa, conferme legate al contenuto, orologio, file corrotto,
   tetto senza potatura. Non è ancora chiamato da nessuna schermata.
3. **Fatto**: `VodStream.added` dalle date. `M3uDateIndex` sceglie la data
   (pubblicazione → inserimento dichiarato → primo avvistamento dopo la
   baseline → nessuna); `M3uLibrary.buildCatalog` la scrive in secondi e
   `M3uSourceService` la usa in `catalogFor` dopo ogni download riuscito. Gli
   identificativi non cambiano.
4. **Fatto per i dati**: `M3uNoveltyItems.select` prepara l'elenco dei recenti
   M3U (massimo 120 in Film, 60 in Home, ordinati per primo
   inserimento/avvistamento, **senza** quota per singola lista) applicando il
   filtro dei contenuti protetti **prima** del limite: una voce nascosta non
   occupa un posto visibile.
5. **Fatto**: pannello "Storico delle date" in Impostazioni › Liste M3U per
   prima lettura corta, riduzione sospetta, orologio indietro, storico pieno e
   file corrotto, con l'effetto scritto prima della conferma.
6. **Fatto**: UI. In Film la categoria NOVITÀ mostra le novità delle liste
   quando la sorgente scelta è "Liste M3U" (`m3uNovelties`), e la pagina Novità
   della Home ha la riga separata **NOVITÀ LISTE M3U**.
7. **Fatto**: ordinamento delle categorie M3U con le date, confinato a
   `FilmSection` e con una chiave di preferenze sua (`M3uCategoryOrder`).

### 4.1 Come sono collegati i pezzi

- `M3uSourceService.playlist()` chiama `refreshDates` **solo** nel ramo di
  download riuscito: errori di rete, risposte parziali e conferme in sospeso
  non toccano lo storico (`M3uNoveltyStore.applyRead` restituisce la decisione
  e non scrive). Il risultato finisce in `dateIndices` e da lì in `catalogFor`.
- `recordDates` è pubblico perché è l'unico punto in cui lo storico cambia.
  `refreshDates` lo chiama in silenzio (`runCatching`): un problema dello
  storico non deve far fallire il catalogo, che resta usabile con le date
  dichiarate dalla lista.
- Senza `M3uNoveltyStore` (test esistenti, liste mai lette) `datesFor` è `null`
  e il catalogo è identico a prima: nessuna data, nessuna novità.
- **Avvio dalla copia su disco**: quando `playlist()` restituisce la copia (non
  scaduta, oppure dopo un errore di rete) chiama `ensureDates`, che ricostruisce
  `dateIndices` leggendo lo storico con `M3uNoveltyStore.load` — **senza**
  scrivere, **senza** `applyRead` e quindi **senza** nuova baseline. Così Novità
  e ordinamento per data ci sono subito dopo un riavvio, anche offline. Storico
  assente o illeggibile: l'indice resta com'era (voci senza data); conferma in
  sospeso: resta in sospeso, perché `ensureDates` non decide nulla. Un indice
  già pubblicato da una lettura vera non viene sostituito.

## 5. Decisioni ancora aperte

- **Backup**: le date e lo storico entrano nel backup (`.fvpbackup`) o restano
  locali come le altre cache delle liste? Oggi nessun dato M3U è nel backup e,
  se restano locali, una reinstallazione ricrea la baseline senza segnare nulla
  come nuovo. Va progettata in una fase separata, con compatibilità e ripristino;
  per ora il backup **non** è toccato.
- **Conferme**: risolte in Impostazioni › Liste M3U (vedi 3.4.1). Resta aperto
  se una conferma in sospeso debba comparire anche nel Log dei problemi
  permanenti, così si vede senza aprire la pagina.
- **Tetto dello storico superato**: resta "non scrivere e segnalare". Manca la
  decisione su cosa offrire all'utente (per esempio alzare il tetto o dire quali
  liste lo superano).
- **TestScript**: il formato è congelato qui e nel README; le liste di prova
  vanno aggiornate in un passo separato, quando richiesto. La prova manuale su
  TV (lista di test con date, baseline, ordine categoria/Novità, riavvio,
  telecomando) è descritta in `docs/M3U_NOVITA_PROVA_TV.md`.
