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

  it('un crédito cancelado no admite pagos ni gestión', async () => {
    const p = await Pantalla.abrir('/cartera/7', 'ADMIN', {
      'GET /cartera/7': credito({ estado: 'CANCELADO', tabla: [], faseCobranza: null }),
      'GET /cobranzas/gestores': [],
    });
    expect(p.raiz.querySelector('#monto-pago')).toBeNull();
    expect(p.raiz.querySelectorAll('pjl-vistas button')).toHaveLength(2);
  });
});
