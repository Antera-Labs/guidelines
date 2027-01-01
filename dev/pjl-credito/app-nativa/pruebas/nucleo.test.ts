import assert from 'node:assert/strict';
import { test } from 'node:test';
import { crearAlmacen, type Llavero } from '../src/nucleo/almacen.ts';
import { CORRELACION, crearCliente, ErrorApi } from '../src/nucleo/clienteApi.ts';
import { opcionesBiblioteca, validarFijacion, type ConfigFijacion } from '../src/nucleo/fijacion.ts';
import { cerrarSesion, iniciarSesion } from '../src/nucleo/sesion.ts';

const H1 = 'A'.repeat(43) + '=';
const H2 = 'B'.repeat(43) + '=';
const AHORA = new Date('2026-12-15T00:00:00Z');
const BUENA: ConfigFijacion = { dominios: ['socio.pjl-credito.coop'], huellasSpkiSha256: [H1, H2], tlsMinimo: 'TLSv1.3', caduca: '2027-06-30' };
const JWT = 'eyJhbGciOiJSUzI1NiJ9.eyJzdWIiOiJzb2NpbyJ9.ZmlybWE';

function llaveroMemoria(): Llavero & { valor: string | null } {
  return {
    valor: null,
    async guardar(v) { this.valor = v; },
    async leer() { return this.valor; },
    async borrar() { this.valor = null; },
  };
}

test('fijación: configuración válida produce opciones para la biblioteca nativa', () => {
  assert.deepEqual(validarFijacion(BUENA, AHORA), { valida: true, errores: [], avisos: [] });
  assert.deepEqual(opcionesBiblioteca({ ...BUENA, caduca: '2099-01-01' }), {
    'socio.pjl-credito.coop': { includeSubdomains: false, publicKeyHashes: [H1, H2], expirationDate: '2099-01-01' },
  });
});

test('fijación: rechaza una sola huella, huellas inválidas o repetidas, dominio ajeno, TLS 1.2 y caducidad', () => {
  const casos: [Partial<ConfigFijacion>, RegExp][] = [
    [{ huellasSpkiSha256: [H1] }, /al menos dos/],
    [{ huellasSpkiSha256: [H1, 'PENDIENTE-HUELLA-RESPALDO'] }, /inválida/],
    [{ huellasSpkiSha256: [H1, H1] }, /repetidas/],
    [{ dominios: ['evil.example'] }, /no permitido/],
    [{ tlsMinimo: 'TLSv1.2' as 'TLSv1.3' }, /TLS 1\.3/],
    [{ caduca: '2026-01-01' }, /caducó/],
    [{ caduca: 'PENDIENTE' }, /inválida/],
  ];
  for (const [cambio, error] of casos) {
    const r = validarFijacion({ ...BUENA, ...cambio }, AHORA);
    assert.equal(r.valida, false, JSON.stringify(cambio));
    assert.match(r.errores.join(' '), error);
  }
  assert.throws(() => opcionesBiblioteca({ ...BUENA, huellasSpkiSha256: [H1] }), /inválida/);
  assert.match(validarFijacion({ ...BUENA, caduca: '2026-12-31' }, AHORA).avisos[0] ?? '', /30 días/);
});

test('fijación: la plantilla del repositorio bloquea la app (no hay huellas inventadas)', async () => {
  const { readFile } = await import('node:fs/promises');
  const { join } = await import('node:path');
  const plantilla = JSON.parse(await readFile(join(import.meta.dirname, '../config/fijacion.ejemplo.json'), 'utf8')) as ConfigFijacion;
  assert.equal(validarFijacion(plantilla, AHORA).valida, false);
});

