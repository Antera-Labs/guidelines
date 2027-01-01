import { HttpErrorResponse, HttpResponse } from '@angular/common/http';
import { TestBed } from '@angular/core/testing';
import { Subject } from 'rxjs';
import { beforeEach, describe, expect, it, vi } from 'vitest';
import { Sesion } from '../nucleo/api';
import { Pantalla, fallo, solicitud } from '../../pruebas/soporte';

beforeEach(() => {
  sessionStorage.clear();
  localStorage.clear();
});

describe('panel', () => {
  it('resume las etapas, las solicitudes en espera y las alertas', async () => {
    const p = await Pantalla.abrir('/panel', 'ANALISTA', {
      'GET /panel': {
        indicadores: { alertasAbiertas: 1 },
        etapas: [
          { idEtapa: 1, nombre: 'Captación', enCurso: 4 },
          { idEtapa: 6, nombre: 'Cobranza', enCurso: 9 },
        ],
        alertas: [
          {
            idAlerta: 1,
            idCredito: 7,
            severidad: 'ALTA',
            descripcion: 'Mora de 35 días',
            numeroOperacion: 'OP-7',
            socio: 'Luz',
          },
        ],
        recientes: Array.from({ length: 8 }, (_, i) => solicitud(i + 1)),
      },
    });
    expect(p.raiz.querySelectorAll('tbody tr')).toHaveLength(6);
    expect(p.texto).toContain('Mora de 35 días');
    expect(p.uno('.etapas li:nth-child(2) a').getAttribute('href')).toBe('/cartera');
    p.respuestas['GET /panel'] = fallo(503, 'Base de datos en mantenimiento.');
    await p.pulsar('Actualizar');
    expect(p.texto).toContain('Base de datos en mantenimiento.');
  });
});

describe('bandeja', () => {
  it('filtra por etapa, estado y texto, y pagina de seis en seis', async () => {
    const p = await Pantalla.abrir('/solicitudes', 'ASESOR', {
      'GET /solicitudes': Array.from({ length: 50 }, (_, i) => solicitud(i + 1)),
    });
    expect(p.enviada('GET /solicitudes').parametros).toEqual({ activas: 'true' });
    expect(p.texto).toContain('50 solicitudes');
    expect(p.texto).toContain('1–6 de 50');

    await p.pulsar('Página siguiente');
    expect(p.url).toBe('/solicitudes?pagina=2');
    expect(p.raiz.querySelector('tbody tr')?.textContent).toContain('SC-7');
    await p.pulsar('Página 9');
    expect(p.raiz.querySelectorAll('tbody tr')).toHaveLength(2);
    expect(p.raiz.querySelectorAll('.puntos')).toHaveLength(1);

    await p.pulsar('3 Score');
    expect(p.url).toBe('/solicitudes?etapa=3');
    await p.llenar('estado', 'APROBADA');
    expect(p.enviada('GET /solicitudes').parametros).toEqual({
      etapa: '3',
      estado: 'APROBADA',
      activas: 'false',
    });
    await p.llenar('q', ' luz ');
    await p.reposo(300);
    expect(p.enviada('GET /solicitudes').parametros['q']).toBe('luz');
    expect(p.url).toBe('/solicitudes?etapa=3&estado=APROBADA');

    p.respuestas['GET /solicitudes'] = [];
    await p.pulsar('Todas las etapas');
    expect(p.texto).toContain('No hay solicitudes con estos filtros.');
    p.respuestas['GET /solicitudes'] = fallo(500);
    await p.pulsar('1 Captación');
    expect(p.texto).toContain('El servidor respondió 500.');
  });

  it('el comité solo ve sus casos y abre el expediente con el teclado', async () => {
    const p = await Pantalla.abrir('/comite', 'COMITE', {
      'GET /solicitudes': [
        solicitud(1, { estado: 'EN_COMITE' }),
        solicitud(2, { estado: 'ESTADO_NUEVO' }),
      ],
      'GET /solicitudes/1': fallo(404, 'La solicitud no existe.'),
    });
    expect(p.enviada('GET /solicitudes').parametros).toEqual({
      estado: 'EN_COMITE',
      activas: 'false',
    });
    expect(p.texto).toContain('ESTADO_NUEVO'); // un estado desconocido se muestra tal cual
    p.uno('tbody tr').dispatchEvent(new KeyboardEvent('keydown', { key: 'Enter' }));
    await vi.waitFor(() => expect(p.url).toBe('/solicitudes/1'));
    await p.reposo(50);
    expect(p.texto).toContain('La solicitud no existe.');
  });
});

