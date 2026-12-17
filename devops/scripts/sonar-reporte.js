'use strict';

// sonar-reporte.yml: reporte semanal de SonarQube Cloud. Consulta la Web API
// (issues nuevos con createdAfter, Quality Gate, métricas y su tendencia),
// escribe un HTML que el workflow imprime a PDF con Chrome, y publica un
// issue con el resumen en Markdown que enlaza al run (artefacto con el PDF).
//
// Analizamos staging como rama principal en Sonar (plan Free): las consultas
// van sin `branch`, así que leen staging.
//
// El autor de los issues (correo del commit) no se publica: el issue y el
// artefacto son visibles en un repo público.

const fs = require('node:fs');
const path = require('node:path');
const { formatoFecha, zonaEquipo } = require('./version.js');

const API = 'https://sonarcloud.io/api';
const WEB = 'https://sonarcloud.io';
const POR_PAGINA = 500;
const MAX_PAGINAS = 20; // tope de la API: 10 000 resultados
const ETIQUETA = 'reporte:sonar';
const MAX_FILAS_PDF = 300;

const SEVERIDADES = [
  ['BLOCKER', 'Bloqueante'],
  ['HIGH', 'Alta'],
  ['MEDIUM', 'Media'],
  ['LOW', 'Baja'],
  ['INFO', 'Info'],
];
const CALIDADES = [
  ['SECURITY', 'Seguridad'],
  ['RELIABILITY', 'Confiabilidad'],
  ['MAINTAINABILITY', 'Mantenibilidad'],
];
// Issues sin `impacts` (clasificación anterior de Sonar).
const SEVERIDAD_ANTERIOR = { BLOCKER: 'BLOCKER', CRITICAL: 'HIGH', MAJOR: 'MEDIUM', MINOR: 'LOW', INFO: 'INFO' };
const CALIDAD_ANTERIOR = { VULNERABILITY: 'SECURITY', BUG: 'RELIABILITY', CODE_SMELL: 'MAINTAINABILITY' };

const METRICAS = [
  ['bugs', 'Bugs'],
  ['vulnerabilities', 'Vulnerabilidades'],
  ['code_smells', 'Code smells'],
  ['security_hotspots', 'Security hotspots'],
  ['coverage', 'Cobertura (%)'],
  ['duplicated_lines_density', 'Duplicación (%)'],
  ['ncloc', 'Líneas de código'],
];

// ─── Consulta ─────────────────────────────────────────────────────────────

function crearCliente({ fetch = globalThis.fetch, token }) {
  return async function pedir(ruta, params) {
    const url = `${API}/${ruta}?${new URLSearchParams(params)}`;
    const resp = await fetch(url, { headers: token ? { Authorization: `Bearer ${token}` } : {} });
    if (!resp.ok) throw new Error(`SonarQube Cloud respondió ${resp.status} en ${ruta}: ${(await resp.text()).slice(0, 300)}`);
    return resp.json();
  };
}

async function consultar({ pedir, clave, desde }) {
  const issues = [];
  const reglas = {};
  let total = 0;
  for (let p = 1; p <= MAX_PAGINAS; p++) {
    const data = await pedir('issues/search', {
      componentKeys: clave,
      createdAfter: desde,
      resolved: 'false',
      additionalFields: 'rules',
      ps: POR_PAGINA,
      p,
    });
    total = data.paging ? data.paging.total : data.total || 0;
    issues.push(...(data.issues || []));
    for (const r of data.rules || []) reglas[r.key] = r.name;
    if (issues.length >= total || (data.issues || []).length < POR_PAGINA) break;
  }
  const metricKeys = METRICAS.map(([k]) => k).join(',');
  const [gate, medidas, historia, analisis] = await Promise.all([
    pedir('qualitygates/project_status', { projectKey: clave }),
    pedir('measures/component', { component: clave, metricKeys }),
    pedir('measures/search_history', { component: clave, metrics: metricKeys, from: desde, ps: 1000 }),
    pedir('project_analyses/search', { project: clave, ps: 1 }),
  ]);
  return { issues, reglas, total, gate, medidas, historia, analisis };
}

// ─── Modelo ───────────────────────────────────────────────────────────────

function severidadDe(issue) {
  const orden = SEVERIDADES.map(([k]) => k);
  const deImpactos = (issue.impacts || []).map((i) => i.severity).filter((s) => orden.includes(s));
  if (deImpactos.length > 0) return deImpactos.sort((a, b) => orden.indexOf(a) - orden.indexOf(b))[0];
  return SEVERIDAD_ANTERIOR[issue.severity] || 'INFO';
}

function calidadesDe(issue) {
  const deImpactos = (issue.impacts || []).map((i) => i.softwareQuality);
  if (deImpactos.length > 0) return [...new Set(deImpactos)];
  return CALIDAD_ANTERIOR[issue.type] ? [CALIDAD_ANTERIOR[issue.type]] : [];
}

