// Cobertura Oracle real, solo en una base desechable de pruebas.
// Las copias compiladas conservan cada línea del bloque; no se toca el SQL desplegado.
import { spawnSync } from 'node:child_process';
import { randomBytes } from 'node:crypto';
import { mkdirSync, readFileSync, writeFileSync } from 'node:fs';
import { dirname, resolve } from 'node:path';
import { fileURLToPath, pathToFileURL } from 'node:url';

const project = resolve(dirname(fileURLToPath(import.meta.url)), '../..');
const migrationDir = 'database/migraciones';
const bio = '2026-12-26_biometria_webauthn_dactilar';
const val = '2026-12-29_validaciones_datos_y_cobranza';
const ope = '2026-12-30_operaciones_core_y_sesion';
const car = '2026-12-31_cartera_avisos_y_decision';
const acc = '2027-01-01_accesos_y_datos_personales';
const ver = '2027-01-02_permisos_y_version';
const fin = '2027-01-03_endurecimiento';
const specs = [
  ['PJL_COV_BIO_MIG', bio],
  ['PJL_COV_BIO_REV', bio + '_rollback'],
  ['PJL_COV_BIO_VAL', bio + '_validacion'],
  ['PJL_COV_SAD_VAL', '2026-12-14_sad_v2_1_0_validacion'],
  ['PJL_COV_PAR_VAL', '2026-12-14_parametros_y_bandeja_validacion'],
  ['PJL_COV_REP_VAL', '2026-12-15_reporte_diario_validacion'],
  // US-02, en este orden: repone la columna, la retira y valida.
  ['PJL_COV_HASH_REV', '2026-12-28_sin_hash_dactilar_rollback'],
  ['PJL_COV_HASH_MIG', '2026-12-28_sin_hash_dactilar'],
  ['PJL_COV_HASH_VAL', '2026-12-28_sin_hash_dactilar_validacion'],
  ['PJL_COV_VAL_MIG', val],
  ['PJL_COV_VAL_REV', val + '_rollback'],
  ['PJL_COV_VAL_VAL', val + '_validacion'],
  ['PJL_COV_OPE_MIG', ope],
  ['PJL_COV_OPE_REV', ope + '_rollback'],
  ['PJL_COV_OPE_VAL', ope + '_validacion'],
  ['PJL_COV_CAR_MIG', car],
  ['PJL_COV_CAR_REV', car + '_rollback'],
  ['PJL_COV_CAR_VAL', car + '_validacion'],
  ['PJL_COV_ACC_MIG', acc],
  ['PJL_COV_ACC_REV', acc + '_rollback'],
  ['PJL_COV_ACC_VAL', acc + '_validacion'],
  ['PJL_COV_VER_MIG', ver],
  ['PJL_COV_VER_REV', ver + '_rollback'],
  ['PJL_COV_VER_VAL', ver + '_validacion'],
  ['PJL_COV_END_MIG', fin],
  ['PJL_COV_END_REV', fin + '_rollback'],
  ['PJL_COV_END_VAL', fin + '_validacion'],
];

export function describeBlock(name, path, source) {
  const lines = source.replace(/^\uFEFF/, '').replace(/\r\n/g, '\n').split('\n');
  const start = lines.findIndex(line => /^DECLARE\s*$/i.test(line.trim()));
  const end = lines.findIndex((line, i) => i > start && line.trim() === '/');
  if (!/^[A-Z][A-Z0-9_]+$/.test(name) || start < 0 || end <= start ||
      !/^END;\s*$/i.test(lines[end - 1].trim()) ||
      lines.slice(end + 1).some(l => l.trim() && !/^PROMPT\b/i.test(l.trim()) && !/^EXIT$/i.test(l.trim()))) {
    throw new Error(`Bloque PL/SQL no reconocido: ${path}`);
  }
  // La cabecera sustituye DECLARE en la misma posición. USER_SOURCE y
  // DBMS_PROFILER usan líneas relativas a esa cabecera (línea 1).
  const body = lines.slice(start + 1, end);
  return { name, path, offset: start, body, lastLine: end,
    ddl: [`CREATE PROCEDURE ${name} AUTHID CURRENT_USER AS`, ...body, '/'].join('\n') };
}

