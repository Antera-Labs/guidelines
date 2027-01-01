import { beforeEach, describe, expect, it } from 'vitest';
import { HttpErrorResponse, HttpHeaders } from '@angular/common/http';
import { Rol, mensajeError } from '../nucleo/api';
import { Pantalla, fallo } from '../../pruebas/soporte';

beforeEach(() => sessionStorage.clear());

const credito = (cambios: Record<string, unknown> = {}) => ({
  numeroOperacion: 'OP-7',
  estado: 'VIGENTE',
  socio: 'Luz Prueba',
  monto: 1000,
  plazoMeses: 3,
  cuotaMensual: 350,
  diasMora: 12,
  faseCobranza: 'TEMPRANA',
  tabla: [
    { idCuota: 1, numero: 1, estado: 'PAGADA' },
    { idCuota: 2, numero: 2, estado: 'VENCIDA', diasAtraso: 12, pendiente: 350.456 },
    { idCuota: 3, numero: 3, estado: 'PARCIAL' },
    { idCuota: 4, numero: 4, estado: 'PENDIENTE' },
  ],
  gestiones: [],
  pagos: [],
  alertas: [
    { idAlerta: 1, atendida: true },
    { idAlerta: 2, atendida: false },
  ],
  ...cambios,
});

describe('crédito en cartera', () => {
  it('registra un pago por la cuota más antigua y muestra el rechazo del servidor', async () => {
    const p = await Pantalla.abrir('/cartera/7', 'OPERACIONES', {
      'GET /cartera/7': credito(),
      'POST /cartera/7/pagos': {},
    });
    expect(p.texto).toContain('Sin movimientos todavía.');
    await p.pulsar('Registrar pago');
    expect(p.texto).toContain('Escribe el número del comprobante');
    expect(p.veces('POST /cartera/7/pagos')).toBe(0);
    await p.llenar('comprobante', ' V-001 ');
    await p.pulsar('Registrar pago');
    expect(p.enviada('POST /cartera/7/pagos').cuerpo).toEqual({
      monto: 350.46,
      comprobante: 'V-001',
      clave: expect.stringMatching(/^[A-Za-z0-9-]{16,64}$/),
    });
    expect(p.veces('GET /cartera/7')).toBe(2);
    expect(p.uno<HTMLInputElement>('#comprobante').value).toBe('');
    expect(p.texto).toContain('Pago registrado');
    await p.pulsar('Cerrar aviso');
    expect(p.texto).not.toContain('Pago registrado');

    p.respuestas['POST /cartera/7/pagos'] = fallo(422, 'El pago supera lo adeudado.');
    await p.llenar('monto', 99999);
    await p.llenar('comprobante', 'V-002');
    await p.pulsar('Registrar pago');
    expect(p.texto).toContain('El pago supera lo adeudado.');
    expect(p.raiz.querySelector('#acc')).toBeNull(); // Operaciones no gestiona cobranza
  });

  it('reintenta el pago con la misma clave y usa otra en el siguiente', async () => {
    const POST = 'POST /cartera/7/pagos';
    const p = await Pantalla.abrir('/cartera/7', 'OPERACIONES', {
      'GET /cartera/7': credito(),
      [POST]: fallo(503),
    });
    const clave = () => p.enviada(POST).cuerpo.clave;
    await p.llenar('comprobante', 'V-001');
    await p.pulsar('Registrar pago');
    const primera = clave();
    expect(p.uno<HTMLInputElement>('#comprobante').value).toBe('V-001');
    p.respuestas[POST] = {};
    await p.pulsar('Registrar pago');
    expect(clave()).toBe(primera);
    p.respuestas[POST] = fallo(
      409,
      'Ese comprobante ya respalda otro pago.',
      'COMPROBANTE_REPETIDO',
    );
    await p.llenar('comprobante', 'V-001');
    await p.pulsar('Registrar pago');
    expect(clave()).not.toBe(primera);
    expect(p.texto).toContain('Ese comprobante ya respalda otro pago.');
  });

  it('tras una respuesta dudosa bloquea los datos y no envía dos veces', async () => {
    const POST = 'POST /cartera/7/pagos';
    const p = await Pantalla.abrir('/cartera/7', 'OPERACIONES', {
      'GET /cartera/7': credito(),
      [POST]: fallo(503),
    });
    const fijos = () =>
      ['#monto-pago', '#comprobante'].map((s) => p.uno<HTMLInputElement>(s).readOnly);
    await p.llenar('comprobante', 'V-001');
    const form = p.uno('#comprobante').closest('form')!;
    form.dispatchEvent(new Event('submit', { cancelable: true }));
    form.dispatchEvent(new Event('submit', { cancelable: true }));
    await p.reposo();
    expect(p.veces(POST)).toBe(1);
    expect(fijos()).toEqual([true, true]);
    expect(p.texto).toContain('No sabemos si el pago quedó registrado');
    const primera = p.enviada(POST).cuerpo.clave;

    p.respuestas[POST] = fallo(422, 'El pago supera lo adeudado.');
    await p.pulsar('Registrar pago');
    expect(p.enviada(POST).cuerpo.clave).toBe(primera);
    expect(fijos()).toEqual([false, false]); // rechazado: ya se puede corregir

    p.respuestas[POST] = {};
    await p.llenar('comprobante', 'V-002');
    await p.pulsar('Registrar pago');
    expect(p.enviada(POST).cuerpo.clave).not.toBe(primera);
  });

  it('el gestor propone el recaudo de su caso; no registra pagos', async () => {
    const POST = 'POST /cartera/7/recaudos';
    const asignada = { idGestion: 3, estado: 'ASIGNADA', gestor: 'Gestor' };
    const p = await Pantalla.abrir('/cartera/7', 'COBRANZA', {
      'GET /cartera/7': credito({ gestiones: [asignada] }),
      [POST]: { idRecaudo: 1, estado: 'PROPUESTO' },
    });
    expect(p.texto).not.toContain('Registrar pago');
    await p.llenar('monto', 40);
    await p.llenar('comprobante', 'R-001');
    await p.pulsar('Proponer recaudo');
    expect(p.enviada(POST).cuerpo).toEqual({ monto: 40, comprobante: 'R-001' });
    expect(p.texto).toContain('Operaciones lo confirma');
  });

  it.each([
    ['COBRANZA', 'sin un caso asignado'],
    ['CARTERA', 'aunque asigne casos'],
  ] as [Rol, string][])('%s no recibe dinero %s', async (rol) => {
    const p = await Pantalla.abrir('/cartera/7', rol, {
      'GET /cartera/7': credito(),
      'GET /cobranzas/gestores': [],
    });
    expect(p.raiz.querySelector('#monto-pago')).toBeNull();
  });

  it('un crédito ajeno o inexistente se explica sin distinguirlos', async () => {
    const p = await Pantalla.abrir('/cartera/7', 'COBRANZA', { 'GET /cartera/7': fallo(404) });
    expect(p.texto).toContain('El crédito no existe. También puede estar a cargo de otra agencia');
  });

  it('un exceso de peticiones indica cuánto esperar', async () => {
    const e = new HttpErrorResponse({
      status: 429,
      headers: new HttpHeaders({ 'Retry-After': '180' }),
    });
    expect(mensajeError(e)).toContain('Espera 3 minutos');
  });

  it('sugiere todas las cuotas vencidas, con la mora que muestra aparte', async () => {
    const p = await Pantalla.abrir('/cartera/7', 'OPERACIONES', {
      'GET /cartera/7': credito({
        tabla: [
          { idCuota: 1, numero: 1, estado: 'VENCIDA', pendiente: 101.22, moraPendiente: 1.22 },
          { idCuota: 2, numero: 2, estado: 'PARCIAL', moraPendiente: 0.11, pendiente: 50.11 },
          { idCuota: 3, numero: 3, estado: 'PENDIENTE', pendiente: 100 },
        ],
      }),
    });
    expect(p.uno<HTMLInputElement>('#monto-pago').value).toBe('151.33');
    expect(p.texto).toContain('Mora');
    expect(p.texto).toContain('$1.22');
  });

  it('el analista de cartera asigna el caso con la alerta sin atender', async () => {
    const p = await Pantalla.abrir('/cartera/7', 'CARTERA', {
      'GET /cartera/7': credito(),
      'GET /cobranzas/gestores': [{ idUsuario: 5, nombreCompleto: 'Gestor' }],
      'POST /cobranzas': {},
    });
    await p.llenar('oba', 'Llamar por la tarde');
    await p.pulsar('Asignar a cobranza');
    expect(p.enviada('POST /cobranzas').cuerpo).toEqual({
      idCredito: '7',
      idAlerta: 2,
      idGestor: 5,
      fase: 'TEMPRANA',
      observacion: 'Llamar por la tarde',
    });
  });

  it('el gestor registra una promesa de pago con su fecha', async () => {
    const p = await Pantalla.abrir('/cartera/7', 'COBRANZA', {
      'GET /cartera/7': credito({
        gestiones: [
          {
            idGestion: 3,
            estado: 'ASIGNADA',
            gestor: 'Gestor',
            fase: 'TEMPRANA',
            observacion: 'x',
          },
          { idGestion: 2, estado: 'CERRADA', accion: 'LLAMADA', resultado: 'CONTACTADO' },
        ],
        pagos: [{ idPago: 1, monto: 50, canal: 'MOVIL', referencia: 'R-1' }],
      }),
      'PUT /cobranzas/3': {},
    });
    expect(p.texto).toContain('App móvil');
    expect(p.texto).not.toContain('Ver expediente'); // cobranza no lee expedientes
    await p.llenar('res', 'PROMESA_PAGO');
    await p.llenar('fc', '2026-12-31');
    await p.pulsar('Registrar gestión');
    expect(p.enviada('PUT /cobranzas/3').cuerpo).toEqual({
      accion: 'LLAMADA',
      resultado: 'PROMESA_PAGO',
      fechaCompromiso: '2026-12-31',
      observacion: '',
      montoCompromiso: 350,
    });
  });

  it('el acuerdo de pago pide la fecha y el monto con cualquier resultado', async () => {
    const p = await Pantalla.abrir('/cartera/7', 'COBRANZA', {
      'GET /cartera/7': credito({
        gestiones: [{ idGestion: 3, estado: 'ASIGNADA', gestor: 'Gestor', fase: 'TEMPRANA' }],
      }),
      'PUT /cobranzas/3': fallo(422, 'La fecha del acuerdo de pago debe ser posterior a hoy.'),
    });
    expect(p.raiz.querySelector('#fc')).toBeNull(); // una llamada sin promesa no lleva compromiso
    await p.llenar('acc', 'ACUERDO_PAGO');
    expect(p.raiz.querySelector<HTMLInputElement>('#mc')?.value).toBe('350'); // propone la cuota
    await p.llenar('fc', '2027-01-15');
    await p.llenar('mc', 120.5);
    await p.pulsar('Registrar gestión');
    expect(p.enviada('PUT /cobranzas/3').cuerpo).toMatchObject({
      accion: 'ACUERDO_PAGO',
      resultado: 'CONTACTADO',
      fechaCompromiso: '2027-01-15',
      montoCompromiso: 120.5,
    });
    expect(p.texto).toContain('debe ser posterior a hoy.');
    expect(p.raiz.querySelector<HTMLInputElement>('#mc')?.value).toBe('120.5'); // conserva lo escrito
  });

  it('sin promesa ni acuerdo no envía un compromiso', async () => {
    const p = await Pantalla.abrir('/cartera/7', 'COBRANZA', {
      'GET /cartera/7': credito({
        gestiones: [{ idGestion: 3, estado: 'ASIGNADA', gestor: 'Gestor', fase: 'TEMPRANA' }],
      }),
      'PUT /cobranzas/3': {},
    });
    await p.llenar('res', 'PROMESA_PAGO');
    await p.llenar('fc', '2027-01-15');
    await p.llenar('res', 'NO_CONTACTADO'); // corrige el resultado: la fecha ya no aplica
    await p.pulsar('Registrar gestión');
    expect(p.enviada('PUT /cobranzas/3').cuerpo).toMatchObject({
      resultado: 'NO_CONTACTADO',
      fechaCompromiso: null,
      montoCompromiso: null,
    });
  });

  it('un crédito cancelado no admite pagos ni gestión', async () => {
    const p = await Pantalla.abrir('/cartera/7', 'ADMIN', {
      'GET /cartera/7': credito({ estado: 'CANCELADO', tabla: [], faseCobranza: null }),
      'GET /cobranzas/gestores': [],
    });
    expect(p.raiz.querySelector('#monto-pago')).toBeNull();
    expect(p.raiz.querySelectorAll('pjl-vistas button')).toHaveLength(2);
  });
});