function archivoDe(issue, clave) {
  const comp = issue.component || '';
  return comp.startsWith(`${clave}:`) ? comp.slice(clave.length + 1) : comp;
}

function contar(items, clave) {
  const m = new Map();
  for (const it of items) m.set(clave(it), (m.get(clave(it)) || 0) + 1);
  return [...m.entries()].sort((a, b) => b[1] - a[1] || String(a[0]).localeCompare(String(b[0])));
}

function numero(v) {
  const n = Number(v);
  return Number.isFinite(n) ? n : null;
}

// datos: lo que devuelve consultar(). Todo lo demás se calcula aquí, sin red.
function armarModelo(datos, { clave, desde, hasta, tz = zonaEquipo() }) {
  const { issues, reglas, total, gate, medidas, historia, analisis } = datos;
  const filas = issues.map((i) => ({
    key: i.key,
    severidad: severidadDe(i),
    calidades: calidadesDe(i),
    regla: i.rule,
    reglaNombre: reglas[i.rule] || i.rule,
    mensaje: i.message || '',
    archivo: archivoDe(i, clave),
    linea: i.line || null,
    url: `${WEB}/project/issues?id=${encodeURIComponent(clave)}&open=${encodeURIComponent(i.key)}`,
  }));
  const ordenSev = SEVERIDADES.map(([k]) => k);
  filas.sort((a, b) => ordenSev.indexOf(a.severidad) - ordenSev.indexOf(b.severidad) || a.archivo.localeCompare(b.archivo));

  const actual = Object.fromEntries(((medidas.component || {}).measures || []).map((m) => [m.metric, numero(m.value)]));
  const serie = Object.fromEntries(
    (historia.measures || []).map((m) => [m.metric, (m.history || []).map((h) => numero(h.value)).filter((v) => v !== null)])
  );
  const metricas = METRICAS.map(([k, nombre]) => {
    const valores = serie[k] || [];
    const valor = actual[k] ?? null;
    const delta = valores.length >= 2 && valor !== null ? Math.round((valor - valores[0]) * 10) / 10 : null;
    return { metrica: k, nombre, valor, delta };
  });

  const ultimo = (analisis.analyses || [])[0] || {};
  const estado = (gate.projectStatus || {}).status || 'NONE';
  const fechaHasta = formatoFecha(hasta, tz);
  const fechaDesde = formatoFecha(desde, tz);

  return {
    clave,
    titulo: `Reporte Sonar · semana ${fechaDesde.slice(0, 5)}–${fechaHasta}`,
    rango: { desde: fechaDesde, hasta: fechaHasta },
    version: ultimo.projectVersion || null,
    ultimoAnalisis: ultimo.date ? formatoFecha(new Date(ultimo.date), tz) : null,
    gate: { estado, condiciones: ((gate.projectStatus || {}).conditions || []).filter((c) => c.status === 'ERROR') },
    total,
    truncado: total > filas.length,
    porSeveridad: SEVERIDADES.map(([k, nombre]) => ({ clave: k, nombre, n: filas.filter((f) => f.severidad === k).length })),
    porCalidad: CALIDADES.map(([k, nombre]) => ({ clave: k, nombre, n: filas.filter((f) => f.calidades.includes(k)).length })),
    topReglas: contar(filas, (f) => f.regla)
      .slice(0, 5)
      .map(([regla, n]) => ({ regla, nombre: reglas[regla] || regla, n })),
    topCarpetas: contar(filas, (f) => path.posix.dirname(f.archivo) || '.')
      .slice(0, 5)
      .map(([carpeta, n]) => ({ carpeta, n })),
    metricas,
    issues: filas,
    dashboardUrl: `${WEB}/summary/new_code?id=${encodeURIComponent(clave)}`,
  };
}

// ─── Formatos ─────────────────────────────────────────────────────────────

const ESTADO_GATE = { OK: 'Aprobado', ERROR: 'No aprobado', WARN: 'Advertencia', NONE: 'Sin datos' };

function formatoValor(v) {
  return v === null ? '—' : String(v);
}

function formatoDelta(d) {
  if (d === null) return '—';
  return d > 0 ? `+${d}` : String(d);
}

