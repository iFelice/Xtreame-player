# Third Party Notices

Questo file elenca le licenze di componenti di terze parti utilizzati in FelixVision TV.

## Lucide Icons

- **Origine:** https://lucide.dev / https://github.com/lucide-icons/lucide
- **Licenza:** ISC License
- **Copyright:** Lucide Contributors
- **Utilizzo:** Icone del drawer convertite in VectorDrawable Android senza dipendenze runtime:
  - `ic_nav_sparkles.xml` ← `sparkles.svg` (Novità)
  - `ic_nav_tv.xml` ← `tv.svg` (Live)
  - `ic_nav_film.xml` ← `film.svg` (Film)
  - `ic_nav_library.xml` ← `library.svg` (Serie)
  - `ic_nav_star.xml` ← `star.svg` (Preferiti)
  - `ic_nav_settings.xml` ← `settings.svg` (Impostazioni)
  - `ic_eye.xml` ← `eye.svg` (contenuto già visto nel player, PR3)
- **Modifiche:** Conversione da SVG a `VectorDrawable` Android (`viewport 24×24`, `strokeWidth 2`, `strokeLineCap round`, `strokeLineJoin round`, `fillColor transparent`), nessun cambio di design.
- **Testo licenza ISC:**

```
ISC License

Copyright (c) Lucide Contributors

Permission to use, copy, modify, and/or distribute this software for any
purpose with or without fee is hereby granted, provided that the above
copyright notice and this permission notice appear in all copies.

THE SOFTWARE IS PROVIDED "AS IS" AND THE AUTHOR DISCLAIMS ALL WARRANTIES WITH
REGARD TO THIS SOFTWARE INCLUDING ALL IMPLIED WARRANTIES OF MERCHANTABILITY
AND FITNESS. IN NO EVENT SHALL THE AUTHOR BE LIABLE FOR ANY SPECIAL, DIRECT,
INDIRECT, OR CONSEQUENTIAL DAMAGES OR ANY DAMAGES WHATSOEVER RESULTING FROM
LOSS OF USE, DATA OR PROFITS, WHETHER IN AN ACTION OF CONTRACT, NEGLIGENCE OR
OTHER TORTIOUS ACTION, ARISING OUT OF OR IN CONNECTION WITH THE USE OR
PERFORMANCE OF THIS SOFTWARE.
```

Le icone sono rese a runtime tramite `Icon(painter = painterResource(R.drawable.ic_nav_*), tint = ...)` mantenendo i colori attivi/disattivi già presenti nel tema.

## AndroidX Media3

- **Origine:** https://developer.android.com/media/media3
- **Componenti:** `androidx.media3:media3-exoplayer`, `androidx.media3:media3-exoplayer-hls`, `androidx.media3:media3-ui`
- **Versione:** 1.9.0
- **Licenza:** Apache License 2.0
- **Utilizzo:** Live, Replay, Film, Serie, liste M3U e mini-player della Guida TV.

## LibVLC per Android

- **Origine:** VideoLAN, https://code.videolan.org/videolan/libvlcjni e https://code.videolan.org/videolan/vlc
- **Artefatto:** `org.videolan.android:libvlc-all:3.7.8` (Maven Central), senza modifiche.
- **Licenza di libvlcjni:** GNU Lesser General Public License 2.1, testo in `app/src/main/assets/licenses/LibVLC-LGPL-2.1.txt`.
- **Utilizzo:** motore di riproduzione integrato per i soli video dell'Archivio WebDAV su Android TV.
- **Distribuzione:** per il codice nativo e i moduli inclusi nell'AAR valgono anche le rispettive licenze. Conservare gli avvisi e rendere disponibili i sorgenti corrispondenti secondo i termini applicabili.

## Jellyfin Media3 FFmpeg decoder

- **Origine:** https://github.com/jellyfin/jellyfin-androidx-media
- **Artefatto:** `org.jellyfin.media3:media3-ffmpeg-decoder:1.9.0+1` (Maven Central)
- **Licenza:** GNU General Public License v3.0 (GPL-3.0)
- **Utilizzo:** ripiego software per l'audio che il dispositivo non decodifica (AC3/EAC3/DTS), caricato per riflessione da `DefaultRenderersFactory` con `EXTENSION_RENDERER_MODE_ON`; non contiene decodificatori video.
- **Nota:** l'inclusione di un componente GPL-3.0 nell'APK comporta gli obblighi della licenza per la distribuzione dell'app.

## WireGuard tunnel (wireguard-android)

- **Origine:** https://git.zx2c4.com/wireguard-android (mirror https://github.com/WireGuard/wireguard-android)
- **Artefatto:** `com.wireguard.android:tunnel:1.0.20260102` (Maven Central)
- **Licenza:** Apache License 2.0
- **Include:** wireguard-go (licenza MIT), compilato nella libreria nativa `libwg-go.so`
- **Utilizzo:** tunnel VPN di FelixVP (`vpn/VpnController.kt` con `GoBackend`): nel tunnel passa solo il traffico dell'app.
- **Modifiche:** nessuna, la libreria è usata così com'è.

## Sora (font)

- **Origine:** google/fonts (`ofl/sora`, https://github.com/google/fonts/tree/main/ofl/sora), progetto https://github.com/sora-xor/sora-font
- **File:** `app/src/main/res/font/sora_medium.ttf` (Sora peso 500, istanza statica)
- **Licenza:** SIL Open Font License 1.1, testo completo in `app/src/main/assets/licenses/Sora-OFL.txt`
- **Utilizzo:** solo ora e data del menu laterale (`ui/navigation/DrawerClock.kt`); il resto dell'app resta con il font di sistema.
- **Modifiche:** istanza statica peso 500 ricavata dal font variabile con fontTools, nomi interni aggiornati in Sora Medium; Sora non ha Reserved Font Name.
