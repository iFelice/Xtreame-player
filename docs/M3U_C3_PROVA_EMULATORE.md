# C3 — liste sparite dall'indice: prova manuale su emulatore Android TV

Procedura per verificare **a mano** il comportamento di C3 descritto in
`docs/M3U_SORGENTI_MANCANTI.md` §6.6. È il complemento manuale di §8.3 e va
eseguita **sull'emulatore, non sulla TV fisica**.

> **Stato di questo documento: comandi preparati, non eseguiti.**
> Nessun dato viene cancellato, nessuna release viene pubblicata, nessuna
> installazione sulla TV fisica. Il branch resta `arena/3949cc5b-xtreame-player`
> e la PR #116 resta in bozza: **niente merge**.

Ultima build verde della CI al momento della stesura: `c98edbb9` (TV `verify`
1458/1458, Mobile verde, `emulatore` saltato dal workflow). Dopo la stesura è
stata aggiunta una correzione di sola interfaccia (nomi invece di posizioni nella
sezione "Non più nell'indice"): se la build installata è **successiva** a
`c98edbb9`, va benissimo — verificare solo che la CI sia verde e annotare il
commit in prova (§1.2).

---

## 0. Che cosa si verifica

| # | Caso | Esito atteso |
|---|---|---|
| **V1** | Rimozione `2 → 1` | La lista sparita **resta nel catalogo** e attiva finché non si conferma; compare il riquadro con il suo nome e **nessun indirizzo** |
| **V2** | Aggiunta e rimozione insieme | L'aggiunta entra **subito**, la rimozione aspetta la conferma |
| **V3** | L'indice cambia dopo l'anteprima | La conferma della vecchia anteprima **non si applica** (`Stale`): nessuna lista esce, verifica da rifare |
| **V4** | Dopo la conferma | La lista esce dal catalogo, compare in **"Non più nell'indice"**, e **copia + storico** sono ancora su disco |
| **V5** | Ritorno di una lista disabilitata | Rientra da sola **disabilitata**: non torna accesa, non entra nel catalogo |

Extra facoltativo (V6): indice servito come pagina d'errore → **nessuna
proposta**, solo la riga d'errore dell'indice (rete/malformato ≠ rimozione).

---

## 1. Separazione dalla prova NOVITÀ già fatta

La prova NOVITÀ (`docs/M3U_NOVITA_PROVA_TV.md`) ha lasciato sull'emulatore i suoi
dati: la riga della lista di prova, `m3u_<hash>_.json` (copia), `m3u_novelty_<hash>_.json`
(storico), `m3u_index.json`, `m3u_direct_lists.txt`. **Non vanno toccati.**

Tre accorgimenti, indipendenti fra loro:

1. **Un emulatore nuovo, dedicato a C3** (consigliato, §1.1). È l'unica scelta che
   rende impossibile confondere le due prove: l'AVD della prova NOVITÀ non viene
   nemmeno avviato, quindi i suoi file non possono cambiare.
2. **Indirizzi diversi da quelli della prova NOVITÀ.** L'identificativo di una
   lista è `m3u_<hash(url)>`: cambiando host, porta o nome del file anche i file
   su disco cambiano nome. La prova NOVITÀ usava `…:8080/test.m3u8`; qui si usa
   **`:8099`** con nomi `c3-*.m3u8` (`l1`, `l2`, `l3`, `l4`).
3. **Nessun `pm clear`, nessun `uninstall`, nessun "Svuota dati".** Non servono:
   per questa prova non si parte da un'app "pulita" sull'emulatore NOVITÀ perché
   si usa un emulatore separato, e sull'emulatore C3 i dati sono nuovi per
   costruzione.

