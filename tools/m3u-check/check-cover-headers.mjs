#!/usr/bin/env node
/**
 * Controlla una playlist M3U generata prima di pubblicarla.
 *
 * Verifica quello che serve alle copertine protette (vedi
 * `apps/android-tv/README.md`, sezione "Header delle copertine"):
 *
 * - ogni `#EXTVLCOPT:http-logo-*` sta **dentro** una voce, fra il suo `#EXTINF`
 *   e il suo indirizzo: se finisce dopo l'indirizzo, l'app la attacca alla voce
 *   successiva e la copertina sbagliata riceve gli header (o nessuna);
 * - il valore non è vuoto e non è fra virgolette (le virgolette finirebbero
 *   dentro il Referer);
 * - non ci sono due direttive dello stesso tipo nella stessa voce;
 * - quante voci hanno `tvg-logo`, quante dichiarano il Referer, quante lo
 *   User-Agent della copertina (per Porndish devono essere uguali al numero di
 *   voci con `tvg-logo`).
 *
 * Uso:
 *   node tools/m3u-check/check-cover-headers.mjs <playlist.m3u>
 *   node tools/m3u-check/check-cover-headers.mjs <playlist.m3u> --expect-logo-referrer https://www.esempio.com/
 *
 * Codice di uscita: 0 se non ci sono errori (gli avvisi non bloccano), 1 se ci
 * sono errori o se un valore atteso non torna.
 */
import fs from 'node:fs';
import process from 'node:process';

const LOGO_REFERRER = ['http-logo-referrer', 'http-logo-referer'];
const LOGO_USER_AGENT = ['http-logo-user-agent'];

const file = process.argv[2];
if (!file) {
  console.error('Uso: node tools/m3u-check/check-cover-headers.mjs <playlist.m3u> [--expect-logo-referrer <valore>] [--expect-logo-user-agent <valore>]');
  process.exit(2);
}

const expectIndex = (name) => {
  const index = process.argv.indexOf(name);
  return index > 0 ? process.argv[index + 1] : null;
};
const expectReferrer = expectIndex('--expect-logo-referrer');
const expectUserAgent = expectIndex('--expect-logo-user-agent');

const errors = [];
const warnings = [];
const notes = [];

const text = fs.readFileSync(file, 'utf8').replace(/^\uFEFF/, '').replace(/\r\n?/g, '\n');
const lines = text.split('\n');

/** Una voce: il suo `#EXTINF` e le direttive prima dell'indirizzo. */
const entries = [];
const orphans = [];
let current = null;
let sawExtInf = false;

for (let index = 0; index < lines.length; index += 1) {
  const line = lines[index].trim();
  if (!line) continue;
  const position = index + 1;
  const upper = line.toUpperCase();

  if (upper.startsWith('#EXTINF:')) {
    sawExtInf = true;
    current = { position, title: line.slice(line.lastIndexOf(',') + 1).trim(), logo: null, directives: [], url: null };
    const attributes = line.slice(0, line.lastIndexOf(',') >= 0 ? line.lastIndexOf(',') : line.length);
    const tvgLogo = /tvg-logo\s*=\s*"([^"]*)"/i.exec(attributes);
    current.logo = tvgLogo ? tvgLogo[1].trim() : null;
    entries.push(current);
    continue;
  }

  if (upper.startsWith('#EXTVLCOPT:')) {
    const payload = line.slice('#EXTVLCOPT:'.length);
    const separator = payload.indexOf('=');
    const key = separator > 0 ? payload.slice(0, separator).trim().toLowerCase() : '';
    const value = separator > 0 ? payload.slice(separator + 1).trim() : '';
    if (!current || current.url !== null) {
      orphans.push({ position, key: key || payload.trim(), line });
      continue;
    }
    if (separator <= 0) {
      errors.push(`riga ${position}: direttiva senza "=" (${line})`);
      continue;
    }
    if (!value) {
      errors.push(`riga ${position}: ${key} senza valore`);
      continue;
    }
    if (/^["'].*["']$/.test(value)) {
      errors.push(`riga ${position}: ${key} ha il valore fra virgolette (${value})`);
    }
    current.directives.push({ key, value, position });
    continue;
  }

  if (line.startsWith('#')) continue;

  if (!current) {
    warnings.push(`riga ${position}: indirizzo fuori da una voce (${line.slice(0, 60)})`);
    continue;
  }
  current.url = line;
  current = null;
}

