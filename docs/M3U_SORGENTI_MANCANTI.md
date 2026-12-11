# Liste M3U che spariscono dopo un riavvio senza rete (diagnosi e correzione C1/C2)

Rilievo dalla prova su emulatore della PR #116: lista di test caricata, baseline
corretta, novità e ordine giusti; poi **server della lista fermato** e app
chiusa/riaperta; senza "Aggiorna catalogo" **in Film → Cambia sorgente manca del
tutto "Liste M3U"**, non solo la categoria NOVITÀ. Lo stesso è riferito
nell'app attuale (release).

Stato: **diagnosi + C1/C2 applicate** (§6). Nessun dato cancellato, nessuna
modifica al comportamento Xtream, nessun merge. C3 è ancora una proposta.

Legenda delle affermazioni:

- **[riprodotto]** letto nel codice di questo ramo, con riferimenti di file e
  riga;
- **[test]** coperto da un test automatico esistente o da scrivere;
- **[ipotizzato]** conseguenza verosimile ma da confermare in prova;
- **[da decidere]** scelta di prodotto da prendere prima di correggere;
- **[applicato]** codice di questo ramo, con i test di §7.

---

## 1. La catena che porta "Liste M3U" nell'elenco delle sorgenti

Chi decide se una lista esiste nel catalogo è **`EncryptedSourceStore.load()`**,
non `M3uSourceService` e non la cache della lista:

1. `EncryptedSourceStore` riceve gli indirizzi da
   `m3uUrls = { m3uUrlRegistry.playlists() }`
   (`AppContainer.kt:348`) **[riprodotto]**;
2. `m3uUrlRegistry` nasce da `M3uUrlRegistry(Sources.parseM3uUrls(BuildConfig.FVP_M3U_URL))`
   (`AppContainer.kt:384-386`): le **voci** configurate restano in
   `configuredEntries`, ma le **liste effettive** (`playlists`, quelle che
   diventano sorgenti) sono solo quelle **risolte a runtime** in
   `M3uUrlRegistry.resolvedLists`, che parte **vuoto**
   (`M3uUrlRegistry.kt:24-28`) **[riprodotto]**;
3. `configuredM3uIds()` (`SourceStore.kt:81-82`) costruisce la mappa
   id→indirizzo **da `playlists()`**: con il registro vuoto la mappa è vuota
   **[riprodotto]**;
4. `load()` scarta ogni riga M3U senza indirizzo:
   `SourceType.M3U -> source.m3uUrl != null` (`SourceStore.kt:87-88`)
   **[riprodotto]**;
5. senza righe M3U, `SourceRepository.enabledSources()` non restituisce nessuna
   lista, quindi `CatalogViewModel` non ha parti M3U e `FilmSection` non ha la
   voce "Liste M3U" in "Cambia sorgente" **[riprodotto]**.

Le righe delle liste **non vengono cancellate**: `loadAll()` continua a
restituirle (con l'interruttore e l'etichetta `M1`), semplicemente senza
`m3uUrl` finché il registro è vuoto (`SourceStore.kt:100-130`). Infatti
`SourceRepository.storedM3uSources()` le legge proprio da `loadAll()` per il Log
`SourceRepository.kt:39-40` **[riprodotto]**.

**La cache della lista c'entra solo in parte.** `M3uCache` (la copia su disco) e
lo storico delle date servono a *mostrare* la lista, ma non a *farla esistere*:
l'esistenza dipende dal registro degli indirizzi.

## 2. Da dove viene il registro, e perché il riavvio lo azzera

`resolvedLists` è **memoria di processo**: non è salvato su disco
(`M3uUrlRegistry.kt`) **[riprodotto]**. Con C1 accanto c'è `directEntries`, che
riprende dal disco solo le voci riconosciute come lista diretta (§6.1). Si riempie solo con
`M3uSourceService.prepare()`, che:

- scarica ogni voce configurata, riconosce lista o indice e ricava le liste
  effettive; salvando lo snapshot dell'esito in `M3uIndexCache`
  (`m3u_index.json`, `M3uSourceService.kt:189-226`) **[riprodotto]**;
- **in caso di errore** usa lo snapshot salvato solo per dire *quali liste*
  derivano da quella voce:
  `playlists = snapshot?.entries?.get(entry) ?: listOf(entry)`
  (`M3uSourceService.kt:537-544`) **[riprodotto]**;
- chiama `registry.update(...)` **solo se `mapping` non è vuoto**
  (`M3uSourceService.kt:212-221`): con tutte le voci in errore e senza snapshot,
  `mapping` è vuoto e il registro resta vuoto **[riprodotto]**;
- `registry.update()` ignora comunque una lista vuota
  (`if (clean.isNotEmpty())`, `M3uUrlRegistry.kt:36-38`) **[riprodotto]**.

Quindi: **la copia dell'indice su disco è la sola cosa che può far esistere le
liste all'avvio senza rete**, e vale finché `M3uRefreshSchedule.shouldRefresh`
dice di no (`M3uSourceService.kt:192-195`) **[riprodotto]**.

## 3. Il percorso d'avvio, passo per passo

`CatalogViewModel.init` (`CatalogViewModel.kt:207-232`) **[riprodotto]**:

```text
prepareM3u(false)                    → M3uSourceService.prepare(): risolve indice, riempie il registro
val sources = enabledSources()        → legge EncryptedSourceStore.load() → righe M3U solo se il registro ha la lista
m3uParts = loadM3uParts(sources)      → M3uSourceService.playlists(sources): per ogni lista, playlist()
```

`M3uSourceService.playlist()` (`M3uSourceService.kt:145-185`) **[riprodotto]**:

- trova la copia (memoria, poi disco) e se **non è scaduta** la restituisce e
  chiama `ensureDates` → **nessuna rete**;
- se **è scaduta o non c'è copia**, scarica; su **errore** registra l'errore,
  programma i tentativi (30 s, 120 s, 300 s; `DEFAULT_RETRY_DELAYS`, `M3uSourceService.kt:621`) e restituisce la
  copia tenuta in mano (`current`), **se c'è** (`M3uSourceService.kt:172-179`)
  **[riprodotto]**;
- in entrambi i casi in cui restituisce la copia chiama `ensureDates`, che
  ricostruisce le date dallo storico in sola lettura (correzione precedente)
  **[riprodotto]**.

## 4. Cosa succede nei quattro casi

| Caso | Cosa fa il codice | Esito atteso | Nota |
|---|---|---|---|
| **A. Riavvio, server acceso, indice ancora valido** | `prepare` esce subito (copia indice non scaduta) ma il registro è vuoto; `sources` è vuoto; **nessuna lista entra nel catalogo**; `refreshM3uIfDue` (ogni 5 min) lo nota solo se `isIndexRefreshDue` o `isRefreshDue` | **niente "Liste M3U" per fino a ~5 minuti**, finché non si preme "Aggiorna catalogo" | [riprodotto] |
| **B. Riavvio, server spento, indice ancora valido** | come A, ma `isIndexRefreshDue` dice "non scaduto", quindi il check periodico **non rilegge** e il registro **resta vuoto a tempo indeterminato** | **"Liste M3U" non c'è**, NOVITÀ compresa, anche se la copia della lista e lo storico sono su disco | [riprodotto] ← **è il caso osservato** |
| **C. Riavvio, server spento, indice scaduto** | `prepare` scarica, fallisce, riprende le liste dallo **snapshot** dell'indice: se c'è, la lista esiste e `playlist()` prende la copia scaduta, l'errore è registrato ma la lista si vede | lista visibile con la copia, riga d'errore non bloccante | [riprodotto] — spiega perché a volte "va" |
| **D. Prima installazione, server spento** | nessuna copia indice, nessuna copia lista | nessuna lista: corretto | [riprodotto] |

Conclusione **del codice prima di C1/C2**: la copia locale viene esposta solo se
il registro degli indirizzi è già popolato (caso C). Un errore di rete **non**
nasconde la copia di per sé — `playlist()` la restituisce anche dopo un errore
**[riprodotto]** — ma **impedisce al registro di esistere** quando l'indice non è
risolvibile, e in quel caso la lista non arriva nemmeno al punto di usare la
copia (casi A e B).

Con C1/C2 (§6) A e B cambiano esito: con un indirizzo **diretto** la lista c'è
subito (registro ripreso dalla copia, nessuna richiesta); con un **indice** il
primo controllo periodico lo risolve (C2) invece di aspettare il prossimo
orario, e nel frattempo non nasce nessuna riga finta. C resta uguale; D resta
corretto.

### 4.1 Il caso A è un difetto anche con la rete

Anche col server acceso, all'avvio nessuno popola il registro: `prepare` si
fida della copia dell'indice e torna senza risolvere. Le liste compaiono solo
quando `refreshM3uIfDue` rilegge (`isIndexRefreshDue` o `isRefreshDue` vere),
cioè entro ~5 minuti, oppure con "Aggiorna catalogo" **[riprodotto]**. È
coerente con la sensazione "a volte all'avvio non c'è, poi compare".

### 4.2 Perché "sparisce tutto" e non solo NOVITÀ

Perché la riga M3U viene filtrata **prima** di costruire il catalogo
(`SourceStore.kt:87-88`), non nel calcolo delle date. Lo stesso vale per la
pagina **Impostazioni › Account › Liste M3U**: legge `state.sources`, cioè
`sources()` e non `loadAll()`, quindi nell'elenco non c'è nessuna riga da
riaccendere **[riprodotto]** (`SettingsPages.kt:322-327`, `M3uListsPage.kt:89-90`).

