/**
 * Certificate Pinning (SPKI SHA-256) de la app nativa del socio: validación de la configuración y opciones de la
 * biblioteca nativa (OkHttp CertificatePinner en Android, TrustKit en iOS, vía react-native-ssl-public-key-pinning).
 * Sin configuración válida la app NO se conecta: no hay modo «sin fijación».
 */
import type { FijacionCertificados } from '../../../shared/contracts/src/movil-nativa.ts';

export type ConfigFijacion = Omit<FijacionCertificados, 'dominios' | 'huellasSpkiSha256'> & {
  dominios: readonly string[];
  huellasSpkiSha256: readonly string[];
};

export interface ResultadoValidacion {
  valida: boolean;
  errores: string[];
  avisos: string[];
}

/** SHA-256 en Base64: 32 bytes → 44 caracteres terminados en «=». */
const HUELLA = /^[A-Za-z0-9+/]{43}=$/;
const DOMINIOS_PERMITIDOS = new Set(['socio.pjl-credito.coop']);
const DIA_MS = 86_400_000;

export function validarFijacion(cfg: ConfigFijacion, ahora: Date = new Date()): ResultadoValidacion {
  const errores: string[] = [];
  const avisos: string[] = [];
  if (cfg.dominios.length === 0) errores.push('Sin dominios fijados.');
  for (const d of cfg.dominios) {
    if (!DOMINIOS_PERMITIDOS.has(d)) errores.push(`Dominio no permitido para la app del socio: ${d}`);
  }
  const huellas = cfg.huellasSpkiSha256;
  if (huellas.length < 2) errores.push('Se exigen al menos dos huellas SPKI: la vigente y la de respaldo.');
  for (const h of huellas) {
    if (!HUELLA.test(h)) errores.push(`Huella SPKI SHA-256 inválida (Base64 de 32 bytes): ${h.slice(0, 12)}…`);
  }
  if (new Set(huellas).size !== huellas.length) errores.push('Huellas repetidas: la de respaldo debe ser otra clave.');
  if (cfg.tlsMinimo !== 'TLSv1.3') errores.push('El Ingress solo ofrece TLS 1.3: tlsMinimo debe ser TLSv1.3.');
  const caduca = Date.parse(cfg.caduca);
  if (Number.isNaN(caduca)) errores.push('Fecha de caducidad de la fijación inválida.');
  else if (caduca <= ahora.getTime()) errores.push('La fijación caducó: publique una versión con las huellas nuevas.');
  else if (caduca - ahora.getTime() < 30 * DIA_MS) avisos.push('La fijación caduca en menos de 30 días.');
  return { valida: errores.length === 0, errores, avisos };
}

/** Opciones de initializeSslPinning: una entrada por dominio, sin subdominios. */
export function opcionesBiblioteca(cfg: ConfigFijacion): Record<
  string,
  { includeSubdomains: boolean; publicKeyHashes: string[]; expirationDate: string }
> {
  const r = validarFijacion(cfg);
  if (!r.valida) throw new Error(`Fijación de certificados inválida: ${r.errores.join(' ')}`);
  return Object.fromEntries(
    cfg.dominios.map((d) => [
      d,
      { includeSubdomains: false, publicKeyHashes: [...cfg.huellasSpkiSha256], expirationDate: cfg.caduca.slice(0, 10) },
    ]),
  );
}
