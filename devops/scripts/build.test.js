'use strict';

// Bloques run: de build.yml que deciden qué se compila y qué imagen se publica.

const test = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');
const { RAIZ, carpeta, repo, bash, pasoRun, correrPaso } = require('./pruebas-shell.js');

const APPS = JSON.stringify([
  { dir: 'dev/p/web', nombre: 'p-web', imagen: true, build: true },
  { dir: 'dev/p/nativa', nombre: 'p-nativa', imagen: false, build: false },
  { dir: 'dev/p/vieja', nombre: 'p-vieja', imagen: false },
]);

test('una app sin script build no entra en la matriz', () => {
  const { codigo, texto, salidas } = correrPaso('build.yml', 'Apps con build', { cwd: RAIZ, env: { UI: APPS } });
  assert.equal(codigo, 0, texto);
  // Los tags anteriores no declaran build: sus apps se siguen compilando.
  assert.deepEqual(
    JSON.parse(salidas.ui).map((a) => a.nombre),
    ['p-web', 'p-vieja']
  );
  const yml = fs.readFileSync(path.join(RAIZ, '.github/workflows/build.yml'), 'utf8');
  assert.match(yml, /ui: \$\{\{ steps\.apps\.outputs\.ui \}\}/);
});

test('un fallo de jq al listar las imágenes detiene el paso', () => {
  const env = { UI: APPS, SERVICIOS: '[]', PYTHON: '' };
  const { codigo, salidas } = correrPaso('build.yml', 'Imágenes', { cwd: repo(), env });
  assert.notEqual(codigo, 0);
  assert.equal(salidas.lista, undefined);
});

test('una lista vacía del detector no rompe el paso de imágenes', () => {
  const yml = fs.readFileSync(path.join(RAIZ, '.github/workflows/build.yml'), 'utf8');
  for (const lista of ['ui', 'servicios', 'python']) {
    assert.ok(yml.includes(`steps.detect.outputs.${lista} || '[]'`), lista);
  }
});

// Registro e identidad simulados: docker y gh responden según las variables.
const DOBLES = `
docker() {
  case "$*" in
    "login "*) cat >/dev/null ;;
    "buildx imagetools inspect "*)
      if [ -n "$REGISTRO_ERROR" ]; then echo "$REGISTRO_ERROR" >&2; return 1; fi
      echo sha256:abc ;;
    "pull "*) ;;
    "image inspect "*) echo "$REVISION" ;;
    *) echo "docker inesperado: $*" >&2; return 99 ;;
  esac
}
gh() { echo "gh $*"; return "$FIRMA"; }
`;

function consultar(env) {
  const cwd = carpeta();
  const base = { IMAGEN: 'ghcr.io/org/p-api', TAG: 'v1.2.0', SHA: 'c0ffee', GH_TOKEN: 't', GITHUB_ACTOR: 'a', GITHUB_REPOSITORY: 'org/repo' };
  const script = `${DOBLES}\n${pasoRun('build.yml', '¿Ya está publicada?')}`;
  return bash(['-e', '-o', 'pipefail', '-c', script], { cwd, env: { ...base, REGISTRO_ERROR: '', REVISION: 'c0ffee', FIRMA: '0', ...env } });
}

test('imagen existente, firmada y del mismo commit: se reutiliza', () => {
  const { codigo, texto, salidas } = consultar({});
  assert.equal(codigo, 0, texto);
  assert.deepEqual(salidas, { existe: 'true', digest: 'sha256:abc' });
  assert.match(texto, /gh attestation verify oci:\/\/ghcr\.io\/org\/p-api@sha256:abc/);
  assert.match(texto, /--signer-workflow org\/repo\/\.github\/workflows\/build\.yml/);
  assert.match(texto, /--source-ref refs\/heads\/main/);
});

test('imagen existente sin firma válida o de otro commit: falla', () => {
  for (const env of [{ FIRMA: '1' }, { REVISION: 'otro' }]) {
    const { codigo, salidas } = consultar(env);
    assert.notEqual(codigo, 0, JSON.stringify(env));
    assert.equal(salidas.existe, undefined);
  }
});

test('solo «not found» cuenta como imagen ausente', () => {
  const ausente = consultar({ REGISTRO_ERROR: 'ERROR: ghcr.io/org/p-api:v1.2.0: not found' });
  assert.equal(ausente.codigo, 0, ausente.texto);
  assert.deepEqual(ausente.salidas, { existe: 'false' });
  for (const error of ['ERROR: unexpected status: 500 Internal Server Error', 'ERROR: denied: denied', 'docker: command not found']) {
    const { codigo, salidas } = consultar({ REGISTRO_ERROR: error });
    assert.notEqual(codigo, 0, error);
    assert.equal(salidas.existe, undefined);
  }
});

test('la etiqueta de versión se publica después de firmar', () => {
  const yml = fs.readFileSync(path.join(RAIZ, '.github/workflows/build.yml'), 'utf8');
  const firma = yml.indexOf('subject-digest:');
  assert.ok(firma > 0);
  assert.ok(yml.indexOf('docker push "$IMAGEN:$TAG"') > firma, 'si la firma falla, el reintento vuelve a construir y firmar');
});
