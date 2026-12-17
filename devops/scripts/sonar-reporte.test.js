'use strict';

const test = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const os = require('node:os');
const path = require('node:path');
const r = require('./sonar-reporte.js');
const { crearCore } = require('./fakes.js');

const CLAVE = 'Org_repo';
const DESDE = new Date('2026-12-07T13:00:00Z');
const HASTA = new Date('2026-12-14T13:00:00Z');

function issue(key, { impacts, severity, type, rule = 'js:S1', archivo = 'src/a.ts', linea = 3 } = {}) {
  return { key, rule, message: `Mensaje <${key}>`, component: `${CLAVE}:${archivo}`, line: linea, impacts, severity, type, author: 'persona@correo.com' };
}

function datos() {
  return {
    issues: [
      issue('i1', { impacts: [{ softwareQuality: 'SECURITY', severity: 'HIGH' }], rule: 'js:S2', archivo: 'src/web/login.ts' }),
      issue('i2', { impacts: [{ softwareQuality: 'MAINTAINABILITY', severity: 'LOW' }, { softwareQuality: 'RELIABILITY', severity: 'MEDIUM' }] }),
      issue('i3', { severity: 'CRITICAL', type: 'BUG', rule: 'js:S2', archivo: 'src/web/x.ts' }),
      issue('i4', { impacts: [{ softwareQuality: 'MAINTAINABILITY', severity: 'BLOCKER' }] }),
    ],
    reglas: { 'js:S1': 'Regla uno', 'js:S2': 'Regla dos' },
    total: 4,
    gate: { projectStatus: { status: 'ERROR', conditions: [{ status: 'ERROR', metricKey: 'new_coverage', actualValue: '40', errorThreshold: '80' }, { status: 'OK', metricKey: 'x' }] } },
    medidas: { component: { measures: [{ metric: 'bugs', value: '5' }, { metric: 'coverage', value: '61.5' }] } },
    historia: { measures: [{ metric: 'bugs', history: [{ value: '8' }, { value: '5' }] }, { metric: 'coverage', history: [{ value: '60' }] }] },
    analisis: { analyses: [{ projectVersion: '2.1.0', date: '2026-12-13T20:00:00+0000' }] },
  };
}

test('severidadDe y calidadesDe: impactos nuevos y clasificación anterior', () => {
  const [i1, i2, i3] = datos().issues;
  assert.equal(r.severidadDe(i1), 'HIGH');
  assert.equal(r.severidadDe(i2), 'MEDIUM'); // la más alta de sus impactos
  assert.equal(r.severidadDe(i3), 'HIGH'); // CRITICAL → Alta
  assert.deepEqual(r.calidadesDe(i3), ['RELIABILITY']); // BUG
  assert.deepEqual(r.calidadesDe(i2), ['MAINTAINABILITY', 'RELIABILITY']);
});

test('armarModelo: conteos, top de reglas y carpetas, métricas y título', () => {
  const m = r.armarModelo(datos(), { clave: CLAVE, desde: DESDE, hasta: HASTA, tz: 'America/Guayaquil' });
  assert.equal(m.titulo, 'Reporte Sonar · semana 07/12–14/12/2026');
  assert.equal(m.version, '2.1.0');
  assert.equal(m.gate.estado, 'ERROR');
  assert.equal(m.gate.condiciones.length, 1);
  assert.deepEqual(
    m.porSeveridad.map((s) => s.n),
    [1, 2, 1, 0, 0]
  );
  assert.deepEqual(
    m.porCalidad.map((c) => c.n),
    [1, 2, 2]
  );
  assert.deepEqual(m.topReglas[0], { regla: 'js:S1', nombre: 'Regla uno', n: 2 });
  assert.deepEqual(m.topCarpetas[0], { carpeta: 'src', n: 2 });
  assert.equal(m.issues[0].severidad, 'BLOCKER'); // ordenados por severidad
  assert.equal(m.issues[0].archivo, 'src/a.ts');
  assert.deepEqual(m.metricas.find((x) => x.metrica === 'bugs'), { metrica: 'bugs', nombre: 'Bugs', valor: 5, delta: -3 });
  assert.equal(m.metricas.find((x) => x.metrica === 'coverage').delta, null); // un solo punto: sin variación
  assert.equal(m.truncado, false);
});

