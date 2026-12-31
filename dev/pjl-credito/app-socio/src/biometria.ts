/**
 * ADR 0009 · Autenticación biométrica local multiplataforma (WebAuthn / FIDO2).
 *
 * Compatible con huella digital y reconocimiento facial del dispositivo en:
 * iOS (Face ID / Touch ID), Android (BiometricPrompt / FIDO2), Huawei (HMS / FIDO2)
 * y Poco/Xiaomi (HyperOS / MIUI). Cero plantillas biométricas salen del teléfono (Art. 25 LOPDP).
 */
import { api, ErrorApi, type Usuario } from './api';
import type { SegundoFactor } from './contratos';

interface OpcionesRegistroResp {
  challenge: string;
  rp: { id: string; name: string };
  user: { id: string; name: string; displayName: string };
  pubKeyCredParams: PublicKeyCredentialParameters[];
  timeout: number;
  attestation: AttestationConveyancePreference;
  authenticatorSelection: AuthenticatorSelectionCriteria;
  excludeCredentials: { id: string; type: 'public-key' }[];
}

interface OpcionesVerifResp {
  challenge: string;
  rpId: string;
  timeout: number;
  userVerification: UserVerificationRequirement;
  proposito: string;
  allowCredentials: { id: string; type: 'public-key' }[];
}

function desdeB64Url(valor: string): Uint8Array<ArrayBuffer> {
  const limpio = valor.replace(/-/g, '+').replace(/_/g, '/');
  const pad = '='.repeat((4 - (limpio.length % 4)) % 4);
  const bin = atob(limpio + pad);
  const buf = new ArrayBuffer(bin.length);
  const bytes = new Uint8Array(buf);
  for (let i = 0; i < bin.length; i++) bytes[i] = bin.charCodeAt(i);
  return bytes;
}

function aB64Url(datos: ArrayBuffer | Uint8Array): string {
  const bytes = datos instanceof Uint8Array ? datos : new Uint8Array(datos);
  let bin = '';
  for (let i = 0; i < bytes.length; i++) bin += String.fromCharCode(bytes[i]);
  return btoa(bin).replaceAll('+', '-').replaceAll('/', '_').replaceAll('=', '');
}

/** Comprueba si el navegador y dispositivo admiten WebAuthn/FIDO2 con sensor local (huella/rostro). */
export async function soportaBiometria(): Promise<boolean> {
  if (typeof window === 'undefined' || !window.PublicKeyCredential || !navigator.credentials) {
    return false;
  }
  try {
    return await PublicKeyCredential.isUserVerifyingPlatformAuthenticatorAvailable();
  } catch {
    return false;
  }
}

function detectarDispositivo(): string {
  const ua = navigator.userAgent || '';
  if (/iPhone|iPad/i.test(ua)) return 'iOS (Face ID / Touch ID)';
  if (/Huawei|HMSCore|HarmonyOS/i.test(ua)) return 'Huawei (HMS Biometría)';
  if (/Xiaomi|POCO|Redmi|MIUI/i.test(ua)) return 'Xiaomi/Poco (HyperOS/MIUI)';
  if (/Android/i.test(ua)) return 'Android (BiometricPrompt)';
  return 'Navegador con sensor local';
}

/**
 * Usa el sensor del dispositivo. El navegador describe sus fallos en inglés y con detalles técnicos («…talking to the
 * credential manager»): aquí se explican al socio, junto con la forma de continuar sin la huella.
 */
async function usarSensor(
  pedir: () => Promise<Credential | null>,
  fallo: string,
  alternativa: string,
): Promise<PublicKeyCredential> {
  let nombre = 'NotAllowedError';
  try {
    const cred = await pedir();
    if (cred) return cred as PublicKeyCredential;
  } catch (e) {
    nombre = (e as DOMException).name;
  }
  if (nombre === 'InvalidStateError') {
    throw new Error('La huella o el rostro ya están activados en este dispositivo.');
  }
  // El navegador no distingue entre cancelar, dejar pasar el tiempo y no tener una clave guardada
  const cancelada = nombre === 'NotAllowedError' || nombre === 'AbortError';
  const motivo = cancelada ? 'No se completó la lectura de tu huella o rostro.' : fallo;
  throw new Error(`${motivo} ${alternativa}`);
}

