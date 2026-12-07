#!/usr/bin/env python3
"""Aggiunge gli header delle copertine a una playlist M3U, in un colpo solo.

Per ogni voce (ogni riga `#EXTINF`) inserisce subito sotto le due direttive che
l'app TV usa per scaricare la copertina:

    #EXTVLCOPT:http-logo-referrer=<referer>
    #EXTVLCOPT:http-logo-user-agent=<user-agent>

Non tocca nient'altro: le direttive del video (`http-referrer`,
`http-user-agent`), i `tvg-logo`, gli indirizzi e l'ordine delle voci restano
identici. Se il file è già stato modificato, la voce viene saltata (nessun
doppione), quindi si può rieseguire senza danni.

Uso:
    python3 add-cover-headers.py porndish.m3u8
    python3 add-cover-headers.py porndish.m3u8 --dry-run
    python3 add-cover-headers.py lista.m3u8 --referer https://www.sito.it/ --user-agent "Mozilla/5.0 …"

Prima di scrivere crea una copia di sicurezza accanto al file: `porndish.m3u8.bak`
(se esiste già non la sovrascrive). Per ripristinare: copia il `.bak` sul file.
"""

import argparse
import os
import sys

DEFAULT_REFERER = "https://www.porndish.com/"
DEFAULT_USER_AGENT = (
    "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 "
    "(KHTML, like Gecko) Chrome/120.0.0.0 Safari/537.36"
)

REFERRER_KEY = "http-logo-referrer"
USER_AGENT_KEY = "http-logo-user-agent"


def main() -> int:
    parser = argparse.ArgumentParser(
        description="Aggiunge http-logo-referrer e http-logo-user-agent a ogni voce della playlist.",
    )
    parser.add_argument("playlist", help="file .m3u8/.m3u da modificare")
    parser.add_argument("--referer", default=DEFAULT_REFERER, help=f"Referer della copertina (default: {DEFAULT_REFERER})")
    parser.add_argument("--user-agent", default=DEFAULT_USER_AGENT, help="User-Agent della copertina")
    parser.add_argument("--dry-run", action="store_true", help="mostra cosa farebbe, senza scrivere")
    args = parser.parse_args()

    if not os.path.isfile(args.playlist):
        print(f"File non trovato: {args.playlist}")
        return 2

    with open(args.playlist, "r", encoding="utf-8", newline="") as handle:
        text = handle.read()

    # Rispetta lo stile del file: CRLF se il file usa CRLF.
    newline = "\r\n" if "\r\n" in text else "\n"
    lines = text.replace("\r\n", "\n").replace("\r", "\n").split("\n")

    out = []
    entries = 0
    added = 0
    already = 0

    for index, line in enumerate(lines):
        out.append(line)
        stripped = line.strip()
        if not stripped.upper().startswith("#EXTINF"):
            continue
        entries += 1

        # Guarda le righe della voce (fino al primo indirizzo) per non
        # aggiungere due volte le stesse direttive.
        look = index + 1
        has_referrer = False
        has_user_agent = False
        while look < len(lines):
            candidate = lines[look].strip()
            if not candidate:
                look += 1
                continue
            if candidate.startswith("#"):
                upper = candidate.upper()
                if upper.startswith("#EXTVLCOPT:"):
                    payload = candidate[len("#EXTVLCOPT:"):]
                    key = payload.split("=", 1)[0].strip().lower()
                    if key in (REFERRER_KEY, "http-logo-referer"):
                        has_referrer = True
                    if key == USER_AGENT_KEY:
                        has_user_agent = True
                look += 1
                continue
            break

        if has_referrer and has_user_agent:
            already += 1
            continue

        if not has_referrer:
            out.append(f"#EXTVLCOPT:{REFERRER_KEY}={args.referer}")
        if not has_user_agent:
            out.append(f"#EXTVLCOPT:{USER_AGENT_KEY}={args.user_agent}")
        added += 1

    if entries == 0:
        print("Nessuna voce #EXTINF: non sembra una playlist estesa. File non modificato.")
        return 2

    print(f"Voci trovate: {entries}")
    print(f"Voci modificate: {added}")
    print(f"Voci già a posto (saltate): {already}")

    if added == 0:
        print("Niente da fare: il file contiene già le direttive per tutte le voci.")
        return 0

    if args.dry_run:
        print("--dry-run: nessuna scrittura.")
        return 0

    backup = args.playlist + ".bak"
    if not os.path.exists(backup):
        with open(backup, "w", encoding="utf-8", newline="") as handle:
            handle.write(text)
        print(f"Copia di sicurezza: {backup}")
    else:
        print(f"Copia di sicurezza già presente (non toccata): {backup}")

    with open(args.playlist, "w", encoding="utf-8", newline="") as handle:
        handle.write(newline.join(out))

    print(f"Fatto: {args.playlist} aggiornato con Referer e User-Agent delle copertine.")
    return 0


if __name__ == "__main__":
    sys.exit(main())