const credito = (id: number, diasMora: number, faseCobranza: string) => ({
  idCredito: id,
  numeroOperacion: `OP-${id}`,
  socio: `Socio ${id}`,
  saldoCapital: 1000,
  montoVencido: diasMora ? 100 : null,
  cuotaMensual: 90,
  diasMora,
  faseCobranza,
  categoriaRiesgo: diasMora > 30 ? 'D' : null,
});

describe('cartera', () => {
  it('resume el saldo y la mora, filtra y abre un crédito', async () => {
    const p = await Pantalla.abrir('/cartera', 'CARTERA', {
      'GET /cartera': [
        credito(1, 0, 'PREVENTIVA'),
        credito(2, 12, 'TEMPRANA'),
        credito(3, 95, 'JUDICIAL'),
        ...[4, 5, 6, 7].map((i) => credito(i, 0, 'PREVENTIVA')),
      ],
      'GET /cartera/1': fallo(403, 'Sin permiso.'),
    });
    const resumen = p.uno('.resumen').textContent;
    expect(resumen).toContain('$7,000.00');
    expect(resumen).toContain('$200.00');
    expect(p.raiz.querySelectorAll('.mora.alta')).toHaveLength(1);

    await p.pulsar('Mora temprana');
    expect(p.enviada('GET /cartera').parametros).toEqual({ fase: 'TEMPRANA' });
    await p.pulsar('Categoría D');
    expect(p.enviada('GET /cartera').parametros).toEqual({ fase: 'TEMPRANA', categoria: 'D' });
    await p.pulsar('Categoría D');
    expect(p.enviada('GET /cartera').parametros).toEqual({ fase: 'TEMPRANA' });
    await p.llenar('q', 'OP');
    await p.reposo(300);
    expect(p.enviada('GET /cartera').parametros).toEqual({ fase: 'TEMPRANA', q: 'OP' });
    expect(p.url).toBe('/cartera?fase=TEMPRANA');
    await p.pulsar('Página 2');
    expect(p.url).toContain('pagina=2');
    await p.pulsar('Página anterior');
    expect(p.url).not.toContain('pagina');

    await p.clic('tbody tr');
    // La página del crédito se descarga al abrirla: en un equipo lento tarda más que una espera fija
    await vi.waitFor(async () => {
      await p.reposo();
      expect(p.texto).toContain('Sin permiso.');
    });
    expect(p.url).toBe('/cartera/1');
    p.respuestas['GET /cartera'] = fallo(500);
    await p.ir('/cartera');
    expect(p.texto).toContain('El servidor respondió 500.');
  });
});

