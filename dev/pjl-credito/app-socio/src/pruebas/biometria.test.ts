import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import {
  ingresarConBiometria,
  registrarBiometria,
  revocarBiometria,
  soportaBiometria,
  verificarBiometriaLopdp,
} from '../biometria';

function bytesOf(texto: string): ArrayBuffer {
  const arr = new Uint8Array(texto.length);
  for (let i = 0; i < texto.length; i++) arr[i] = texto.charCodeAt(i);
  return arr.buffer;
}

describe('biometria (ADR 0009 WebAuthn/FIDO2)', () => {
  const fetchOrig = globalThis.fetch;

  beforeEach(() => {
    vi.restoreAllMocks();
  });

  afterEach(() => {
    globalThis.fetch = fetchOrig;
    vi.unstubAllGlobals();
  });

  it('detecta soporte WebAuthn según PublicKeyCredential y maneja errores', async () => {
    vi.stubGlobal('PublicKeyCredential', undefined);
    expect(await soportaBiometria()).toBe(false);

    vi.stubGlobal('PublicKeyCredential', {
      isUserVerifyingPlatformAuthenticatorAvailable: vi.fn().mockResolvedValue(true),
    });
    Object.defineProperty(navigator, 'credentials', {
      configurable: true,
      value: { create: vi.fn(), get: vi.fn() },
    });
    expect(await soportaBiometria()).toBe(true);

    vi.stubGlobal('PublicKeyCredential', {
      isUserVerifyingPlatformAuthenticatorAvailable: vi.fn().mockRejectedValue(new Error('nope')),
    });
    expect(await soportaBiometria()).toBe(false);
  });

  it('registra credencial WebAuthn ES256/RS256 y valida ausencia de credencial o clave pública', async () => {
    const fetchMock = vi
      .fn()
      .mockResolvedValueOnce(
        new Response(
          JSON.stringify({
            challenge: 'YWJjZA',
            rp: { id: 'localhost', name: 'PJL' },
            user: { id: 'c29jaW8tMQ', name: '******5752', displayName: 'María' },
            pubKeyCredParams: [{ type: 'public-key', alg: -7 }],
            timeout: 60000,
            attestation: 'none',
            authenticatorSelection: { userVerification: 'required' },
            excludeCredentials: [{ id: 'YWJj', type: 'public-key' }],
          }),
          { status: 200, headers: { 'Content-Type': 'application/json' } },
        ),
      )
      .mockResolvedValueOnce(
        new Response(
          JSON.stringify({
            idCredencial: 1,
            metodoBiometrico: 'WEBAUTHN_PLATAFORMA',
            dispositivo: 'Android (BiometricPrompt)',
          }),
          { status: 201, headers: { 'Content-Type': 'application/json' } },
        ),
      );
    vi.stubGlobal('fetch', fetchMock);

    const createMock = vi.fn().mockResolvedValue({
      rawId: bytesOf('cred-1'),
      response: {
        clientDataJSON: bytesOf('{"type":"webauthn.create"}'),
        getPublicKey: () => bytesOf('spki-bytes'),
        getPublicKeyAlgorithm: () => -257,
      },
    });
    Object.defineProperty(navigator, 'credentials', {
      configurable: true,
      value: { create: createMock, get: vi.fn() },
    });

    const reg = await registrarBiometria('Pjl.2026');
    expect(reg.idCredencial).toBe(1);
    expect(createMock).toHaveBeenCalledOnce();

    fetchMock.mockResolvedValueOnce(new Response(null, { status: 204 }));
    await revocarBiometria(1);

    // Error cuando el usuario cancela
    fetchMock.mockResolvedValueOnce(
      new Response(
        JSON.stringify({
          challenge: 'YWJjZA',
          rp: { id: 'localhost', name: 'PJL' },
          user: { id: 'c29jaW8tMQ', name: '******5752', displayName: 'María' },
          pubKeyCredParams: [],
          timeout: 60000,
          attestation: 'none',
          authenticatorSelection: {},
          excludeCredentials: [],
        }),
        { status: 200, headers: { 'Content-Type': 'application/json' } },
      ),
    );
    createMock.mockResolvedValueOnce(null);
    await expect(registrarBiometria('Pjl.2026')).rejects.toThrow(/No se completó/);

    // Error cuando el navegador no expone getPublicKey()
    fetchMock.mockResolvedValueOnce(
      new Response(
        JSON.stringify({
          challenge: 'YWJjZA',
          rp: { id: 'localhost', name: 'PJL' },
          user: { id: 'c29jaW8tMQ', name: '******5752', displayName: 'María' },
          pubKeyCredParams: [],
          timeout: 60000,
          attestation: 'none',
          authenticatorSelection: {},
          excludeCredentials: [],
        }),
        { status: 200, headers: { 'Content-Type': 'application/json' } },
      ),
    );
    createMock.mockResolvedValueOnce({
      rawId: bytesOf('cred-2'),
      response: { clientDataJSON: bytesOf('{}'), getPublicKey: () => null },
    });
    await expect(registrarBiometria('Pjl.2026')).rejects.toThrow(/no expone la clave pública/);
  });

  it('ejecuta ingreso biométrico, verificación LOPDP y maneja cancelación', async () => {
    const opsResp = () =>
      new Response(
        JSON.stringify({
          challenge: 'YWJjZA',
          rpId: 'localhost',
          timeout: 60000,
          userVerification: 'required',
          proposito: 'LOGIN',
          allowCredentials: [{ id: 'YWJj', type: 'public-key' }],
        }),
        { status: 200, headers: { 'Content-Type': 'application/json' } },
      );

    const fetchMock = vi
      .fn()
      .mockResolvedValueOnce(opsResp())
      .mockResolvedValueOnce(
        new Response(
          JSON.stringify({
            token: 'jwt-ok',
            expiraEn: 28800,
            usuario: { usuario: '******5752', nombre: 'María', rol: 'SOCIO' },
          }),
          { status: 200, headers: { 'Content-Type': 'application/json' } },
        ),
      )
      .mockResolvedValueOnce(opsResp())
      .mockResolvedValueOnce(
        new Response(
          JSON.stringify({ verificadoBiometria: true, metodoVerificacion: 'WEBAUTHN_PLATAFORMA' }),
          { status: 200, headers: { 'Content-Type': 'application/json' } },
        ),
      )
      .mockResolvedValueOnce(opsResp());
    vi.stubGlobal('fetch', fetchMock);

    const getMock = vi
      .fn()
      .mockResolvedValueOnce({
        rawId: bytesOf('cred-1'),
        response: {
          clientDataJSON: bytesOf('{}'),
          authenticatorData: bytesOf('auth'),
          signature: bytesOf('sig'),
        },
      })
      .mockResolvedValueOnce({
        rawId: bytesOf('cred-1'),
        response: {
          clientDataJSON: bytesOf('{}'),
          authenticatorData: bytesOf('auth'),
          signature: bytesOf('sig'),
        },
      })
      .mockResolvedValueOnce(null);
    Object.defineProperty(navigator, 'credentials', {
      configurable: true,
      value: { create: vi.fn(), get: getMock },
    });

    const login = await ingresarConBiometria('1145525752');
    expect(login.token).toBe('jwt-ok');

    const lopdp = await verificarBiometriaLopdp(10);
    expect(lopdp.verificadoBiometria).toBe(true);

    await expect(ingresarConBiometria('1145525752')).rejects.toThrow(/cancelada/);
  });
});