test('renderizarMarkdown: resumen, enlace al run y sin correos de autores', () => {
  const m = r.armarModelo(datos(), { clave: CLAVE, desde: DESDE, hasta: HASTA, tz: 'America/Guayaquil' });
  const md = r.renderizarMarkdown(m, { runUrl: 'https://github.com/org/repo/actions/runs/1' });
  assert.match(md, /^## Reporte Sonar · semana 07\/12–14\/12\/2026$/m);
  assert.match(md, /\*\*Quality Gate:\*\* No aprobado/);
  assert.match(md, /`new_coverage`: 40 \(umbral 80\)/);
  assert.match(md, /### Issues nuevos abiertos: 4/);
  assert.match(md, /\| Bugs \| 5 \| -3 \|/);
  assert.match(md, /\[run\]\(https:\/\/github\.com\/org\/repo\/actions\/runs\/1\)/);
  assert.doesNotMatch(md, /@correo/);
});

test('renderizarHtml: escapa el contenido y enlaza cada issue', () => {
  const m = r.armarModelo(datos(), { clave: CLAVE, desde: DESDE, hasta: HASTA, tz: 'America/Guayaquil' });
  const html = r.renderizarHtml(m);
  assert.match(html, /Mensaje &lt;i1&gt;/);
  assert.doesNotMatch(html, /Mensaje <i1>/);
  assert.match(html, /project\/issues\?id=Org_repo&amp;open=i1/);
  assert.doesNotMatch(html, /@correo/);
});

test('consultar: pagina los issues de 500 en 500 hasta el total', async () => {
  const llamadas = [];
  const pedir = async (ruta, params) => {
    llamadas.push(ruta);
    if (ruta !== 'issues/search') return {};
    const n = params.p === 1 ? 500 : 3;
    return { paging: { total: 503 }, issues: Array.from({ length: n }, (_, i) => ({ key: `${params.p}-${i}` })), rules: [{ key: 'js:S1', name: 'Uno' }] };
  };
  const res = await r.consultar({ pedir, clave: CLAVE, desde: '2026-12-07' });
  assert.equal(res.issues.length, 503);
  assert.equal(res.reglas['js:S1'], 'Uno');
  assert.equal(llamadas.filter((l) => l === 'issues/search').length, 2);
  assert.deepEqual(
    llamadas.filter((l) => l !== 'issues/search').sort(),
    ['measures/component', 'measures/search_history', 'project_analyses/search', 'qualitygates/project_status']
  );
});

test('crearCliente: token como Bearer y error claro si la API falla', async () => {
  let cabeceras;
  const pedir = r.crearCliente({
    token: 't0k',
    fetch: async (url, { headers }) => {
      cabeceras = headers;
      return { ok: false, status: 404, text: async () => 'Component not found' };
    },
  });
  await assert.rejects(pedir('issues/search', { componentKeys: CLAVE }), /404 en issues\/search: Component not found/);
  assert.equal(cabeceras.Authorization, 'Bearer t0k');
});

test('generar: escribe HTML y Markdown y deja las salidas', async () => {
  const dir = fs.mkdtempSync(path.join(os.tmpdir(), 'sonar-'));
  const respuestas = {
    'issues/search': { paging: { total: 1 }, issues: [issue('i1', { impacts: [{ softwareQuality: 'SECURITY', severity: 'HIGH' }] })] },
    'qualitygates/project_status': { projectStatus: { status: 'OK' } },
  };
  const fetch = async (url) => {
    const ruta = new URL(url).pathname.replace('/api/', '');
    return { ok: true, json: async () => respuestas[ruta] || {} };
  };
  const { core, estado } = crearCore();
  const context = { repo: { owner: 'Org', repo: 'repo' }, serverUrl: 'https://github.com', runId: 9 };
  await r.generar({ core, context, fetch, env: { SALIDA: dir, DIAS: '7', SONAR_TOKEN: 'x' }, ahora: HASTA });
  assert.equal(estado.outputs.nombre, 'sonar-reporte-2026-12-14');
  assert.ok(fs.existsSync(path.join(dir, 'sonar-reporte-2026-12-14.html')));
  assert.match(fs.readFileSync(path.join(dir, 'sonar-reporte-2026-12-14.md'), 'utf8'), /actions\/runs\/9/);
  assert.match(estado.summary, /Issues nuevos abiertos: 1/);
});

function githubIssues(abiertos) {
  const llamadas = [];
  const reg = (n) => async (p) => (llamadas.push({ n, p }), { data: { number: 50 } });
  return {
    llamadas,
    paginate: async () => abiertos,
    rest: { issues: { listForRepo: () => {}, create: reg('create'), createComment: reg('comment'), update: reg('update') } },
  };
}

const ctx = { repo: { owner: 'org', repo: 'repo' } };

test('publicarIssue: crea el issue de la semana y cierra el anterior', async () => {
  const github = githubIssues([{ number: 40, title: 'Reporte Sonar · semana 30/11–07/12/2026' }]);
  const { core } = crearCore();
  const n = await r.publicarIssue({ github, context: ctx, core, titulo: 'Reporte Sonar · semana 07/12–14/12/2026', cuerpo: 'md' });
  assert.equal(n, 50);
  const [crear, comentario, cierre] = github.llamadas;
  assert.equal(crear.n, 'create');
  assert.deepEqual(crear.p.labels, ['reporte:sonar']);
  assert.deepEqual([comentario.n, comentario.p.issue_number, comentario.p.body], ['comment', 40, 'Reemplazado por #50.']);
  assert.deepEqual([cierre.n, cierre.p.state], ['update', 'closed']);
});

test('publicarIssue: reintento de la misma semana comenta, no duplica', async () => {
  const titulo = 'Reporte Sonar · semana 07/12–14/12/2026';
  const github = githubIssues([{ number: 41, title: titulo }]);
  const { core } = crearCore();
  assert.equal(await r.publicarIssue({ github, context: ctx, core, titulo, cuerpo: 'md' }), 41);
  assert.deepEqual(
    github.llamadas.map((l) => l.n),
    ['comment']
  );
});