/** Lo buscado puede ser el nombre, la cédula o la dirección de un socio. */
describe('búsqueda en las listas', () => {
  const valor = (p: Pantalla) => p.uno<HTMLInputElement>('[name="q"]').value;
  const respuestas = {
    'GET /solicitudes': Array.from({ length: 8 }, (_, i) => solicitud(i + 1)),
    'GET /cartera': [credito(1, 0, 'PREVENTIVA')],
    'GET /cobranzas/visitas': [],
  };

  it('se conserva al volver con «Atrás» y empieza vacía al entrar por el menú', async () => {
    const p = await Pantalla.abrir('/solicitudes', 'ANALISTA', respuestas);
    await p.pulsar('Página 2');
    await p.llenar('q', 'Luz Abad');
    await p.reposo(300);
    expect(p.url).toBe('/solicitudes'); // vuelve a la primera página

    await p.ir('/cartera');
    expect(valor(p)).toBe(''); // cada lista tiene la suya
    await p.atras();
    expect(p.url).toBe('/solicitudes');
    expect(valor(p)).toBe('Luz Abad');
    expect(p.enviada('GET /solicitudes').parametros['q']).toBe('Luz Abad');

    await p.ir('/tarifario');
    await p.ir('/solicitudes');
    expect(valor(p)).toBe('');
    expect(p.enviada('GET /solicitudes').parametros['q']).toBeUndefined();
    await p.ir('/tarifario');
    await p.atras();
    expect(valor(p)).toBe('');
  });

  it('no pasa de una persona a otra en el mismo equipo', async () => {
    const p = await Pantalla.abrir('/visitas', 'CARTERA', respuestas);
    await p.llenar('q', 'Av. del Maestro');
    await p.reposo(300);
    await p.ir('/tarifario');
    const usuario = { usuario: 'otra', nombre: 'Otra', rol: 'CARTERA', agencia: 'Matriz' } as const;
    TestBed.inject(Sesion).iniciar('otro-token', usuario, 3600);
    await p.atras();
    expect(p.url).toBe('/visitas');
    expect(valor(p)).toBe('');
  });

  it('no guarda en el equipo lo buscado', async () => {
    const p = await Pantalla.abrir('/cartera', 'CARTERA', respuestas);
    await p.llenar('q', '1100000000');
    await p.reposo(300);
    const guardado = [localStorage, sessionStorage, history.state].map((x) => JSON.stringify(x));
    expect(guardado.join()).not.toContain('1100000000');
  });
});

const visita = (id: number, datos: Record<string, unknown> = {}) => ({
  idCredito: id,
  numeroOperacion: `OP-${id}`,
  socio: `Socio ${id}`,
  cedula: '11******01',
  celular: '0990000001',
  producto: 'Consumo',
  montoVencido: 480.5,
  cuotasVencidas: 4,
  diasMora: 120 + id,
  ultimaGestion: null,
  callePrincipal: 'Av. del Maestro',
  calleTransversal: 'Sevilla de Oro',
  numeroCasa: '12-34',
  referenciaUbicacion: 'Frente al parque',
  barrio: 'Central',
  parroquia: 'Zamora',
  canton: 'Zamora',
  provincia: 'Zamora Chinchipe',
  ...datos,
});