if (!sawExtInf) errors.push('nessuna voce #EXTINF: non è una playlist estesa');

const logoReferrers = new Set();
const logoUserAgents = new Set();
let withLogo = 0;
let withReferrer = 0;
let withUserAgent = 0;

for (const entry of entries) {
  const label = `"${entry.title}" (riga ${entry.position})`;
  const referrer = entry.directives.filter((d) => LOGO_REFERRER.includes(d.key));
  const userAgent = entry.directives.filter((d) => LOGO_USER_AGENT.includes(d.key));
  if (entry.directives.some((d) => LOGO_REFERRER.includes(d.key) && d.key === 'http-logo-referer')) {
    notes.push(`${label}: usa "http-logo-referer" (accettato, ma la grafia dello standard è "http-logo-referrer")`);
  }
  for (const [name, list] of [['Referer', referrer], ['User-Agent', userAgent]]) {
    if (list.length > 1) {
      warnings.push(`${label}: ${list.length} direttive ${name} della copertina (vale l'ultima)`);
    }
  }
  if (entry.logo) withLogo += 1;
  if (referrer.length) {
    withReferrer += 1;
    logoReferrers.add(referrer[referrer.length - 1].value);
  }
  if (userAgent.length) {
    withUserAgent += 1;
    logoUserAgents.add(userAgent[userAgent.length - 1].value);
  }
  if ((referrer.length || userAgent.length) && !entry.logo) {
    warnings.push(`${label}: header della copertina ma nessun tvg-logo`);
  }
  if (!entry.url) errors.push(`voce${label}: manca l'indirizzo del video`);
}

for (const orphan of orphans) {
  errors.push(`riga ${orphan.position}: direttiva fuori da una voce (${orphan.line.slice(0, 70)}) — finirebbe sulla voce sbagliata o su nessuna`);
}

if (expectReferrer && (logoReferrers.size !== 1 || !logoReferrers.has(expectReferrer))) {
  errors.push(`Referer delle copertine atteso ${expectReferrer}, trovato ${[...logoReferrers].map((v) => `"${v}"`).join(', ') || 'nessuno'}`);
}
if (expectUserAgent && (logoUserAgents.size !== 1 || !logoUserAgents.has(expectUserAgent))) {
  errors.push(`User-Agent delle copertine atteso ${expectUserAgent}, trovato ${[...logoUserAgents].map((v) => `"${v}"`).join(', ') || 'nessuno'}`);
}

console.log(`Playlist: ${file}`);
console.log(`  voci: ${entries.length}`);
console.log(`  voci con tvg-logo: ${withLogo}`);
console.log(`  voci con Referer della copertina: ${withReferrer}`);
console.log(`  voci con User-Agent della copertina: ${withUserAgent}`);
if (logoReferrers.size) console.log(`  Referer usati: ${[...logoReferrers].map((v) => `"${v}"`).join(', ')}`);
if (logoUserAgents.size) console.log(`  User-Agent usati: ${[...logoUserAgents].map((v) => `"${v}"`).join(', ')}`);
if (withLogo && withReferrer < withLogo) {
  console.log(`  avviso: ${withLogo - withReferrer} voci con tvg-logo non dichiarano il Referer della copertina`);
}
for (const note of notes) console.log(`  nota: ${note}`);
for (const warning of warnings) console.log(`  avviso: ${warning}`);
for (const error of errors) console.log(`  ERRORE: ${error}`);

if (errors.length) {
  console.log(`\n${errors.length} errori: non pubblicare.`);
  process.exit(1);
}
console.log('\nNessun errore.');
