# Piano — due (o tre) account Xtream indipendenti · Opzione A

**Opzione A** = più account salvati sulla TV, **uno attivo alla volta**. L'account
attivo è l'unico usato da catalogo, EPG, preferiti, avanzamento, "I miei canali",
contenuti protetti e player. Le liste M3U restano esattamente come sono: si
sommano sempre all'account attivo.

È l'opzione a rischio basso perché **non tocca il livello che oggi funziona**:
`FvpMainScreen(server, username, password, …)` continua a ricevere una sola
terna di credenziali. Cambia solo *da dove arrivano* quelle credenziali.

Prerequisito già presente nel codice: `Source` porta credenziali complete per
riga, lo store cifrato accetta fino a 3 account Xtream (`Sources.MAX_XTREAM_SOURCES`),
le etichette `S1/S2/S3` sono già allocate da `Sources.nextLabel`, le Impostazioni
già disegnano una riga per ogni account Xtream con l'interruttore "Mostra", e
tutti gli archivi utente sono già indicizzati per `(server, username)`.

---

## 1. I punti che oggi assumono un solo account

| # | Dove | Cosa fa oggi | Cosa serve |
|---|------|--------------|------------|
| 1 | `data/sources/SourceStore.kt` · `XtreamCredentialStore` | `load()` = `Sources.primaryXtream(...)` (la prima riga Xtream); `save()` sovrascrive sempre quella; `clear()` **cancella tutte le righe Xtream** | `load/save/clear` riferiti all'account **attivo**; nuovo puntatore `activeXtreamId` |
| 2 | `data/sources/SourceStore.kt` · `SourceListRecord` | formato v2: solo `sources` | v3: `sources` + `activeXtreamId` (default `null` → la prima Xtream: migrazione automatica) |
| 3 | `data/sources/SourceModels.kt` · `Sources.displayNames` | ogni Xtream si chiama "Account Xtream" → due voci identiche in Impostazioni | "Account Xtream 1 / 2" quando ce n'è più di uno (stessa logica già usata per le M3U omonime) |
| 4 | `ui/catalog/CatalogViewModel.kt:282` | `sources.firstOrNull { it.type == XTREAM }` = sempre S1/S2 in ordine, **non** necessariamente quello attivo | la sorgente che corrisponde a `(server, username)` del ViewModel |
| 5 | `ui/catalog/CatalogViewModel.kt:340` · `hasUserData` | usa le credenziali di `primaryXtream` per qualunque `sourceId` | le credenziali **della sorgente di quell'id** |
| 6 | `ui/access/AccessViewModel.kt:438` | se le credenziali salvate vengono rifiutate all'avvio: `credentialStore.clear()` → **cancella anche gli altri account** | si elimina solo l'account rifiutato |
| 7 | `ui/access/AccessViewModel.kt:168` · `signOut` | `clear()` = via tutti gli account Xtream | via solo l'attivo |
| 8 | `ui/settings/SettingsViewModel.kt:832/904` | la configurazione da remoto e "Esci" scrivono/cancellano solo sull'account primario | scrivono sull'account che corrisponde a `(server, username)` o ne aggiungono uno |
| 9 | `ui/settings/SettingsPages.kt:346` | riga per ogni Xtream, ma tutte con "Mostra" e senza azioni | riga attiva con "In uso", "Cambia account", "Aggiungi un account", "Rimuovi" |

Tutti gli altri punti (preferiti, progresso, continua a guardare, protetti, EPG,
cache, player) sono **già per account**: non si toccano.

---

## 2. Decisioni di progetto

**D1 · Account attivo esplicito, nel blob.**
`SourceListRecord(version = 3, activeXtreamId: String? = null, sources = …)`.
Lettura di un blob v2 → `activeXtreamId = null` → si ricade su
`Sources.primaryXtream` = comportamento di oggi, **nessuna migrazione**.
In scrittura il campo viene sempre normalizzato: se punta a una riga che non
esiste (o non è Xtream) torna `null`.

**D2 · Un account alla volta = una sola terna di credenziali in circolo.**
`FvpMainScreen`, `PlayerSession`, `PlayerEngine`, `CatalogCache`, EPG, backup
restano com'è: ricevono quelle dell'account attivo. Il cambio account si fa
**bumpando `sessionId`** (`Screen.Account.sessionId`): `FvpApp` lo trasforma in
`sessionCounter.next()` e `catalogSessionKey`/`settingsSessionKey` ricreano i
ViewModel. È già il meccanismo usato oggi, quindi nessun nuovo stato sparso.

