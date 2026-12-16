#!/usr/bin/env node
/**
 * Calcula huellas SPKI SHA-256 (Base64) para la fijación de certificados de la app nativa y comprueba un servidor.
 *   node herramientas/huella-spki.mjs --cert vigente.pem --respaldo respaldo.pem --caduca 2027-06-30
 *   node herramientas/huella-spki.mjs --host socio.pjl-credito.coop --puerto 18443 --conectar 127.0.0.1 \
 *        --respaldo respaldo.pem --caduca 2027-06-30          # TLS 1.3 obligatorio; imprime config/fijacion.json
 * La huella de respaldo es la de una clave guardada fuera de línea: sin ella no hay configuración válida.
 */
import { createHash, X509Certificate } from 'node:crypto';
import { readFileSync } from 'node:fs';
import { connect } from 'node:tls';
import { fileURLToPath } from 'node:url';

export function huellaDeClave(clavePublica) {
  return createHash('sha256').update(clavePublica.export({ type: 'spki', format: 'der' })).digest('base64');
}

export function huellaDeCertificado(pem) {
  return huellaDeClave(new X509Certificate(pem).publicKey);
}

/** Conecta solo con TLS 1.3 y devuelve la huella del certificado hoja que presenta el servidor. */
export function huellaDeServidor(host, puerto, conectar = host, confiar = false) {
  return new Promise((resolver, rechazar) => {
    const s = connect({ host: conectar, port: puerto, servername: host, minVersion: 'TLSv1.3', rejectUnauthorized: !confiar });
    s.once('secureConnect', () => {
      const cert = s.getPeerX509Certificate();
      const r = { huella: huellaDeClave(cert.publicKey), protocolo: s.getProtocol(), sujeto: cert.subject, vence: cert.validTo };
      s.end();
      resolver(r);
    });
    s.once('error', rechazar);
    s.setTimeout(10_000, () => s.destroy(new Error('Tiempo agotado')));
  });
}

/** Comprobación equivalente a la de la biblioteca nativa: la hoja debe coincidir con alguna huella fijada. */
export async function verificarFijacion(host, puerto, huellas, conectar = host, confiar = false) {
  const r = await huellaDeServidor(host, puerto, conectar, confiar);
  return { ...r, aceptado: huellas.includes(r.huella) };
}

function argumentos(argv) {
  const a = {};
  for (let i = 0; i < argv.length; i += 2) a[argv[i].replace(/^--/, '')] = argv[i + 1];
  return a;
}

if (process.argv[1] === fileURLToPath(import.meta.url)) {
  const a = argumentos(process.argv.slice(2));
  if (!a.respaldo || !a.caduca || (!a.cert && !a.host)) {
    console.error('Uso: --cert <pem> | --host <h> --puerto <p> [--conectar <ip>] [--confiar si]   --respaldo <pem> --caduca <AAAA-MM-DD>');
    process.exit(2);
  }
  const vigente = a.cert
    ? { huella: huellaDeCertificado(readFileSync(a.cert)), protocolo: '(archivo)' }
    : await huellaDeServidor(a.host, Number(a.puerto), a.conectar ?? a.host, a.confiar === 'si');
  const respaldo = huellaDeCertificado(readFileSync(a.respaldo));
  console.error(`Huella vigente ${vigente.huella} (${vigente.protocolo}) · respaldo ${respaldo}`);
  console.log(JSON.stringify({ dominios: [a.host ?? 'socio.pjl-credito.coop'], huellasSpkiSha256: [vigente.huella, respaldo],
                               tlsMinimo: 'TLSv1.3', caduca: a.caduca }, null, 2));
}