### 4.3 Perché lo stesso comportamento c'è nell'app attuale

`M3uUrlRegistry`, il filtro `m3uUrl != null` e `prepare()` arrivano **da prima
di questa PR**: sono già su `main` (verificato con `git show origin/main:` sui
file `M3uUrlRegistry.kt`, `SourceStore.kt`, `AppContainer.kt`; introduzione con
#115, `53f04786`) **[riprodotto]**. La PR #116 non introduce la sparizione: la
rende più evidente perché ora c'è una categoria (NOVITÀ) che si aspetta di
esserci.

### 4.4 Nessuna traccia nel Log

`M3uIssues.active` segnala le liste uscite dall'indice **solo se**
`indexedUrls.isNotEmpty()` (`M3uIssues.kt:39`) e `indexedListUrls()` legge dal
registro (`M3uSourceService.kt:525-529`). Con il registro vuoto non c'è né riga
"fuori indice" né errore: **il Log resta pulito** e il problema è invisibile
**[riprodotto]**. Questo è il motivo per cui il rilievo arriva dall'utente e non
da un avviso.

## 5. Cosa è riprodotto e cosa è solo ipotizzato

**Riprodotto leggendo il codice [riprodotto]:** la dipendenza
registro→riga sorgente→"Cambia sorgente"; il registro solo in memoria;
`prepare` che non risolve se non è "scaduto"; il registro che resta vuoto se
nessuna voce si risolve; il filtro `m3uUrl != null`; `playlist()` che restituisce
la copia anche dopo un errore; il Log silenzioso; la presenza dello stesso
meccanismo su `main`.

**Riprodotto in test [riprodotto: `M3uColdStartSourcesTest`]** la catena vera
(registro → copia dell'indice → store cifrato → repository), con la copia della
lista valida e il server spento: prima di C1/C2 la riga M3U non esisteva. I
quattro test che lo fissano sono descritti in §7.

**Da confermare in prova [ipotizzato]:** che nella sessione di prova l'indice
fosse davvero "non scaduto" (cioè che il riavvio non sia caduto dopo uno degli
orari 08:30/14:30/18:30/22:30 — altrimenti il caso sarebbe A/C); che nella
configurazione usata ci fosse **un indirizzo diretto** e non un indice (con un
indice, lo snapshot può salvare la situazione); che non ci siano state
disinstallazioni o `pm clear` che abbiano tolto `m3u_index.json`.

Il codice di C1/C2 non dipende da quale dei due sia vero: se l'indirizzo è
diretto, la lista compare a freddo; se è un indice, il primo controllo
periodico la risolve (C2) e nel frattempo non nasce nessuna riga finta. La
prova di §8 serve quindi a **confermare la diagnosi**, non a decidere il fix.

**Non è la causa [riprodotto]:** l'interruttore generale "Mostra" delle liste
(`SharedPreferencesM3uListsVisibility`, chiave `m3u_lists_visible` in
`fvp_sources`, acceso se assente): non è toccato dal riavvio; il permesso di
rete; `clearCaches()` (non tocca `filesDir`); lo storico delle date (la
correzione di `ensureDates` funziona, ma arriva **dopo** il punto in cui la
lista è già stata filtrata).

## 6. Correzione (C1 e C2 approvate e applicate)

Obiettivo: **una lista configurata esiste anche a freddo**, e la copia su disco
si usa appena c'è; nessun dato cancellato; nessun effetto su Xtream.

### 6.1 C1 — il registro conosce le liste dirette `[applicato]`

`M3uUrlRegistry.playlists()`: se una risoluzione in questa sessione c'è stata,
restituisce quella (come prima). Se non c'è, ripiega su `directLists()`: le voci
che il **contenuto** ha già dimostrato essere liste dirette (`#EXTM3U`).

Il punto delicato, e il motivo per cui C1 non è una riga, è **come si riconosce
una lista diretta senza rete**. Non basta `resolvedLists.ifEmpty {
configuredEntries }`:

- non si può dedurre dall'indirizzo (l'estensione non dice niente, e un indice
  può finire in `.m3u8`);
- non si può dedurre dalla sola copia dell'indice (`m3u_index.json`): quando una
  voce **non risponde**, `resolveEntry` la salva come `[voce]` "per non perdere
  la copia su disco". Un indice irraggiungibile è quindi indistinguibile da una
  lista diretta leggendo lo snapshot, e il ripiego ingenuo avrebbe creato
  esattamente le righe finte `M<n>` che si volevano evitare.

Da qui `M3uDirectListStore` (`files/m3u_direct_lists.txt`): solo indirizzi,
rielaborati dalla **sola** risoluzione riuscita (`M3uIndex.looksLikePlaylist`).
Un indice non ci entra mai. Il registro lo riprende all'avvio, senza rete e senza
toccare né storico né copia della lista.

Le altre garanzie chieste restano, e sono nei test:

| Rischio | Comportamento |
|---|---|
| indice interpretato come playlist | il ripiego contiene solo voci riconosciute dal contenuto; un indice non risolto non compare (§7 test 2, 4) |
| sorgenti fittizie per un indice | l'indirizzo dell'indice non diventa mai `M<n>`: senza risposta e senza copia `playlists` resta vuoto |
| indice intenzionalmente vuoto | `EMPTY` è una risposta solo se il file è **solo commenti**: svuota alla seconda lettura concorde; `INVALID_CONTENT`, `TRUNCATED` ed elenco rimpicciolito **non** svuotano (§6.1.1) |
| lista rimossa dalla configurazione | `directLists()` è filtrato su `entries()`: non riappare |
| lista disabilitata | l'interruttore vive nella riga salvata, non nel registro: resta spenta e fuori da `enabledSources()` |

**Cambio di semantica, limitato e da dire**: prima, un indice che rispondeva
senza liste faceva tornare le liste dello snapshot (`snapshot?.entries`). Ora
`EMPTY` non ripiega più. Restano invariate le altre due: copia della lista
scaduta → rilettura; errore di rete → copia + riga d'errore.

### 6.1.1 Quando "vuoto" è davvero una risposta `[applicato dopo la revisione]`

La prima versione di C1 trattava `EMPTY` come risposta certa e svuotava il
registro. **Era un difetto**: `M3uIndex.parse` salta in silenzio ogni riga che
non sia un URL assoluto, quindi una pagina d'errore HTML, il corpo di un proxy o
un file scaricato a metà producevano `EMPTY` — indistinguibile da un indice
scritto senza liste. Con C1 quella risposta avrebbe fatto **sparire le
sorgenti**, cioè proprio il difetto in riparazione.

Ora la regola è a più livelli:

| Contenuto | Esito | Liste di prima |
|---|---|---|
| solo commenti e righe vuote | `EMPTY`, `isDeliberatelyEmpty` | **sostituite** (svuotate), ma serve la conferma qui sotto |
| righe che non sono indirizzi (HTML, proxy, file rotto) | `INVALID_CONTENT` | restano, riga d'errore |
| indirizzi validi + una riga rotta | `Success(complete = false)`, `TRUNCATED` | gli indirizzi valgono, la risposta **non** conta come intera |
| elenco raggiungibile che rimpicciolisce | riga d'errore "sembra incompleto" | restano tutte |

**Limite dichiarato del riconoscimento**: una riga si conta come rotta solo se
non comincia con `http://`/`https://` o contiene spazi. Un URL **troncato che
resta sintatticamente valido** — `http://server.ese` è un ospite legittimo, e
anche `http://server.esempio:8080/lista` è un URL completo — non si riconosce in
nessun modo dal testo. Per questo la difesa vera è la guardia sul **numero**:
se l'elenco rimpicciolisce di colpo, niente viene sostituito. Il caso
"indice troncato" coperto dai test è quindi quello con una riga evidentemente
rotta; il troncamento "silenzioso" lo assorbe `M3uIndexIntegrity`, e una
rimozione vera si vede alla seconda lettura.

La regola dell'elenco effettivo è **una sola** (`M3uSourceService.prepare`):
finché non è tutto pulito — ogni voce ha risposto e nessun elenco è sospetto —
non sparisce niente; vale l'elenco letto solo quando tutte le condizioni tengono.
Un primo tentativo applicava la fusione soltanto alle voci sospette: una lettura
**incompleta** (troncata, o con una voce in errore) sostituiva comunque in parte
l'elenco e poteva togliere una sorgente. L'ha trovato la CI, non la rilettura.

L'ultimo caso è `M3uIndexIntegrity`: `0` liste al posto di alcune, oppure meno di
un terzo con almeno tre liste prima. Una pagina d'errore con `200` può anche
essere un indice di una riga sola: il confronto con l'elenco di ieri è l'unico
modo di accorgersene. Lo stato è **esplicito** (`snapshot.suspicious`), non
dedotto dal contenuto, così non si aggira con un file costruito ad arte.

E per non bloccare per sempre un indice svuotato davvero: la prima lettura corta
non tocca niente, la **seconda concorde** viene accettata. Una rimozione reale si
vede un giro dopo; un file arrivato male non fa sparire niente, e un errore di
rete in mezzo **non** azzera il dubbio (si confronta ancora con le liste di
ieri). Test: `M3uIndexIntegrityTest`, i casi "non svuota" e
`un indice svuotato per scelta viene accettato alla seconda lettura` in
`M3uColdStartSourcesTest`, più `M3uIndexTest` sui nuovi esiti dell'analisi.

### 6.2 C2 — se non c'è nessuna lista, risolvere subito `[applicato]`

`M3uIndexResolution.mustResolveNow` (funzione pura, provata a parte): vero se ci
sono voci configurate, non si è ancora provato in questa sessione e non c'è
nessuna lista da mostrare. `prepare()` lo usa per ignorare la scadenza;
`isIndexRefreshDue()` per non uscire prima del controllo periodico.

La forzatura è **una sola per sessione**: appena una lista c'è (anche diretta,
ripresa dalla copia) valgono gli orari e all'avvio non parte nessuna richiesta
(§7 test 3); dopo il primo tentativo decide `M3uRefreshSchedule`, quindi un
indice irraggiungibile non torna in rete a ogni controllo dei 5 minuti.