> Se proprio si volesse riusare l'AVD della prova NOVITÀ (sconsigliato): si può
> fare **senza cancellare niente**, perché gli indirizzi `:8099` producono file
> nuovi e le righe vecchie restano salvate e nascoste. Il prezzo è che nella
> pagina "Liste M3U" convivono righe delle due prove, con etichette `M1`…`M4`
> assegnate in ordine di creazione: si legge molto peggio, e una lista della
> prova NOVITÀ potrebbe finire in "Non più nell'indice" come effetto collaterale
> (il suo indirizzo non è più configurato nell'APK nuovo). Per questo la via
> consigliata resta l'emulatore nuovo.

### 1.1 Serve un nuovo emulatore? Sì, uno dedicato (una volta sola)

Non serve scaricare nulla di nuovo se l'SDK e l'immagine Android TV sono già
installati per la prova NOVITÀ: si crea **un altro AVD** con la stessa immagine.

```bash
export ANDROID_HOME="$HOME/Library/Android/sdk"
export PATH="$ANDROID_HOME/platform-tools:$ANDROID_HOME/emulator:$ANDROID_HOME/cmdline-tools/latest/bin:$PATH"

# Apple Silicon: arm64-v8a · Intel: x86_64  (adattare se l'immagine è un'altra API)
avdmanager create avd \
  --name fvp-c3 \
  --package "system-images;android-34;android-tv;arm64-v8a" \
  --device "tv_1080p"

# solo questo emulatore è acceso durante la prova C3
emulator -avd fvp-c3 -no-snapshot-load &
adb devices        # attendere "emulator-5554  device"
```

Costo: **1-3 GB** di disco per l'AVD (l'immagine di sistema è già quella della
prova NOVITÀ). L'AVD `fvp-tv` della prova NOVITÀ **non si avvia** in questa
sessione.

### 1.2 Serve una nuova build? Sì, obbligatoriamente

`FVP_M3U_URL` **non** è modificabile dall'app: è un `buildConfigField` letto una
volta all'avvio (`apps/android-tv/app/build.gradle.kts`). Per puntare all'indice
C3 serve **un'altra compilazione** della build `c98edbb9` (o successiva), con la
`versionName` marcata per distinguerla a colpo d'occhio.

```bash
cd ~/Xtreame-player
git fetch origin
git checkout arena/3949cc5b-xtreame-player
git pull --ff-only            # HEAD atteso: c98edbb9 o successivo
git rev-parse --short HEAD    # annotare: è la build in prova

cd apps/android-tv
FVP_M3U_URL="http://10.0.2.2:8099/indice.txt" \
FVP_VERSION_NAME="0.1.0-c3" \
./gradlew assembleDebug

# l'APK si conserva FUORI dalla cartella di build, così una ricompilazione per la
# prova NOVITÀ non lo sovrascrive (e viceversa)
mkdir -p ~/fvp-c3/apk
cp app/build/outputs/apk/debug/app-debug.apk ~/fvp-c3/apk/app-debug-c3.apk

adb install -r ~/fvp-c3/apk/app-debug-c3.apk
adb shell am start -n it.felixvision.tv/.MainActivity
```

Note:

- **un solo indirizzo** in `FVP_M3U_URL`: quello dell'**indice**. Le liste vere e
  proprie (`l1`, `l2`, `l3`) non stanno lì: le elenca l'indice, e cambiarle non
  richiede ricompilare — è proprio questo che rende possibile la prova;