const NO_ACTIVA =
  'Este dispositivo no pudo activar la huella o el rostro. Revisa en sus ajustes que tenga un administrador de contraseñas activo.';
const SIGUE_CON_CLAVE = 'Puedes seguir ingresando con tu clave.';

/** Registra una clave pública FIDO2 en el dispositivo del socio autenticado (exige confirmar clave actual). */
export async function registrarBiometria(clave: string): Promise<{
  idCredencial: number;
  metodoBiometrico: string;
  dispositivo: string;
}> {
  const ops = await api<OpcionesRegistroResp>('/auth/biometria/registro/opciones', {
    metodo: 'POST',
  });
  const publicKey: PublicKeyCredentialCreationOptions = {
    challenge: desdeB64Url(ops.challenge),
    rp: ops.rp,
    user: {
      id: desdeB64Url(ops.user.id),
      name: ops.user.name,
      displayName: ops.user.displayName,
    },
    pubKeyCredParams: ops.pubKeyCredParams,
    timeout: ops.timeout,
    attestation: ops.attestation,
    authenticatorSelection: ops.authenticatorSelection,
    excludeCredentials: ops.excludeCredentials.map((c) => ({
      id: desdeB64Url(c.id),
      type: 'public-key',
    })),
  };
  const cred = await usarSensor(
    () => navigator.credentials.create({ publicKey }),
    NO_ACTIVA,
    SIGUE_CON_CLAVE,
  );
  const resp = cred.response as AuthenticatorAttestationResponse;
  const spki = typeof resp.getPublicKey === 'function' ? resp.getPublicKey() : null;
  if (!spki) throw new Error(`${NO_ACTIVA} ${SIGUE_CON_CLAVE}`);
  const algCode =
    typeof resp.getPublicKeyAlgorithm === 'function' ? resp.getPublicKeyAlgorithm() : -7;
  const algoritmo = algCode === -257 ? 'RS256' : 'ES256';
  const dispositivo = detectarDispositivo();

  return api('/auth/biometria/registro/verificar', {
    cuerpo: {
      clave,
      credentialId: aB64Url(cred.rawId),
      clavePublica: aB64Url(spki),
      algoritmo,
      clientDataJSON: aB64Url(resp.clientDataJSON),
      metodoBiometrico: 'WEBAUTHN_PLATAFORMA',
      dispositivo,
    },
  });
}

/** Da de baja una credencial biométrica propia del socio autenticado. */
export async function revocarBiometria(idCredencial: number): Promise<void> {
  await api(`/auth/biometria/credenciales/${idCredencial}`, { metodo: 'DELETE' });
}

/** Ingresa a la app del socio mediante huella digital o reconocimiento facial. */
export async function ingresarConBiometria(
  cedula: string,
): Promise<{ token: string; expiraEn: number; usuario: Usuario; ingresoAnterior?: string | null }> {
  const ops = await api<OpcionesVerifResp>('/auth/biometria/verificar/opciones', {
    cuerpo: { usuario: cedula, proposito: 'LOGIN' },
  });
  const asercion = await pedirAsercion(ops, 'Ingresa con tu clave.');
  return api('/auth/biometria/verificar/validar', {
    cuerpo: { ...asercion, proposito: 'LOGIN' },
  });
}

/** Verificación biométrica step-up única al confirmar el consentimiento LOPDP vigente (CU-1.3). */
export async function verificarBiometriaLopdp(
  idConsentimiento?: number,
): Promise<{ verificadoBiometria: boolean; metodoVerificacion: string }> {
  const ops = await api<OpcionesVerifResp>('/auth/biometria/verificar/opciones', {
    cuerpo: { proposito: 'CONSENTIMIENTO_LOPDP' },
  });
  const asercion = await pedirAsercion(ops, 'Tu autorización sigue vigente.');
  return api('/auth/biometria/verificar/validar', {
    cuerpo: { ...asercion, proposito: 'CONSENTIMIENTO_LOPDP', idConsentimiento },
  });
}