Aggiunta necessaria perché C2 abbia effetto visibile: `refreshM3uIfDue` ricompone
il catalogo anche quando le parti M3U sono identiche ma **l'elenco delle liste è
cambiato** — altrimenti le liste tornate visibili resterebbero fuori da Film
fino al riavvio.

### 6.3 C3 — dirlo quando una lista non c'è `[applicato: §6.6]`

Se ci sono righe M3U salvate ma nessuna è nell'elenco, il Log deve dirlo (oggi
`M3uIssues` tace proprio nel caso peggiore): togliere la condizione
`indexedUrls.isNotEmpty()` e, quando il registro è vuoto, riportare "indice non
risolto: liste non disponibili". `Sources.displayNames` va reso tollerante
all'indirizzo assente (usa `fileNameOf(null)` → "Lista M3U"), così la riga ha un
nome **[riprodotto: oggi è già tollerante]**.
Nella pagina **Liste M3U** le righe salvate devono restare visibili anche senza
indirizzo, altrimenti l'utente non ha dove intervenire: leggere da
`storedM3uSources()` invece di `sources()`.
Con C1/C2 il caso residuo è più stretto (indice irrisolto, un solo tentativo per
sessione), ma resta: C3 lo rende visibile invece che silenzioso.

### 6.6 C3 applicata — rimozioni con conferma legata al contenuto `[applicato in questa revisione]`

**Il difetto**: un indice che risponde **incompleto o malformato** non deve
togliere sorgenti conosciute, e una rimozione vera non deve passare in silenzio.

**Come si applica**

- `M3uRemovalRules` (puro): `removed(known, current)` dice quali liste
  conosciute l'ultima lettura non contiene. **Nessuna soglia e nessuna
  auto-conferma**: due letture identiche dimostrano che la risposta si ripete,
  non che sia completa.
- Una proposta nasce **solo** da una lettura pulita per forma: ogni voce ha
  risposto, nessuna risposta era troncata o con righe non valide. Con la rete
  giù, una pagina d'errore o un file a metà non c'è nessuna proposta.
- L'impronta è calcolata sugli **indirizzi completi** presenti + rimossi,
  ordinati: schema, porta e parametri contano (indirizzi diversi = liste
  diverse); il solo riordino delle righe no. La conferma vale per quell'impronta:
  se l'indice cambia, la conferma **non si applica** (`Stale`) e la verifica va
  rifatta.
- Finché la proposta è in sospeso **niente esce**: le liste restano nel
  catalogo con la loro copia (`visible = letto + in attesa` nel registro), le
  spente restano spente. Le aggiunte entrano subito.
- Se una proposta nasce da un indice **molto più corto** del solito, il testo lo
  dice ("potrebbe essere incompleto"): non cambia la regola, ma chi conferma sa
  cosa sta guardando.
- Dopo la conferma la lista **esce dal catalogo** ma la riga resta fra le
  sorgenti (`loadAll` + marcatore persistente `m3u_removed_lists.json`), visibile
  in **"Non più nell'indice"** senza alcun interruttore che la rimetta dentro a
  mano. Copia su disco, storico delle date, preferiti, avanzamento e scelta
  abilitata/disabilitata **non si toccano**: se la lista torna nell'indice,
  rientra da sola con lo stato che aveva (una spenta resta spenta).

**Le due conferme restano separate, e lo dicono**

- "Liste sparite dall'indice: verifica richiesta" riguarda **l'elenco delle
  liste**;
- "Storico delle date" riguarda **le voci dentro una lista**.

Il riquadro delle rimozioni porta una riga esplicita che rimanda all'altra
conferma, così nessuno le confonde; entrambe promettono di non cancellare
niente.

**Dove si vede**

- pagina **Impostazioni › Account › Liste M3U**: riquadro con quali liste, cosa
  fa la conferma, cosa fa l'annullamento, data della verifica, avviso
  "indice corto", pulsanti *Conferma la rimozione* / *Annulla la verifica*;
