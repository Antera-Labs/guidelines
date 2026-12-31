import { test } from 'node:test';
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import { describeBlock, describeBlocks, xmlCoverage, verifySourceOutput } from './cobertura_plsql.mjs';

const sql = '-- comentario\r\nWHENEVER SQLERROR EXIT SQL.SQLCODE\r\nDECLARE\r\n  n NUMBER;\r\nBEGIN\r\n  n := 1;\r\nEND;\r\n/\r\nPROMPT OK\r\n';
const unit = describeBlock('PJL_COV_TEST', 'dev/producto/a.sql', sql);

test('conserva todas las líneas del bloque y su desplazamiento original', () => {
  assert.equal(unit.offset, 2);
  assert.equal(unit.lastLine, 7);
  assert.equal(unit.ddl, 'CREATE PROCEDURE PJL_COV_TEST AUTHID CURRENT_USER AS\n  n NUMBER;\nBEGIN\n  n := 1;\nEND;\n/');
});

test('convierte únicamente hits reales del perfilador con el número de línea original', () => {
  // Estos registros son de prueba unitaria del conversor, nunca se importan en Sonar.
  const xml = xmlCoverage([unit], [
    ['PJL_COV_TEST', 1, 1],
    ['PJL_COV_TEST', 4, 0],
    ['PJL_COV_TEST', 4, 3],
    ['PJL_COV_TEST', 5, 0],
  ]);
  assert.match(xml, /<lineToCover lineNumber="6" covered="true"\/>/);
  assert.match(xml, /<lineToCover lineNumber="7" covered="false"\/>/);
  assert.doesNotMatch(xml, /lineNumber="3"|lineNumber="4"|lineNumber="5"/);
});

test('no genera evidencia cuando la unidad no se ejecutó o el mapeo no coincide', () => {
  assert.throws(() => xmlCoverage([unit], [['PJL_COV_TEST', 4, 0]]), /No hay líneas ejecutadas/);
  assert.throws(() => xmlCoverage([unit], [['PJL_COV_TEST', 8, 1]]), /fuera del código/);
  assert.throws(() => xmlCoverage([unit], [['OTRA_UNIDAD', 4, 1]]), /fuera del código/);
  assert.throws(() => describeBlock('PJL_COV_TEST', 'a.sql', sql + 'DELETE FROM tb_socio;'), /no reconocido/);
});

test('USER_SOURCE con SET TAB OFF conserva la sangría, y rechaza cambios de formato o código', () => {
  const salida = ['SRC|1|PROCEDURE PJL_COV_TEST AUTHID CURRENT_USER AS',
    ...unit.body.map((line, i) => `SRC|${i + 2}|${line}`)].join('\n');
  assert.doesNotThrow(() => verifySourceOutput(unit, salida));
  assert.throws(() => verifySourceOutput(unit, salida.replace('  n := 1;', '\tn := 1;')), /No coincide/);
  assert.throws(() => verifySourceOutput(unit, salida.replace('n := 1;', 'n := 2;')), /No coincide/);
});
test('los quince archivos reales son bloques únicos que se pueden mapear sin cambiar su cuerpo', () => {
  const nombres = [
    '2026-12-26_biometria_webauthn_dactilar',
    '2026-12-26_biometria_webauthn_dactilar_rollback',
    '2026-12-26_biometria_webauthn_dactilar_validacion',
    '2026-12-14_sad_v2_1_0_validacion',
    '2026-12-14_parametros_y_bandeja_validacion',
    '2026-12-15_reporte_diario_validacion',
    '2026-12-28_sin_hash_dactilar_rollback',
    '2026-12-28_sin_hash_dactilar',
    '2026-12-28_sin_hash_dactilar_validacion',
    '2026-12-30_operaciones_core_y_sesion',
    '2026-12-30_operaciones_core_y_sesion_rollback',
    '2026-12-30_operaciones_core_y_sesion_validacion',
    '2026-12-31_cartera_avisos_y_decision',
    '2026-12-31_cartera_avisos_y_decision_rollback',
    '2026-12-31_cartera_avisos_y_decision_validacion',
  ];
  for (const [i, nombre] of nombres.entries()) {
    const path = `../../database/migraciones/${nombre}.sql`;
    const source = readFileSync(new URL(path, import.meta.url), 'utf8');
    const actual = describeBlock(`PJL_COV_${i}`, path, source);
    assert.equal(actual.body.length, actual.lastLine - actual.offset - 1);
    assert.match(actual.body.join('\n'), /END;/);
  }
});

test('describeBlocks soporta múltiples bloques PL/SQL y fusiona la cobertura por archivo', () => {
  const multi = '-- encabezado\nWHENEVER SQLERROR EXIT SQL.SQLCODE\nDECLARE\n  a NUMBER;\nBEGIN\n  a := 1;\nEND;\n/\nDECLARE\n  b NUMBER;\nBEGIN\n  b := 2;\nEND;\n/\nPROMPT OK\n';
  const units = describeBlocks('PJL_COV_MULTI', 'dev/producto/multi.sql', multi);
  assert.equal(units.length, 2);
  assert.equal(units[0].name, 'PJL_COV_MULTI_1');
  assert.equal(units[1].name, 'PJL_COV_MULTI_2');
  const xml = xmlCoverage(units, [
    ['PJL_COV_MULTI_1', 4, 1],
    ['PJL_COV_MULTI_2', 4, 2],
  ]);
  assert.equal(xml.match(/<file path="dev\/producto\/multi\.sql">/g)?.length, 1);
  assert.match(xml, /<lineToCover lineNumber="6" covered="true"\/>/);
  assert.match(xml, /<lineToCover lineNumber="12" covered="true"\/>/);
});

test('la migración 2026-12-29 se descompone en dos bloques y sus scripts auxiliares en uno', () => {
  const mig = readFileSync(new URL('../../database/migraciones/2026-12-29_validaciones_datos_y_cobranza.sql', import.meta.url), 'utf8');
  const rev = readFileSync(new URL('../../database/migraciones/2026-12-29_validaciones_datos_y_cobranza_rollback.sql', import.meta.url), 'utf8');
  const val = readFileSync(new URL('../../database/migraciones/2026-12-29_validaciones_datos_y_cobranza_validacion.sql', import.meta.url), 'utf8');
  assert.equal(describeBlocks('PJL_COV_VAL_MIG', 'mig.sql', mig).length, 2);
  assert.equal(describeBlocks('PJL_COV_VAL_REV', 'rev.sql', rev).length, 1);
  assert.equal(describeBlocks('PJL_COV_VAL_VAL', 'val.sql', val).length, 1);
});
