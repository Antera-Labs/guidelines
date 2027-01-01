'use strict';

const test = require('node:test');
const assert = require('node:assert/strict');
const { publicar, resumenStaging } = require('./release.js');
const { crearGithub, crearCore, pr, commit } = require('./fakes.js');

const AHORA = new Date('2026-10-16T18:00:00-05:00');

function contexto(sha, ref = 'refs/heads/main') {
  return { repo: { owner: 'org', repo: 'repo' }, sha, ref, serverUrl: 'https://github.com' };
}

async function correr(fn, estado, ctx, env = {}) {
  const github = crearGithub(estado);
  const { core, estado: salida } = crearCore();
  await fn({ github, context: ctx, core, ahora: AHORA, env });
  return { github, salida };
}

function promocion() {
  return {
    tags: [{ name: 'v1.0.0', sha: 'base' }],
    compare: { 'v1.0.0...m1': [commit('c1'), commit('c2'), commit('m1', { padres: 2 })] },
    archivos: { 'v1.0.0...m1': [{ filename: 'docs/DAS.md', status: 'modified' }, { filename: 'dev/p/web-trx/a.ts', status: 'modified' }] },
    prs: [
      pr({ numero: 3, titulo: 'feat(web): login', autor: 'alopez', head: 'feat/42-login', sha: 'c1', labels: ['area:web'] }),
      pr({ numero: 4, titulo: 'fix(api): timeout', autor: 'lgarcia', head: 'fix/50-timeout', sha: 'c2' }),
      pr({ numero: 7, titulo: 'chore(release): v1.1.0', autor: 'mperez', head: 'staging', base: 'main', sha: 'm1' }),
    ],
  };
}