test('almacén: guarda solo JWT, entrega el token vigente y borra el vencido o corrupto', async () => {
  let reloj = 1_000_000;
  const llavero = llaveroMemoria();
  const a = crearAlmacen(llavero, () => reloj);
  assert.equal(a.requiereAutenticacionLocal, true);
  await assert.rejects(a.guardarToken('no-es-jwt', 60), /JWT/);
  await a.guardarToken(JWT, 60);
  assert.equal(await a.leerToken(), JWT);
  reloj += 61_000;
  assert.equal(await a.leerToken(), null);
  assert.equal(llavero.valor, null, 'el token vencido se borra del llavero');
  llavero.valor = '{corrupto';
  assert.equal(await a.leerToken(), null);
  assert.equal(llavero.valor, null);
});

function fetchFalso(respuestas: { status: number; cuerpo?: unknown }[]) {
  const llamadas: { url: string; method: string; headers: Record<string, string>; body?: string }[] = [];
  return {
    llamadas,
    fetch: async (url: string, init: { method: string; headers: Record<string, string>; body?: string }) => {
      llamadas.push({ url, ...init });
      const r = respuestas.shift() ?? { status: 500 };
      return { status: r.status, ok: r.status < 400, json: async () => r.cuerpo ?? null };
    },
  };
}

test('cliente: HTTPS obligatorio, ruta con parámetros, JWT y X-Correlation-Id compatible con core-api', async () => {
  const llavero = llaveroMemoria();
  const almacen = crearAlmacen(llavero);
  await almacen.guardarToken(JWT, 600);
  assert.throws(() => crearCliente({ base: 'http://socio.pjl-credito.coop/api/v1', fetch: fetchFalso([]).fetch, almacen, generarId: () => 'x' }), /HTTPS/);
  const f = fetchFalso([{ status: 200, cuerpo: { idSolicitud: 7 } }]);
  const llamar = crearCliente({ base: 'https://socio.pjl-credito.coop/api/v1/', fetch: f.fetch, almacen, generarId: () => '3f2b9c1e-0d4a-4c5e-9b7a-123456789abc' });
  const { datos, correlacion } = await llamar<{ idSolicitud: number }>('GET /movil/solicitudes/{id}', { id: 7 });
  assert.equal(datos.idSolicitud, 7);
  assert.match(correlacion, CORRELACION);
  assert.equal(f.llamadas[0]?.url, 'https://socio.pjl-credito.coop/api/v1/movil/solicitudes/7');
  assert.equal(f.llamadas[0]?.headers.Authorization, `Bearer ${JWT}`);
  assert.equal(f.llamadas[0]?.headers['X-Correlation-Id'], correlacion);
  await assert.rejects(llamar('GET /movil/solicitudes/{id}', {}), /parámetro de ruta/);
  const malo = crearCliente({ base: 'https://socio.pjl-credito.coop/api/v1', fetch: f.fetch, almacen, generarId: () => 'a b' });
  await assert.rejects(malo('GET /movil/inicio'), /correlación/);
});

test('cliente: 401 borra la sesión; problem+json se traduce; el fallo de red (o de la fijación) no se reintenta', async () => {
  const llavero = llaveroMemoria();
  const almacen = crearAlmacen(llavero);
  await almacen.guardarToken(JWT, 600);
  let vencida = 0;
  const f = fetchFalso([{ status: 401 }, { status: 422, cuerpo: { detail: 'Monto fuera de rango', codigo: 'VALIDACION' } }]);
  const llamar = crearCliente({ base: 'https://socio.pjl-credito.coop/api/v1', fetch: f.fetch, almacen, generarId: () => 'corr-12345678', alVencerSesion: () => vencida++ });
  await assert.rejects(llamar('GET /movil/inicio'), (e: unknown) => e instanceof ErrorApi && e.estado === 401);
  assert.equal(vencida, 1);
  assert.equal(llavero.valor, null);
  await assert.rejects(llamar('POST /movil/solicitudes', {}, { monto: 1 }), (e: unknown) =>
    e instanceof ErrorApi && e.estado === 422 && e.codigo === 'VALIDACION' && e.message === 'Monto fuera de rango');
  let intentos = 0;
  const caido = crearCliente({ base: 'https://socio.pjl-credito.coop/api/v1', fetch: async () => { intentos++; throw new TypeError('pinning'); }, almacen, generarId: () => 'corr-12345678' });
  await assert.rejects(caido('POST /movil/creditos/{id}/pagos', { id: 1 }, { monto: 10 }), (e: unknown) => e instanceof ErrorApi && e.estado === 0);
  assert.equal(intentos, 1, 'un pago nunca se reintenta');
});

