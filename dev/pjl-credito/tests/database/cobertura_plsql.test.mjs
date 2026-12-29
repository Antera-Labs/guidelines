import { test } from 'node:test';
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import { describeBlock, xmlCoverage, verifySourceOutput } from './cobertura_plsql.mjs';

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
test('los nueve archivos reales son bloques únicos que se pueden mapear sin cambiar su cuerpo', () => {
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
  ];
  for (const [i, nombre] of nombres.entries()) {
    const path = `../../database/migraciones/${nombre}.sql`;
    const source = readFileSync(new URL(path, import.meta.url), 'utf8');
    const actual = describeBlock(`PJL_COV_${i}`, path, source);
    assert.equal(actual.body.length, actual.lastLine - actual.offset - 1);
    assert.match(actual.body.join('\n'), /END;/);
  }
});
