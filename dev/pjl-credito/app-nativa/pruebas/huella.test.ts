/**
 * Huella SPKI y verificación de la fijación contra un servidor TLS 1.3 local (certificados desechables generados con
 * openssl en un directorio temporal). Compara con la receta estándar de openssl y prueba el rechazo de un certificado
 * ajeno y de TLS 1.2.
 */
import assert from 'node:assert/strict';
import { execFileSync } from 'node:child_process';
import { mkdtempSync, readFileSync, rmSync } from 'node:fs';
import { createServer } from 'node:https';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import { after, before, test } from 'node:test';
import { construirFijacion, huellaDeCertificado, huellaDeServidor, verificarFijacion } from '../herramientas/huella-spki.mjs';

const dir = mkdtempSync(join(tmpdir(), 'pjl-fijacion-'));
const HOST = 'socio.pjl-credito.coop';
function certificado(nombre: string): { cert: Buffer; key: Buffer } {
  execFileSync('openssl', ['req', '-x509', '-newkey', 'ec', '-pkeyopt', 'ec_paramgen_curve:P-256', '-nodes', '-days', '2',
    '-subj', `/CN=${HOST}`, '-addext', `subjectAltName=DNS:${HOST}`,
    '-keyout', join(dir, `${nombre}.key`), '-out', join(dir, `${nombre}.pem`)], { stdio: 'ignore' });
  return { cert: readFileSync(join(dir, `${nombre}.pem`)), key: readFileSync(join(dir, `${nombre}.key`)) };
}
function recetaOpenssl(nombre: string): string {
  const pub = execFileSync('openssl', ['x509', '-in', join(dir, `${nombre}.pem`), '-pubkey', '-noout']);
  const der = execFileSync('openssl', ['pkey', '-pubin', '-outform', 'der'], { input: pub });
  return execFileSync('openssl', ['dgst', '-sha256', '-binary'], { input: der }).toString('base64');
}

const vigente = certificado('vigente');
const respaldo = certificado('respaldo');
const ajeno = certificado('ajeno');
const servidores: ReturnType<typeof createServer>[] = [];
const puertos: Record<string, number> = {};

function levantar(nombre: string, cred: { cert: Buffer; key: Buffer }, maxVersion: 'TLSv1.3' | 'TLSv1.2'): Promise<void> {
  const s = createServer({ ...cred, minVersion: maxVersion, maxVersion }, (_, r) => r.end('ok'));
  servidores.push(s);
  return new Promise((ok) => s.listen(0, '127.0.0.1', () => { puertos[nombre] = (s.address() as { port: number }).port; ok(); }));
}

before(async () => {
  await levantar('vigente', vigente, 'TLSv1.3');
  await levantar('ajeno', ajeno, 'TLSv1.3');
  await levantar('tls12', vigente, 'TLSv1.2');
});
after(() => {
  servidores.forEach((s) => s.close());
  rmSync(dir, { recursive: true, force: true });
});

test('la huella SPKI coincide con la receta de openssl (x509 -pubkey | pkey -outform der | sha256 | base64)', () => {
  for (const n of ['vigente', 'respaldo', 'ajeno']) assert.equal(huellaDeCertificado(readFileSync(join(dir, `${n}.pem`))), recetaOpenssl(n));
  assert.match(huellaDeCertificado(vigente.cert), /^[A-Za-z0-9+/]{43}=$/);
});

test('servidor con la clave fijada: TLS 1.3 y conexión aceptada', async () => {
  const huellas = [huellaDeCertificado(vigente.cert), huellaDeCertificado(respaldo.cert)];
  const r = await verificarFijacion(HOST, puertos.vigente!, huellas, '127.0.0.1', true);
  assert.equal(r.protocolo, 'TLSv1.3');
  assert.equal(r.aceptado, true);
});

test('servidor con otra clave (aunque el nombre coincida): la fijación lo rechaza', async () => {
  const huellas = [huellaDeCertificado(vigente.cert), huellaDeCertificado(respaldo.cert)];
  const r = await verificarFijacion(HOST, puertos.ajeno!, huellas, '127.0.0.1', true);
  assert.equal(r.aceptado, false);
});

test('un servidor que solo ofrece TLS 1.2 no llega a negociar', async () => {
  await assert.rejects(huellaDeServidor(HOST, puertos.tls12!, '127.0.0.1', true));
});

test('construirFijacion acepta una configuración válida y rechaza errores comunes', () => {
  const h1 = huellaDeCertificado(vigente.cert);
  const h2 = huellaDeCertificado(respaldo.cert);
  const ahora = new Date('2026-12-31T00:00:00Z');
  const cfg = construirFijacion({ host: HOST, vigente: h1, respaldo: h2, caduca: '2027-06-30', ahora });
  assert.deepEqual(cfg, { dominios: [HOST], huellasSpkiSha256: [h1, h2], tlsMinimo: 'TLSv1.3', caduca: '2027-06-30' });
  assert.throws(() => construirFijacion({ host: HOST, vigente: h1, respaldo: h1, caduca: '2027-06-30', ahora }), /repetidas/);
  assert.throws(() => construirFijacion({ host: HOST, vigente: h1, respaldo: h2, caduca: '2026-12-30', ahora }), /posterior/);
  assert.throws(() => construirFijacion({ host: HOST, vigente: h1, respaldo: h2, caduca: '2027-02-30', ahora }), /inválida/);
  assert.throws(() => construirFijacion({ host: 'otro.example.com', vigente: h1, respaldo: h2, caduca: '2027-06-30', ahora }), /Dominio no permitido/);
  assert.throws(() => construirFijacion({ host: HOST, vigente: 'mala', respaldo: h2, caduca: '2027-06-30', ahora }), /Huella/);
});