function renderizarMarkdown(m, { runUrl }) {
  const l = [];
  l.push(`## ${m.titulo}`, '');
  l.push(`**Quality Gate:** ${ESTADO_GATE[m.gate.estado] || m.gate.estado} · **Versión en curso:** ${m.version || '—'} · **Último análisis:** ${m.ultimoAnalisis || '—'}`, '');
  if (m.gate.condiciones.length > 0) {
    l.push('Condiciones que fallan:', ...m.gate.condiciones.map((c) => `- \`${c.metricKey}\`: ${c.actualValue} (umbral ${c.errorThreshold})`), '');
  }
  l.push(`### Issues nuevos abiertos: ${m.total}`, '');
  l.push('| Severidad | Issues |', '|---|---:|', ...m.porSeveridad.map((s) => `| ${s.nombre} | ${s.n} |`), '');
  l.push('| Calidad | Issues |', '|---|---:|', ...m.porCalidad.map((c) => `| ${c.nombre} | ${c.n} |`), '');
  if (m.topReglas.length > 0) {
    l.push('### Reglas con más issues nuevos', '', ...m.topReglas.map((r) => `- ${r.nombre} (\`${r.regla}\`): ${r.n}`), '');
  }
  l.push('### Métricas', '', '| Métrica | Actual | Variación en el rango |', '|---|---:|---:|');
  l.push(...m.metricas.map((x) => `| ${x.nombre} | ${formatoValor(x.valor)} | ${formatoDelta(x.delta)} |`), '');
  if (m.truncado) l.push(`> La API devolvió ${m.issues.length} de ${m.total} issues (tope de 10 000): el detalle está incompleto.`, '');
  l.push(`**PDF con el detalle:** artefacto del [run](${runUrl}) (requiere sesión en GitHub) · [Dashboard en SonarQube Cloud](${m.dashboardUrl})`);
  return `${l.join('\n')}\n`;
}