- `10.0.2.2` è l'alias dell'emulatore verso il Mac (il `localhost` dell'emulatore
  è l'emulatore). Il traffico `http://` è ammesso
  (`res/xml/network_security_config.xml`);
- l'APK è di debug: in **Impostazioni › App** può comparire **"Aggiorna"**.
  **Non premerlo** durante la prova (scaricherebbe l'APK di release);
- l'app richiede comunque un account Xtream per entrare: si usa il mock, mai un
  account reale (§2).

---

## 2. Materiale di prova (cartella e porta separate da quelle NOVITÀ)

```bash
mkdir -p ~/fvp-c3 && cd ~/fvp-c3
```

**Indice** — `~/fvp-c3/indice.txt` (versione A: due liste):

```text
# indice della prova C3 — versione A
http://10.0.2.2:8099/l1.m3u8
http://10.0.2.2:8099/l2.m3u8
```

**Liste** — contenuti volutamente diversi, così in Film si distinguono:

`~/fvp-c3/l1.m3u8`

```text
#EXTM3U
#EXTINF:-1 tvg-id="c3-l1-1" group-title="Prova C3",L1 film uno
http://10.0.2.2:8099/video/l1-1.mp4
```

`~/fvp-c3/l2.m3u8`

```text
#EXTM3U
#EXTINF:-1 tvg-id="c3-l2-1" group-title="Prova C3",L2 film uno
http://10.0.2.2:8099/video/l2-1.mp4
#EXTINF:-1 tvg-id="c3-l2-2" group-title="Prova C3",L2 film due
http://10.0.2.2:8099/video/l2-2.mp4
```

`~/fvp-c3/l3.m3u8` (serve alla V2 come **aggiunta** e alla V3 come cambio indice)

```text
#EXTM3U
#EXTINF:-1 tvg-id="c3-l3-1" group-title="Prova C3",L3 film uno
http://10.0.2.2:8099/video/l3-1.mp4
```

`~/fvp-c3/l4.m3u8` (facoltativa, per la V3)

```text
#EXTM3U
#EXTINF:-1 tvg-id="c3-l4-1" group-title="Prova C3",L4 film uno
http://10.0.2.2:8099/video/l4-1.mp4
```

**Server HTTP** (porta **8099**, diversa da 8080 della prova NOVITÀ):

```bash
cd ~/fvp-c3 && python3 -m http.server 8099 --bind 0.0.0.0
```

**Server Xtream mock** (in un secondo terminale, dalla radice del repo):

```bash
npm install          # solo la prima volta
npm run mock:xtream  # ascolta su 0.0.0.0:3333, credenziali demo/demo
```

Controllo di raggiungibilità dall'emulatore (prima di aprire l'app):

```bash
adb shell "toybox wget -O - http://10.0.2.2:8099/indice.txt"   # in alternativa: curl
```

Login nell'app: **Server `http://10.0.2.2:3333`, utente `demo`, password `demo`.**

---

## 3. Come si provoca una rilettura dell'indice

Due modi, entrambi legittimi; nella procedura si usa il primo perché è
immediato e ripetibile.

- **Impostazioni › Catalogo › "Aggiorna catalogo"**: ignora gli orari
  (08:30/14:30/18:30/22:30) e rilegge subito.
- **Riavvio dell'app** (`am force-stop` + `am start`): rilegge solo se l'indice è
  scaduto rispetto agli orari; per non aspettare, usare "Aggiorna catalogo".

Dove si guarda:

| Cosa | Dove |
|---|---|
| Quali liste sono attive | **Film** (le categorie delle liste) e **Impostazioni › Account** ("*N* attive su *M* liste") |
| Il riquadro della verifica | **Impostazioni › Account › Liste M3U**, sezione **"Liste sparite dall'indice: verifica richiesta"**, con i pulsanti *Conferma la rimozione* / *Annulla la verifica* |
| Le liste già uscite | stessa pagina, sezione **"Non più nell'indice"** (solo nomi, nessun interruttore) |
| Il Log | **Impostazioni › Log**: riga "Liste non più nell'indice: Liste rimosse dall'indice: l2 — verifica richiesta, le liste restano attive" (chiave `removals`, distinta dall'errore "Indice delle liste") |
| I file | `adb shell run-as it.felixvision.tv ls -l files` |

> **Se il riquadro non compare subito** nella pagina Liste M3U: tornare al menu e
> riaprire **Impostazioni**. La pagina rilegge lo stato all'apertura e si aggiorna
> da sola quando la proposta cambia (dalla build `2fd3a1c3` in poi: prima il
> riquadro poteva restare invisibile, vedi §7). Se manca anche nel Log, è un
> difetto da annotare.

---

## 4. Procedura

### Preparazione (una volta)

1. Emulatore `fvp-c3` acceso, server `:8099` e mock Xtream `:3333` attivi.
2. App avviata, login `demo/demo`.
3. **Impostazioni › Catalogo › "Aggiorna catalogo"** con l'indice in versione **A**
   (`l1`, `l2`).
4. Controllo: in **Impostazioni › Account** la riga Liste M3U dice **"2 attive su
   2 liste"**, in **Film** ci sono le categorie "Prova C3" con `L1 film uno`,
   `L2 film uno`, `L2 film due`. In **Liste M3U** le due righe (`M1`, `M2`) sono
   accese e **non** c'è nessun riquadro di verifica.
5. Annotare l'identificativo delle liste (serve per i controlli su disco):

```bash
python3 - <<'PY'
import hashlib
for n in (1, 2, 3, 4):
    url = f"http://10.0.2.2:8099/l{n}.m3u8"
    print(f"l{n}: m3u_" + hashlib.sha256(url.encode()).hexdigest()[:10])
PY
# esempio: l2 -> m3u_ab12cd34ef
# I file su disco non usano l'id così com'è: M3uCache/M3uNoveltyStore prendono
# l'id, lo ripuliscono e aggiungono hashCode( id ).toString(36). Meglio non
# ricostruirlo a mano: si filtrano per prefisso (vedi la V4).
```

### V1 — rimozione `2 → 1`: la lista resta fino alla conferma

1. Sostituire `~/fvp-c3/indice.txt` con:

```text
# indice della prova C3 — versione B (l2 tolto)
http://10.0.2.2:8099/l1.m3u8
```

2. **Impostazioni › Catalogo › "Aggiorna catalogo"**.
3. Aprire **Impostazioni › Account › Liste M3U**.

Atteso:

- riquadro **"Liste sparite dall'indice: verifica richiesta"**, che nomina
  **`l2`** (il nome del file, senza posizione e senza indirizzo), con data della
  verifica;
- sotto, la riga che chiarisce che riguarda **l'elenco delle liste** e non lo
  storico delle date;
- **`l2` è ancora in elenco e ancora accesa**; in **Film** le voci di `L2` ci sono
  ancora; **Account** dice **"2 attive su 2 liste"**;
- **Log** con la riga della lista `l2`, senza indirizzi.

Prova negativa, per lo stesso caso (facoltativa ma utile): premere **"Annulla la
verifica"** → il riquadro sparisce, `l2` resta accesa e in catalogo, e il Log non
ha più la riga. (`m3u_removals_pending.json` sparisce da `files/`.)

Poi riportare l'indice in versione B e premere **"Aggiorna catalogo"** per
tornare al punto di partenza della V2.

### V2 — aggiunta e rimozione insieme

1. Indice in versione **C** (`l2` tolto, `l3` aggiunto):

```text
# indice della prova C3 — versione C
http://10.0.2.2:8099/l1.m3u8
http://10.0.2.2:8099/l3.m3u8
```

2. **"Aggiorna catalogo"**, poi **Liste M3U**.

Atteso:

- `l3` **entra subito**: nuova riga accesa in Liste M3U, `L3 film uno` in **Film**;
- `l2` **resta** accesa e in catalogo, con il riquadro di verifica che la nomina;
- **Account**: **"3 attive su 3 liste"** (l1 + l2 in attesa + l3).

Qui la conferma **non** va ancora premuta: serve per la V3.

### V3 — la conferma non è più valida se l'indice cambia

La conferma è legata all'impronta dell'anteprima **mostrata**. Si verifica in due
parti: la prima guarda il comportamento naturale (l'indice cambia, l'app mostra
una proposta nuova e **non applica niente**); la seconda provoca in modo
deterministico il caso «la conferma arriva su un contenuto diverso».

#### V3a — l'indice cambia: nessuna applicazione automatica

Con il riquadro della V2 a schermo (proposta: rimuovere `l2`, calcolata
sull'indice {l1, l3}; data `T1`):

1. Sostituire l'indice con la versione **D**:

```text
# indice della prova C3 — versione D (aggiunto anche l4)
http://10.0.2.2:8099/l1.m3u8
http://10.0.2.2:8099/l3.m3u8
http://10.0.2.2:8099/l4.m3u8
```

2. **Impostazioni › Catalogo › "Aggiorna catalogo"**, poi tornare su **Liste M3U**.

Atteso:

- **nessuna lista esce** per il solo cambio d'indice: `l1`, `l2`, `l3`, `l4` sono
  tutte in elenco (in **Film** le voci di `L2` ci sono ancora);
- `l4` è entrato: le aggiunte non aspettano;
- il riquadro ora è una **proposta nuova**: data diversa da `T1`, e `l2` resta
  l'unica lista proposta;
- su disco `m3u_removed_lists.json` **non** esiste ancora:

```bash
adb shell run-as it.felixvision.tv ls files | grep removed_lists   # atteso: nessun file
```

#### V3b — la conferma su un contenuto diverso viene rifiutata

Qui si simula, in modo ripetibile, la situazione «l'indice è cambiato **dopo**
l'anteprima»: si modifica **solo l'impronta** della proposta salvata, lasciando
intatti liste, copia, storico e scelte. È un file dell'app, non un dato
dell'utente, e si ripristina subito dopo.

```bash
# 0) copia di sicurezza della proposta (reversibile, nessuna cancellazione)
adb exec-out run-as it.felixvision.tv cat files/m3u_removals_pending.json > ~/fvp-c3/pending-copia.json
cat ~/fvp-c3/pending-copia.json
#   atteso: {"removed":[...],"proposedAtMillis":...,"suspect":...,"fingerprint":"..."}
```

1. Con il riquadro della V3a **a schermo** (non premere ancora), salvare una copia
   con **solo** il campo `fingerprint` diverso:

```bash
python3 - <<'PY'
import json, pathlib
base = pathlib.Path.home() / "fvp-c3"
data = json.loads((base / "pending-copia.json").read_text(encoding="utf-8"))
data["fingerprint"] = "impronta-di-un-altro-contenuto"   # simula un indice cambiato
(base / "pending-alterato.json").write_text(json.dumps(data, ensure_ascii=False), encoding="utf-8")
PY
adb shell "run-as it.felixvision.tv sh -c 'cat > files/m3u_removals_pending.json'" < ~/fvp-c3/pending-alterato.json
```

> **Fare in fretta, senza "Aggiorna catalogo" nel mezzo.** Una rilettura
> dell'indice (il controllo automatico dei 5 minuti, o il ritorno al catalogo)
> riscrive il file con l'impronta corretta e la premuta tornerebbe a funzionare:
> è il comportamento giusto, ma non è più la prova della V3b. Se succede, rifare
> dal passo 0.

2. Nel riquadro **ancora a schermo** premere **"Conferma la rimozione"**.

Atteso:

- messaggio **"L'indice è cambiato: la verifica è stata rifatta, guarda la nuova
  proposta."**;
- **nessuna lista esce**: `l2` è ancora in elenco, accesa, e in Film le sue voci
  ci sono; `m3u_removed_lists.json` **non** compare.

3. Ripristinare la proposta e riallineare:

```bash
adb shell "run-as it.felixvision.tv sh -c 'cat > files/m3u_removals_pending.json'" < ~/fvp-c3/pending-copia.json
# poi: Impostazioni › Catalogo › "Aggiorna catalogo", così l'anteprima a schermo
# è di nuovo quella giusta
```

> Se al posto del messaggio `Stale` la lista uscisse dal catalogo, è un **difetto
> grave**: la conferma non sarebbe più legata al contenuto esaminato. Annotarlo e
> fermarsi (non proseguire con la V4).
>
> Se invece il riquadro si aggiorna da solo prima della premuta (perché nel
> frattempo è partita una rilettura), va bene lo stesso: l'app ha evitato la
> premuta. Annotare quale dei due esiti si è visto.

**Da qui in avanti `l2` non deve tornare nell'indice.**

### V4 — dopo la conferma: fuori dal catalogo, dentro "Non più nell'indice"

1. Nella pagina Liste M3U premere **"Conferma la rimozione"** sull'anteprima
   aggiornata (quella dell'indice D, che propone solo `l2`).

Atteso:

- messaggio **"Fatto: 1 lista esce dal catalogo. Copia, storico, preferiti e
  scelte restano."**;
- **Liste M3U**: la riga di `l2` non è più fra le liste; in fondo compare
  **"Non più nell'indice"** con **`l2`** e la nota su cosa resta. Nessun
  interruttore accanto: `l2` non si può riaccendere a mano. Le posizioni delle
  liste rimaste si ricompattano (`M1`, `M2`, `M3`), quindi la sezione mostra il
  **nome** e non il numero;
- **Film**: le voci di `L2` sono **sparite**, quelle di `L1`, `L3`, `L4` restano;
- **Account**: **"3 attive su 3 liste"** (l2 non è più fra le liste);
- **Log**: la riga "Liste non più nell'indice… l2" **sparisce** (non è più una
  verifica in attesa), e `l2` **non** compare come "fuori indice per errore";
- su disco, **copia e storico conservati** (è il punto della V4):

```bash
# 1) copia e storico delle liste: un file per lista, due famiglie di nomi.
#    Il nome non si ricostruisce a mano (§4): si guardano i file che ci sono.
adb shell run-as it.felixvision.tv ls -l files | grep -E '^.*m3u_'
#    atteso, fra gli altri:
#      m3u_<n>_<hash>.json           copia della lista (una per lista)
#      m3u_novelty_<n>_<hash>.json   storico delle date (una per lista)

# 2) la conferma: c'è l'indirizzo di l2, e solo quello
adb shell run-as it.felixvision.tv cat files/m3u_removed_lists.json

# 3) la proposta è consumata: il file non esiste più
adb shell run-as it.felixvision.tv ls files | grep removals_pending
#    atteso: nessuna riga
```

Per essere sicuri che la copia di `l2` sia **ancora quella di prima**, si può
annotare la data dei file `m3u_*` **prima** della conferma e confrontarla dopo:
devono essere identiche (la conferma non riscrive né cancella niente).

```bash
# prima della conferma
adb shell run-as it.felixvision.tv ls -l files | grep -E 'm3u' > ~/fvp-c3/file-prima.txt
# dopo la conferma
adb shell run-as it.felixvision.tv ls -l files | grep -E 'm3u' > ~/fvp-c3/file-dopo.txt
diff ~/fvp-c3/file-prima.txt ~/fvp-c3/file-dopo.txt
#   atteso: sparisce solo la riga della proposta (pending); i file delle liste e
#   degli storici restano, con la stessa data e la stessa dimensione
```

- **riavvio** (`am force-stop` + `am start`) **senza** toccare niente: `l2` resta
  fuori dal catalogo e in "Non più nell'indice" (la conferma è su disco).

Se la copia o lo storico di `l2` mancassero, è un **difetto**: la conferma non
deve cancellare dati.

### V5 — ritorno di una lista che era disabilitata

Serve una seconda lista disattivata **prima** della sua uscita dall'indice. Per
non rifare tutto, si usa `l3` (mai confermato fuori indice) e `l4`:

1. Indice in versione **E** (`l3` e `l4` presenti; `l2` **resta fuori** perché già
   confermato):

```text
# indice della prova C3 — versione E
http://10.0.2.2:8099/l1.m3u8
http://10.0.2.2:8099/l3.m3u8
http://10.0.2.2:8099/l4.m3u8
```

2. **"Aggiorna catalogo"** → nessuna proposta (solo conferme già fatte).
3. In **Liste M3U** spegnere **`l4`** (OK sull'interruttore). Atteso: la riga passa
   in coda fra le spente, `L4` sparisce dal catalogo, e **Account** dice
   **"2 attive su 3 liste"**.
4. Indice in versione **F** (`l4` tolto):

```text
# indice della prova C3 — versione F
http://10.0.2.2:8099/l1.m3u8
http://10.0.2.2:8099/l3.m3u8
```

5. **"Aggiorna catalogo"** → riquadro di verifica con **`l4`**.
   **"Conferma la rimozione"**.
6. Atteso: `l4` in **"Non più nell'indice"** (e **non** in catalogo, dove comunque
   non era perché spenta).
7. Ora **rimettere `l4` nell'indice** (versione E) e **"Aggiorna catalogo"**.

Atteso (è il cuore della V5):

- `l4` **rientra da sola** fra le liste, **disabilitata**: interruttore spento,
  riga in coda alle spente;
- **non entra nel catalogo**: `L4` non compare in Film; **Account** dice
  **"2 attive su 3 liste"** (l1 e l3 accese, l4 spenta);
- **"Non più nell'indice"** non nomina più `l4` (è tornata nell'indice) e il file
  `m3u_removed_lists.json` non contiene più il suo indirizzo;
- la copia e lo storico di `l4` sono gli stessi di prima (nessuna riscrittura
  dello storico dovuta al rientro).

Se `l4` rientrasse **accesa**, è un **difetto**: la conferma non deve cambiare
l'interruttore.

### V6 (facoltativo) — indice malformato: nessuna proposta

1. Sostituire `indice.txt` con una pagina d'errore:

```html
<!DOCTYPE html><html><body>Accesso negato</body></html>
```

2. **"Aggiorna catalogo"**.

Atteso: **nessun** riquadro di verifica, nessuna lista toccata (l1, l3, l4-spenta
restano come sono), e la riga **"Indice delle liste"** in errore (Log e riga
d'errore delle liste). Questo è il punto "rete/malformato ≠ rimozione": un guasto
non deve mai diventare una domanda.

3. Rimettere l'indice in versione E per lasciare l'emulatore in ordine.

---

## 5. Raccolta delle prove

Per ogni caso, due righe di testo e uno screenshot:

```bash
mkdir -p ~/fvp-c3/evidenze
adb exec-out screencap -p > ~/fvp-c3/evidenze/v1-riquadro.png
adb shell run-as it.felixvision.tv ls -l files > ~/fvp-c3/evidenze/v4-files.txt
adb logcat -d -s M3uSourceService:* > ~/fvp-c3/evidenze/logcat.txt   # se serve
```

Tabella da compilare (una riga per caso):

| Caso | Esito | Note |
|---|---|---|
| V1 rimozione `2 → 1` | ☐ come atteso ☐ difforme | |
| V1b annullamento | ☐ come atteso ☐ difforme | |
| V2 aggiunta + rimozione | ☐ come atteso ☐ difforme | |
| V3 conferma superata | ☐ messaggio `Stale` ☐ riquadro già aggiornato | |
| V4 fuori catalogo + copia/storico | ☐ come atteso ☐ difforme | |
| V4b riavvio | ☐ come atteso ☐ difforme | |
| V5 ritorno disabilitata | ☐ come atteso ☐ difforme | |
| V6 indice malformato (facolt.) | ☐ come atteso ☐ difforme | |

---

## 7. Esito della prima esecuzione (build `5f9a5057`) e correzione

Riportato dall'utente, sull'emulatore `fvp-c3`:

- indice `l1`+`l2`, poi ridotto a `l1` e "Aggiorna catalogo" → **Log** con
  «Liste rimosse dall'indice: l2 — verifica richiesta, le liste restano attive»,
  **Account** ancora «2 attive su 2 liste», e `files/m3u_removals_pending.json`
  presente: **il servizio ha fatto la cosa giusta** (proposta calcolata, liste
  tenute attive, file scritto);
- **ma** la pagina **Account › Liste M3U** mostrava `l1` e `l2` accese **senza il
  riquadro** «Liste sparite dall'indice: verifica richiesta»;
- dopo la prima segnalazione il Log mostrava anche «Indice delle liste: non
  raggiungibile».

Causa e correzione sono in `docs/M3U_SORGENTI_MANCANTI.md` §6.7. In breve: la
pagina leggeva lo stato **solo** quando cambiava qualcos'altro (elenco sorgenti o
righe d'errore), e la proposta non è né l'una né l'altra; in più una lettura
fallita dopo la proposta la lasciava senza verifica, e la conferma sarebbe stata
rifiutata senza dirlo. Le due cose sono state separate:

| Situazione | Cosa si vede | Cosa si può fare |
|---|---|---|
| proposta **verificata** (calcolata su un indice letto) | «Liste sparite dall'indice: verifica richiesta», data della verifica | *Conferma la rimozione* / *Annulla la verifica* |
| proposta **non verificata** (ricalcolata sugli elenchi noti perché l'ultima lettura non è andata a buon fine) | «Liste sparite dall'indice», ma dice che la verifica non è disponibile | conferma **spenta**; *Togli la segnalazione* |

Con la correzione, il caso osservato (proposta nata da una lettura pulita, poi
un errore di rete) deve mostrare il riquadro **verificato** con la data, e il Log
deve continuare a dire «verifica richiesta»: l'errore di rete non deve togliere
all'utente una verifica che ha già fatto. Il caso «non verificata» resta per la
proposta che l'app deve ricostruire senza aver letto niente.

## 8. Prova della conferma (V7–V9), dopo `10fc32f7`

Da fare **dopo** V3, senza cancellare la proposta e senza confermare niente se
non negli ultimi due passi.

**V7 — indice invariato: la conferma funziona.**
La conferma rilegge **sempre** l'indice, quindi non serve aspettare niente:

1. aprire **Account › Liste M3U** con una proposta **verificata** visibile e
   l'indice ancora su `l1`;
2. toccare *Conferma la rimozione*;
3. esito atteso: riga «Fatto: 1 lista esce dal catalogo…», la lista va in **Non
   più nell'indice**, `m3u_removals_pending.json` sparisce,
   `m3u_removed_lists.json` compare. Nel Log compare una richiesta in più
   all'indice (`8099` nei log del server): è la rilettura della conferma.

**V8 — rete giù alla conferma: non si applica.**
Con una proposta **verificata** visibile:

1. spegnere il server dell'indice (`Ctrl-C` su `python3 -m http.server 8099`);
2. premere *Conferma la rimozione*;
3. esito atteso: riga «Niente è cambiato: l'indice non è stato riletto…», le
   liste restano attive, il riquadro resta, `m3u_removed_lists.json` **non
   cambia**, e compare il pulsante *Riprova*;
4. riaccendere il server e premere *Riprova*: esito atteso «Verifica rifatta: le
   liste sparite ci sono ancora. **Niente è uscito dal catalogo: serve una nuova
   conferma**» — il riquadro è ancora lì, con *Conferma la rimozione* attivo;
5. toccare *Conferma la rimozione* (secondo OK): ora la rimozione si applica.

**V9 — indice cambiato: la conferma vecchia non vale più.**
Con una proposta visibile su `l1`:

1. riscrivere l'indice in modo che `l2` **torni** (`l1` + `l2`);
2. premere *Conferma la rimozione*;
3. esito atteso: riga «Niente è cambiato: una delle liste è di nuovo nell'indice…»,
   nessuna lista esce dal catalogo, la proposta resta finché non si aggiorna il
   catalogo.

**V10 — indice cambiato subito dopo l'anteprima (entro pochi secondi).**
Con una proposta appena nata:

1. cambiare l'indice (aggiungere `l3`) senza riaprire la pagina;
2. premere *Conferma la rimozione*: la rilettura vede il contenuto nuovo, quindi
   esito «L'indice è cambiato…», niente applicato.

Da annotare nella tabella §5: per V7–V10 bastano le righe (esito a schermo,
file, Log) più la riga del server che mostra la richiesta di rilettura.

## 9. Ripresa dopo riavvio (V11)

Serve a coprire il caso riportato in §7 e corretto in `285cd82e`: proposta in
attesa, spegnimento, riapertura con l'indice **ancora ridotto**.

1. arrivare a una proposta **verificata** con l'indice su `l1` e `l1`+`l2`
   attive (V2), senza confermare;
2. chiudere l'app (o spegnere l'emulatore), riaccendere, riaprire;
3. esito atteso: riquadro «Liste sparite dall'indice: verifica richiesta» con la
   data **originale**, `l2` ancora attiva, `m3u_removals_pending.json` ancora
   presente, nessuna riga «non presente nell'indice» per `l2`, nessun
   `m3u_removed_lists.json`;
4. ripetere una seconda volta (due riavvii): stesso esito;
5. solo allora, se si vuole, proseguire con V7.

Da annotare: data della verifica invariata, file presenti, Log senza «non
presente nell'indice» per la lista in attesa.

## 10. Cosa non si fa

- **Niente merge**, niente release, niente tag: la PR #116 resta in **bozza**.
- **Niente installazione sulla TV fisica**: la prova è sull'emulatore `fvp-c3`.
- **Niente cancellazioni**: nessun `pm clear`, nessun `uninstall`, nessuna pulizia
  della cartella `files/` dell'app, nessun `rm` dei file di prova (al massimo
  `mv` reversibile se serve spostare l'indice).
- **L'emulatore della prova NOVITÀ non si avvia** durante questa prova; i suoi
  file restano quelli lasciati allora.
- In **Impostazioni › App** non si preme **"Aggiorna"** (scaricherebbe l'APK di
  release, firma diversa).
- Non si mettono credenziali o indirizzi reali in `FVP_M3U_URL`: l'APK è
  leggibile da chi lo estrae.

Per tornare indietro dopo la prova: si spegne `fvp-c3` (`adb emu kill`) e si
riapre `fvp-tv` se serve la prova NOVITÀ. Non c'è nulla da ripristinare, perché
niente è stato cancellato; se si vuole ripartire da zero **solo** sull'emulatore
C3, si cancella l'AVD `fvp-c3` e lo si ricrea — non i dati dell'app su altri
dispositivi.
