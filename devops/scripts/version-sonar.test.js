'use strict';

const test = require('node:test');
const assert = require('node:assert/strict');
const { versionSonar } = require('./version-sonar.js');
const { crearGithub, crearCore } = require('./fakes.js');

const contexto = { repo: { owner: 'org', repo: 'repo' }, sha: 's1', ref: 'refs/heads/staging' };

async function correr(tags) {
  const { core, estado } = crearCore();
  await versionSonar({ github: crearGithub({ tags }), context: contexto, core });
  return estado;
}

test('staging tras v2.0.1: envía la próxima minor, 2.1.0', async () => {
  const salida = await correr([
    { name: 'v1.0.0', sha: 'a' },
    { name: 'v2.0.1', sha: 'b' },
  ]);
  assert.deepEqual(salida.outputs, { version: '2.1.0', desde: 'v2.0.1' });
});

test('un hotfix no mueve la próxima minor', async () => {
  const salida = await correr([
    { name: 'v2.1.0', sha: 'a' },
    { name: 'v2.1.1', sha: 'b' },
  ]);
  assert.equal(salida.outputs.version, '2.2.0');
});

test('sin tag base: análisis sin versión y con aviso', async () => {
  const salida = await correr([]);
  assert.deepEqual(salida.outputs, { version: '', desde: '' });
  assert.match(salida.avisos[0], /setup-repo\.sh/);
});