test('promoción fusionada: publica v1.1.0 con las notas', async () => {
  const { github, salida } = await correr(publicar, promocion(), contexto('m1'));
  const [release] = github.escrituras('createRelease');
  assert.equal(release.tag_name, 'v1.1.0');
  assert.equal(release.name, 'v1.1.0');
  assert.equal(release.target_commitish, 'm1');
  assert.equal(release.make_latest, 'true');
  assert.match(release.body, /Promoción \[#7\]\(.*\) · 16\/10\/2026/);
  assert.match(release.body, /### Agregado o cambiado\n- Login \(\[#3\]/);
  assert.match(release.body, /### Corregido\n- Timeout \(\[#4\]/);
  assert.doesNotMatch(release.body, /^- .*\[#7\]/m); // la promoción no es un aporte
  assert.match(release.body, /### Documentación\n- Modificado: \[docs\/DAS\.md\]\(https:\/\/github\.com\/org\/repo\/blob\/v1\.1\.0\/docs\/DAS\.md\)/);
  assert.deepEqual(salida.outputs, { publicado: 'true', version: '1.1.0', tag: 'v1.1.0' });
  assert.doesNotMatch(salida.summary, /Falta sincronizar/);
});

test('con SONAR_PROJECT_KEY: las notas enlazan a las versiones en SonarQube Cloud', async () => {
  const { github } = await correr(publicar, promocion(), contexto('m1'), { SONAR_PROJECT_KEY: 'Org_repo' });
  const [release] = github.escrituras('createRelease');
  assert.match(release.body, /\[Calidad en SonarQube Cloud\]\(https:\/\/sonarcloud\.io\/project\/activity\?id=Org_repo&category=VERSION\)/);
});

test('sin SONAR_PROJECT_KEY: las notas no enlazan a Sonar', async () => {
  const { github } = await correr(publicar, promocion(), contexto('m1'));
  assert.doesNotMatch(github.escrituras('createRelease')[0].body, /SonarQube/);
});

test('etiqueta version:mayor en la promoción: publica major', async () => {
  const estado = promocion();
  estado.prs[2].labels = [{ name: 'version:mayor' }];
  const { github } = await correr(publicar, estado, contexto('m1'));
  assert.equal(github.escrituras('createRelease')[0].tag_name, 'v2.0.0');
});

test('hotfix fusionado: publica patch y pide sincronizar staging', async () => {
  const estado = {
    tags: [
      { name: 'v1.0.0', sha: 'base' },
      { name: 'v1.1.0', sha: 'm1' },
    ],
    compare: { 'v1.1.0...h1': [commit('f1'), commit('h1', { padres: 2 })] },
    prs: [pr({ numero: 8, titulo: 'fix(web): crash al cargar', autor: 'alopez', head: 'hotfix/57-crash-carga', base: 'main', sha: 'h1' })],
  };
  const { github, salida } = await correr(publicar, estado, contexto('h1'));
  const [release] = github.escrituras('createRelease');
  assert.equal(release.tag_name, 'v1.1.1');
  assert.match(release.body, /Hotfix \[#8\]/);
  assert.match(release.body, /\[#8\]/);
  assert.match(salida.summary, /Falta sincronizar staging/);
  assert.match(salida.summary, /compare\/staging\.\.\.main\?expand=1&title=chore\(sync\)/);
});

test('re-ejecución: no duplica la versión ya publicada en el commit', async () => {
  const estado = promocion();
  estado.tags.push({ name: 'v1.1.0', sha: 'm1' });
  const { github, salida } = await correr(publicar, estado, contexto('m1'));
  assert.deepEqual(github.escrituras('createRelease'), []);
  assert.deepEqual(salida.outputs, { publicado: 'false', version: '1.1.0', tag: 'v1.1.0' });
});

test('push a main sin PR de promoción ni hotfix: no publica', async () => {
  const { github, salida } = await correr(publicar, promocion(), contexto('directo'));
  assert.deepEqual(github.escrituras('createRelease'), []);
  assert.equal(salida.outputs.publicado, 'false');
  assert.match(salida.summary, /sin versión nueva/);
});

test('sin tag base v1.0.0: falla con instrucción clara', async () => {
  const estado = promocion();
  estado.tags = [];
  await assert.rejects(correr(publicar, estado, contexto('m1')), /setup-repo\.sh/);
});

test('staging: resume lo acumulado y la próxima versión sin publicar nada', async () => {
  const estado = { tags: [{ name: 'v1.0.0', sha: 'base' }], compare: { 'v1.0.0...s9': [commit('c1')] }, prs: promocion().prs };
  const { github, salida } = await correr(resumenStaging, estado, contexto('s9', 'refs/heads/staging'));
  assert.deepEqual(github.escrituras('createRelease'), []);
  assert.match(salida.summary, /Próxima versión: v1\.1\.0 \(sin publicar\)/);
  assert.match(salida.summary, /16\/10\/2026 · desde v1\.0\.0/);
});

test('con ci-ok en rojo, sin terminar o ausente: no publica ni reconstruye', async () => {
  const ci = (conclusion, status = 'completed', slug = 'github-actions', id = 1) => ({ id, name: 'ci-ok', status, conclusion, app: { slug } });
  const casos = [[ci('failure')], [ci(null, 'in_progress')], [], [ci('success', 'completed', 'otra-app')], [ci('failure', 'completed', 'github-actions', 2), ci('success')], [ci('success'), ci(null, 'in_progress', 'github-actions', 2)]];
  for (const checks of casos) {
    const estado = { ...promocion(), checks: { m1: checks } };
    const github = crearGithub(estado);
    const { core } = crearCore();
    await assert.rejects(publicar({ github, context: contexto('m1'), core, ahora: AHORA, env: {} }), /ci-ok/);
    assert.deepEqual(github.escrituras('createRelease'), []);
    estado.tags.push({ name: 'v1.1.0', sha: 'm1' });
    await assert.rejects(publicar({ github, context: contexto('m1'), core, ahora: AHORA, env: {} }), /ci-ok/);
  }
});

test('un CI relanzado en verde publica aunque el anterior fallara', async () => {
  const ci = (id, conclusion) => ({ id, name: 'ci-ok', status: 'completed', conclusion, app: { slug: 'github-actions' } });
  const { github } = await correr(publicar, { ...promocion(), checks: { m1: [ci(1, 'failure'), ci(2, 'success')] } }, contexto('m1'));
  assert.equal(github.escrituras('createRelease').length, 1);
});

test('un commit que no desciende de la última versión no se publica', async () => {
  for (const relacion of ['behind', 'diverged']) {
    const estado = promocion();
    estado.tags.push({ name: 'v1.1.0', sha: 'm2' });
    estado.relacion = { 'v1.1.0...m1': relacion };
    const { github, salida } = await correr(publicar, estado, contexto('m1'));
    assert.deepEqual(github.escrituras('createRelease'), []);
    assert.deepEqual(salida.outputs, { publicado: 'false', version: '', tag: '' });
    assert.match(salida.summary, /v1\.1\.0/);
  }
});
