'use strict';

// Todo manifiesto de dependencias versionado tiene quien lo vigile.

const test = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');
const { RAIZ, git } = require('./pruebas-shell.js');

const leer = (f) => fs.readFileSync(path.join(RAIZ, f), 'utf8').replace(/\r\n/g, '\n');

const MANIFIESTOS = {
  npm: /(^|\/)package\.json$/,
  gradle: /(^|\/)build\.gradle$/,
  pip: /(^|\/)requirements\.txt$/,
  docker: /(^|\/)Dockerfile$/,
  'docker-compose': /(^|\/)docker-compose\.ya?ml$/,
  terraform: /(^|\/)versions\.tf$/,
};
// El Compose del release solo usa las imágenes que publica este repositorio.
const EXENTOS = ['dev/pjl-credito/deployments/release'];

function vigilados() {
  const porEcosistema = {};
  for (const bloque of leer('.github/dependabot.yml').split('- package-ecosystem: ').slice(1)) {
    const ecosistema = bloque.split('\n')[0].trim();
    const dirs = [...bloque.matchAll(/^\s+(?:directory:|-) \/(dev\/\S+)$/gm)].map((m) => m[1]);
    (porEcosistema[ecosistema] ||= []).push(...dirs);
    assert.match(bloque, /target-branch: staging/, ecosistema);
  }
  return porEcosistema;
}

test('dependabot cubre cada manifiesto de dev/', () => {
  const cubiertos = vigilados();
  const faltan = [];
  for (const archivo of git(RAIZ, 'ls-files', 'dev').split('\n')) {
    const dir = path.posix.dirname(archivo);
    if (EXENTOS.includes(dir)) continue;
    // Un package.json sin dependencias (los tipos compartidos) no tiene nada que vigilar.
    if (MANIFIESTOS.npm.test(archivo) && !/"(dev|peer|optional)?[dD]ependencies"/.test(leer(archivo))) continue;
    for (const [ecosistema, patron] of Object.entries(MANIFIESTOS)) {
      if (patron.test(archivo) && !(cubiertos[ecosistema] || []).includes(dir)) faltan.push(`${ecosistema}: ${dir}`);
    }
  }
  assert.deepEqual(faltan, []);
});

test('Trivy bloquea en el PR y revisa main y staging cada semana', () => {
  const trivy = leer('.github/workflows/dependencias.yml');
  assert.match(trivy, /scan-ref: dev\/pjl-credito\n/);
  assert.match(trivy, /severity: CRITICAL,HIGH\n/);
  assert.match(trivy, /ignore-unfixed: true\n/);
  assert.match(trivy, /exit-code: "1"\n/);
  assert.match(trivy, /schedule:\n(\s+#.*\n)*\s+- cron:/);
  assert.match(trivy, /\["main","staging"\]/);
  // Trivy no reconoce por nombre los locks de Python.
  const patron = new RegExp(trivy.match(/TRIVY_FILE_PATTERNS: 'pip:(.*)'/)[1]);
  for (const lock of git(RAIZ, 'ls-files', '*.lock').split('\n').filter((f) => f && !f.endsWith('gradle.lockfile'))) {
    assert.match(lock, patron);
  }
  const cicd = leer('.github/workflows/ci-cd.yml');
  assert.match(cicd, /uses: \.\/\.github\/workflows\/dependencias\.yml/);
  assert.match(cicd, /needs: \[[^\]]*\bdependencias\b[^\]]*\]/);
});
