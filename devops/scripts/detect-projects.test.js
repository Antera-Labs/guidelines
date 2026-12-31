'use strict';

const test = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');
const { RAIZ, repo, confirmar, bash } = require('./pruebas-shell.js');

const SCRIPT = path.join(RAIZ, 'devops/scripts/detect-projects.sh').replaceAll('\\', '/');

const producto = () => ({
  'dev/p/docker-compose.yml': 'services: {}\n',
  'dev/p/web/package.json': '{"scripts":{"build":"x","test":"x"}}\n',
  'dev/p/nativa/package.json': '{"scripts":{"test":"x"}}\n',
  'dev/p/core-api/gradlew': '',
});

test('cada app declara si tiene build', () => {
  const dir = repo(producto());
  const { codigo, texto, salidas } = bash([SCRIPT], { cwd: dir, env: { TODOS: 'true' } });
  assert.equal(codigo, 0, texto);
  const build = Object.fromEntries(JSON.parse(salidas.ui).map((a) => [a.dir, a.build]));
  assert.deepEqual(build, { 'dev/p/nativa': false, 'dev/p/web': true });
});

test('un cambio con tilde o ñ en el nombre verifica su proyecto', () => {
  const dir = repo(producto());
  const base = confirmar(dir);
  confirmar(dir, { 'dev/p/core-api/año.groovy': '// x\n' });
  const { codigo, texto, salidas } = bash([SCRIPT], { cwd: dir, env: { BASE_SHA: base, TODOS: 'false' } });
  assert.equal(codigo, 0, texto);
  assert.deepEqual(
    JSON.parse(salidas.servicios).map((s) => s.dir),
    ['dev/p/core-api']
  );
  assert.equal(salidas.ui, '[]');
});

test('mover un archivo fuera de un proyecto también lo verifica', () => {
  const dir = repo({ ...producto(), 'dev/p/core-api/A.groovy': 'class A {}\n' });
  const base = confirmar(dir);
  fs.renameSync(path.join(dir, 'dev/p/core-api/A.groovy'), path.join(dir, 'A.groovy'));
  confirmar(dir);
  const { salidas } = bash([SCRIPT], { cwd: dir, env: { BASE_SHA: base, TODOS: 'false' } });
  assert.equal(JSON.parse(salidas.servicios).length, 1);
});