**D3 · Con un solo account non cambia niente.**
Avvio: se c'è **un** account salvato e le credenziali sono valide → si entra
dritti come oggi. Se ce ne sono **due o più** → si apre la schermata di scelta
("Chi sta guardando?"), perché altrimenti l'app deciderebbe da sola quale
abbonamento usare. Dopo "Esci" con altri account salvati si torna alla scelta.

**D4 · "Esci" e "Cambia account" sono due cose diverse.**
- **Cambia account** (Impostazioni › Account): passa all'altro account **senza
  cancellare nulla**; serve la verifica del server, non la password.
- **Esci dall'account**: come oggi, l'account attivo viene rimosso dalla TV
  (credenziali) e si torna alla schermata di accesso o di scelta. La casella
  "cancella i miei dati" continua a valere per l'account attivo.
- **Rimuovi account** (nuovo, sulle righe non attive): toglie l'account e i suoi
  dati solo se la casella è spuntata; senza, resta tutto a disposizione quando
  lo si riaggiunge con le stesse credenziali.

**D5 · Le liste M3U non entrano nella scelta.**
Sono sorgenti, non account: restano visibili anche cambiando account (identico a
oggi). Nessun cambio a `AggregatedCatalog.mergeM3u`, `filmSourceOptionsFor`, al
"Cambia Sorgente" di Film, al riordino o ai limiti delle liste.

---

## 3. Fasi di lavoro

### F1 · Dati (mezza giornata)