export function describeBlocks(prefix, path, source) {
  if (!/^[A-Z][A-Z0-9_]+$/.test(prefix)) throw new Error(`Prefijo inválido: ${prefix}`);
  const lines = source.replace(/^\uFEFF/, '').replace(/\r\n/g, '\n').split('\n');
  const blocks = [];
  let cursor = 0;
  while (cursor < lines.length) {
    const start = lines.findIndex((line, i) => i >= cursor && /^DECLARE\s*$/i.test(line.trim()));
    if (start < 0) {
      if (lines.slice(cursor).some(l => l.trim() && !/^--/.test(l.trim()) && !/^@/.test(l.trim()) &&
          !/^PROMPT\b/i.test(l.trim()) && !/^EXIT$/i.test(l.trim()))) {
        throw new Error(`Bloque PL/SQL no reconocido: ${path}`);
      }
      break;
    }
    const between = lines.slice(cursor, start);
    if (cursor > 0 && between.some(l => l.trim() && !/^--/.test(l.trim()))) {
      throw new Error(`Sentencia fuera de bloque PL/SQL: ${path}`);
    }
    const end = lines.findIndex((line, i) => i > start && line.trim() === '/');
    if (end <= start || !/^END;\s*$/i.test(lines[end - 1].trim())) {
      throw new Error(`Bloque PL/SQL no reconocido: ${path}`);
    }
    blocks.push({ offset: start, body: lines.slice(start + 1, end), lastLine: end });
    cursor = end + 1;
  }
  if (!blocks.length) throw new Error(`Bloque PL/SQL no reconocido: ${path}`);
  return blocks.map((b, i) => {
    const name = blocks.length === 1 ? prefix : `${prefix}_${i + 1}`;
    return { name, path, offset: b.offset, body: b.body, lastLine: b.lastLine,
      ddl: [`CREATE PROCEDURE ${name} AUTHID CURRENT_USER AS`, ...b.body, '/'].join('\n') };
  });
}

