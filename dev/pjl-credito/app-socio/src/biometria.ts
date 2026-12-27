/**
 * ADR 0009 · Autenticación biométrica local multiplataforma (WebAuthn / FIDO2).
 *
 * Compatible con huella digital y reconocimiento facial del dispositivo en:
 * iOS (Face ID / Touch ID), Android (BiometricPrompt / FIDO2), Huawei (HMS / FIDO2)
 * y Poco/Xiaomi (HyperOS / MIUI). Cero plantillas biométricas salen del teléfono (Art. 25 LOPDP).
 */
import { api, type Usuario } from './api';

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

/** Registra una clave pública FIDO2 en el dispositivo del socio autenticado (exige confirmar clave actual). */
export async function registrarBiometria(clave: string): Promise<{
  idCredencial: number;
  metodoBiometrico: string;
  dispositivo: string;
}> {
  const ops = await api<OpcionesRegistroResp>('/auth/biometria/registro/opciones', {
    metodo: 'POST',
  });
  const cred = (await navigator.credentials.create({
    publicKey: {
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
    },
  })) as PublicKeyCredential | null;

  if (!cred) throw new Error('No se completó la verificación biométrica en el dispositivo.');
  const resp = cred.response as AuthenticatorAttestationResponse;
  const spki = typeof resp.getPublicKey === 'function' ? resp.getPublicKey() : null;
  if (!spki) {
    throw new Error('Tu navegador no expone la clave pública WebAuthn. Usa clave tradicional.');
  }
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
): Promise<{ token: string; expiraEn: number; usuario: Usuario }> {
  const ops = await api<OpcionesVerifResp>('/auth/biometria/verificar/opciones', {
    cuerpo: { usuario: cedula, proposito: 'LOGIN' },
  });
  const asercion = await pedirAsercion(ops);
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
  const asercion = await pedirAsercion(ops);
  return api('/auth/biometria/verificar/validar', {
    cuerpo: { ...asercion, proposito: 'CONSENTIMIENTO_LOPDP', idConsentimiento },
  });
}

async function pedirAsercion(ops: OpcionesVerifResp) {
  const cred = (await navigator.credentials.get({
    publicKey: {
      challenge: desdeB64Url(ops.challenge),
      rpId: ops.rpId,
      timeout: ops.timeout,
      userVerification: ops.userVerification,
      allowCredentials: ops.allowCredentials.map((c) => ({
        id: desdeB64Url(c.id),
        type: 'public-key',
      })),
    },
  })) as PublicKeyCredential | null;

  if (!cred) throw new Error('Verificación biométrica cancelada.');
  const resp = cred.response as AuthenticatorAssertionResponse;
  return {
    credentialId: aB64Url(cred.rawId),
    clientDataJSON: aB64Url(resp.clientDataJSON),
    authenticatorData: aB64Url(resp.authenticatorData),
    signature: aB64Url(resp.signature),
  };
}
