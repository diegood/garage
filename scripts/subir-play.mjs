// Sube un app bundle (.aab) a una pista de Google Play con la API de
// Google Play Developer, usando una cuenta de servicio. Sin dependencias:
// solo Node 18 o superior (el mismo que usa la CLI de Firebase).
//
// Uso:
//   node subir-play.mjs --cuenta <json> --paquete com.github.diegood.mygaragedoor \
//        --aab <ruta.aab> --codigo 5 --pista internal [--notas <archivo>] [--nombre 1.3]
//   node subir-play.mjs --cuenta <json> --paquete com.github.diegood.mygaragedoor --comprobar [--pista alpha]
//
// --comprobar no cambia nada: abre una edición, enseña lo que hay en la
// pista y la descarta.

import { createSign } from 'node:crypto';
import { readFileSync, statSync } from 'node:fs';

const API = 'https://androidpublisher.googleapis.com/androidpublisher/v3/applications';
const API_SUBIDA = 'https://androidpublisher.googleapis.com/upload/androidpublisher/v3/applications';
const PISTAS = ['internal', 'alpha', 'beta'];

function argumentos() {
  const a = {};
  const v = process.argv.slice(2);
  for (let i = 0; i < v.length; i++) {
    if (!v[i].startsWith('--')) throw new Error(`Argumento raro: ${v[i]}`);
    const clave = v[i].slice(2);
    if (clave === 'comprobar') { a.comprobar = true; continue; }
    a[clave] = v[++i];
  }
  return a;
}

async function token(cuenta) {
  const b64 = (o) => Buffer.from(JSON.stringify(o)).toString('base64url');
  const ahora = Math.floor(Date.now() / 1000);
  const cuerpo = `${b64({ alg: 'RS256', typ: 'JWT' })}.${b64({
    iss: cuenta.client_email,
    scope: 'https://www.googleapis.com/auth/androidpublisher',
    aud: cuenta.token_uri || 'https://oauth2.googleapis.com/token',
    iat: ahora,
    exp: ahora + 3600,
  })}`;
  const firma = createSign('RSA-SHA256').update(cuerpo).sign(cuenta.private_key).toString('base64url');
  const r = await fetch(cuenta.token_uri || 'https://oauth2.googleapis.com/token', {
    method: 'POST',
    headers: { 'Content-Type': 'application/x-www-form-urlencoded' },
    body: new URLSearchParams({
      grant_type: 'urn:ietf:params:oauth:grant-type:jwt-bearer',
      assertion: `${cuerpo}.${firma}`,
    }),
  });
  const j = await r.json();
  if (!r.ok) throw new Error(`No se pudo entrar con la cuenta de servicio: ${JSON.stringify(j)}`);
  return j.access_token;
}

function cliente(acceso) {
  return async (metodo, url, cuerpo, tipo = 'application/json') => {
    const r = await fetch(url, {
      method: metodo,
      headers: { Authorization: `Bearer ${acceso}`, ...(cuerpo !== undefined ? { 'Content-Type': tipo } : {}) },
      body: cuerpo === undefined ? undefined : tipo === 'application/json' ? JSON.stringify(cuerpo) : cuerpo,
    });
    const texto = await r.text();
    const datos = texto ? JSON.parse(texto) : {};
    if (!r.ok) {
      const e = new Error(`${metodo} ${url.replace(/\?.*/, '')} → ${r.status}: ${datos.error?.message || texto}`);
      e.mensaje = datos.error?.message || texto;
      throw e;
    }
    return datos;
  };
}

async function main() {
  const a = argumentos();
  if (!a.cuenta || !a.paquete) throw new Error('Faltan --cuenta y --paquete');
  const pista = a.pista || 'alpha';
  if (!PISTAS.includes(pista)) {
    throw new Error(`Pista "${pista}" no permitida. Usa ${PISTAS.join(', ')}. Producción se publica a mano en Play Console.`);
  }
  const cuenta = JSON.parse(readFileSync(a.cuenta, 'utf8'));
  const api = cliente(await token(cuenta));
  const base = `${API}/${a.paquete}/edits`;

  const edicion = await api('POST', base, {});
  const id = edicion.id;
  let confirmada = false;
  try {
    const { bundles = [] } = await api('GET', `${base}/${id}/bundles`);
    const codigos = bundles.map((b) => b.versionCode);
    const actual = await api('GET', `${base}/${id}/tracks/${pista}`).catch(() => ({ releases: [] }));

    if (a.comprobar) {
      console.log(`Acceso a Google Play correcto (${cuenta.client_email}).`);
      console.log(`Código de versión más alto subido: ${codigos.length ? Math.max(...codigos) : 'ninguno'}`);
      for (const rel of actual.releases || []) {
        console.log(`Pista ${pista}: ${rel.name || '(sin nombre)'} · códigos ${(rel.versionCodes || []).join(', ')} · ${rel.status}`);
      }
      return;
    }

    const codigo = Number(a.codigo);
    if (!a.aab || !codigo) throw new Error('Faltan --aab y --codigo');
    if (codigos.includes(codigo)) {
      console.log(`El código de versión ${codigo} ya está en Google Play: no hay nada nuevo que subir.`);
      process.exitCode = 3;
      return;
    }
    const maximo = codigos.length ? Math.max(...codigos) : 0;
    if (codigo < maximo) {
      throw new Error(`El código ${codigo} es menor que el más alto ya subido (${maximo}). Google Play lo rechazaría.`);
    }

    const mb = (statSync(a.aab).size / 1048576).toFixed(1);
    console.log(`Subiendo ${a.aab} (${mb} MB)...`);
    const subido = await api('POST', `${API_SUBIDA}/${a.paquete}/edits/${id}/bundles?uploadType=media`,
      readFileSync(a.aab), 'application/octet-stream');
    if (subido.versionCode !== codigo) {
      throw new Error(`Play leyó el código ${subido.versionCode} en el bundle, se esperaba ${codigo}`);
    }

    const version = { versionCodes: [String(codigo)], status: 'completed' };
    if (a.nombre) version.name = `${codigo} (${a.nombre})`;
    if (a.notas) {
      const texto = readFileSync(a.notas, 'utf8').trim();
      if (texto) version.releaseNotes = [{ language: 'es-ES', text: texto.slice(0, 500) }];
    }
    await api('PUT', `${base}/${id}/tracks/${pista}`, { track: pista, releases: [version] });

    try {
      await api('POST', `${base}/${id}:commit`);
    } catch (e) {
      if (!/changesNotSentForReview/i.test(e.mensaje || '')) throw e;
      await api('POST', `${base}/${id}:commit?changesNotSentForReview=true`);
      console.log('AVISO: Play pide enviar los cambios a revisión a mano: entra en Play Console › Resumen de la publicación y pulsa «Enviar a revisión».');
    }
    confirmada = true;
    console.log(`Hecho: versión ${codigo}${a.nombre ? ` (${a.nombre})` : ''} publicada en la pista ${pista}.`);
  } finally {
    if (!confirmada) await api('DELETE', `${base}/${id}`).catch(() => {});
  }
}

main().catch((e) => {
  console.error(`ERROR: ${e.message}`);
  process.exit(1);
});