describe('visitas de cobranza', () => {
  it('muestra el deudor y su domicilio, busca por sector y abre el crédito listo para la visita', async () => {
    const p = await Pantalla.abrir('/visitas', 'COBRANZA', {
      'GET /cobranzas/visitas': [
        visita(1),
        visita(2, {
          cuotasVencidas: 1,
          callePrincipal: null,
          calleTransversal: null,
          numeroCasa: null,
          referenciaUbicacion: null,
          barrio: null,
          parroquia: null,
          canton: null,
          provincia: null,
        }),
        ...[3, 4, 5, 6, 7].map((i) => visita(i, { barrio: 'Timbara', canton: 'Yantzaza' })),
      ],
      'GET /cartera/1': {
        ...visita(1),
        estado: 'JUDICIAL',
        tabla: [],
        pagos: [],
        gestiones: [{ idGestion: 9, estado: 'ASIGNADA', gestor: 'Gestor', fase: 'JUDICIAL' }],
      },
      'PUT /cobranzas/9': {},
    });
    const fila = p.uno('tbody tr').textContent?.replace(/\s+/g, ' ');
    expect(fila).toContain('Socio 1');
    expect(fila).toContain('Av. del Maestro y Sevilla de Oro, 12-34');
    expect(fila).toContain('Central, Zamora, Zamora Chinchipe'); // parroquia y cantón iguales, una sola vez
    expect(fila).toContain('Frente al parque');
    expect(fila).toContain('121 d');
    expect(fila).toContain('$480.50');
    expect(p.uno('tbody tr a').getAttribute('href')).toBe('tel:0990000001');
    expect(p.texto).toContain('Sin domicilio registrado');
    const cuotas = [...p.raiz.querySelectorAll('.k-vencido .secundario')].map((e) =>
      e.textContent?.replace(/\s+/g, ' ').trim(),
    );
    expect(cuotas.slice(0, 2)).toEqual(['4 cuotas', '1 cuota']);
    expect(p.texto).toContain('1–6 de 7');

    await p.llenar('q', 'timbará');
    await p.reposo(300);
    expect(p.url).toBe('/visitas');
    expect(p.raiz.querySelectorAll('tbody tr')).toHaveLength(5);
    await p.llenar('q', 'Loja');
    await p.reposo(300);
    expect(p.texto).toContain('Ninguna visita coincide con la búsqueda');
    expect(p.veces('GET /cobranzas/visitas')).toBe(1); // la búsqueda no vuelve a pedir la lista

    await p.llenar('q', '');
    await p.reposo(300);
    await p.clic('tbody tr');
    await vi.waitFor(async () => {
      await p.reposo(20);
      expect(p.raiz.querySelector('#acc')).not.toBeNull();
    });
    expect(p.url).toBe('/cartera/1?desde=visitas');
    expect(p.uno('.volver').getAttribute('href')).toBe('/visitas');
    expect(p.boton('Cobranza').getAttribute('aria-pressed')).toBe('true');
    await p.pulsar('Registrar gestión');
    expect(p.enviada('PUT /cobranzas/9').cuerpo).toMatchObject({ accion: 'VISITA' });
  });

  it('distingue la lista vacía del gestor y la de cartera, y permite reintentar tras un error', async () => {
    const p = await Pantalla.abrir('/visitas', 'COBRANZA', { 'GET /cobranzas/visitas': [] });
    expect(p.texto).toContain('No tienes visitas asignadas');
    p.respuestas['GET /cobranzas/visitas'] = fallo(503, 'Base de datos en mantenimiento.');
    await p.ir('/tarifario');
    await p.ir('/visitas');
    expect(p.uno('[role="alert"]').textContent).toContain('Base de datos en mantenimiento.');
    p.respuestas['GET /cobranzas/visitas'] = [visita(1)];
    await p.pulsar('Reintentar');
    expect(p.texto).toContain('Av. del Maestro');
    expect(p.raiz.querySelector('[role="alert"]')).toBeNull();
  });

  it('cartera ve toda la mora crítica', async () => {
    const p = await Pantalla.abrir('/visitas', 'CARTERA', { 'GET /cobranzas/visitas': [] });
    expect(p.texto).toContain('No hay créditos con más de 90 días de mora');
  });

  it.each(['OPERACIONES', 'RIESGO', 'ASESOR'] as const)(
    '%s no entra a las visitas',
    async (rol) => {
      const p = await Pantalla.abrir('/visitas', rol, { 'GET /panel': fallo(500) });
      expect(p.url).toBe('/panel');
      const menu = [...p.raiz.querySelectorAll('nav a')].map((a) => a.textContent?.trim());
      expect(menu).not.toContain('Visitas de cobranza');
    },
  );
});