- **Log**: riga con chiave propria `removals` (non è un errore dell'indice:
  quello dice che l'indice non risponde o non è valido), con i nomi dei file e
  mai un indirizzo;
- la vecchia auto-conferma alla seconda lettura **non decide più**: il contatore
  `suspicious` resta solo come documentazione, e la diagnosi "indice sospetto"
  resta un errore dichiarato.

### 6.7 Difetto trovato in prova (build `5f9a5057`) e correzione

**Sintomo.** Dopo `2 → 1` con "Aggiorna catalogo" la proposta è nel Log e su
disco, le liste restano attive — ma il riquadro non compare nella pagina Liste
M3U.

**Causa, in due pezzi indipendenti.**

1. *La pagina non aveva nessuno che le dicesse di rileggere.*
   `SettingsViewModel.refreshRemovalRow()` veniva chiamata solo dentro
   `refreshSources()`, che è legata a due segnali: `sourceRepository.revision`
   (interruttori, ordine, elenco) e la raccolta delle righe d'errore. Una
   proposta di rimozione **non è nessuno dei due**: `_pendingRemoval` non tocca la
   revisione né `errors`/`indexError`. Se la proposta nasce mentre il ViewModel è
   già in memoria (tipico: si preme "Aggiorna catalogo" con le Impostazioni già
   aperte in un'altra sessione di pagina), la riga non arriva mai alla UI. Il Log
   invece la vedeva perché passa da `errorRows()` → `M3uIssueCollector`.
2. *Una lettura non pulita ricostruiva la proposta dai dati noti.*
   Con l'indice irraggiungibile, `prepare()` ricade su
   «proposta salvata, meno quelle tornate nei dati noti». Se l'elenco che ne
   esce è **diverso** da quello della proposta salvata, la proposta è nuova e
   viene calcolata sugli **elenchi noti**: non su un indice letto adesso. La
   proposta va mostrata (le liste restano attive) ma non c'è un contenuto
   esaminato a cui legare un OK: confermarla sarebbe un OK su qualcosa che
   l'utente non ha visto, e rifiutarla con il generico «l'indice è cambiato»
   sarebbe solo confuso.

**Correzione (solo UI/stato, nessuna modifica alla regola di rimozione).**

- un `collect` su `pendingRemoval` nel `SettingsViewModel`: ogni cambiamento della
  proposta aggiorna la riga del pannello, con un controllo che evita di ricomporre
  la pagina quando non cambia niente;
- `onSettingsVisible()` rilegge la proposta e le sorgenti (non solo il Log);
- campo `unverified` in `M3uRemovalRules.Pending`, persistito: la proposta
  ricostruita dagli elenchi noti (`false` in ogni altro caso) si mostra come
  **segnalazione**, con la conferma **spenta** e un secondo pulsante che si
  chiama «Togli la segnalazione»;
- `M3uRemovalRules.keep(...)`: una rete caduta **non** trasforma una proposta già
  verificata e non cambiata in segnalazione, e non ne cambia impronta né data;
  una prima lettura pulita produce sempre una proposta confermabile (il difetto
  opposto, scoperto dai test: la proposta nasceva `unverified` e non si poteva
  confermare niente);
- `prepare()` pubblica la proposta solo **dopo** averla salvata: l'esito si legge
  dal salvataggio, così un file non scritto non lascia in memoria una conferma
  che al prossimo avvio non esisterebbe;
- `confirmRemoval` rifiuta una proposta non verificata (`Stale`) e la UI spiega
  perché con un messaggio che non promette una nuova proposta inesistente;
- l'esito rifiutato resta a schermo anche se nel frattempo la proposta cambia;
- riga del Log dedicata (`unverifiedMessage`) per la segnalazione.

**Test aggiunti:** `una proposta non verificabile non si può confermare`,
`una rete caduta non trasforma una domanda in segnalazione`, `una prima lettura
pulita produce una domanda, non una segnalazione`, `una proposta nata senza
lettura pulita resta una segnalazione`, `la riga del Log di una segnalazione non
promette una conferma` (regole); `un indice irraggiungibile non fabbrica una
conferma nuova`, `un errore di rete non cancella la proposta nè la sua verifica`,
`la riga del Log della proposta esaminata chiede la verifica e non mostra
indirizzi`, `un indice svuotato chiede conferma…` con l'asserzione che sia una
domanda (servizio); `una proposta non verificabile si vede ma non si conferma`,
`una conferma rifiutata resta spiegata a schermo` (pagina).

### 6.8 Cosa fa la conferma, esattamente (dopo `824a05bd`)

La conferma di una rimozione **non** si limita a leggere l'impronta salvata:
rilegge **sempre** l'indice, anche quando l'anteprima è stata aggiornata pochi
secondi prima, e applica solo se il contenuto attuale è ancora quello esaminato.

| Passo | Cosa succede | Se non torna |
|---|---|---|
| 1 | La proposta salvata deve essere **verificata** e avere l'impronta mostrata | `Stale(UnverifiedLapse)` / `Stale(Changed)` |
| 2 | **Rilettura dell'indice** (una richiesta per voce configurata, fuori dal lock) — nessuna scorciatoia temporale | rete giù / risposta troncata / righe non valide / indice vuoto per errore ⇒ `Stale(Unreadable)` |
| 3 | Nel frattempo un'altra risoluzione dell'indice o un cambio di voci configurate | `Stale(Superseded)` |
| 4 | Nel frattempo la proposta salvata è cambiata, annullata o rifatta | `Stale(Superseded)` |
| 5 | Una delle liste da togliere è ancora nell'indice riletto | `Stale(Returned)` |
| 6 | `fingerprint(current + removed)` calcolato adesso ≠ impronta esaminata | `Stale(Changed)` |
| 7 | Tutto torna: `Applied`. Le liste escono dal catalogo, la riga resta in "Non più nell'indice" | — |

In **tutti** i casi di rifiuto la proposta resta salvata e visibile, le liste
restano attive e niente viene scritto in `m3u_removed_lists.json`.

**Riprova.** Dopo un `Unreadable` la pagina offre *Riprova*
(`reverifyRemoval()`): rilegge l'indice e, se la proposta è ancora valida,
**rinnova la verifica** — non applica niente. La rimozione resta dietro a un
secondo OK esplicito su *Conferma la rimozione*: l'unico gesto che toglie liste
dal catalogo è sempre un tocco volontario su un riquadro che dice cosa succede.

**Finestra residua (dichiarata).** Una rilettura non rende l'operazione atomica:

1. *Fra la risposta del server e la scrittura* restano i controlli del passo 3–6
   e due scritture di file, senza attese di rete. Durata tipica: pochi
   millisecondi. Se l'indice cambia in quella frazione di secondo, la rimozione
   viene applicata su una verità leggermente più vecchia.
2. *Il server può servire una risposta che è già vecchia* (cache CDN, file
   aggiornato un istante dopo): anche una rilettura perfetta fotografa il passato.
3. *Dopo l'applicazione* nessuno rilegge per confermare: se l'indice cambia un
   istante dopo, la lista resta "Non più nell'indice" fino alla risoluzione
   successiva, che la riporta in catalogo con il suo stato salvato (o propone una
   nuova rimozione, con la solita conferma).

Non esiste quindi una garanzia "atomica" rispetto a modifiche remote: la
garanzia è che **nessuna rimozione avviene senza una lettura riuscita, certa e
coerente con l'impronta esaminata, e senza un OK esplicito dell'utente**.
Ridurre la finestra a zero richiederebbe un indice con versione/ETag e una
condizione di scrittura lato server: fuori dal perimetro di questa funzione.

### 6.9 Proposta persa dopo un riavvio (riprodotto in C3 su emulatore)

**Sintomo riportato.** Prima dello spegnimento: indice con la sola `l1`, `l1` e
`l2` attive, riga `removals` nel Log, `m3u_removals_pending.json` presente.
Dopo il riavvio e l'aggiornamento con `install -r` (nessun `pm clear`): Liste M3U
con la sola `l1`, nessun riquadro, Log con «Lista M3U: non presente nell'indice»,
`m3u_removals_pending.json` sparito, `m3u_removed_lists.json` assente.

**Cosa è certo (fatti, riprodotti nei test).**

1. Al riavvio il registro delle liste è in memoria e riparte vuoto: l'unica
   memoria è `m3u_index.json` (la copia dell'indice) più i file delle liste.
2. La copia veniva scritta con l'elenco **letto dall'indice**, senza le liste in
   attesa. Con l'indice ancora ridotto la copia conteneva solo `l1`.
3. Al primo aggiornamento dopo il riavvio, quindi, `known` (= registro + copia)
   conteneva solo `l1`: `removed(known, current)` risultava vuoto e `prepare`
   scriveva una proposta vuota — **cioè cancellava** `m3u_removals_pending.json`.
   La cancellazione avviene dentro `prepare`, non serve nessuna conferma: è
   `save(Pending())`, che elimina il file.
4. `l2` restava nella riga delle sorgenti (la riga non si cancella mai) ma fuori
   dall'indice: il Log la segnalava con «non presente nell'indice». Nessuna
   traccia in `m3u_removed_lists.json` — e infatti l'ipotesi "è stata confermata
   senza volerlo" è **falsa**: una conferma scrive quel file.
5. Secondo difetto, stesso riavvio: `suspect` si calcolava confrontando l'indice
   letto con gli elenchi noti, che al riavvio sono una ricostruzione; un indice
   invariato poteva risultare "molto più corto del solito".
6. Terzo difetto, sulla rilettura della conferma: una voce che non rispondeva
   veniva saltata, e il risultato era "l'indice contiene solo quello che ha
   risposto" — con una voce muta, un indice da due liste diventava "vuoto" e ogni
   lista risultava sparita.

**Correzione (`1cb21d09`, `285cd82e`).**

- la copia dell'indice si scrive con l'elenco letto **più le liste in attesa**
  (è una fotografia di cosa l'indice conteneva, non il catalogo: le liste in
  attesa restano attive perché sono nei sorgenti);
- la proposta salvata entra fra le liste **conosciute** (una copia scritta da una
  versione precedente non può quindi farla sparire);
- con una lettura **non pulita** la proposta resta esatta com'era: solo una
  lettura pulita può dire che una lista è tornata;
- `suspect` confronta la copia con l'indice letto;
- la rilettura della conferma è certa solo se **tutte** le voci hanno risposto.

**Cosa non è dimostrabile dai dati disponibili (ipotesi).** Il primo
`prepare()` dopo il riavvio ha incontrato una lettura pulita o no: nei due casi
la proposta spariva comunque (per il filtro su `current` nel ramo non pulito),
quindi non serve saperlo per la diagnosi. Resta possibile che l'emulatore avesse
anche una copia dell'indice scritta *prima* che la proposta nascesse: è
esattamente il caso coperto dal primo test di regressione.

**Test di regressione:** `una proposta in attesa sopravvive a un riavvio chiuso e
non perde la lista`, `un riavvio non trasforma una proposta in una lista fuori
indice` (due riavvii di fila), `una copia dell'indice che non contiene più la
lista non fa sparire la proposta`, `la rilettura della conferma non spegne
l'indice quando una voce non risponde`.

### 6.10 «Aggiorna catalogo» e l'indice: cosa succede davvero (prova C3, build `d5f4e758`)

Riportato: `l1`+`l2` riportate nell'indice e catalogo aggiornato (ok), poi `l2`
tolta e proposta visibile (ok), riavvio con proposta pendente (ok), poi **`l3`
aggiunta all'indice e `l3` non compare**, con il Log fermo su «Indice delle
liste: Non raggiungibile (si usa la copia salvata)». Dal Mac indice, `l1`, `l2`,
`l3` rispondono 200; `adb reverse` presente. Nel log del server, alle 16:51:10
ci sono GET di `l1` e `l2` ma **non** dell'indice.

**Fatti (dal codice).**

1. «Aggiorna catalogo» chiama `refreshInternal(forceM3u = true)` →
   `prepare(forceRefresh = true)`, e `forceRefresh` **salta solo il controllo
   degli orari**: la richiesta dell'indice parte sempre. Non c'è nessuna
   scorciatoia legata alla proposta pendente.
2. Se la richiesta dell'indice **fallisce**, l'elenco delle liste non cambia:
   `resolutions` per quella voce vale `answered = false`, `current` resta quello
   della copia salvata, quindi `l3` non può comparire. La proposta resta perché
   non c'è una lettura pulita. **Il comportamento osservato è esattamente quello
   di un indice che non è stato letto.**
3. `l1` e `l2` invece si scaricano lo stesso: sono richieste diverse (la copia
   delle liste si aggiorna se è scaduta). Ecco perché nel log del server ci sono
   `l1`/`l2` e non l'indice.
4. Il vecchio difetto che rendeva il Log bugiardo: `_indexError` veniva scritto
   **solo** quando c'era un problema e **mai azzerato** — la riga «non
   raggiungibile» restava nel Log anche dopo letture riuscite, fino al riavvio.
   Quindi quella riga, di per sé, non prova *quando* l'indice ha fallito: può
   essere la traccia di un errore vecchio.
5. Un'eccezione durante la risoluzione (`prepareM3u` la catturava con `false`)
   lasciava il Log **muto**: l'utente premeva "Aggiorna catalogo" e non succedeva
   niente, senza nessuna spiegazione.

**Ipotesi, in ordine di verosimiglianza.**

- **H1 — l'indice non è stato richiesto dall'app in quel momento.** Il 200 del
  Mac prova il server e la porta dell'host, non il percorso
  `emulatore → 10.0.2.2:8099`. Un `adb reverse tcp:8099 tcp:8099` è utile solo
  se l'app usa `127.0.0.1`; con `10.0.2.2` serve il server sull'host in ascolto
  (e il `10.0.2.2` è l'host *dell'emulatore*, non del Mac, se l'emulatore gira in
  un'altra macchina/WSL/remoto). Se l'app non ha raggiunto l'indice, la GET non
  compare nel log del server: è quello che si vede alle 16:51:10.
- **H2 — la richiesta è partita e ha fallito prima di arrivare al server**
  (timeout di connessione 10 s, connessione rifiutata, DNS). Stesso esito, stessa
  assenza nel log; la differenza è che in questo caso l'errore è "fresco".
- **H3 — l'indice ha risposto con un contenuto che non si può usare** (pagina
  d'errore, corpo sbagliato, file troncato). Il server registrerebbe la GET: qui
  **non** c'è, quindi per i fatti di questa prova H3 è improbabile — ma con il
  vecchio messaggio sarebbe stata indistinguibile (diceva "non raggiungibile"
  anche per il contenuto).

**Cosa non è dimostrabile con i dati disponibili.** Se quella "Non
raggiungibile" sia stata scritta alle 16:51:10 o sia una riga vecchia rimasta nel
Log: il vecchio codice non la toccava più.

**Correzione (`d81bba0b`).**

- `_indexError` si **azzera** a ogni risoluzione; una riga invariata non si
  riscrive (la data del problema non si sposta a ogni controllo dei 5 minuti);
- il messaggio distingue **rete** (`Non raggiungibile: …`) da **contenuto**
  (`Contenuto non valido: …` / i messaggi specifici dell'indice);
- un'eccezione durante la risoluzione **non è più silenzio**: lascia una riga nel
  Log (`Contenuto non letto: la richiesta delle liste non è andata a buon fine`).

**Test di regressione:** `una rilettura riuscita toglie dal Log un'indice prima
irraggiungibile`, `un indice che risponde ma non è un elenco dice guasto, non
irraggiungibile`, `un indice irraggiungibile non riporta nemmeno le liste nuove
del giorno dopo` (che è il caso `l3`), `l'indice riletto con un indirizzo nuovo
fa comparire la lista solo se il contenuto è valido`.

**Come provare H1/H2 sul campo, senza toccare dati.** Dopo un «Aggiorna
catalogo», guardare in quest'ordine:

1. **Log dell'app**: se la riga c'è ancora e ha una data **nuova**, la richiesta
   è stata fatta e fallita adesso; se la riga è sparita, la lettura è riuscita e
   `l3` deve comparire.
2. **Log del server**, con i timestamp: una GET di `indice.txt` nello stesso
   secondo dell'aggiornamento = H2/H3; nessuna GET = H1 (l'app non arriva al
   server).
3. **Dall'interno dell'emulatore**, non dal Mac:
   `adb -s emulator-5554 shell "echo -e 'GET /indice.txt HTTP/1.0\r\n\r\n' | nc 10.0.2.2 8099 | head -3"`.
   Se questo non risponde, l'indirizzo dell'indice nella build non è raggiungibile
   dall'emulatore qualunque cosa faccia il Mac.

### 6.11 La riga «Non raggiungibile» dopo un aggiornamento riuscito (build `99bd1744`)

Riportato: indice con `l1`+`l3`, `l2` assente e proposta pendente. Dopo «Aggiorna
catalogo» `l3` compare e `l1`/`l2` restano attive, la proposta resta visibile —
ma il Log mostra ancora, **con l'ora della prima segnalazione**, «Indice delle
liste: Non raggiungibile: Lista non raggiungibile (si usa la copia salvata)».
Build su `http://127.0.0.1:8099` con `adb reverse`; il `nc` di toybox non ha
dato output (non è una prova di rete).

**Fatti (dal codice, e verificati con i test).**

1. Se `l3` è comparsa, **la lettura dell'indice è riuscita**: `l3` può arrivare
   solo da una risoluzione riuscita. L'indice *era* raggiungibile.
2. Quella riga **non viene da una richiesta in corso**: il Log la tiene finché
   `indexError` non è `null`, e `reconcile` **conserva `sinceMillis` della prima
   comparsa** finché la riga resta (cambia solo il testo). «Stessa ora della
   segnalazione» è quindi compatibile sia con un errore vero e ancora aperto, sia
   con una riga vecchia mai cancellata: l'ora non discrimina.
3. Prima di `d81bba0b` la riga **non veniva mai azzerata**: restava per sempre,
   anche dopo letture riuscite. Quindi sulla build `99bd1744` (che ha già
   l'azzeramento) la riga *può* essere di un errore vero e recente.
4. **Difetto trovato scrivendo il test di regressione:** `prepare()` non era
   serializzato. `CatalogViewModel` protegge il suo percorso con `loadMutex`, ma
   il `prepareM3u` dell'`init` gira **fuori** da quel lock. Due risoluzioni
   potevano quindi sovrapporsi (avvio + «Aggiorna catalogo» + controllo dei 5
   minuti) e pubblicare lo stato nell'ordine in cui **finivano** le richieste: la
   fallita, arrivando dopo, riscriveva l'errore addosso a un catalogo appena
   aggiornato. Riprodotto nel test dedicato.
5. **Secondo difetto:** il testo diceva «si usa la copia salvata» anche quando il
   catalogo era appena stato letto. Falso, e fonte di confusione esattamente in
   questo caso.

**Ipotesi.**

- **H-A: risoluzione sovrapposta** (fatto 4). Spiega tutto ciò che si vede: `l3`
  presente (una risoluzione è riuscita) e riga d'errore presente (un'altra è
  fallita dopo). **La più probabile.**
- **H-B: controllo periodico fallito dopo l'aggiornamento riuscito** (5 minuti
  dopo). Con il vecchio testo la riga diceva «copia salvata» pur essendo tutto
  fresco. Possibile, ma richiede che siano passati ≈5 minuti.
- **H-C: errore vero e ancora aperto** su una voce dell'indice diversa da quella
  aggiornata (più voci in `FVP_M3U_URL`, una irraggiungibile): in quel caso la
  riga è corretta così com'è e il catalogo è aggiornato per le altre.

**Da cosa si distinguono.** Serve un dato che il Log non dà: il log del server e
l'ora esatta dell'ultima lettura riuscita. Le prove:

1. **Log del server**, con i timestamp, **intorno al minuto dell'aggiornamento**:
   due GET di `indice.txt` ravvicinate (una 200 e una fallita/assente) ⇒ H-A o
   H-B; una sola GET 200 ⇒ H-C o riga vecchia.
2. **Log dell'app**: dalla correzione la riga dice **quando** è stata la lettura
   riuscita («ultima lettura riuscita alle HH:mm; le liste restano quelle»), quindi
   si vede subito se l'errore è di adesso o di prima. Se la lettura riuscita è
   nel futuro dell'errore, è una sovrapposizione.
3. **Con il log del server a livello verboso** (`python3 -m http.server` non lo
   mostra, ma un piccolo handler sì) si distingue una richiesta **mai arrivata**
   da una che è arrivata e ha fallito: è l'unico modo per separare H-C da un
   problema di trasporto.

**Correzione (`49fd5aa6`, `6cf3f3c8`).**

- `prepare()` è **serializzato** (`prepareMutex`): una risoluzione alla volta,
  niente stato pubblicato fuori ordine;
- `resolveStamp`: ogni esito vale solo se è il più recente;
- la nota sulla copia è **vera**: «non è stato riletto in questa sessione» se non
  c'è ancora una lettura riuscita, «ultima lettura riuscita alle HH:mm; le liste
  restano quelle» se c'è.

**Test di regressione:** `una lettura fallita arrivata dopo una riuscita non
lascia la riga nel Log` (letture sovrapposte), `un indice mai letto in questa
sessione dice l'errore, e spiega che serve un aggiornamento`, più i quattro di
§6.10.

### 6.12 Riprova e conferma che dicono solo «non riletto» (build `1be3c60b`)

Riportato (build `1be3c60b`, app su `http://127.0.0.1:8099` con `adb reverse`):

1. server 8099 fermo + *Conferma la rimozione* → rifiuto corretto, `l2` attiva;
2. server riacceso + *Riprova* → «Verifica rifatta… serve una nuova conferma»,
   **ma il focus si sposta sul menu Impostazioni**;
3. `l2` riaggiunta all'indice (senza aggiornare il catalogo) + *Conferma la
   rimozione* → di nuovo «l'indice non è stato riletto», `l2` non rimossa;
4. dal Mac l'indice risponde 200 e `adb reverse` elenca `tcp:8099`.

**Fatti (dal codice).**

1. *Conferma* e *Riprova* rileggono l'indice con `recheckIndex(entries)`, dove
   `entries` è quello che l'utente ha configurato: **una richiesta per voce**,
   con timeout di connessione 10 s e di lettura 20 s (`HttpClientFactory`),
   `retryOnConnectionFailure(false)`.
2. Il risultato vale come "quello che l'indice contiene" solo se **tutte** le voci
   hanno dato una risposta certa. Una voce che non risponde, una risposta
   troncata/righe non valide, un contenuto inutilizzabile o un indice oltre i 64
   KB annullano la rilettura. In quel caso la proposta resta e non si applica
   niente: è il comportamento voluto.
3. Il messaggio era **lo stesso per tutti i casi**: «Niente è cambiato: l'indice
   non è stato riletto…». Rete assente, risposta incompleta e contenuto sbagliato
   erano indistinguibili. Era il difetto principale per la diagnosi.
4. `recheckIndex` all'epoca **non** toccava lo stato dell'indice: una rilettura
   fallita non lasciava la riga «Indice delle liste» nel Log (quella la scrive
   solo `prepare`). Quindi in questo scenario il Log non poteva aiutare.
5. *Focus*: «Riprova» è un `FvpPrimaryButton` **condizionale** — compare solo con
   `notice == UNREADABLE`. Quando la rilettura riesce, l'esito cambia `notice` e
   il pulsante **sparisce mentre ha il focus**; Compose lo sposta al primo
   elemento a fuoco della schermata, che nella pagina Impostazioni è la voce del
   menu. Non è un caso di "riprova che ha ricaricato la pagina": è il pulsante
   premuto che si smonta.

**Ipotesi sullo scenario 3 (rilettura fallita con il server acceso).**

- **H-R1: l'inoltro `adb reverse` non era attivo per quella richiesta.** L'app usa
  `127.0.0.1:8099`: la connessione la fa l'emulatore verso sé stesso e la inoltra
  `adb`. Se l'inoltro cade (o non è attivo per quell'utente/serial), la richiesta
  non arriva **mai** al server: connessione rifiutata, nessuna riga nel log del
  server, e `adb reverse --list` può già mostrare la voce (l'elenco dice che è
  registrato, non che il tunnel è vivo).
- **H-R2: connessione appesa.** Timeout di 10 s: la conferma "torna" dopo 10 s con
  il rifiuto. Se la risposta è arrivata subito, non è questa.
- **H-R3: una seconda voce configurata** in `FVP_M3U_URL` che non risponde: la
  rilettura è annullata anche se l'indice buono ha risposto. La build usa una sola
  voce, ma il conflitto con `FVP_M3U_URL` alla compilazione è una cosa da
  verificare (una virgola in più crea una seconda voce che non risponde mai).
- **H-R4: risposta incompleta o contenuto inutilizzabile.** Richiederebbe una GET
  nel log del server; con il file attuale (due righe) è improbabile.

**Correzione (`cc19d122`, `f8b20407`).**

- `M3uSourceService.lastRecheckProblem`: la rilettura registra **perché** non è
  valida (messaggio di rete, `… sembra incompleto` per un troncato, `… contiene
  righe non valide`, `… supera i 64 KB`, `nessun indirizzo configurato`). Si
  azzera a ogni rilettura riuscita.
- Il rifiuto lo mostra fra parentesi: «Niente è cambiato: l'indice non è stato
  riletto, quindi la lista non esce dal catalogo. Le liste restano attive; riprova
  quando l'indice risponde. (*motivo*)».
- *Focus*: il riquadro tiene un `FocusRequester` sul pulsante di conferma e
  ricorda se il focus era dentro il riquadro. Quando «Riprova» sparisce, il focus
  torna su *Conferma la rimozione* (non sul menu).

**Test:** `un rifiuto per rilettura fallita dice il motivo (rete, troncato,
contenuto)` (quattro casi: 500, risposta troncata, HTML, rilettura buona che
azzera) e `dopo un esito riuscito il riquadro resta e offre ancora la conferma`.

**Prove che servono per lo scenario 3** (nessun dato da toccare):

1. **Log del server** con timestamp **e** un handler che stampi anche le
   disconnessioni: nessuna GET = H-R1/H-R2 (il problema è prima del server);
   GET con corpo strano = H-R3/H-R4.
2. **`adb reverse --list`** subito **prima** e **dopo** il tocco: se la voce
   sparisce o cambia, l'inoltro è caduto durante l'azione.
3. **Cronometro**: se il rifiuto arriva dopo ~10 s (o ~20 s) è H-R2; se arriva
   subito con il server acceso e nessuna GET, è H-R1.
4. Dalla prossima build, il **motivo fra parentesi** dice già quale dei quattro
   casi è: è la prova più economica.

### 6.13 Le tre segnalazioni dell'AVD `fvp-c3` (build `d205943a`)

Riportato sull'AVD `fvp-c3`, indice mock `http://127.0.0.1:8099/indice.txt` via
`adb reverse`:

1. `l1`+`l3` nell'indice, proposta per `l2`. Due «Conferma la rimozione»,
   entrambe rifiutate con «…(Lista non raggiungibile)». Pochi minuti dopo `l2`
   esce dal catalogo **senza** un nuovo riquadro di conferma.
2. Durante i rifiuti: `curl` dal Mac risponde `200`, `adb reverse --list`
   registra `tcp:8099`, refresh precedenti della stessa URL riusciti.
3. Dopo la rimozione di `l2`, il suo reinserimento e una nuova rimozione:
   «Aggiorna catalogo» non mostra più «Liste sparite dall'indice», nemmeno dopo
   riavvio. In logcat l'app non scriveva **nessuna** riga sulle liste M3U.

**Fatti (dal codice).**

1. La conferma è legata a **un** gesto, ma non era serializzata: `confirmRemoval`
   prende il mutex **dopo** la rilettura. Due pressioni ravvicinate lanciano due
   richieste in parallelo; la seconda entra nel mutex quando la prima ha già
   applicato e — non trovando più la proposta — risponde `Stale`, ma se la prima
   falliva la seconda poteva applicare quello che la prima aveva appena
   verificato. È il candidato più forte per il punto 1: **nessun secondo OK**.
2. Lo stato vuoto della pagina non distingue «lettura non partita», «lettura
   fallita» e «lettura uguale»: `prepare` senza `forceRefresh` può uscire prima
   di qualunque richiesta (`due`/`mustResolve`), e non lasciava traccia.
3. In logcat non c'era nessuna riga sulle liste M3U: solo il catalogo Xtream
   usava `FelixVP`. Una rilettura fallita e una mai partita erano identiche.
4. La proposta di rimozione nasce solo da una lettura **pulita**
   (`M3uRemovalRules.removed`, `verifiedNow = cleanRead`). Se `forceRefresh`
   arriva con l'indice che risponde, la proposta **deve** ricomparire salvo
   `saved.removed` già contenere `l2` o l'elenco letto contenerla ancora.
5. `retryOnConnectionFailure(false)` è voluto, ma una connessione keep-alive
   chiusa dall'altra parte (inoltro `adb reverse` riaprato, mock riavviato)
   muore **prima** di arrivare al server: lato server nessun GET, lato app
   «lista non raggiungibile».

**Ipotesi.**

- **P1 — due conferme in parallelo** (fatto 1). Spiega «rifiutate due volte» e
  «poi è uscita da sola»: la rimozione l'ha fatta una richiesta che l'utente non
  ha visto partire, con l'OK dato in precedenza.
- **P2 — connessione del pool già chiusa** (fatto 5): spiega «curl 200, reverse
  registrato, eppure non raggiungibile».
- **P3 — `saved.removed` o `known` che contengono ancora `l2`**, oppure una
  lettura non pulita: la proposta non nasce. Si riconosce dalla nuova riga di
  log (`pulita=`, `voci=`, `lette=`).
- **P4 — «Aggiorna catalogo» che non arriva a una risoluzione** (`due=false`,
  `mustResolve=false`): nel log ora c'è una riga dedicata.

**Correzioni (`784bb115`, `3b94577e`, `6f52a7a9`).**

- **Una conferma alla volta** (`confirmationGate`, `tryLock`): la seconda
  risponde `RemovalAction.Busy` («C'è già una verifica in corso: aspetta che
  finisca») e non tocca niente. Test con due conferme sovrapposte.
- **Secondo tentativo** in `M3uClient` quando la connessione era già chiusa
  (`unexpected end of stream`, reset, `SocketException`, `EOFException`): uno
  solo, mai su `connection refused`, mai su errori del server. Test su
  `DISCONNECT_AT_START`, 500 e risposta lenta.
- **Log osservabile** (tag `FelixVP`): una riga per risoluzione
  (`voci=… lette=… pulita=… diagnosi=…`), una per la rilettura di conferma, una
  quando non si legge affatto (`forceRefresh/dovuta/necessaria`), una per la
  lettura fallita con il messaggio dell'eccezione, una per la conferma rifiutata
  con il motivo. `entriesForLog()` mostra schema e nome file, mai host o
  parametri.

**Cosa leggere la prossima volta (build con `6f52a7a9` o successiva).**

```
adb logcat -s FelixVP | grep "Indice M3U"
```

- `nessuna lettura (forceRefresh=true …)` ⇒ P4, l'indice non è stato chiesto.
- `voci=1 lette=2 pulita=true` ⇒ la lettura c'è stata: la proposta deve nascere;
  se non nasce, il problema è nella regola, non nella rete.
- `lettura fallita (…)` ⇒ il messaggio dice se è `Connection refused`, reset o
  timeout, e distingue P2 dal server che risponde.
- `rilettura … fallita: …` subito dopo una conferma ⇒ P2/P3 con il motivo.

### 6.14 «Riprova» sparito dopo un rifiuto (build `faf96ed1`)

Riportato sull'AVD `fvp-c3`: dopo un rifiuto «Niente è cambiato… (Lista non
raggiungibile)», nel riquadro restano solo **«Conferma la rimozione»** e
**«Annulla la verifica»**: manca «Riprova». Il focus finisce sulla voce del menu
Impostazioni, e così il recupero del focus introdotto in `d205943a` non è
verificabile (quel recupero scatta proprio quando «Riprova» sparisce).

**Causa: un difetto introdotto nella correzione di §6.12.**

La pagina decideva se mostrare «Riprova» confrontando il **testo** con la
costante:

```kotlin
val showRetry = notice == M3uRemovalPanel.UNREADABLE   // sbagliato
```

Quando la spiegazione ha guadagnato il motivo tecnico fra parentesi
(`staleTextWithReason`, §6.12), il testo mostrato è diventato
`UNREADABLE + " (Lista non raggiungibile)"`: l'uguaglianza è falsa, il pulsante
non nasce più. Le due correzioni erano incompatibili e non c'era un test che le
tenesse insieme — i test della pagina passavano la costante **nuda**, mai il
testo con il motivo.

**Correzione (`2c2c8ef7`, `c4d2d40c`).**

- La pagina riceve il **motivo** (`SettingsUiState.removalRefusal:
  RemovalAction.Stale.Reason?`) oltre al testo, e decide su quello:
  `showRetry = refusal == Unreadable`. Il testo resta solo da mostrare.
- Il ViewModel popola il motivo da `confirmRemoval` e da `reverifyRemoval`, e lo
  azzera su annullamento.
- **Focus**: il recupero su «Conferma» avviene solo quando «Riprova» **sparisce**
  (cioè è arrivato un esito). Al primo disegno non si tocca niente — un
  `LaunchedEffect` senza questa guardia avrebbe rubato il focus che la pagina
  mette sulla prima lista entrando in Impostazioni.
- **Test**: «Riprova» presente con la spiegazione che porta
  `(Lista non raggiungibile)`; assente per un motivo che rileggere non risolve
  (`Changed`); il test del riquadro ora cambia **motivo e testo insieme**, come
  fa il ViewModel.

**Lezione.** Non si decide con `==` su un testo destinato a cambiare: la
condizione va legata al dato strutturato. Ogni volta che si arricchisce una
frase mostrata, vanno riallineati i punti che la confrontavano.

### 6.15 «Riprova» ancora assente in produzione: il motivo non arrivava alla pagina

Riportato con la build `f4820d8f`, un **solo** tocco su «Conferma la rimozione»,
server 8099 spento:

```
Indice M3U: rilettura voci=1 fallita: Lista non raggiungibile
Rimozione: Niente è cambiato: l'indice non è stato riletto… — Lista non
raggiungibile — indice: v1=http/indice
```

Il testo con `(Lista non raggiungibile)` c'è, `Riprova` no. Due frasi di rifiuto
a schermo, una **con** il motivo e una **senza**.

**Causa (catena di tre errori miei, tutti da §6.12 in poi).**

1. La pagina decideva `showRetry` confrontando il **testo** con la costante:
   incompatibile con l'aggiunta del motivo fra parentesi (`2c2c8ef7`).
2. Il motivo veniva passato come **secondo parametro** accanto al testo
   (`removalNotice` + `removalRefusal`): `SettingsScreen` passava solo il primo.
   Il motivo restava `null`, quindi la condizione era falsa **sempre**, in
   produzione. I test della pagina erano verdi perché il parametro lo passavano
   a mano.
3. `removalMessage` scriveva la stessa spiegazione **senza** il motivo: a schermo
   due frasi quasi uguali. È la coppia segnalata.

**Correzione (`db24fba4`, `15ca3f4e`).**

- Il rifiuto è **un valore solo**: `RemovalRefusal(reason, text)` in
  `SettingsUiState`, passato alla pagina con un solo parametro che porta anche il
  testo mostrato. Dimenticare il passaggio ora fa sparire **anche la frase**:
  l'errore è visibile, non silenzioso. Il tipo è l'unico modo per impedire che
  testo e motivo divergano.
- Con un rifiuto `removalMessage` resta `null`: una sola frase a schermo, quella
  con il motivo.
- `Riprova` compare quando `removalRefusal?.reason == Unreadable`.

**Lezione.** Un test che passa a mano il parametro alla pagina non prova il
cablaggio. Quando due dati devono restare coerenti, vanno fusi in un tipo: la
loro separazione è il difetto, non la dimenticanza che lo ha rivelato.

**Da verificare sulla build `15ca3f4e`:** rifiuto con server spento ⇒ **una**
frase, con `(Lista non raggiungibile)`, e `Riprova` presente; poi `Riprova` con
server acceso ⇒ «Verifica rifatta…», `Riprova` sparisce e il focus resta su
«Conferma la rimozione».

### 6.16 Dopo una rimozione applicata il focus usciva dal riquadro

Riportato (build `d42f6d8d`, tutti gli scenari superati): quando la rimozione
viene **applicata**, il focus non resta sulla pagina Liste M3U ma va sulla voce
del menu Impostazioni.

**Causa.** Applicata la rimozione, `pendingRemoval` diventa `null` e con esso il
riquadro sparisce: l'elemento `item(key = "removal")` della lista non esiste più,
e il pulsante che aveva il focus si smonta. Compose sposta allora il focus al
primo elemento a fuoco della schermata, cioè la voce del menu. È la stessa classe
di difetto di «Riprova» (§6.14), ma sul riquadro che si chiude anziché su un
singolo pulsante.

**Correzione (`5f51fb5a`).** La pagina possiede il `FocusRequester` della
conferma e sa se il riquadro ha mai avuto il focus (`onCardFocusChanged`). Quando
il riquadro **sparisce** (solo a un cambiamento, mai al primo disegno), il focus
torna sulla prima riga di lista; se non ci sono liste, su «Chiudi», così Indietro
non esce dalla pagina.

**Test:** `quando la rimozione si applica il riquadro sparisce e resta la pagina`.

### «Svuota log» e la proposta: comportamento voluto

Verificato: `onClearLog` → `IssueLogStore.clear()` → `IssueLog.clear(entries)`,
che **tacita** le righe (`muted = true`) senza cancellarle e senza toccare
nient'altro. La proposta di rimozione vive in `M3uSourceService.pendingRemoval` e
nel file `m3u_removals_pending.json`: non passa dal Log, quindi il riquadro resta.
È voluto: un comando che ripulisce righe di diario non deve far sparire una
domanda in attesa di risposta, altrimenti l'utente perderebbe la possibilità di
decidere (e la lista uscirebbe o resterebbe senza che nessuno lo sapesse). La
proposta si toglie solo con «Annulla la verifica» o con una conferma.

Test che fissa il confine: `clear tacita le righe ma non decide niente sulle
proposte`.

### 6.4 C4 — non toccare Xtream

Nessuna modifica a `enabledSources()` per l'account, al filtro degli archivi né
alla chiave delle preferenze. Le correzioni stanno in `M3uUrlRegistry`,
`M3uSourceService`, `M3uIndexResolution`, `M3uDirectListStore` e
`CatalogViewModel.refreshM3uIfDue`. Gli identificativi (`m3u_<hash>`, `S1`…,
`src1`) non cambiano: preferiti, avanzamento e righe salvate continuano a
trovarsi.

### 6.5 Le due semantiche di errore possibili `[mantenute, come richiesto]`

Come oggi, una lista con la copia **scaduta** viene riletta; se la rete non
risponde resta la copia e compare la riga d'errore (errore **non bloccante**).
L'alternativa "prima la copia, poi la rete in sottofondo" non è stata applicata.

## 7. Test aggiunti (e cosa fissano)

Tutti i test del servizio partivano da `M3uUrlRegistry(emptyList())`, cioè da un
registro che nessun test popolava: per questo il difetto non è mai emerso. I
nuovi test passano dal percorso vero.

1. `M3uUrlRegistryTest` (JVM, 8 casi): la lista diretta compare subito; un
   indice non risolto **non** produce niente; una voce mai riconosciuta non
   compare; una voce tolta dalla configurazione non riappare; la risoluzione
   vince sulle liste dirette; `update(emptyList())` non svuota;
   `replaceResolved(emptyList())` svuota; una lista scomparsa dall'indice non
   torna col ripiego.
2. `M3uIndexResolutionTest` (JVM, 3 casi): forzare solo senza liste e senza
   tentativi; con una lista disponibile valgono gli orari; dopo un tentativo non
   si insiste; niente voci, niente forzatura.
3. `M3uColdStartSourcesTest` (Robolectric, 11 casi, catena vera registro → copia
   dell'indice → store → repository):
   - **caso B**: server spento, copia valida → `prepare()` non fa richieste, la
     sorgente `M1` esiste, la copia della lista c'è, catalogo con 4 voci;
   - **NOVITÀ e ordinamento**: si ricostruiscono dallo storico, `isNovelty`
     torna, nessuna nuova baseline, **file dello storico identico** (testo e
     data di modifica);
   - **caso A**: server acceso ma copia valida → `requestCount == 0` (la
     risposta in coda non viene consumata) e la lista resta;
   - **indice mai risolto, rete giù**: un tentativo, nessuna riga M3U, nessun
     file di riconoscimento;
   - **indice vuoto**: nessuna riga visibile, la riga resta in
     `storedM3uSources()`;
   - **lista spenta**: resta spenta dopo il riavvio e fuori da
     `enabledSources()`;
   - **lista diretta + indice irraggiungibile**: compare solo la lista;
   - **pagina d'errore al posto dell'indice**: la lista di ieri resta e la riga
     d'errore lo dice;
   - **indice troncato** (indirizzi validi + riga rotta): la lista nuova entra,
     nessuna di ieri sparisce;
   - **indice che rimpicciolisce** (6 → 1): nessuna lista eliminata;
   - **indice svuotato per scelta**: accettato alla seconda lettura, non alla
     prima.
4. Un test che conferma il **non-effetto su Xtream**: con registro vuoto o
   pieno la riga `S1`/`src1` è identica, e `m3uUrl` resta `null`.

**Esito della CI** (commit `9f990e59`): `Android TV CI` ✅ — 1423 test, 0
falliti, lint incluso — e `Android Mobile CI` ✅ — 130 test, 0 falliti.

Le tre esecuzioni precedenti erano rosse, e hanno trovato **difetti veri**:

1. `da 2 a 1 lista` era considerato sospetto dal test ma non dalla regola; il
   test diceva il contrario di quanto documentato;
2. un URL troncato che resta sintatticamente valido (`http://server.ese`) non si
   riconosce dal testo: il controllo sull'ospite che avevo aggiunto non poteva
   funzionare ed è stato tolto. La difesa è sul **numero** delle liste;
3. una lettura **incompleta** (una voce in errore o un elenco troncato)
   sostituiva comunque in parte l'elenco: ora la regola è una sola e uniforme.

Un quinto test rosso (`CatalogClientParallelTest`, limite di tempo sul
parallelismo) è un test di tempo già instabile: non tocca queste modifiche ed è
passato al commit successivo.

**Limite dichiarato**: il sandbox non ha JDK né Android SDK, quindi
`./gradlew test` non è stato eseguito qui. La verifica è la CI su questo push.

## 8. Come confermarlo sull'emulatore senza toccare i dati

Solo letture, nessuna cancellazione: **non serve** né `pm clear` né
disinstallare.

```bash
# 1) fermare il server della lista, poi riavviare l'app (caldo)
adb shell am force-stop it.felixvision.tv
adb shell am start -n it.felixvision.tv/.MainActivity

# 2) le liste e lo storico ci sono ancora?
adb shell run-as it.felixvision.tv ls -l files   # m3u_<hash>.json, m3u_novelty_*.json, m3u_index.json

# 3) l'età della copia dell'indice: se è recente, siamo nel caso B (atteso rotto)
adb shell run-as it.felixvision.tv stat -c '%y %n' files/m3u_index.json

# 4) forzare il caso C (indice ritenuto scaduto), per confronto:
#    si sposta solo il file dell'indice, senza cancellarlo
adb shell run-as it.felixvision.tv mv files/m3u_index.json files/m3u_index.json.bak
#    riavviare l'app: qui le liste devono comparire con la copia e la riga d'errore
adb shell run-as it.felixvision.tv mv files/m3u_index.json.bak files/m3u_index.json
```

Con la build **di prima** di C1/C2: se in (1) "Liste M3U" non c'è ma in (4) sì,
il caso è confermato **B** e la diagnosi è chiusa; se in (1) le liste ci sono,
l'esito era **A/C**.

Con la build **con C1/C2** il controllo cambia verso e diventa la verifica della
correzione:

```bash
# 5) dopo il riavvio col server spento: nessuna richiesta, lista presente
adb shell run-as it.felixvision.tv ls -l files   # deve comparire m3u_direct_lists.txt
# 6) e il file dell'indice non deve essere stato riscritto
adb shell run-as it.felixvision.tv stat -c '%y %n' files/m3u_index.json
```

Atteso: `m3u_direct_lists.txt` c'è, contiene **solo** l'indirizzo configurato
(se è una lista diretta; se è un indice, il file non c'è), `m3u_index.json` ha
la stessa data di prima, e in Film "Liste M3U" è presente con la copia.
Se il file di riconoscimento contiene l'indirizzo di un **indice**, è un difetto:
va segnalato, non aggirato.

## 8.1 Esito della prova sull'emulatore (build `b9312916`)

Riportata dall'utente, **sull'emulatore Android TV e non sulla TV fisica**:

- baseline iniziale: le 8 voci non comparivano in NOVITÀ;
- aggiunte due voci: entrambe in NOVITÀ nell'ordine atteso, e restano nelle
  rispettive categorie ordinate per data;
- aggiornamento dell'app e riavvio, server della lista **spento**, senza
  "Aggiorna catalogo": **Liste M3U disponibile**, NOVITÀ con le due voci,
  ordinamento di Azione corretto.

Quindi il caso B è **confermato sul dispositivo virtuale** e la correzione
funziona lì. Resta aperto, perché non provato: la TV fisica e i casi di indice
incompleto/malformato di §6.1.1 (coperti da test, non da una prova manuale).

### 8.2 Esito CI di C3 (build `164bf54b`)

- **Android TV CI**, job `verify`: 1458 test eseguiti, **1458 superati, 0
  falliti**, 0 errori;
- **Android Mobile CI**, job `verify`: verde;
- job `emulatore`: **saltato** dal workflow, come prima.

La prima esecuzione della build era rossa: 3 test (1455/1458) cadevano perché un
elenco sospetto veniva marcato "non risolto" e l'avviso di troncamento non
arrivava alla riga dell'indice. Corretto in `164bf54b`: la diagnosi ora si
**aggiunge** alla risposta senza cancellarla, e `_indexError` mostra errore
oppure avviso. Dopo la correzione il job TV è verde.

Come per C1/C2, questo è il risultato **della CI**, non di una prova sul
dispositivo.

### 8.3 C3 da provare a mano (comandi preparati, non eseguiti)

Procedura completa, con indice e liste dedicati e la separazione dalla prova
NOVITÀ: **`docs/M3U_C3_PROVA_EMULATORE.md`**. In breve:

Su emulatore Android TV, **non** sulla TV fisica:

1. indice con tre liste, app avviata, liste visibili;
2. sostituire l'indice con **due** liste e "Aggiorna catalogo": la terza resta
   nel catalogo e compare il riquadro "Liste sparite dall'indice: verifica
   richiesta" con il suo nome, nessun indirizzo;
3. "Annulla la verifica": il riquadro sparisce, le tre liste restano;
4. rifare il passo 2 e "Conferma la rimozione": la terza esce dal catalogo,
   compare in "Non più nell'indice", e la sua copia/storico/preferiti restano;
5. rimettere la terza lista nell'indice: rientra **con lo stato che aveva**
   (se era spenta, resta spenta);
6. servire una pagina d'errore al posto dell'indice: nessuna proposta, solo la
   riga dell'indice in errore.

Comandi di base (stesso schema di §8, nessun dato dell'utente toccato): sostituire
il file servito dall'indice e premere "Aggiorna catalogo"; per la prova del file
arrivato a metà servire prima tre righe valide e poi una riga rotta.

## 9. Cosa non è stato fatto

- **C3 è applicata e coperta da test automatici** (§6.6), ma **non** è provata
  sulla TV fisica: prima del merge serve la prova sull'emulatore e poi sul
  dispositivo, con le stesse condizioni di §8.
- Nessun dato cancellato o spostato in modo permanente (i comandi di §8 sono
  reversibili e non toccano né storico né copia della lista).
- Nessun merge, nessuna release, nessuna installazione sulla TV fisica.
- Nessuna modifica al percorso Xtream (`enabledSources`, archivi, chiavi delle
  preferenze, identificativi).

## 10. File toccati da C1/C2/C3

| File | Cosa cambia |
|---|---|
| `data/sources/M3uUrlRegistry.kt` | `directLists()`, `resolved()`, `replaceResolved()`; `playlists()` ripiega sulle liste dirette |
| `data/m3u/M3uDirectListStore.kt` (nuovo) | `files/m3u_direct_lists.txt`: solo voci riconosciute dal contenuto |
| `data/m3u/M3uIndexResolution.kt` (nuovo) | predicato puro: quando risolvere senza aspettare l'orario |
| `data/m3u/M3uIndex.kt` | `INVALID_CONTENT` e `TRUNCATED`; `EMPTY` è l'unico "vuoto per scelta" |
| `data/m3u/M3uIndexIntegrity.kt` (nuovo) | soglia dell'elenco sospetto e conferma alla seconda lettura |
| `data/m3u/M3uIndexCache.kt` | `suspicious: Map<String, Int>` nella copia dell'indice |
| `data/sources/M3uSourceService.kt` | ripresa delle liste dirette, forzatura una volta per sessione, `EMPTY` come risposta, niente righe finte per un indice mai risolto |
| `ui/catalog/CatalogViewModel.kt` | `refreshM3uIfDue` ricompone se l'elenco delle liste è cambiato |
| `AppContainer.kt` | il nuovo store sulle copie locali |
| `test/…/M3uUrlRegistryTest.kt`, `M3uIndexResolutionTest.kt`, `M3uColdStartSourcesTest.kt` (nuovi) | i test di §7 |

### C3 (rimozioni con conferma)

| File | Cosa cambia |
|---|---|
| `data/m3u/M3uRemovalRules.kt` (nuovo) | regola pura della rimozione, impronta sugli indirizzi completi, proposta `Pending`, elenco delle confermate `Removed`, testi del Log |
| `data/m3u/M3uRemovalStore.kt` (nuovo) | `files/m3u_removals_pending.json` e `files/m3u_removed_lists.json`, scrittura atomica, il file vuoto sparisce |
| `data/m3u/M3uIndexIntegrity.kt` | resta solo la diagnosi: nessuna auto-accettazione alla seconda lettura |
| `data/sources/M3uSourceService.kt` | `pendingRemoval`, `confirmRemoval`/`dismissRemoval`/`loadPendingRemoval`, `cleanRead`, `visible = letto + in attesa`, riga della proposta in `errorRows`, rientro automatico delle liste tornate |
| `data/sources/M3uUrlRegistry.kt` | `confirmedRemovedLists()` / `markConfirmedRemoved()`: le confermate restano fuori dal catalogo |
| `data/sources/SourceStore.kt` | `load()` esclude le confermate; `loadAll()` le tiene (riga in "Non più nell'indice") |
| `data/sources/M3uIssues.kt`, `M3uIssueCollector.kt` | riga del Log con chiave `removals`, le confermate non sono "fuori indice per errore" |
| `data/log/IssueLog.kt` | `KEY_REMOVALS` |
| `ui/settings/M3uNoveltyPanel.kt` | `M3uRemovalRow`, testi delle due conferme, sezione "Non più nell'indice" |
| `ui/settings/M3uListsPage.kt` | riquadro di conferma/annullamento, avviso "indice corto", elenco delle liste uscite |
| `ui/settings/SettingsViewModel.kt`, `SettingsScreen.kt` | stato e azioni della rimozione |
| `AppContainer.kt` | `m3uRemovalStore`, `removedLists` nel `EncryptedSourceStore` |
| `test/…/M3uRemovalRulesTest.kt`, `M3uRemovalConfirmationTest.kt`, `M3uRemovalPanelScreenTest.kt` (nuovi) | regole, catena completa del servizio, riquadro della pagina |
