# Playlist M3U: header delle copertine

Due script per preparare e controllare una playlist prima di pubblicarla, senza
toccare l'app. Servono quando un server di copertine risponde `403` alle immagini
(le copertine non si vedono, il video sì): vedi `apps/android-tv/README.md`,
sezione **Header delle copertine**.

Le direttive che l'app legge sono due, per voce:

```
#EXTVLCOPT:http-logo-referrer=https://www.esempio.com/
#EXTVLCOPT:http-logo-user-agent=Mozilla/5.0 (Windows NT 10.0; Win64; x64) …
```

Valgono **solo per la copertina** (`tvg-logo`) della voce che segue e non hanno
niente a che vedere con `http-referrer` / `http-user-agent` del video, che
restano invariati.

## 1. Aggiungerle a un file esistente

```bash
python3 add-cover-headers.py porndish.m3u8
```

- inserisce le due righe sotto **ogni** `#EXTINF` (13 voci = 13 coppie);
- non tocca nient'altro: video, titoli, attributi e ordine restano identici;
- crea una copia di sicurezza `porndish.m3u8.bak` accanto al file;
- se lo riesegui non duplica niente (le voci già a posto vengono saltate).

Valori diversi (per un altro sito):

```bash
python3 add-cover-headers.py lista.m3u8 \
  --referer https://www.altro-sito.it/ \
  --user-agent "Mozilla/5.0 (Macintosh; Intel Mac OS X 10_15_7) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/17.0 Safari/605.1.15"
```

Anteprima senza scrivere: `--dry-run`.

## 2. Controllare prima di pubblicare

```bash
node check-cover-headers.mjs porndish.m3u8 --expect-logo-referrer https://www.porndish.com/
```

Segnala come **errori** i casi che rovinano la richiesta: direttiva messa dopo
l'indirizzo del video (finirebbe sulla voce successiva), valore fra virgolette,
valore vuoto. Stampa il conteggio di voci, voci con `tvg-logo`, con Referer e con
User-Agent: per Porndish devono coincidere (13 / 13 / 13 / 13).

## Dopo la pubblicazione

Sulla TV: **Impostazioni › Catalogo › Aggiorna catalogo**, poi **Film › Liste
M3U**. La playlist va pubblicata **allo stesso indirizzo** di prima: se cambia,
la TV la tratta come una lista nuova e preferiti/avanzamento restano sulla
vecchia.
