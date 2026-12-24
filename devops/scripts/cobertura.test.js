'use strict';

const test = require('node:test');
const assert = require('node:assert/strict');
const { resumen } = require('./cobertura.js');

test('lcov: suma los archivos de todos los reportes', () => {
  const a = 'SF:a.ts\nLF:10\nLH:9\nBRF:4\nBRH:1\nend_of_record\nSF:b.ts\nLF:10\nLH:6\nend_of_record\n';
  const b = 'SF:c.ts\nLF:20\nLH:20\nend_of_record\n';
  assert.match(resumen('app', [a, b]), /\| 87\.5 % \(35\/40\) \| 25\.0 % \(1\/4\) \|/);
});

test('JaCoCo: usa los totales del reporte, no los de cada paquete', () => {
  const xml =
    '<?xml version="1.0"?><report name="core-api"><package name="p"><counter type="LINE" missed="1" covered="1"/></package>' +
    '<counter type="BRANCH" missed="3" covered="1"/><counter type="LINE" missed="25" covered="75"/></report>';
  assert.match(resumen('core-api', [xml]), /\| 75\.0 % \(75\/100\) \| 25\.0 % \(1\/4\) \|/);
});

test('sin ramas medidas muestra un guion', () => {
  assert.match(resumen('app', ['LF:1\nLH:1\n']), /\| 100\.0 % \(1\/1\) \| — \|/);
});

test('sin reportes o vacíos: falla', () => {
  assert.throws(() => resumen('app', []), /no hay cobertura/);
  assert.throws(() => resumen('app', ['']), /no hay cobertura/);
});
