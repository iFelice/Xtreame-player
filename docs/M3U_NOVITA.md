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
- Lo storico non viene potato automaticamente per anzianità (una rimozione per
  tempo riporterebbe come nuove voci conosciute). Servono invece: un tetto
  esplicito di voci per lista, con avviso nella pagina Liste M3U e potatura
  **solo** delle voci non più presenti da più letture consecutive, e un
  comportamento dichiarato per il file di storico corrotto (si riparte da una
  baseline, senza segnare nulla come nuovo).

### 3.5 Duplicati con lo stesso `tvg-id`
I suffissi `-2`, `-3`… dipendono dall'ordine del file: dopo un riordino possono
scambiarsi, e con loro le date. È un limite accettato e documentato; l'unica
difesa è scrivere `tvg-id` distinti.

### 3.6 UI
- In **Film**, Novità mostra le novità della sorgente selezionata; con "Liste
  M3U" aggrega tutte le liste abilitate. La modifica dell'ordinamento resta
  confinata a `FilmSection`, senza toccare il comportamento di Xtream.
- In **Home** le novità Xtream e quelle M3U restano **separate**.
- OK su una voce M3U avvia il player direttamente, come oggi.
- Le voci non escono dalle loro categorie: Novità è una vista in più.

## 4. Piano a passi

1. **Fatto in questo passo**: `M3uDates` (parse e regole delle date), due campi
   su `M3uEntry`, lettura nel parser, test puri, documentazione. Nessun
   cambiamento di UI, playlist, TestScript o comportamento Xtream.
2. Storico delle date (`M3uNoveltyStore`): DataStore per lista, baseline solo
   dopo lettura completa, primo avvistamento, tetto e gestione del file
   corrotto. Test puri.
3. Catalogo: `VodStream.added` dalle date, chiave di riconoscimento invariata.
4. Dati per Novità: elenco dei recenti M3U accanto a quello Xtream, filtro dei
   contenuti protetti, tetto per lista.
5. UI: categoria Novità in Film per la sorgente scelta, riga separata in Home,
   etichette.
6. Ordinamento delle categorie M3U con le date (solo `FilmSection`).

## 5. Decisioni ancora aperte

- **Backup**: le date e lo storico entrano nel backup (`.fvpbackup`) o restano
  locali come le altre cache delle liste? Oggi nessun dato delle liste è nel
  backup. Se restano locali, una reinstallazione ricrea la baseline e non
  mostra nulla come nuovo: è coerente, ma va scritto.
- **Limiti della lista Novità**: tetto totale (oggi 120 in Film, 60 in Home) e
  tetto per singola lista (proposta 40 per lista, 120 totali). Da decidere
  anche cosa succede quando una lista produce più novità del tetto.
- **Tetto dello storico**: quante voci per lista prima di avvisare (proposta
  20 000) e quando potare le voci non più presenti (proposta: assenti da 10
  letture consecutive, con la voce che resta nota).
- **Lista vuota sospetta**: soglia oltre la quale una lettura è considerata
  parziale (proposta: meno di metà delle voci precedenti) e quindi non tocca né
  baseline né storico. Da confermare.
- **TestScript**: il formato è congelato qui e nel README; le liste di prova
  vanno aggiornate in un passo separato, quando richiesto.
