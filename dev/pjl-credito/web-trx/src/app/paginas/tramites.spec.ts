import { beforeEach, describe, expect, it } from 'vitest';
import { Rol } from '../nucleo/api';
import { Pantalla, fallo, solicitud } from '../../pruebas/soporte';

beforeEach(() => sessionStorage.clear());

const PANEL = { indicadores: { alertasAbiertas: 0 }, etapas: [], alertas: [], recientes: [] };
const menu = (p: Pantalla) =>
  [...p.raiz.querySelectorAll('nav a')].map((a) => a.textContent?.trim());

describe('recaudos', () => {
  const LISTA = 'GET /recaudos';
  const recaudo = (cambios: Record<string, unknown> = {}) => ({
    idRecaudo: 4,
    idCredito: 7,
    monto: 120.5,
    comprobante: 'R-100',
    estado: 'PROPUESTO',
    propuestoPor: 'Gestor Uno',
    fecha: '2026-12-30T10:00:00',
    motivo: null,
    ...cambios,
  });

  it('Operaciones confirma un recaudo después de revisarlo', async () => {
    const POST = 'POST /recaudos/4/confirmacion';
    const p = await Pantalla.abrir('/recaudos', 'OPERACIONES', {
      [LISTA]: [recaudo()],
      [POST]: fallo(409, 'Otra persona debe resolver el recaudo que propusiste.', 'MISMA_PERSONA'),
    });
    expect(menu(p)).toContain('Recaudos');
    expect(p.enviada(LISTA).parametros).toEqual({ estado: 'PROPUESTO' });
    expect(p.texto).toContain('$120.50');
    expect(p.texto).toContain('R-100');
    expect(p.texto).toContain('Gestor Uno');
    await p.pulsar('Confirmar el recaudo R-100');
    expect(p.texto).toContain('Se registrará un pago de $120.50');
    expect(p.veces(POST)).toBe(0);
    await p.pulsar('Sí, confirmar');
    expect(p.texto).toContain('Otra persona debe resolver');
    p.respuestas[POST] = {};
    p.respuestas[LISTA] = [];
    await p.pulsar('Sí, confirmar');
    expect(p.texto).toContain('Recaudo confirmado');
    expect(p.texto).toContain('No hay recaudos');
  });

  it('rechaza con motivo y lo conserva si falla', async () => {
    const POST = 'POST /recaudos/4/rechazo';
    const p = await Pantalla.abrir('/recaudos', 'OPERACIONES', {
      [LISTA]: [recaudo()],
      [POST]: fallo(500),
    });
    await p.pulsar('Rechazar el recaudo R-100');
    expect(document.activeElement?.id).toBe('motivo-recaudo');
    await p.pulsar('Rechazar recaudo');
    expect(p.texto).toContain('mínimo 10 caracteres');
    expect(p.veces(POST)).toBe(0);
    await p.llenar('motivo-recaudo', ' No llegó el depósito ');
    await p.pulsar('Rechazar recaudo');
    expect(p.texto).toContain('El servidor respondió 500.');
    expect(p.uno<HTMLInputElement>('#motivo-recaudo').value).toBe(' No llegó el depósito ');
    p.respuestas[POST] = {};
    await p.pulsar('Rechazar recaudo');
    expect(p.enviada(POST).cuerpo).toEqual({ motivo: 'No llegó el depósito' });
  });

  it.each(['COBRANZA', 'CARTERA'] as Rol[])('%s los consulta sin resolverlos', async (rol) => {
    const p = await Pantalla.abrir('/recaudos', rol, {
      [LISTA]: [recaudo({ estado: 'RECHAZADO', motivo: 'No llegó el depósito' })],
    });
    await p.pulsar('Rechazados');
    expect(p.enviada(LISTA).parametros).toEqual({ estado: 'RECHAZADO' });
    expect(p.texto).toContain('No llegó el depósito');
    expect(p.raiz.querySelector('.tabla button')).toBeNull();
  });

  it.each(['ASESOR', 'ADMIN'] as Rol[])('%s no entra', async (rol) => {
    const p = await Pantalla.abrir('/recaudos', rol, { 'GET /panel': PANEL });
    expect(p.url).toBe('/panel');
    expect(menu(p)).not.toContain('Recaudos');
  });
});

describe('acciones de negocio sin administración', () => {
  const base = {
    ...solicitud(9),
    idSocio: 8,
    idEtapa: 5,
    idSubetapa: '5.1',
    documentos: [],
    decisiones: [],
    lineaTiempo: [],
    factores: [],
    tieneConsentimiento: true,
  };
  const ofertada = { montoAprobado: 500, plazoAprobado: 6, versionOferta: 1 };
  it.each([
    ['1.2', { estado: 'EN_PROCESO', idEtapa: 1, idSubetapa: '1.2' }],
    ['1.3', { estado: 'EN_PROCESO', idEtapa: 1, idSubetapa: '1.3' }],
    ['por derivar', { dictamen: 'SUJETO_VERIFICACION', idEtapa: 4, idSubetapa: '4.1' }],
    ['en comité', { estado: 'EN_COMITE', idEtapa: 4, idSubetapa: '4.2' }],
    ['por definir la oferta', { estado: 'APROBADA', idEtapa: 4, idSubetapa: '4.3' }],
    ['ofertada', { estado: 'APROBADA', ...ofertada }],
    [
      'firmada',
      {
        estado: 'APROBADA',
        ...ofertada,
        contratoFirmado: true,
        pagareFirmado: true,
        garantiasConstituidas: true,
      },
    ],
    ['acreditando', { estado: 'ACREDITANDO' }],
    ['desembolsada', { estado: 'DESEMBOLSADA', idEtapa: 6 }],
    ['suspendida', { estado: 'SUSPENDIDA', idEtapa: 4, idSubetapa: '4.2' }],
  ])('ADMIN lee la solicitud %s sin poder operarla', async (_, cambios) => {
    const p = await Pantalla.abrir('/solicitudes/9', 'ADMIN', {
      'GET /solicitudes/9': { ...base, ...cambios },
    });
    const paso = p.uno('.siguiente');
    expect(paso.querySelector('form, input')).toBeNull();
    const botones = [...paso.querySelectorAll('button')].map((b) => b.textContent?.trim());
    expect(botones.filter((b) => b !== 'Subir documentos')).toEqual([]);
  });

  it('ADMIN no crea solicitudes ni registra pagos o cobranza', async () => {
    const p = await Pantalla.abrir('/solicitudes/nueva', 'ADMIN', {
      'GET /panel': PANEL,
      'GET /cartera/7': { estado: 'VIGENTE', tabla: [], pagos: [], gestiones: [], alertas: [] },
    });
    expect(p.url).toBe('/panel');
    expect(menu(p)).not.toContain('Nueva solicitud');
    expect(p.texto).not.toContain('Nueva solicitud');
    await p.ir('/cartera/7');
    expect(p.raiz.querySelector('.lateral form')).toBeNull();
    expect(p.inesperadas).toEqual([]); // tampoco pide la lista de gestores
  });
});

describe('solicitud suspendida', () => {
  it('se filtra y se lee en la bandeja', async () => {
    const p = await Pantalla.abrir('/solicitudes', 'ASESOR', {
      'GET /solicitudes': [solicitud(1, { estado: 'SUSPENDIDA' })],
    });
    expect(p.texto).toContain('En pausa · sin autorización');
    await p.llenar('estado', 'SUSPENDIDA');
    expect(p.url).toContain('SUSPENDIDA');
  });
});
