'use strict';

const test = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');
const { RAIZ, carpeta, git, repo, confirmar, bash } = require('./pruebas-shell.js');

const MIGRACIONES = 'dev/p/database/migraciones';

test('revertir restaura el contrato y los diagramas, y conserva las migraciones', () => {
  const fuente = (f) => fs.readFileSync(path.join(RAIZ, f), 'utf8');
  const dir = repo({
    'devops/scripts/rollback-codigo.sh': fuente('devops/scripts/rollback-codigo.sh'),
    'devops/scripts/rollback.js': fuente('devops/scripts/rollback.js'),
    'devops/scripts/version.js': fuente('devops/scripts/version.js'),
    'devops/scripts/release-notes.js': fuente('devops/scripts/release-notes.js'),
    'devops/scripts/rules.js': fuente('devops/scripts/rules.js'),
    'dev/p/core/A.groovy': 'v1\n',
    'dev/p/docs/openapi-v1.yaml': 'v1\n',
    'dev/p/docs/notas.txt': 'v1\n',
    'docs/V9/diagramas/dc-01.puml': 'v1\n',
  });
  git(dir, 'tag', 'v1.0.0');
  confirmar(dir, {
    'dev/p/core/A.groovy': 'v2\n',
    'dev/p/docs/openapi-v1.yaml': 'v2\n',
    'dev/p/docs/notas.txt': 'v2\n',
    'docs/V9/diagramas/dc-01.puml': 'v2\n',
    'dev/p/database/07_permisos.sql': 'grant\n',
    [`${MIGRACIONES}/2027-01-01_x.sql`]: 'alter\n',
    [`${MIGRACIONES}/2027-01-01_x_rollback.sql`]: 'revert\n',
  });
  const origen = carpeta();
  git(origen, 'init', '--quiet', '--bare');
  git(dir, 'remote', 'add', 'origin', origen);
  git(dir, 'push', '--quiet', 'origin', 'main');
  git(dir, 'fetch', '--quiet', 'origin');

  const { codigo, texto, salidas } = bash(['devops/scripts/rollback-codigo.sh'], { cwd: dir, env: { TAG: 'v1.0.0', MOTIVO: 'prueba' } });
  assert.equal(codigo, 0, texto);
  assert.equal(salidas.hay_cambios, 'true');
  const leer = (f) => git(dir, 'show', `HEAD:${f}`);
  assert.equal(leer('dev/p/core/A.groovy'), 'v1\n');
  assert.equal(leer('dev/p/docs/openapi-v1.yaml'), 'v1\n');
  assert.equal(leer('docs/V9/diagramas/dc-01.puml'), 'v1\n');
  assert.equal(leer('dev/p/docs/notas.txt'), 'v2\n');
  assert.equal(leer('dev/p/database/07_permisos.sql'), 'grant\n');
  assert.equal(leer(`${MIGRACIONES}/2027-01-01_x.sql`), 'alter\n');
  assert.equal(leer(`${MIGRACIONES}/2027-01-01_x_rollback.sql`), 'revert\n');
});