/** No se obtuvo el segundo factor: la operación no se hizo. Con `activar`, el socio aún no tiene huella o rostro. */
export class ErrorSegundoFactor extends Error {
  constructor(
    mensaje: string,
    readonly activar = false,
  ) {
    super(mensaje);
  }
}
export interface Transaccion {
  operacion: 'PAGO' | 'ACEPTACION';
  /** Id del crédito o de la solicitud. */
  referencia: number;
  monto: number;
}
export const exigeSegundoFactor = (e: unknown) =>
  e instanceof ErrorApi && e.codigo === 'SEGUNDO_FACTOR_REQUERIDO';

/**
 * Envía una operación y, solo si el servidor exige el segundo factor, pide la huella o el rostro y la envía otra vez.
 * El servidor liga la lectura a esta operación, su referencia y su monto.
 */
export async function conSegundoFactor<T>(
  transaccion: Transaccion,
  enviar: (segundoFactor?: SegundoFactor) => Promise<T>,
): Promise<T> {
  try {
    return await enviar();
  } catch (e) {
    if (!exigeSegundoFactor(e)) throw e;
  }
  return enviar(await pedirSegundoFactor(transaccion));
}

async function pedirSegundoFactor(t: Transaccion): Promise<SegundoFactor> {
  const pago = t.operacion === 'PAGO';
  const nada = pago ? 'No hicimos ningún cobro.' : 'No registramos tu respuesta.';
  const otra = pago ? 'También puedes pagar en una agencia.' : 'También puedes ir a tu agencia.';
  if (!(await soportaBiometria()))
    throw new ErrorSegundoFactor(
      `${nada} Este dispositivo no tiene huella o rostro para confirmar. Usa el teléfono donde los activaste. ${otra}`,
    );
  const sinActivar = () =>
    new ErrorSegundoFactor(
      `${nada} Para confirmar necesitas tu huella o rostro. Activa tu huella o rostro en Perfil y vuelve a intentar. ${otra}`,
      true,
    );
  try {
    const { idReto, opciones } = await api<{ idReto: string; opciones: OpcionesVerifResp }>(
      '/auth/biometria/transaccion/opciones',
      { cuerpo: t },
    );
    if (!opciones.allowCredentials.length) throw sinActivar();
    return { idReto, asercion: await pedirAsercion(opciones, `${nada} Intenta de nuevo. ${otra}`) };
  } catch (e) {
    if (e instanceof ErrorSegundoFactor) throw e;
    if (exigeSegundoFactor(e)) throw sinActivar();
    const motivo = e instanceof Error ? e.message : 'No pudimos confirmar que eres tú.';
    throw new ErrorSegundoFactor(motivo.includes(nada) ? motivo : `${motivo} ${nada}`);
  }
}

async function pedirAsercion(ops: OpcionesVerifResp, alternativa: string) {
  const publicKey: PublicKeyCredentialRequestOptions = {
    challenge: desdeB64Url(ops.challenge),
    rpId: ops.rpId,
    timeout: ops.timeout,
    userVerification: ops.userVerification,
    allowCredentials: ops.allowCredentials.map((c) => ({
      id: desdeB64Url(c.id),
      type: 'public-key',
    })),
  };
  const cred = await usarSensor(
    () => navigator.credentials.get({ publicKey }),
    'Este dispositivo no pudo leer tu huella o rostro.',
    alternativa,
  );
  const resp = cred.response as AuthenticatorAssertionResponse;
  return {
    credentialId: aB64Url(cred.rawId),
    clientDataJSON: aB64Url(resp.clientDataJSON),
    authenticatorData: aB64Url(resp.authenticatorData),
    signature: aB64Url(resp.signature),
  };
}