export function xmlCoverage(units, records) {
  const rows = new Map(units.map(u => [u.name, new Map()]));
  for (const [name, relativeLine, hits] of records) {
    const u = units.find(unit => unit.name === name);
    if (!u || !Number.isSafeInteger(relativeLine) || relativeLine < 1 ||
        relativeLine > u.body.length + 1 || !Number.isSafeInteger(hits) || hits < 0) {
      throw new Error(`Registro de profiler fuera del código: ${name}:${relativeLine}`);
    }
    if (relativeLine === 1) continue; // cabecera del procedimiento de prueba, no código original
    const line = u.offset + relativeLine;
    if (line > u.lastLine) throw new Error(`Línea fuera del SQL: ${u.path}:${line}`);
    const map = rows.get(name);
    map.set(line, (map.get(line) || 0) + hits);
  }
  const byPath = new Map();
  for (const u of units) {
    const map = rows.get(u.name);
    const positive = [...map.values()].filter(hits => hits > 0).length;
    if (!positive) throw new Error(`No hay líneas ejecutadas por Oracle para ${u.path}`);
    const merged = byPath.get(u.path) || new Map();
    for (const [line, hits] of map.entries()) merged.set(line, (merged.get(line) || 0) + hits);
    byPath.set(u.path, merged);
  }
  const escape = value => value.replace(/&/g, '&amp;').replace(/"/g, '&quot;').replace(/</g, '&lt;');
  return ['<?xml version="1.0" encoding="UTF-8"?>', '<coverage version="1">',
    ...[...byPath.entries()].flatMap(([path, map]) => {
      const lines = [...map.entries()].sort(([a], [b]) => a - b);
      return [`  <file path="${escape(path)}">`,
        ...lines.map(([line, hits]) => `    <lineToCover lineNumber="${line}" covered="${hits > 0}"/>`),
        '  </file>'];
    }), '</coverage>', ''].join('\n');
}

export function verifySourceOutput(unit, output) {
  // SQL*Plus debe tener SET TAB OFF; la sangría real sigue siendo significativa.
  const actual = new Map([...output.matchAll(/^\s*SRC\|(\d+)\|(.*)$/gm)]
    .map(m => [Number(m[1]), m[2].trimEnd()]));
  if (actual.size !== unit.body.length + 1 ||
      unit.body.some((line, i) => actual.get(i + 2) !== line.trimEnd())) {
    throw new Error(`No coincide USER_SOURCE con el archivo original: ${unit.path}`);
  }
}

function main() {
  const [container, output, bash = 'bash'] = process.argv.slice(2);
  const connection = process.env.PJL_E2E_ORACLE_CONEXION;
  if (process.env.PJL_DB_DESECHABLE !== 'SI' || !container || !output || !connection ||
      !/^[A-Za-z0-9][A-Za-z0-9_.-]*$/.test(container) || /[\r\n]/.test(connection)) {
    throw new Error('Requiere un Oracle desechable, conexión de prueba, contenedor e informe de salida');
  }
  const call = (cmd, args, input = undefined, env = process.env) => {
    const result = spawnSync(cmd, args, { input, env, cwd: project,
      encoding: 'utf8', maxBuffer: 16 * 1024 * 1024 });
    if (result.error) throw result.error;
    if (result.status !== 0) {
      const msg = `${result.stdout || ''}\n${result.stderr || ''}`.replaceAll(connection, '[conexión de prueba]');
      throw new Error(`${cmd} terminó con código ${result.status}: ${msg}`);
    }
    return result.stdout || '';
  };
  // JSON evita las diferencias de tratamiento de comillas de las plantillas
  // Go de Docker entre PowerShell, Git Bash y Linux.
  const [inspect] = JSON.parse(call('docker', ['inspect', container]));
  const label = inspect?.Config?.Labels?.['antera.dba.test'];
  if (!['AL-68-AL-69', 'AL-69-COBERTURA'].includes(label)) {
    throw new Error('Contenedor sin etiqueta DBA de pruebas autorizada');
  }
  if (!inspect?.State?.Running) throw new Error('El Oracle desechable no está activo');
  const ports = inspect.HostConfig?.PortBindings;
  if (ports && Object.keys(ports).length) throw new Error('No se permite un Oracle con puertos publicados');
  const sql = (body, { setup = false } = {}) => {
    const result = call('docker', ['exec', '-i', '-w', '/opt/pjl/sql', container, 'sqlplus', '-S', '/nolog'],
      `WHENEVER OSERROR EXIT FAILURE\nWHENEVER SQLERROR EXIT SQL.SQLCODE\nCONNECT ${connection}\nSET DEFINE OFF\nSET SQLBLANKLINES ON\nSET SERVEROUTPUT ON\n${body}\nEXIT\n`);
    if (/^\s*SP2-/m.test(result) || (!setup && /^\s*ORA-/m.test(result))) {
      throw new Error(`Error SQLPlus: ${result.replaceAll(connection, '[conexión de prueba]')}`);
    }
    return result;
  };
  const units = specs.flatMap(([name, filename]) => {
    const file = `${migrationDir}/${filename}.sql`;
    return describeBlocks(name, `dev/pjl-credito/${file}`, readFileSync(resolve(project, file), 'utf8'));
  });
  const resume = process.env.PJL_COBERTURA_REANUDAR === 'SI';
  const allowedUnits = units.map(u => "'" + u.name + "'").join(',');
  const sessionId = randomBytes(6).toString('hex');
  const runPrefix = `PJL_AL69_COV:${sessionId}:`;
  if (resume) {
    // Reutilización explícita de una base desechable ya perfilada. Se conserva
    // toda evidencia anterior: se admite solo el historial de nuestro propio
    // perfilador y el informe nuevo filtra exclusivamente esta sesión.
    const previousNames = units.map(u => "'PJL_AL69_COV:" + u.name + "'").join(',');
    const knownPattern = `^PJL_AL69_COV:[0-9a-f]{12}:(${units.map(u => u.name).join('|')})$`;
    sql(`DECLARE n NUMBER; BEGIN
  SELECT COUNT(*) INTO n FROM plsql_profiler_runs
   WHERE run_comment IS NULL OR (run_comment NOT IN (${previousNames})
     AND NOT REGEXP_LIKE(run_comment, '${knownPattern}', 'c'));
  IF n <> 0 THEN RAISE_APPLICATION_ERROR(-20914, 'Hay ejecuciones de perfilado ajenas a AL-69'); END IF;
  SELECT COUNT(*) INTO n FROM user_objects
   WHERE object_name LIKE 'PJL_COV_%' AND (object_name NOT IN (${allowedUnits}) OR object_type <> 'PROCEDURE');
  IF n <> 0 THEN RAISE_APPLICATION_ERROR(-20914, 'Hay objetos de perfilado desconocidos'); END IF;
END;
/`);
  } else {
    // Proftab.sql borra tablas de perfilado existentes: se exige un Oracle nuevo
    // y se comprueba que esos objetos no existen antes de ejecutarlo.
    sql(`DECLARE n NUMBER; BEGIN
  SELECT COUNT(*) INTO n FROM user_objects
   WHERE object_name LIKE 'PJL_COV_%' OR object_name LIKE 'PLSQL_PROFILER%';
  IF n <> 0 THEN RAISE_APPLICATION_ERROR(-20914, 'El perfilador requiere una base de pruebas nueva'); END IF;
END;
/`);
    call('docker', ['exec', container, 'sh', '-c', 'test -r "$ORACLE_HOME/rdbms/admin/proftab.sql"']);
    sql(`WHENEVER SQLERROR CONTINUE
@?/rdbms/admin/proftab.sql
WHENEVER SQLERROR EXIT SQL.SQLCODE
DECLARE n NUMBER; BEGIN
 SELECT COUNT(*) INTO n FROM user_tables
 WHERE table_name IN ('PLSQL_PROFILER_RUNS','PLSQL_PROFILER_UNITS','PLSQL_PROFILER_DATA');
 IF n <> 3 THEN RAISE_APPLICATION_ERROR(-20914, 'No se instalaron las tablas de DBMS_PROFILER'); END IF;
END;
/`, { setup: true });
  }
  const compileUnit = unit => {
    const ddl = resume ? unit.ddl.replace(/^CREATE PROCEDURE /, 'CREATE OR REPLACE PROCEDURE ') : unit.ddl;
    sql(`ALTER SESSION SET PLSQL_CODE_TYPE=INTERPRETED;
ALTER SESSION SET PLSQL_OPTIMIZE_LEVEL=0;
${ddl}
DECLARE n NUMBER; BEGIN
 SELECT COUNT(*) INTO n FROM user_objects WHERE object_name = '${unit.name}'
   AND object_type = 'PROCEDURE' AND status = 'VALID';
 IF n <> 1 THEN RAISE_APPLICATION_ERROR(-20914, 'No compila ${unit.name}'); END IF;
END;
/`);
    // SET TAB OFF impide que SQL*Plus sustituya espacios de USER_SOURCE por
    // tabulaciones en la salida. No se relaja la comparación de la sangría.
    const src = sql(`SET TAB OFF
SET HEADING OFF FEEDBACK OFF PAGESIZE 0 LINESIZE 32767 TRIMSPOOL ON
SELECT 'SRC|' || line || '|' || RTRIM(text,CHR(13)||CHR(10)) FROM user_source
 WHERE name = '${unit.name}' AND type = 'PROCEDURE' ORDER BY line;`);
    verifySourceOutput(unit, src);
  };
  const deferred = new Set(['PJL_COV_VAL_MIG_2']);
  for (const unit of units) {
    if (!deferred.has(unit.name)) compileUnit(unit);
  }
  const temp = `/tmp/pjl-al69-cov-${sessionId}`;
  call('docker', ['exec', container, 'mkdir', '-p', temp]);
  function profiled(unit) {
    return `WHENEVER SQLERROR EXIT SQL.SQLCODE
DECLARE estado BINARY_INTEGER;
BEGIN
 estado := DBMS_PROFILER.START_PROFILER(run_comment => '${runPrefix}${unit.name}');
 IF estado <> 0 THEN RAISE_APPLICATION_ERROR(-20914, 'No inició DBMS_PROFILER'); END IF;
 BEGIN
   ${unit.name};
 EXCEPTION WHEN OTHERS THEN
   estado := DBMS_PROFILER.STOP_PROFILER;
   IF estado <> 0 THEN RAISE_APPLICATION_ERROR(-20914, 'No guardó DBMS_PROFILER'); END IF;
   COMMIT;
   RAISE;
 END;
 estado := DBMS_PROFILER.STOP_PROFILER;
 IF estado <> 0 THEN RAISE_APPLICATION_ERROR(-20914, 'No guardó DBMS_PROFILER'); END IF;
 COMMIT;
END;
/
`;
  }
  try {
    // Ejecutar las unidades con su regresión funcional; el fallo previsto
    // ORA-20910 se propaga tras guardar las mediciones de ese caso.
    for (let i = 0; i < 3; i++) {
      const suffix = ['', '_rollback', '_validacion'][i];
      call('docker', ['exec', '-i', container, 'sh', '-c', 'cat > "$1"', 'sh',
        `${temp}/biometria${suffix}.sql`], profiled(units[i]));
    }
    console.log(call(bash, ['tests/database/biometria_migracion_test.sh', container], undefined,
      { ...process.env, PJL_BIOMETRIA_SCRIPT_PREFIX: `${temp}/biometria` }));
    const byName = new Map(units.map(u => [u.name, u]));
    for (const name of ['PJL_COV_SAD_VAL', 'PJL_COV_PAR_VAL', 'PJL_COV_REP_VAL',
      'PJL_COV_HASH_REV', 'PJL_COV_HASH_MIG', 'PJL_COV_HASH_VAL']) {
      console.log(sql(profiled(byName.get(name))));
    }
    // Migración 2026-12-29: primero crea BK_SIT_NEGATIVOS (bloque 1) para poder
    // compilar y perfilar el bloque 2 sobre una base sin tabla previa.
    console.log(sql(profiled(byName.get('PJL_COV_VAL_MIG_1'))));
    compileUnit(byName.get('PJL_COV_VAL_MIG_2'));
    console.log(sql(profiled(byName.get('PJL_COV_VAL_REV'))));
    console.log(sql(`UPDATE tb_situacion_financiera SET otros_pasivos = -0.01 WHERE id_solicitud = (SELECT MIN(id_solicitud) FROM tb_situacion_financiera);
COMMIT;`));
    console.log(sql(profiled(byName.get('PJL_COV_VAL_MIG_1'))));
    console.log(sql(profiled(byName.get('PJL_COV_VAL_MIG_2'))));
    console.log(sql(profiled(byName.get('PJL_COV_VAL_VAL'))));
    console.log(sql(`UPDATE tb_situacion_financiera SET bancos = bancos + 100 WHERE id_solicitud = (SELECT MIN(id_solicitud) FROM tb_situacion_financiera);
COMMIT;`));
    console.log(sql(profiled(byName.get('PJL_COV_VAL_REV'))));
    console.log(sql(`UPDATE tb_situacion_financiera SET bancos = bancos - 100 WHERE id_solicitud = (SELECT MIN(id_solicitud) FROM tb_situacion_financiera);
COMMIT;`));
    console.log(sql(profiled(byName.get('PJL_COV_VAL_MIG_1'))));
    console.log(sql(profiled(byName.get('PJL_COV_VAL_MIG_2'))));
    console.log(sql(profiled(byName.get('PJL_COV_VAL_VAL'))));
    // Migración 2026-12-30: ida, vuelta y validación sobre el esquema ya migrado.
    for (const name of ['PJL_COV_OPE_REV', 'PJL_COV_OPE_MIG', 'PJL_COV_OPE_VAL']) {
      console.log(sql(profiled(byName.get(name))));
    }
    // Migración 2026-12-31: ida, vuelta y validación sobre el esquema ya migrado. Los pagos atrasados de los datos de prueba
    // dejan mora por tramos, que la reversión no descarta por sí sola.
    console.log(sql(`UPDATE tb_cuota SET mora_generada = 0, mora_hasta = NULL;
COMMIT;`));
    for (const name of ['PJL_COV_CAR_REV', 'PJL_COV_CAR_MIG', 'PJL_COV_CAR_VAL']) {
      console.log(sql(profiled(byName.get(name))));
    }
    // Migración 2027-01-01: ida, vuelta y validación sobre el esquema ya migrado.
    for (const name of ['PJL_COV_ACC_REV', 'PJL_COV_ACC_MIG', 'PJL_COV_ACC_VAL']) {
      console.log(sql(profiled(byName.get(name))));
    }
    // Migración 2027-01-02: ida, vuelta y validación sobre el esquema ya migrado. La reversión retira los permisos de PJL_APP
    // y el bloque perfilado no incluye el guion que los concede.
    console.log(sql(profiled(byName.get('PJL_COV_VER_REV'))));
    console.log(sql(profiled(byName.get('PJL_COV_VER_MIG'))));
    console.log(sql('@07_permisos_aplicacion.sql'));
    console.log(sql(profiled(byName.get('PJL_COV_VER_VAL'))));
    // Migración 2027-01-03: ida, vuelta y validación sobre el esquema ya migrado.
    for (const name of ['PJL_COV_END_REV', 'PJL_COV_END_MIG', 'PJL_COV_END_VAL']) {
      console.log(sql(profiled(byName.get(name))));
    }
    const names = units.map(u => "'" + u.name + "'").join(',');
    const raw = sql(`SET HEADING OFF FEEDBACK OFF PAGESIZE 0 LINESIZE 32767
SELECT 'COV|' || u.unit_name || '|' || d.line# || '|' || SUM(NVL(d.total_occur,0))
  FROM plsql_profiler_data d
  JOIN plsql_profiler_units u ON u.runid = d.runid AND u.unit_number = d.unit_number
  JOIN plsql_profiler_runs r ON r.runid = d.runid
 WHERE u.unit_owner = USER AND u.unit_type = 'PROCEDURE'
   AND u.unit_name IN (${names}) AND r.run_comment = '${runPrefix}' || u.unit_name
 GROUP BY u.unit_name,d.line# ORDER BY u.unit_name,d.line#;`);
    const records = [...raw.matchAll(/^\s*COV\|([A-Z0-9_]+)\|(\d+)\|(\d+)\s*$/gm)]
      .map(m => [m[1], Number(m[2]), Number(m[3])]);
    const report = xmlCoverage(units, records);
    const target = resolve(output);
    mkdirSync(dirname(target), { recursive: true });
    writeFileSync(target, report);
    console.log(`Cobertura PL/SQL registrada: ${target} (${records.length} registros de Oracle, sesión ${sessionId})`);
  } finally {
    // Solo se retiran los tres archivos temporales creados por este proceso.
    call('docker', ['exec', container, 'rm', '-f', ...['', '_rollback', '_validacion'].map(s => `${temp}/biometria${s}.sql`)]);
    call('docker', ['exec', container, 'rmdir', temp]);
  }
}

if (process.argv[1] && import.meta.url === pathToFileURL(resolve(process.argv[1])).href) {
  try { main(); } catch (error) {
    // PowerShell 5 puede interrumpir una canalización al recibir stderr y
    // truncar el diagnóstico. Publicar el texto completo y conservar exit 1.
    console.log('FALLO: ' + error.message); process.exitCode = 1;
  }
}