- `data/sources/SourceStore.kt`
  - `SourceListRecord`: `version = 3`, `activeXtreamId: String? = null`.
  - `suspend fun activeXtreamId(): String?` / `suspend fun setActiveXtreamId(id: String?)`.
  - `writeStored`: normalizza il puntatore prima di cifrare.
  - `XtreamCredentialStore`: `load()` → credenziali della sorgente attiva;
    `save()` → aggiorna la riga attiva (o crea `S#` se non ce n'è nessuna);
    `clear()` → **solo** la riga attiva (documentare il cambio di semantica nel KDoc).
- `data/sources/SourceModels.kt`
  - `fun activeXtream(sources, activeId): Source?` (attiva → altrimenti prima Xtream).
  - `fun matchingXtream(sources, server, username): Source?` (serve a F3/F4).
  - `displayNames`: numerazione "Account Xtream 1/2" sul modello delle M3U ripetute.
- `data/sources/SourceRepository.kt`
  - `suspend fun activeXtream(): Source?`, `suspend fun setActiveXtream(id: String)`
    (forza `enabled = true` sull'attiva e `revision++`),
    `suspend fun addXtream(credentials): Source?`,
    `suspend fun updateXtream(id, credentials)`,
    `suspend fun upsertXtream(credentials): Source` (aggiorna per `server+username`
    se esiste, altrimenti aggiunge — serve alla configurazione da remoto),
    `suspend fun removeXtream(id)`.
  - `cleanupOrphans`: invariato (le righe Xtream non diventano orfane).
- **Test**: `EncryptedSourceStoreTest` (+ puntatore attivo, blob v2 letto come
  "prima Xtream", scrittura sempre v3), nuovo `ActiveXtreamTest` (aggiunta,
  cap a 3, `S#` libera, rimozione, puntatore caduto su riga sparita → `null`).

### F2 · Accesso e scelta dell'account (una giornata e mezza)

- `ui/access/AccessViewModel.kt`
  - `Screen.ChooseAccount(accounts: List<AccountChoice>)` — righe: id, nome,
    server visibile, stato letto dall'ultima verifica se disponibile.
  - `Screen.AddAccount(returnTo: Screen.Account)` — modulo di accesso in
    modalità "aggiungi", con "Annulla" che torna alla sessione **senza**
    ri-verificare l'account attivo.
  - `switchTo(sourceId)`: legge le credenziali della sorgente, verifica con
    `xtreamClient.login`, su esito positivo `setActiveXtream(sourceId)` e nuovo
    `Screen.Account` con `sessionId` incrementato; su esito negativo messaggio e
    si resta dove si era.
  - `addAccount()` → `Screen.AddAccount`; il login in questa modalità usa
    `addXtream` e **non** cambia l'account attivo (messaggio "Account aggiunto").
  - `signOut()`: `removeXtream(attivo)` + `catalogCache.clear(server, user)` →
    `Screen.ChooseAccount` se restano account, altrimenti `Screen.Access`.
  - `restoreSavedCredentials()`: se ci sono due o più sorgenti Xtream →
    `Screen.ChooseAccount` (nessun login automatico); con 1 account → come oggi.
    Se il login automatico viene rifiutato → si elimina **solo** quell'account.
  - `updateCredentialsFromRemote(...)` → `upsertXtream(...)`.
- `ui/FvpApp.kt`: due rami nuovi (`ChooseAccount` → nuova schermata,
  `AddAccount` → `LoginScreen` in modalità aggiungi).
- **Nuovo** `ui/access/AccountPickerScreen.kt`: elenco account con focus da
  telecomando, "Aggiungi un account", riga "Esci". Stile ripreso da
  `FilmSourceDialog` + `BrandBackdrop`; circa 150 righe.
- `ui/access/LoginScreen.kt`: parametri `title`, `subtitle`, `onCancel` (default
  invariati) per l'uso in modalità aggiungi.
- **Test**: nuovo `AccountPickerTest` (n account → n righe, focus, scelta),
  nuovo `MultiAccountAccessTest` con `credentialStore` finto: aggiunta del
  secondo account, cambio, uscita da uno solo, credenziali rifiutate all'avvio
  che **non** cancellano l'altro account.

### F3 · Catalogo (mezza giornata)

- `ui/catalog/CatalogViewModel.kt`
  - `refreshInternal`: `val xtreamSource = Sources.matchingXtream(sources, server, username)`.
  - `hasUserData(sourceId)`: credenziali della sorgente con quell'id
    (`Sources.ordered(enabledSources()).firstOrNull { it.id == sourceId }`), non
    del primario. **È il punto che, sbagliato, cancella dati utente**.
- Nessun'altra modifica: `m3uParts`, `merged()`, la finestra di aggiornamento a
  3 righe, la cache e le etichette restano identici.
- **Test**: `SourceReloadTest` esteso (attivo S2 → catalogo di S2),
  `SourceRepositoryCleanupTest` esteso (due account: i dati del non attivo non
  vengono mai considerati "orfani").

### F4 · Impostazioni (una giornata)

- `ui/settings/SettingsUiState`: `accountRows: List<AccountRow>` (id, nome,
  attivo, stato, scadenza già nota se l'account è quello attivo).
- `ui/settings/SettingsViewModel.kt`: `onSwitchAccount(id)`, `onAddAccount()`,
  `onRemoveAccount(id)`, `onExitConfirm()` → rimuove **solo l'attivo**;
  `handleRemoteCredentials` → `upsertXtream`; `refreshServerLabel` invariato.
- `ui/settings/SettingsPages.kt` (pagina Account):
  - riquadro Account: riga `Account` con il nome dell'attivo + pulsante
    **"Cambia account"** (apre la finestra di scelta, la stessa dei Film come
    struttura, con "In uso" sulla riga corrente e "Aggiungi un account" in coda);
  - riquadro Sorgenti: la riga dell'account attivo mostra **"In uso"** al posto
    dell'interruttore "Mostra" (spegnerlo lascerebbe il catalogo senza account);
    le altre righe tengono "Mostra" e guadagnano **"Rimuovi"**;
  - la finestra di conferma dell'uscita nomina l'account: "Esci da Account
    Xtream 1?".
- **Test**: nuovo `SettingsAccountsPageTest` (riga attiva "In uso", "Cambia
  account", "Aggiungi" nascosto al terzo account), `SettingsExitButtonTest` e
  `SettingsUpdateAndExitTest` aggiornati.

### F5 · Contorno (mezza giornata)

- Messaggi: "Account aggiunto", "Ora stai usando Account Xtream 2", "Account
  rimosso"; niente nuovi avvisi permanenti.
- `apps/android-tv/README.md`: paragrafo "Più account Xtream" (regola: un account
  attivo, scelta all'avvio quando sono due, M3U sempre visibili).
- Backup: resta **per account attivo** (nessuna modifica al formato). Da dire nel
  README: il backup non contiene credenziali né sorgenti, quindi gli altri
  account vanno riaggiunti a mano su una TV nuova.

---

## 4. Come appare all'utente (due account)

| Momento | Cosa vede |
|---|---|
| Avvio con 2 account | "Chi sta guardando?" · Account Xtream 1 · Account Xtream 2 · *Aggiungi un account* |
| Avvio con 1 account | entra direttamente (identico a oggi) |
| Impostazioni › Account | riga "Account · Account Xtream 1" + **Cambia account**; riquadro Sorgenti con S1 "In uso", S2 "Mostra"/"Rimuovi" |
| Cambio account | conferma server (1-2 s), poi catalogo e dati del nuovo account; il player si chiude, la sessione riparte da "Novità" |
| Preferiti / Continua a guardare | quelli dell'account attivo; quelli dell'altro restano salvati e ricompaiono al cambio |
| Esci dall'account | l'account attivo sparisce dalla TV; compare la scelta (se ne resta un altro) o il modulo di accesso |
| Terzo account | "Aggiungi un account" non compare più (limite 3, già imposto dallo store) |

---

## 5. Criteri di accettazione

1. Due account con **server, utente e password indipendenti**, ognuno verificato
   al momento dell'aggiunta.
2. Con un solo account l'app si comporta **esattamente** come oggi (login
   automatico, "Esci", testi, nessuna schermata in più).
3. Con due account l'avvio chiede quale usare; la scelta non richiede la password.
4. Catalogo, EPG, player, "I miei canali", protetti, continua a guardare usano
   **solo** l'account attivo.
5. Preferiti, avanzamento, canali personali e contenuti nascosti dei due account
   sono separati e **nessuno dei due viene toccato** dalle operazioni sull'altro.
6. Credenziali rifiutate all'avvio eliminano solo l'account rifiutato.
7. Le liste M3U e il loro comportamento non cambiano; il "Cambia Sorgente" di
   Film non cambia.
8. Cap a 3 account, etichetta `S#` libera riusata, nessun `id` duplicato.
9. Blob v2 esistente letto senza perdita: al primo avvio l'account attuale resta
   attivo, con gli stessi preferiti e la stessa cronologia.
10. `./gradlew :apps:android-tv:testDebugUnitTest` verde (i test Compose inclusi).

---

## 6. Rischi e trappole (in ordine di pericolosità)

1. **`credentialStore.clear()` ha tre chiamanti** (`signOut`, uscita dalle
   Impostazioni, credenziali rifiutate all'avvio). Se resta "cancella tutte le
   righe Xtream", il primo avvio con un account scaduto porta via anche l'altro:
   il metodo va riscritto per riga **prima** di collegare la nuova UI.
2. **`hasUserData`** con le credenziali sbagliate fa considerare "senza dati" la
   sorgente sbagliata: rischio di cancellare preferiti. Va coperto da un test
   dedicato prima di procedere.
3. **`refreshInternal` con `firstOrNull`**: se restano due righe Xtream accese,
   il catalogo potrebbe essere quello dell'account sbagliato. Doppia difesa:
   corrispondenza su `(server, username)` (F3) e "Mostra" disattivato sulla riga
   attiva (F4).
4. **`AccessViewModel` è delicato**: regole E.1 dell'abbinamento, `pairingAllowed`,
   contatore di sessioni. Il login in modalità "aggiungi" deve riusare la stessa
   `login()` e non duplicare la macchina a stati; l'abbinamento da telefono va
   instradato su "aggiungi" quando si è già dentro una sessione.
5. **`sessionId`**: il cambio account **deve** incrementarlo, altrimenti
   `CatalogViewModel`, `SettingsViewModel` e il player restano agganciati alle
   credenziali vecchie (`remember(sessionId, …)` in `FvpMainScreen`).
6. **Test**: niente Gradle in locale → verifica su CI (`gh run`), Robolectric
   lento: aggiungere test UI solo per la schermata di scelta e per le righe della
   pagina Account.

---

## 7. Cosa non si tocca

`FvpMainScreen` (firma e stato interno), `PlayerSession`/`PlayerEngine`/
`StreamUrls.build`, `CatalogClient`, `CatalogCache`, `AggregatedCatalog`,
`FilmSourceDialog`/`filmSourceOptionsFor`, `GuideEpgRepository`, `BackupRepository`,
`FavoritesStore`/`ProgressStore`/`MyChannelsStore`/`ProtectedContentStore`,
`M3uSourceService`, il formato e i limiti delle liste M3U.

---

## 8. Stima

| Fase | Lavoro | Rischio |
|---|---|---|
| F1 dati | ½ giorno | basso (test già presenti sullo store) |
| F2 accesso + schermata di scelta | 1½ giorni | **medio** (macchina a stati dell'accesso) |
| F3 catalogo | ½ giorno | basso, ma è il punto che tocca i dati utente |
| F4 impostazioni | 1 giorno | medio (test Compose esistenti da aggiornare) |
| F5 contorno | ½ giorno | basso |

**Totale: 4-5 giornate**, più il tempo di CI. Consegna consigliata in due PR:
F1+F3 (dati e catalogo, con l'account attivo sempre = S1: nessun cambio visibile,
tutto verificabile dai test) e poi F2+F4+F5 (la UI). Così, se qualcosa non
convince nella seconda parte, la prima resta utile e non cambia il
comportamento dell'app.