describe('provisiones', () => {
  const datos = {
    periodo: '2026-12',
    periodos: ['2026-12', '2026-11'],
    categorias: [
      { categoria: 'A', creditos: 3, ead: 900, perdidaEsperada: 25 },
      { categoria: 'E', creditos: 1, ead: 100, perdidaEsperada: 75 },
    ],
    total: { creditos: 4, ead: 1000, perdidaEsperada: 100 },
  };

  it('muestra la pérdida esperada, los reportes diarios y el backtesting', async () => {
    const p = await Pantalla.abrir('/provisiones', 'RIESGO', {
      'GET /provisiones': datos,
      'GET /reportes/diarios': [{ fecha: '2026-12-01', creditos: 4 }],
      'GET /reportes/nanocredito/backtesting': {
        diagnostico: { mensaje: 'Muestra insuficiente' },
        total: { operaciones: 2 },
        niveles: [{ nivel: 'ORO', operaciones: 2, razonAE: 1.5 }],
      },
      'GET /reportes/diarios/2026-12-01': fallo(404, 'El reporte no existe.'),
    });
    expect(p.texto).toContain('10,00 % de la EAD');
    expect(p.texto).toContain('75,0 %');
    expect(p.texto).toContain('Muestra insuficiente');
    await p.pulsar('Descargar el reporte del 2026-12-01');
    expect(p.texto).toContain('El reporte no existe.');

    p.respuestas['GET /provisiones'] = { ...datos, categorias: [], total: { ead: 0 } };
    await p.llenar('periodo', '2026-11');
    expect(p.enviada('GET /provisiones').parametros).toEqual({ periodo: '2026-11' });
    expect(p.texto).toContain('Sin provisiones para este período');
    p.respuestas['GET /provisiones'] = fallo(500);
    await p.llenar('periodo', '2026-12');
    expect(p.texto).toContain('El servidor respondió 500.');
  });

  it('un fallo de los reportes no oculta las provisiones', async () => {
    const p = await Pantalla.abrir('/provisiones', 'COMITE', {
      'GET /provisiones': datos,
      'GET /reportes/diarios': fallo(500),
      'GET /reportes/nanocredito/backtesting': fallo(500),
    });
    expect(p.texto).toContain('$1,000.00');
    expect(p.texto).toContain('Aún no hay reportes');
  });
});

describe('tarifario', () => {
  const producto = (id: number, segmento: string, montoMinimo: number, plazo: number) => ({
    id,
    codigo: `P-${id}`,
    nombre: `Producto ${id}`,
    segmento,
    subsegmento: 'Minorista',
    montoMinimo,
    montoMaximo: montoMinimo * 10,
    plazoMaximoMeses: plazo,
    tasaReferencial: 15,
  });

  it('agrupa por segmento y simula con los límites del producto', async () => {
    const p = await Pantalla.abrir('/tarifario', 'ASESOR', {
      'GET /info/productos': {
        productos: [producto(7, 'CONSUMO', 500, 48), producto(25, 'MICROCREDITO', 50, 6)],
        meta: { fuente: 'Nube privada', version: '1', nota: 'Prueba' },
      },
      'POST /info/simulacion': { cuota: 90.5, nota: 'Referencial' },
    });
    expect(p.enviada('POST /info/simulacion').cuerpo).toEqual({
      idProducto: 7,
      monto: 5000,
      plazoMeses: 24,
    });
    await p.pulsar('Microcrédito · Minorista');
    await p.clic('tbody tr');
    expect(p.enviada('POST /info/simulacion').cuerpo).toEqual({
      idProducto: 25,
      monto: 500,
      plazoMeses: 6,
    });
    expect(p.texto).toContain('$90.50');

    p.respuestas['POST /info/simulacion'] = fallo(422, 'Plazo fuera del tarifario.');
    await p.llenar('sz', 99);
    await p.pulsar('Calcular cuota');
    expect(p.texto).toContain('Plazo fuera del tarifario.');
    const vistas = [...p.raiz.querySelectorAll<HTMLButtonElement>('pjl-vistas button')];
    vistas[0].click();
    await p.reposo();
    expect(p.uno('.grupo h2').textContent).toBe('Consumo');
    vistas[2].click();
    await p.reposo();
    expect(p.uno('.grupo').classList).toContain('fuera-de-vista');
  });

  it('avisa si el tarifario no carga', async () => {
    const p = await Pantalla.abrir('/tarifario', 'ASESOR', { 'GET /info/productos': fallo(0) });
    expect(p.texto).toContain('No hay conexión con el servidor');
  });
});

