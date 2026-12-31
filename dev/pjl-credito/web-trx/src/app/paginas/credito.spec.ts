import { beforeEach, describe, expect, it } from 'vitest';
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
    expect(p.enviada('POST /cartera/7/pagos').cuerpo).toEqual({ monto: 350.46 });
    expect(p.veces('GET /cartera/7')).toBe(2);
    expect(p.texto).toContain('Pago registrado');
    await p.pulsar('Cerrar aviso');
    expect(p.texto).not.toContain('Pago registrado');

    p.respuestas['POST /cartera/7/pagos'] = fallo(422, 'El pago supera lo adeudado.');
    await p.llenar('monto', 99999);
    await p.pulsar('Registrar pago');
    expect(p.texto).toContain('El pago supera lo adeudado.');
    expect(p.raiz.querySelector('#acc')).toBeNull(); // Operaciones no gestiona cobranza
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
