import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { App, cerrarApps, fallo } from './soporte';

const SESION = 'pjl.movil.sesion';
const INICIO = {
  socio: { nombres: 'Luz', apellidos: 'Prueba', numeroSocio: '1', agencia: 'Matriz' },
  cuentas: [{ numero: '2201000001', tipo: 'AHORRO_VISTA', nombre: 'Ahorro', saldo: 300 }],
  creditos: [],
  solicitudes: [],
  consentimiento: null,
  avisos: [],
};
const YO = { ingresoAnterior: '2026-12-30T10:15:00', claveVence: '2999-01-01T00:00:00' };
const AVISOS = [
  {
    idAviso: 2,
    tipo: 'PAGO',
    resultado: 'RECHAZADO',
    referencia: 'APP-9',
    monto: 112,
    ocurrido: '2026-12-31T09:00:00',
    leido: false,
  },
  {
    idAviso: 1,
    tipo: 'INGRESO',
    resultado: 'REALIZADO',
    referencia: 'ING-1',
    monto: null,
    ocurrido: '2026-12-30T10:15:00',
    leido: true,
  },
];
const BASE = {
  'GET /movil/inicio': INICIO,
  'GET /auth/yo': YO,
  'GET /movil/avisos': AVISOS,
  'GET /auth/demo': fallo(404),
};

beforeEach(() => sessionStorage.clear());
afterEach(async () => {
  await cerrarApps();
  vi.unstubAllGlobals();
});

describe('avisos', () => {
  it('el inicio muestra el ingreso anterior y los avisos sin leer', async () => {
    const app = await App.abrir('/', BASE);
    await app.ver('Tu ingreso anterior: 30 dic');
    await app.ver('1 sin leer');
  });

  it.each([
    ['CONTACTO', 'Cambio de contacto'],
    ['AUTORIZACION', 'Autorización de datos'],
    ['PEDIDO', 'Pedido sobre tus datos'],
  ])('el aviso %s se lee como «%s»', async (tipo, titulo) => {
    const app = await App.abrir('/avisos', {
      ...BASE,
      'GET /movil/avisos': [{ ...AVISOS[1], tipo }],
    });
    await app.ver(titulo);
  });

  it('la bandeja lista los avisos y los marca como leídos', async () => {
    const app = await App.abrir('/avisos', { ...BASE, 'PUT /movil/avisos/leidos': {} });
    await app.ver('Pago rechazado');
    expect(app.texto).toContain('$112.00');
    expect(app.texto).toContain('APP-9');
    expect(app.texto).toContain('Ingreso a tu cuenta');
    expect(app.raiz.querySelectorAll('.nuevo')).toHaveLength(1);
    app.respuestas['GET /movil/avisos'] = AVISOS.map((a) => ({ ...a, leido: true }));
    await app.pulsar('Marcar como leídos');
    expect(app.veces('PUT /movil/avisos/leidos')).toBe(1);
    await vi.waitFor(() => expect(app.raiz.querySelectorAll('.nuevo')).toHaveLength(0));
  });
});

describe('cambio de clave', () => {
  it('cambia la clave y sigue con la sesión nueva', async () => {
    const app = await App.abrir('/clave', {
      ...BASE,
      'POST /auth/clave': fallo(422, 'La clave actual no es correcta.'),
    });
    await app.llenar('Clave actual', 'Anterior-2025');
    await app.llenar('Clave nueva', 'Lorente-Segura-2026');
    await app.llenar('Repite', 'Otra-2026-distinta');
    await app.pulsar('Guardar clave');
    await app.ver('Las claves no coinciden.');
    expect(app.veces('POST /auth/clave')).toBe(0);
    await app.llenar('Repite', 'Lorente-Segura-2026');
    await app.pulsar('Guardar clave');
    await app.ver('La clave actual no es correcta.');
    app.respuestas['POST /auth/clave'] = { token: 'renovado', expiraEn: 900 };
    await app.pulsar('Guardar clave');
    await app.ver('Cambiaste tu clave.');
    expect(app.enviada('POST /auth/clave').cuerpo).toEqual({
      claveActual: 'Anterior-2025',
      claveNueva: 'Lorente-Segura-2026',
    });
    expect(JSON.parse(sessionStorage.getItem(SESION)!).token).toBe('renovado');
    expect(location.pathname).toBe('/');
  });

  it('al ingresar con la clave vencida pide cambiarla y no deja ir a otra pantalla', async () => {
    const app = await App.abrir(
      '/ingreso',
      {
        ...BASE,
        'POST /auth/login': {
          token: 'vencida',
          expiraEn: 900,
          usuario: { nombre: 'Luz' },
          debeCambiarClave: true,
        },
      },
      false,
    );
    await app.llenar('Cédula', '1100000007');
    await app.llenar('Clave', 'x');
    await app.pulsar('Ingresar');
    await app.ver('Tu clave venció');
    await app.pulsar('Perfil');
    await vi.waitFor(() => expect(location.pathname).toBe('/clave'));
    await app.ver('Tu clave venció');
  });

  it('una clave que venció con la sesión abierta también lleva a cambiarla', async () => {
    const app = await App.abrir('/', {
      ...BASE,
      'GET /movil/inicio': fallo(403, 'Tu clave venció.', 'CLAVE_VENCIDA'),
    });
    await app.ver('Tu clave venció');
    expect(location.pathname).toBe('/clave');
  });
});

describe('pago con mora', () => {
  it('con el saldo justo se puede pagar, y una cuota parcial con mora cuenta como vencida', async () => {
    const app = await App.abrir('/creditos/5', {
      ...BASE,
      'GET /movil/inicio': {
        ...INICIO,
        cuentas: [
          { numero: '1', tipo: 'AHORRO_VISTA', nombre: 'Cerrada', saldo: 0, estado: 'CERRADA' },
          { numero: '2', tipo: 'AHORRO_VISTA', nombre: 'Ahorro', saldo: 200.3, estado: 'ACTIVA' },
        ],
      },
      'GET /movil/creditos/5': {
        idCredito: 5,
        numeroOperacion: 'OP-5',
        producto: 'Consumo',
        plazoMeses: 12,
        cuotasPagadas: 0,
        estado: 'VIGENTE',
        pagos: [],
        tabla: [
          { idCuota: 1, numero: 1, estado: 'VENCIDA', pendiente: 100.1, moraPendiente: 0.1 },
          { idCuota: 2, numero: 2, estado: 'PARCIAL', pendiente: 100.2, moraPendiente: 0.2 },
          { idCuota: 3, numero: 3, estado: 'PENDIENTE', pendiente: 100, moraPendiente: 0 },
        ],
      },
    });
    await app.pulsar('Pagar cuota');
    await app.ver('Pagar $200.30');
    expect(document.body.textContent).not.toContain('no alcanza');
  });

  it('suma la mora al pago sugerido y la muestra aparte', async () => {
    const app = await App.abrir('/creditos/5', {
      ...BASE,
      'GET /movil/creditos/5': {
        idCredito: 5,
        numeroOperacion: 'OP-5',
        producto: 'Consumo',
        plazoMeses: 12,
        cuotasPagadas: 1,
        estado: 'VIGENTE',
        pagos: [],
        tabla: [
          { idCuota: 2, numero: 2, estado: 'VENCIDA', pendiente: 101.14, moraPendiente: 1.14 },
        ],
      },
    });
    await app.pulsar('Pagar cuota');
    await app.ver('Interés de mora $1.14');
    await app.ver('Pagar $101.14');
  });
});
