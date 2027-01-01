'use strict';

const test = require('node:test');
const assert = require('node:assert/strict');
const path = require('node:path');
const { RAIZ, repo, bash } = require('./pruebas-shell.js');

const SCRIPT = path.join(RAIZ, 'devops/scripts/archivos-sensibles.sh').replaceAll('\\', '/');
const revisar = (nombre) => bash([SCRIPT], { cwd: repo({ [nombre]: 'x\n' }) });

test('rechaza llaves y variables de entorno con cualquier nombre', () => {
  for (const nombre of ['contraseña.pem', 'LLAVE.PEM', 'prod.env', 'certificación/Firma.P12', 'a/.ENV']) {
    const { codigo, texto } = revisar(nombre);
    assert.equal(codigo, 1, `${nombre}: ${texto}`);
    assert.ok(texto.includes(`file=${nombre}::`), texto);
  }
});

test('permite las plantillas sin valores', () => {
  for (const nombre of ['.env.example', 'a/.env.uat.example', 'release.env.example', 'k8s/secretos.ejemplo.env', 'año.txt']) {
    const { codigo, texto } = revisar(nombre);
    assert.equal(codigo, 0, `${nombre}: ${texto}`);
  }
});