function esc(t) {
  return String(t ?? '').replace(/[&<>"']/g, (c) => ({ '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;', "'": '&#39;' })[c]);
}

function renderizarHtml(m) {
  const filas = m.issues.slice(0, MAX_FILAS_PDF);
  const tabla = (cab, cuerpo) => `<table><thead><tr>${cab.map((c) => `<th>${esc(c)}</th>`).join('')}</tr></thead><tbody>${cuerpo.join('')}</tbody></table>`;
  const tr = (celdas) => `<tr>${celdas.map((c) => `<td>${c}</td>`).join('')}</tr>`;
  return `<!DOCTYPE html>
<html lang="es"><head><meta charset="utf-8"><title>${esc(m.titulo)}</title>
<style>
  @page { size: A4; margin: 16mm 14mm; }
  body { font: 10.5pt/1.45 system-ui, -apple-system, "Segoe UI", Roboto, sans-serif; color: #1f2328; }
  h1 { font-size: 17pt; margin: 0 0 2mm; } h2 { font-size: 12.5pt; margin: 7mm 0 2mm; }
  .meta { color: #59636e; margin-bottom: 4mm; }
  .gate { display: inline-block; padding: 1mm 3mm; border-radius: 2mm; font-weight: 600; }
  .OK { background: #dafbe1; color: #116329; } .ERROR { background: #ffebe9; color: #a40e26; } .NONE, .WARN { background: #fff8c5; color: #7d4e00; }
  .cols { display: flex; gap: 8mm; } .cols > div { flex: 1; }
  table { border-collapse: collapse; width: 100%; font-size: 9pt; }
  th, td { text-align: left; padding: 1.2mm 2mm; border-bottom: 1px solid #d1d9e0; vertical-align: top; }
  th { background: #f6f8fa; } td.n { text-align: right; font-variant-numeric: tabular-nums; }
  tr { break-inside: avoid; } code { font-size: 8.5pt; } a { color: #0969da; text-decoration: none; }
  .nota { color: #59636e; font-size: 9pt; }
</style></head><body>
<h1>${esc(m.titulo)}</h1>
<div class="meta">${esc(m.clave)} · rama staging · del ${esc(m.rango.desde)} al ${esc(m.rango.hasta)} · versión en curso ${esc(m.version || '—')}</div>
<p>Quality Gate: <span class="gate ${esc(m.gate.estado)}">${esc(ESTADO_GATE[m.gate.estado] || m.gate.estado)}</span>${
    m.gate.condiciones.length ? ` · falla en ${m.gate.condiciones.map((c) => `<code>${esc(c.metricKey)}</code>`).join(', ')}` : ''
  }</p>
<h2>Issues nuevos abiertos: ${m.total}</h2>
<div class="cols">
<div>${tabla(['Severidad', 'Issues'], m.porSeveridad.map((s) => tr([esc(s.nombre), `<span>${s.n}</span>`])))}</div>
<div>${tabla(['Calidad', 'Issues'], m.porCalidad.map((c) => tr([esc(c.nombre), `<span>${c.n}</span>`])))}</div>
</div>
<h2>Métricas</h2>
${tabla(['Métrica', 'Actual', 'Variación en el rango'], m.metricas.map((x) => tr([esc(x.nombre), esc(formatoValor(x.valor)), esc(formatoDelta(x.delta))])))}
<div class="cols">
<div><h2>Reglas con más issues</h2>${tabla(['Regla', 'Issues'], m.topReglas.map((r) => tr([`${esc(r.nombre)}<br><code>${esc(r.regla)}</code>`, String(r.n)])))}</div>
<div><h2>Carpetas con más issues</h2>${tabla(['Carpeta', 'Issues'], m.topCarpetas.map((c) => tr([`<code>${esc(c.carpeta)}</code>`, String(c.n)])))}</div>
</div>
<h2>Detalle</h2>
${
  filas.length
    ? tabla(
        ['Severidad', 'Regla', 'Archivo', 'Mensaje'],
        filas.map((f) => tr([esc(SEVERIDADES.find(([k]) => k === f.severidad)[1]), `<code>${esc(f.regla)}</code>`, `<a href="${esc(f.url)}"><code>${esc(f.archivo)}${f.linea ? `:${f.linea}` : ''}</code></a>`, esc(f.mensaje)]))
      )
    : '<p>Sin issues nuevos en el rango.</p>'
}
${m.issues.length > filas.length ? `<p class="nota">Se muestran ${filas.length} de ${m.issues.length}. El resto, en SonarQube Cloud.</p>` : ''}
${m.truncado ? `<p class="nota">La API devolvió ${m.issues.length} de ${m.total} issues (tope de 10 000).</p>` : ''}
<p class="nota"><a href="${esc(m.dashboardUrl)}">Dashboard en SonarQube Cloud</a></p>
</body></html>
`;
}

// ─── Issue ────────────────────────────────────────────────────────────────

// Un issue por semana con la etiqueta reporte:sonar. Si ya existe uno con el
// mismo título (reintento), comenta en él; si no, lo crea y cierra los
// anteriores enlazando al nuevo, para que solo quede abierto el último.
async function publicarIssue({ github, context, core, titulo, cuerpo }) {
  const { owner, repo } = context.repo;
  const abiertos = await github.paginate(github.rest.issues.listForRepo, { owner, repo, labels: ETIQUETA, state: 'open', per_page: 100 });
  const mismo = abiertos.find((i) => i.title === titulo && !i.pull_request);
  if (mismo) {
    await github.rest.issues.createComment({ owner, repo, issue_number: mismo.number, body: `Reporte regenerado.\n\n${cuerpo}` });
    core.notice(`Reporte agregado como comentario en #${mismo.number}.`);
    return mismo.number;
  }
  const { data: nuevo } = await github.rest.issues.create({ owner, repo, title: titulo, body: cuerpo, labels: [ETIQUETA] });
  for (const viejo of abiertos.filter((i) => !i.pull_request)) {
    await github.rest.issues.createComment({ owner, repo, issue_number: viejo.number, body: `Reemplazado por #${nuevo.number}.` });
    await github.rest.issues.update({ owner, repo, issue_number: viejo.number, state: 'closed', state_reason: 'completed' });
  }
  core.notice(`Reporte publicado en #${nuevo.number}.`);
  return nuevo.number;
}

// ─── Entrada del workflow ─────────────────────────────────────────────────

function fechaIso(fecha) {
  return fecha.toISOString().slice(0, 10);
}

// Paso 1: consulta la API, escribe el HTML y el Markdown en SALIDA.
async function generar({ core, context, env = process.env, fetch = globalThis.fetch, ahora = new Date() }) {
  const dias = Math.max(1, Math.min(90, Number(env.DIAS) || 7));
  const owner = context.repo.owner;
  const clave = env.SONAR_PROJECT_KEY || `${owner}_${context.repo.repo}`;
  const desde = new Date(ahora.getTime() - dias * 86400000);
  const desdeIso = fechaIso(desde);
  const pedir = crearCliente({ fetch, token: env.SONAR_TOKEN });

  const datos = await consultar({ pedir, clave, desde: desdeIso });
  const modelo = armarModelo(datos, { clave, desde, hasta: ahora });
  const runUrl = `${context.serverUrl}/${owner}/${context.repo.repo}/actions/runs/${context.runId}`;
  const markdown = renderizarMarkdown(modelo, { runUrl });

  const salida = env.SALIDA || 'sonar-reporte';
  const nombre = `sonar-reporte-${fechaIso(ahora)}`;
  fs.mkdirSync(salida, { recursive: true });
  fs.writeFileSync(path.join(salida, `${nombre}.html`), renderizarHtml(modelo));
  fs.writeFileSync(path.join(salida, `${nombre}.md`), markdown);

  core.setOutput('nombre', nombre);
  core.setOutput('titulo', modelo.titulo);
  await core.summary.addRaw(markdown).write();
  return { modelo, markdown, nombre };
}

module.exports = {
  ETIQUETA,
  crearCliente,
  consultar,
  armarModelo,
  severidadDe,
  calidadesDe,
  renderizarMarkdown,
  renderizarHtml,
  publicarIssue,
  generar,
};