test('sesión: el login usa app=movil, guarda el JWT y rechaza cuentas del personal', async () => {
  const llavero = llaveroMemoria();
  const almacen = crearAlmacen(llavero);
  const f = fetchFalso([
    { status: 200, cuerpo: { token: JWT, expiraEn: 900, usuario: { usuario: 'socio1', nombre: 'Ana', rol: 'SOCIO', agencia: 'Loja', idSocio: 5 } } },
    { status: 200, cuerpo: { token: JWT, expiraEn: 900, usuario: { usuario: 'pespinosa', nombre: 'P', rol: 'ANALISTA', agencia: 'Loja' } } },
  ]);
  const llamar = crearCliente({ base: 'https://socio.pjl-credito.coop/api/v1', fetch: f.fetch, almacen, generarId: () => 'corr-12345678' });
  const { socio, expiraEn } = await iniciarSesion(llamar, almacen, 'socio1', 'clave-de-prueba');
  assert.deepEqual([socio.idSocio, expiraEn], [5, 900]);
  assert.deepEqual(JSON.parse(f.llamadas[0]?.body ?? '{}'), { usuario: 'socio1', clave: 'clave-de-prueba', app: 'movil' });
  assert.equal(f.llamadas[0]?.headers.Authorization, undefined, 'el login no envía token');
  assert.equal(await almacen.leerToken(), JWT);
  await almacen.borrarToken();
  await assert.rejects(iniciarSesion(llamar, almacen, 'pespinosa', 'x'), (e: unknown) => e instanceof ErrorApi && e.codigo === 'ROL_NO_SOCIO');
  assert.equal(llavero.valor, null, 'una cuenta del personal no deja sesión en el dispositivo');
});

test('cerrar sesión la revoca en el servidor y borra el token aunque no haya red', async () => {
  const almacen = crearAlmacen(llaveroMemoria());
  const pedidas: string[] = [];
  const cliente = (cae: boolean) => crearCliente({
    base: 'https://socio.pjl-credito.coop/api/v1',
    fetch: async (url, init) => {
      pedidas.push(`${init.method} ${new URL(url).pathname} ${init.headers.Authorization}`);
      if (cae) throw new Error('sin red');
      return { status: 204, ok: true, json: async () => undefined };
    },
    almacen,
    generarId: () => 'corr-12345678',
  });
  for (const cae of [false, true]) {
    await almacen.guardarToken(JWT, 900);
    await cerrarSesion(cliente(cae), almacen);
    assert.equal(await almacen.leerToken(), null);
  }
  assert.deepEqual(pedidas, Array(2).fill(`POST /api/v1/auth/salir Bearer ${JWT}`));
});

test('contrato: el cliente solo compila operaciones del socio (/auth/**, /movil/**)', () => {
  const llamar = crearCliente({ base: 'https://socio.pjl-credito.coop/api/v1', fetch: fetchFalso([]).fetch, almacen: crearAlmacen(llaveroMemoria()), generarId: () => 'corr-12345678' });
  const soloTipos = () => {
    // @ts-expect-error: la bandeja del personal no es una operación del socio
    void llamar('GET /solicitudes');
    // @ts-expect-error: tampoco la cartera ni los parámetros institucionales
    void llamar('GET /cartera');
    void llamar('GET /movil/inicio');
  };
  assert.equal(typeof soloTipos, 'function'); // verificado por tsc --noEmit (npm run typecheck)
});
