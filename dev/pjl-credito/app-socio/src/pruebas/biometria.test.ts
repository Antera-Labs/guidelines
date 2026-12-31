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

    // El navegador responde sin credencial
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
    await expect(registrarBiometria('Pjl.2026')).rejects.toThrow(/no pudo activar la huella/);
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

    await expect(ingresarConBiometria('1145525752')).rejects.toThrow(/No se completó/);
  });

  // Textos que Chrome devuelve en Android: el socio nunca debe leerlos
  const CREDENTIAL_MANAGER = 'An unknown error occurred while talking to the credential manager.';
  const CANCELADA = 'The operation either timed out or was not allowed.';
  const opciones = () =>
    Response.json({
      challenge: 'YWJjZA',
      rp: { id: 'localhost', name: 'PJL' },
      user: { id: 'c29jaW8tMQ', name: '******5752', displayName: 'María' },
      pubKeyCredParams: [],
      excludeCredentials: [],
      allowCredentials: [],
    });
  it.each([
    ['NotReadableError', CREDENTIAL_MANAGER, /no pudo activar.*Puedes seguir.*con tu clave/],
    ['NotAllowedError', CANCELADA, /No se completó.*Puedes seguir.*con tu clave/],
    ['InvalidStateError', 'The user attempted to register…', /ya están activados/],
  ])('al activar, explica %s en español y no guarda nada', async (nombre, texto, esperado) => {
    const red = vi.fn().mockImplementation(() => Promise.resolve(opciones()));
    vi.stubGlobal('fetch', red);
    const create = vi.fn().mockRejectedValue(new DOMException(texto, nombre));
    Object.defineProperty(navigator, 'credentials', { configurable: true, value: { create } });
    const error = await registrarBiometria('Pjl.2026').catch((e: Error) => e.message);
    expect(error).toMatch(esperado);
    expect(error).not.toContain(texto);
    expect(red).toHaveBeenCalledOnce(); // solo se pidieron las opciones
  });

  it.each([
    ['NotReadableError', CREDENTIAL_MANAGER],
    ['NotAllowedError', CANCELADA],
  ])('al ingresar o confirmar, explica %s y ofrece seguir sin la huella', async (nombre, texto) => {
    const red = vi.fn().mockImplementation(() => Promise.resolve(opciones()));
    vi.stubGlobal('fetch', red);
    const get = vi.fn().mockRejectedValue(new DOMException(texto, nombre));
    Object.defineProperty(navigator, 'credentials', { configurable: true, value: { get } });
    await expect(ingresarConBiometria('1145525752')).rejects.toThrow(/Ingresa con tu clave\.$/);
    await expect(verificarBiometriaLopdp(3)).rejects.toThrow(/Tu autorización sigue vigente\.$/);
    expect(red).toHaveBeenCalledTimes(2); // ninguna verificación llegó al servidor
  });
});