describe('comité de crédito', () => {
  it('explica por qué llegan los casos con las reglas vigentes de la matriz', async () => {
    const p = await Pantalla.abrir('/comite', 'COMITE', { 'GET /solicitudes': [] });
    expect(p.peticiones.at(-1)?.parametros['estado']).toBe('EN_COMITE');
    expect(p.texto).toContain(
      'Casos sujetos a verificación, incluidos los montos sobre $20,000.00.',
    );
    expect(p.texto).toContain('ver por qué se derivó');
    // La matriz no decide por la categoría del score ni por un tope de cuota/ingreso del 40 %
    expect(p.texto).not.toMatch(/categoría C o D|40 %/);
  });
});

describe('respuestas fuera de orden', () => {
  /** Respuesta que la prueba entrega cuando quiere. */
  function retenida(cuerpo: unknown) {
    const llegada = new Subject<HttpResponse<unknown>>();
    return {
      llegada,
      soltar: () => {
        llegada.next(new HttpResponse({ status: 200, body: cuerpo }));
        llegada.complete();
      },
    };
  }
  const credito = (idCredito: number, socio: string) => ({
    idCredito,
    socio,
    numeroOperacion: `OP-${idCredito}`,
    saldoCapital: 100,
    diasMora: 0,
  });

  it('la cartera muestra el último filtro pedido', async () => {
    const lenta = retenida([credito(1, 'Socio del filtro anterior')]);
    const p = await Pantalla.abrir('/cartera', 'CARTERA', { 'GET /cartera': lenta.llegada });
    p.respuestas['GET /cartera'] = [credito(2, 'Socio del filtro actual')];
    await p.ir('/cartera?fase=JUDICIAL');
    expect(p.texto).toContain('Socio del filtro actual');
    lenta.soltar();
    await p.reposo();
    expect(p.texto).toContain('Socio del filtro actual');
    expect(p.texto).not.toContain('Socio del filtro anterior');
  });

  it('un error que llega tarde tampoco tapa la cartera actual', async () => {
    const lenta = new Subject<HttpResponse<unknown>>();
    const p = await Pantalla.abrir('/cartera', 'CARTERA', { 'GET /cartera': lenta });
    p.respuestas['GET /cartera'] = [credito(2, 'Socio del filtro actual')];
    await p.ir('/cartera?fase=JUDICIAL');
    lenta.error(new HttpErrorResponse({ status: 503 }));
    await p.reposo();
    expect(p.texto).not.toContain('El servidor respondió 503.');
  });

  it('las provisiones muestran el último período pedido', async () => {
    const mes = (periodo: string, ead: number) => ({
      periodo,
      periodos: ['2026-12', '2026-11', '2026-10'],
      categorias: [{ categoria: 'A', creditos: 1, ead, perdidaEsperada: 1 }],
      total: { creditos: 1, ead, perdidaEsperada: 1 },
    });
    const p = await Pantalla.abrir('/provisiones', 'CARTERA', {
      'GET /provisiones': mes('2026-12', 1000),
      'GET /reportes/diarios': [],
      'GET /reportes/nanocredito/backtesting': fallo(500),
    });
    const lenta = retenida(mes('2026-11', 1111));
    p.respuestas['GET /provisiones'] = lenta.llegada;
    await p.llenar('periodo', '2026-11');
    p.respuestas['GET /provisiones'] = mes('2026-10', 2222);
    await p.llenar('periodo', '2026-10');
    lenta.soltar();
    await p.reposo();
    expect(p.texto).toContain('$2,222.00');
    expect(p.texto).not.toContain('$1,111.00');
  });
});

it('la bandeja muestra la cédula enmascarada tal como la entrega el servidor', async () => {
  const p = await Pantalla.abrir('/solicitudes', 'ANALISTA', {
    'GET /solicitudes': [solicitud(1, { cedula: '******0007' })],
  });
  expect(p.uno('.c-socio').textContent).toContain('0007');
  await p.clic('tr.fila-link');
  expect(p.url).toBe('/solicitudes/1'); // se abre por su número, no por la cédula
});
