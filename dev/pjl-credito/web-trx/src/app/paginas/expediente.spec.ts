import { TestBed } from '@angular/core/testing';
import { beforeEach, describe, expect, it, vi } from 'vitest';
import { Rol } from '../nucleo/api';
import { Pantalla, fallo, solicitud } from '../../pruebas/soporte';
import { ESPERA_EVALUACION } from './expediente';

beforeEach(() => {
  sessionStorage.clear();
  ESPERA_EVALUACION.ms = 0;
});

const DOCUMENTOS = [
  { idDocumento: 1, tipo: 'CEDULA', nombreArchivo: 'cedula.pdf', tamanoBytes: 500 },
  { idDocumento: 2, tipo: 'PLANILLA_SERVICIO', nombreArchivo: 'luz.pdf', tamanoBytes: 3_000_000 },
  { idDocumento: 3, tipo: 'ROL_PAGOS', nombreArchivo: 'rol.pdf', tamanoBytes: 90_000 },
];
const FIRMADOS = ['CONTRATO', 'PAGARE'].map((tipo, i) => ({
  idDocumento: 10 + i,
  tipo,
  nombreArchivo: `${tipo.toLowerCase()}.pdf`,
  tamanoBytes: 500,
}));
const expediente = (cambios: Record<string, unknown> = {}) => ({
  ...solicitud(9),
  idEtapa: 1,
  idSubetapa: '1.1',
  documentos: [],
  decisiones: [],
  lineaTiempo: [],
  factores: [],
  consultas: [],
  tieneConsentimiento: true,
  autorizacionAbierta: true,
  autorizacion: { fechaOtorgamiento: '2026-01-15', vigenteHasta: '2028-01-15', canal: 'MOVIL' },
  ...cambios,
});
const abrir = (rol: Rol, cambios: Record<string, unknown>, mas: Record<string, unknown> = {}) =>
  Pantalla.abrir('/solicitudes/9', rol, { 'GET /solicitudes/9': expediente(cambios), ...mas });

describe('expediente: etapas 1 a 3', () => {
  it('el asesor valida la identidad; un 422 recarga la solicitud bloqueada', async () => {
    const p = await abrir('ASESOR', {}, { 'POST /solicitudes/9/kyc': { resultado: 'APROBADO' } });
    expect(p.boton('Validar identidad').disabled).toBe(true); // sin los 10 caracteres no se envía
    await p.llenar('codigoDactilarKyc', 'v1234e5678');
    await p.pulsar('Validar identidad');
    expect(p.enviada('POST /solicitudes/9/kyc').cuerpo).toEqual({ codigoDactilar: 'V1234E5678' });
    expect(p.texto).toContain('Identidad validada en el Registro Civil');

    p.respuestas['POST /solicitudes/9/kyc'] = { resultado: 'OBSERVADO' };
    await p.pulsar('Validar identidad');
    expect(p.texto).toContain('Requiere verificación presencial');

    p.respuestas['POST /solicitudes/9/kyc'] = () => {
      p.respuestas['GET /solicitudes/9'] = expediente({ estado: 'BLOQUEADA' });
      return fallo(422, 'Coincidencia en listas de control.');
    };
    await p.pulsar('Validar identidad');
    expect(p.texto).toContain('Solicitud bloqueada y derivada a Cumplimiento');
    expect(p.texto).toContain('Coincidencia en listas de control.');
  });

  it('agotados los intentos, el asesor ve quién puede autorizar otros', async () => {
    const p = await abrir('ASESOR', { kycIntentosAgotados: true });
    expect(p.texto).toContain('El Jefe de Agencia puede autorizar');
    expect(p.texto).not.toContain('Autorizar nuevos intentos');
  });

  it('el Jefe de Agencia autoriza nuevos intentos, con motivo', async () => {
    const p = await abrir(
      'JEFE_AGENCIA',
      { kycIntentosAgotados: true },
      { 'POST /solicitudes/9/kyc/desbloqueo': { desbloqueada: true } },
    );
    await p.llenar('motivoDesbloqueo', 'corto');
    await p.pulsar('Autorizar nuevos intentos');
    expect(p.texto).toContain('mínimo 10 caracteres');
    expect(p.veces('POST /solicitudes/9/kyc/desbloqueo')).toBe(0);
    await p.llenar('motivoDesbloqueo', 'Cédula revisada en ventanilla');
    await p.pulsar('Autorizar nuevos intentos');
    expect(p.enviada('POST /solicitudes/9/kyc/desbloqueo').cuerpo).toEqual({
      motivo: 'Cédula revisada en ventanilla',
    });
    expect(p.texto).toContain('Nuevos intentos autorizados');
  });

  it('sin los documentos no se habilitan los datos internos; subirlos exige archivo y valor de garantía', async () => {
    const p = await abrir(
      'ANALISTA',
      { idSubetapa: '1.3', autorizacion: null },
      { 'POST /solicitudes/9/documentos': {}, 'POST /solicitudes/9/datos-internos': {} },
    );
    expect(p.texto).toContain('no tiene una autorización LOPDP');
    expect(p.boton('Validar datos internos').disabled).toBe(true);
    await p.pulsar('Subir documentos');

    const formulario = () =>
      p.uno('form.subida').dispatchEvent(new Event('submit', { cancelable: true }));
    formulario();
    await p.reposo();
    expect(p.texto).toContain('Elige un archivo PDF o una imagen.');

    const archivo = new File(['x'], 'hipoteca.pdf', { type: 'application/pdf' });
    const campo = p.uno<HTMLInputElement>('form.subida input[type=file]');
    Object.defineProperty(campo, 'files', { value: [archivo], configurable: true });
    campo.dispatchEvent(new Event('change'));
    await p.llenar('tipo', 'RESPALDO_GARANTIA');
    await p.llenar('garantia', 'Hipoteca');
    formulario();
    await p.reposo();
    expect(p.texto).toContain('Indica el valor o la cobertura de la garantía.');
    expect(p.veces('POST /solicitudes/9/documentos')).toBe(0);

    await p.llenar('valorGarantia', 25000);
    p.respuestas['GET /solicitudes/9'] = expediente({ idSubetapa: '1.3', documentos: DOCUMENTOS });
    formulario();
    await p.reposo();
    const datos = p.enviada('POST /solicitudes/9/documentos').cuerpo as FormData;
    expect([datos.get('tipo'), datos.get('garantia'), datos.get('valorGarantia')]).toEqual([
      'RESPALDO_GARANTIA',
      'A13',
      '25000',
    ]);
    expect(p.texto).toContain('2.9 MB');
    expect(p.texto).toContain('1 KB');
    await p.pulsar('Validar datos internos');
    expect(p.veces('POST /solicitudes/9/datos-internos')).toBe(1);
  });

  it('descarga un documento y avisa con el detalle del servidor si no puede', async () => {
    const guardar = vi.fn((_: Blob) => 'blob:prueba');
    URL.createObjectURL = guardar;
    const clic = vi.spyOn(HTMLAnchorElement.prototype, 'click').mockImplementation(() => undefined);
    const p = await abrir(
      'ASESOR',
      { documentos: DOCUMENTOS },
      { 'GET /solicitudes/9/documentos/1/archivo': new Blob(['%PDF']) },
    );
    await p.pulsar('Documentos');
    await p.pulsar('cedula.pdf');
    expect(guardar).toHaveBeenCalledOnce();
    expect(clic).toHaveBeenCalledOnce();
    await p.pulsar('luz.pdf');
    expect(p.texto).toContain('No se pudo descargar luz.pdf: El servidor respondió 404.');
    clic.mockRestore();
  });

  it.each([
    [{ dictamen: 'APROBADO', score: 730 }, 'Aprobada por la matriz · score 730'],
    [{ dictamen: 'RECHAZADO' }, 'La matriz rechazó la solicitud'],
    [{ dictamen: 'SUJETO_VERIFICACION' }, 'Sujeto a verificación: deriva el caso al comité.'],
    [null, 'La evaluación quedó pendiente'],
  ])('los datos externos encadenan el motor: %o', async (resultado, aviso) => {
    const p = await abrir(
      'ANALISTA',
      { idEtapa: 2, idSubetapa: '2.2' },
      { 'POST /solicitudes/9/datos-externos': { resultado } },
    );
    await p.pulsar('Validar datos externos');
    if (!resultado) await p.reposo(400); // agota las consultas del expediente
    expect(p.texto).toContain(aviso);
  });

  it('espera el dictamen que la evaluación deja después en el expediente', async () => {
    let consultas = 0;
    const p = await abrir(
      'ANALISTA',
      {},
      {
        'GET /solicitudes/9': () =>
          expediente({
            idEtapa: 2,
            idSubetapa: '2.2',
            ...(++consultas > 3 && { idSubetapa: '4.1', dictamen: 'APROBADO', score: 730 }),
          }),
        'POST /solicitudes/9/datos-externos': { resultado: null },
      },
    );
    await p.pulsar('Validar datos externos');
    await p.reposo(50);
    expect(p.texto).toContain('Aprobada por la matriz · score 730');
    expect(consultas).toBe(5); // la carga, tres esperas y el expediente final
  });

  describe('revisión de documentos', () => {
    const REVISION = 'PUT /solicitudes/9/documentos/1/revision';
    const docs = (cambios: Record<string, unknown> = {}) => [
      { ...DOCUMENTOS[0], estado: 'RECIBIDO', cargadoPor: 'asesor', ...cambios },
    ];
    const botones = (p: Pantalla) =>
      [...p.raiz.querySelectorAll('.documentos button')].map((b) => b.getAttribute('aria-label'));

    it.each(['ANALISTA', 'OPERACIONES'] as Rol[])('%s valida y rechaza con motivo', async (rol) => {
      const p = await abrir(rol, { idSubetapa: '1.3', documentos: docs() }, { [REVISION]: [] });
      await p.pulsar('Documentos');
      await p.pulsar('Validar Cédula');
      expect(p.enviada(REVISION).cuerpo).toEqual({ resultado: 'VALIDADO', observacion: null });
      expect(p.texto).toContain('Documento validado.');

      await p.pulsar('Rechazar Cédula');
      await p.pulsar('Confirmar rechazo');
      expect(p.veces(REVISION)).toBe(1);
      await p.llenar('observacionRevision', 'La foto está cortada');
      await p.pulsar('Confirmar rechazo');
      expect(p.enviada(REVISION).cuerpo).toEqual({
        resultado: 'RECHAZADO',
        observacion: 'La foto está cortada',
      });
    });

    it.each([
      ['a quien cargó el documento', 'ANALISTA', { documentos: docs({ cargadoPor: 'ANALISTA' }) }],
      ['a otros roles', 'ASESOR', { documentos: docs({ cargadoPor: 'otro' }) }],
      ['a administración', 'ADMIN', { documentos: docs() }],
      [
        'con el contrato firmado',
        'OPERACIONES',
        { estado: 'APROBADA', idSubetapa: '5.2', contratoFirmado: true, documentos: docs() },
      ],
      ['con la solicitud cerrada', 'ANALISTA', { estado: 'RECHAZADA', documentos: docs() }],
    ] as [string, Rol, Record<string, unknown>][])('no se ofrece %s', async (_, rol, cambios) => {
      const p = await abrir(rol, { idSubetapa: '1.3', ...cambios });
      await p.pulsar('Documentos');
      expect(botones(p)).toEqual(['Descargar Cédula de identidad (cedula.pdf)']);
    });

    it('un documento rechazado no completa el expediente y muestra la observación', async () => {
      const documentos = DOCUMENTOS.map((d) => ({ ...d, estado: 'VALIDADO' }));
      documentos[0] = {
        ...documentos[0],
        estado: 'RECHAZADO',
        ...{ revisadoPor: 'analista2', observacionRevision: 'Ilegible' },
      };
      const p = await abrir('ANALISTA', { idSubetapa: '1.3', documentos });
      expect(p.boton('Validar datos internos').disabled).toBe(true);
      await p.pulsar('Documentos');
      expect(p.texto).toContain('Revisado por analista2');
      expect(p.texto).toContain('Ilegible');
    });
  });

  it('si el buró no responde, la solicitud no cambia', async () => {
    const p = await abrir(
      'ANALISTA',
      { idEtapa: 2, idSubetapa: '2.2' },
      { 'POST /solicitudes/9/datos-externos': fallo(502, 'El buró no está disponible.') },
    );
    await p.pulsar('Validar datos externos');
    expect(p.texto).toContain('El buró no está disponible.');
    expect(p.veces('GET /solicitudes/9')).toBe(1);
  });

  it('si el buró no tiene historial del socio no muestra una PD del buró', async () => {
    const p = await abrir('RIESGO', {
      idEtapa: 4,
      idSubetapa: '4.1',
      dictamen: 'SUJETO_VERIFICACION',
      score: 612,
      categoriaRiesgo: 'C',
      probabilidadDefault: 0.0712,
      pdInterna: 0.0712,
      pdBuro: 0.0712,
      detalleEvaluacion: {
        metodologia: 'KISS GLM v15',
        capacidad: { cuota: 90, cuotaMaxima: 120, ingresoLiquido: 300 },
        riesgo: {
          pdInterna: 0.0712,
          pdBuro: 0.0712,
          fuentePdBuro: 'SIN_HISTORIAL',
          pdMaestra: 0.0712,
        },
        pricing: { lgd: 0.45, tnaOptima: 0.21 },
      },
    });
    expect(p.texto).toContain('Sin historial');
    expect(p.texto).not.toContain('PD del buró · 40 %');
    expect(p.texto).not.toContain('PD maestra (60/40)');
  });

  it('el comité no ve indicadores artificiales en un Nanocrédito sin PD determinada', async () => {
    const p = await abrir('COMITE', {
      idEtapa: 4,
      idSubetapa: '4.2',
      estado: 'EN_COMITE',
      dictamen: 'SUJETO_VERIFICACION',
      score: null,
      categoriaRiesgo: null,
      probabilidadDefault: null,
      pdInterna: null,
      pdBuro: null,
      tasaRaroc: 15.6,
      modelo: 'nano-digital-v2-sin-pd',
      montoSolicitado: 500,
      detalleEvaluacion: {
        metodologia: 'Nanocrédito Digital v2',
        veredicto: 'ZONA GRIS: SOCIO SIN HISTORIAL EN EL BURÓ',
        puntaje: { buro: 0, capacidad: 22, estabilidad: 14, inclusion: 5, total: 41, maximo: 60 },
        cupo: { nivel: null, final: null, plazo: 4, flujo: 387 },
        riesgo: {
          fuentePdInterna: 'NO_DETERMINADA',
          fuentePdBuro: 'SIN_HISTORIAL',
          pdInterna: null,
          pdMaestra: null,
        },
        pricing: { lgd: 0.65, perdidaEsperada: null, tnaOptima: null, tasaAplicable: 0.156 },
      },
    });
    await p.clic('#tab-evaluacion');
    const panel = p.uno('#panel-evaluacion');
    const texto = panel.textContent!.replace(/\s+/g, ' ');
    expect(texto).toContain('No determinado.');
    expect((p.uno('#montoComite') as HTMLInputElement).value).toBe('387');
    expect((p.uno('#plazoComite') as HTMLInputElement).value).toBe('4');
    expect(texto).toContain('41 de 60 · sin nivel');
    expect(texto).toContain('Monto que soporta el flujo (sin cupo asignado)');
    expect(texto).toContain('387');
    expect(texto).toContain('65 % · no determinada');
    expect(panel.querySelector('.score')).toBeNull();
    expect(panel.querySelector('pjl-riesgo')).toBeNull();
    expect(panel.querySelector('.escala')).toBeNull();
    expect(panel.querySelector('dd.negativo')).toBeNull();
    expect(texto).not.toContain('60/40');
    expect(texto).not.toContain('PD interna');
    expect(texto).not.toContain('Cupo final');
  });

  it('muestra la evaluación, los datos y la línea de tiempo', async () => {
    const p = await abrir('RIESGO', {
      idEtapa: 4,
      idSubetapa: '4.1',
      dictamen: 'SUJETO_VERIFICACION',
      score: 612,
      categoriaRiesgo: 'C',
      probabilidadDefault: 0.0812,
      pdInterna: 0.07,
      pdBuro: 0.098,
      filtroEdad: true,
      factores: [
        { factor: 'Edad', aporte: 0.2 },
        { factor: 'Plazo', aporte: -0.4 },
      ],
      detalleEvaluacion: {
        metodologia: 'KISS GLM v15',
        capacidad: { cuota: 90, cuotaMaxima: 120, ingresoLiquido: 300 },
        riesgo: { pdInterna: 0.07, pdGlm: 0.09, fuentePdInterna: 'XGBOOST', pdMaestra: 0.0812 },
        pricing: { lgd: 0.45, tnaOptima: 0.21, tarifaSuperaTecho: true },
        explicacion: { explicacion: 'Pesó la cuota.', fuentes: [{ titulo: 'Capacidad' }] },
      },
      lineaTiempo: [
        { idEtapa: 1, idSubetapa: '1.1', evento: 'CREADA' },
        { idEtapa: 4, idSubetapa: '4.1', evento: 'DICTAMEN' },
      ],
      decisiones: [{ motivo: 'Cuota sobre el 40 %' }],
    });
    expect(p.uno('.score').textContent).toBe('612');
    expect(p.texto).toContain('8,12 %');
    expect(p.texto).toContain('PD del GLM v15');
    expect(p.texto).toContain('La tarifa del producto supera el techo legal');
    expect(p.raiz.querySelectorAll('.filtros li.no')).toHaveLength(4);
    expect(p.texto).toContain('Cuota sobre el 40 %');
    for (const t of ['solicitud', 'datos', 'linea']) {
      await p.clic(`#tab-${t}`);
      expect(p.uno(`#panel-${t}`).textContent?.length).toBeGreaterThan(50);
    }
    await p.pulsar('Siguiente paso');
    expect(p.uno('.siguiente').classList).not.toContain('fuera-de-vista');
  });
});

describe('expediente: decisión (etapa 4)', () => {
  it('un monto alto aprobable no se presenta como zona gris', async () => {
    const p = await abrir('ANALISTA', {
      idEtapa: 4,
      idSubetapa: '4.2',
      dictamen: 'SUJETO_VERIFICACION',
      decisiones: [{ motivo: 'El monto supera $20,000.00: lo resuelve el comité.' }],
    });
    expect(p.texto).toContain('Sujeto a verificación: derivar al comité');
    expect(p.texto).toContain('El monto supera $20,000.00: lo resuelve el comité.');
    expect(p.texto).not.toContain('Zona gris');
  });

  it('el analista deriva la zona gris al comité con su motivo', async () => {
    const p = await abrir(
      'ANALISTA',
      { idEtapa: 4, idSubetapa: '4.1', dictamen: 'SUJETO_VERIFICACION' },
      { 'POST /decisiones/9/comite': {} },
    );
    await p.llenar('mdc', ' Cuota alta ');
    await p.pulsar('Derivar al comité');
    expect(p.enviada('POST /decisiones/9/comite').cuerpo).toEqual({ motivo: 'Cuota alta' });
  });

  it('Riesgos puede derivar por monto una oferta con condiciones y sin aceptar', async () => {
    const oferta = {
      idEtapa: 5,
      idSubetapa: '5.1',
      estado: 'APROBADA',
      dictamen: 'APROBADO',
      montoAprobado: 18000,
      plazoAprobado: 24,
      cuotaMensual: 900,
      aceptadaSocio: false,
      contratoFirmado: false,
    };
    const p = await abrir('RIESGO', oferta);
    expect(p.texto).toContain('Derivar al comité (monto alto)');
  });

  it('el fallo del comité exige motivo y acta', async () => {
    const p = await abrir(
      'COMITE',
      { idEtapa: 4, idSubetapa: '4.2', estado: 'EN_COMITE' },
      { 'PUT /decisiones/9/comite/fallo': {} },
    );
    await p.pulsar('Registrar aprobación');
    expect(p.texto).toContain('mínimo 10 caracteres');
    await p.llenar('motivo', 'Ingresos estables y garantía suficiente');
    await p.pulsar('Registrar aprobación');
    expect(p.texto).toContain('Registra el número del acta');
    expect(p.veces('PUT /decisiones/9/comite/fallo')).toBe(0);

    await p.llenar('acta', 'AC-1');
    await p.clic('input[value=RECHAZADO]');
    await p.pulsar('Registrar rechazo');
    expect(p.enviada('PUT /decisiones/9/comite/fallo').cuerpo).toMatchObject({
      dictamen: 'RECHAZADO',
      acta: 'AC-1',
      votosFavor: 3,
    });
  });

  it('quien no es del comité solo lee el caso', async () => {
    const p = await abrir('ANALISTA', { idEtapa: 4, idSubetapa: '4.2', estado: 'EN_COMITE' });
    expect(p.texto).toContain('Solo el comité de crédito registra esta resolución.');
  });

  it('el analista define las condiciones y después puede ajustarlas', async () => {
    const aprobada = { idEtapa: 4, idSubetapa: '4.3', estado: 'APROBADA' };
    const p = await abrir('ANALISTA', aprobada, { 'PUT /decisiones/9/condiciones': {} });
    await p.llenar('am', 5000);
    p.respuestas['GET /solicitudes/9'] = expediente({
      ...aprobada,
      montoAprobado: 5000,
      plazoAprobado: 12,
    });
    await p.pulsar('Definir condiciones');
    expect(p.enviada('PUT /decisiones/9/condiciones').cuerpo).toEqual({
      montoAprobado: 5000,
      plazoMeses: 12,
      tipoGarantia: null,
      detalleGarantia: null,
    });
    await p.pulsar('Ajustar condiciones');
    expect(p.texto).toContain('Definir condiciones crediticias');
    await p.pulsar('Cancelar');
    expect(p.texto).toContain('Validar expediente e instrumentar');
  });

  const PUT = 'PUT /decisiones/9/condiciones';
  const ofertada = {
    idEtapa: 5,
    idSubetapa: '5.1',
    estado: 'APROBADA',
    montoAprobado: 5000,
    plazoAprobado: 36,
    tipoGarantia: 'GARANTE_PERSONAL',
    detalleGarantia: 'Un garante personal con ingresos demostrables',
  };

  it('si la cuota supera la capacidad, muestra el monto máximo y conserva la oferta y lo escrito', async () => {
    const maximo =
      'La cuota de $870.15 supera la capacidad de pago ($558.00). A 6 meses, el monto máximo es $3,200.00.';
    const p = await abrir('ANALISTA', ofertada, { [PUT]: fallo(422, maximo) });
    await p.pulsar('Ajustar condiciones');
    await p.llenar('ap', 6);
    await p.pulsar('Definir condiciones');
    expect(p.texto).toContain(maximo);
    expect(p.raiz.querySelector<HTMLInputElement>('#ap')!.value).toBe('6');
    expect(p.raiz.querySelector<HTMLInputElement>('#am')!.value).toBe('5000');

    // El analista confirma el máximo
    p.respuestas[PUT] = expediente({ ...ofertada, montoAprobado: 3200, plazoAprobado: 6 });
    await p.llenar('am', 3200);
    await p.pulsar('Definir condiciones');
    expect(p.enviada(PUT).cuerpo).toMatchObject({ montoAprobado: 3200, plazoMeses: 6 });
    expect(p.texto).not.toContain('supera la capacidad');
  });

  describe.each(['RIESGO', 'COMITE', 'ADMIN'] as const)('%s no fija la oferta', (rol) => {
    it('sin condiciones, ve que las define el analista', async () => {
      const p = await abrir(rol, { idEtapa: 4, idSubetapa: '4.3', estado: 'APROBADA' });
      expect(p.texto).toContain('El analista de crédito define las condiciones.');
      expect(p.raiz.querySelector('#am')).toBeNull();
    });

    it('con la oferta hecha, no puede ajustarla', async () => {
      const p = await abrir(rol, ofertada);
      expect(p.texto).toContain('Validar expediente e instrumentar');
      expect(p.texto).not.toContain('Ajustar condiciones');
    });
  });

  it('el detalle de la garantía sigue al tipo elegido', async () => {
    const p = await abrir('ANALISTA', ofertada, { [PUT]: expediente(ofertada) });
    await p.pulsar('Ajustar condiciones');
    const detalle = () => p.raiz.querySelector<HTMLInputElement>('#ad')!.value;
    await p.llenar('ag', 'HIPOTECARIA');
    expect(detalle()).toBe('Hipoteca abierta sobre el inmueble declarado');
    await p.llenar('ag', 'GARANTE_PERSONAL');
    expect(detalle()).toBe(ofertada.detalleGarantia);

    // Sin un texto propio para el tipo, lo escribe el analista: vacío, la API pondría el de otra garantía
    await p.llenar('ag', 'AHORRO_ENCAJE');
    expect(detalle()).toBe('');
    await p.pulsar('Definir condiciones');
    expect(p.texto).toContain('Escribe el detalle de la garantía.');
    expect(p.veces(PUT)).toBe(0);

    await p.llenar('ag', 'Según el monto y los bienes');
    await p.pulsar('Definir condiciones');
    expect(p.enviada(PUT).cuerpo).toMatchObject({ tipoGarantia: null, detalleGarantia: null });
  });

  it('el garante personal dice cuántos se piden según el monto', async () => {
    const hipotecaria = {
      ...ofertada,
      montoAprobado: 25000,
      tipoGarantia: 'HIPOTECARIA',
      detalleGarantia: 'Hipoteca abierta sobre el inmueble declarado',
    };
    const p = await abrir('ANALISTA', hipotecaria);
    await p.pulsar('Ajustar condiciones');
    const detalle = () => p.raiz.querySelector<HTMLInputElement>('#ad')!.value;
    await p.llenar('ag', 'GARANTE_PERSONAL');
    expect(detalle()).toBe('Dos garantes personales');
    await p.llenar('am', 20000);
    expect(detalle()).toBe('Un garante personal con ingresos demostrables');
    await p.llenar('ad', 'Un garante con casa propia');
    await p.llenar('am', 25000);
    expect(detalle()).toBe('Un garante con casa propia'); // lo que escribió el analista no se pisa
  });

  it('cambiar la garantía propuesta exige una justificación, y advierte que el socio la lee', async () => {
    const p = await abrir('ANALISTA', ofertada, { [PUT]: expediente(ofertada) });
    await p.pulsar('Ajustar condiciones');
    expect(p.raiz.querySelector('#aj')).toBeNull(); // sin cambio de garantía no se pide
    await p.llenar('ag', 'SOBRE_FIRMAS');
    expect(p.texto).toContain('el socio la lee en el historial');
    await p.llenar('aj', '  corta  ');
    await p.pulsar('Definir condiciones');
    expect(p.texto).toContain('Justifica el cambio de garantía (mínimo 10 caracteres).');
    expect(p.veces(PUT)).toBe(0);
    await p.llenar('aj', ' Socio con encaje y buen historial ');
    await p.pulsar('Definir condiciones');
    expect(p.enviada(PUT).cuerpo).toMatchObject({
      tipoGarantia: 'SOBRE_FIRMAS',
      justificacion: 'Socio con encaje y buen historial',
    });
    // Un cambio posterior no hereda la justificación anterior
    await p.pulsar('Ajustar condiciones');
    await p.llenar('ag', 'HIPOTECARIA');
    expect(p.raiz.querySelector<HTMLInputElement>('#aj')!.value).toBe('');
  });

  it('reducir el detalle sin cambiar el tipo también se justifica', async () => {
    const dos = { ...ofertada, montoAprobado: 25000, detalleGarantia: 'Dos garantes personales' };
    const p = await abrir('ANALISTA', dos, { [PUT]: expediente(dos) });
    await p.pulsar('Ajustar condiciones');
    await p.llenar('ad', 'Un garante');
    await p.pulsar('Definir condiciones');
    expect(p.texto).toContain('Justifica el cambio de garantía');
    expect(p.veces(PUT)).toBe(0);
    // Si el texto cambia porque bajó el monto, es la regla del sistema: no hay nada que justificar
    await p.llenar('ag', 'GARANTE_PERSONAL');
    await p.llenar('am', 15000);
    await p.pulsar('Definir condiciones');
    expect(p.enviada(PUT).cuerpo).toEqual({
      montoAprobado: 15000,
      plazoMeses: 36,
      tipoGarantia: 'GARANTE_PERSONAL',
      detalleGarantia: 'Un garante personal con ingresos demostrables',
    });
  });

  it('un error al definir las condiciones conserva lo que escribió el analista', async () => {
    const p = await abrir('ANALISTA', ofertada, {
      [PUT]: fallo(422, 'El monto supera el aprobado en el dictamen final.'),
    });
    await p.pulsar('Ajustar condiciones');
    await p.llenar('am', 5600);
    await p.llenar('ap', 48);
    await p.pulsar('Definir condiciones');
    expect(p.texto).toContain('El monto supera el aprobado en el dictamen final.');
    const valor = (id: string) => p.raiz.querySelector<HTMLInputElement>(`#${id}`)!.value;
    expect([valor('am'), valor('ap')]).toEqual(['5600', '48']);
  });

  it('una solicitud rechazada muestra el motivo y la etapa en que cerró', async () => {
    const p = await abrir('ASESOR', {
      idEtapa: 4,
      idSubetapa: '4.1',
      estado: 'RECHAZADA',
      decisiones: [{ motivo: 'Mora vigente' }],
    });
    expect(p.texto).toContain('Mora vigente');
    expect(p.texto).toContain('Cerrada en');
  });
});

describe('expediente: formalización y desembolso (etapa 5)', () => {
  const aprobada = {
    idEtapa: 5,
    idSubetapa: '5.1',
    estado: 'APROBADA',
    montoAprobado: 5000,
    plazoAprobado: 12,
    versionOferta: 1,
    detalleGarantia: 'Hipoteca',
  };

  it('Operaciones valida, formaliza una novación con pendientes y desembolsa', async () => {
    const p = await abrir('OPERACIONES', aprobada, {
      'POST /formalizaciones/validar': {},
      'POST /formalizaciones': {},
      'POST /desembolsos': fallo(409, 'El desembolso ya existe.'),
    });
    await p.pulsar('CU-5.1 Validar expediente');
    expect(p.enviada('POST /formalizaciones/validar').cuerpo).toEqual({ idSolicitud: '9' });

    await p.llenar('tipoOp', 'NOVACION');
    await p.llenar('origen', 33);
    await p.llenar('c', true);
    await p.llenar('p', true);
    await p.llenar('fc', true);
    await p.llenar('pend', ' Inscripción en el Registro ');
    await p.pulsar('Validar expediente y registrar firmas');
    expect(p.enviada('POST /formalizaciones').cuerpo).toEqual({
      idSolicitud: '9',
      version: 1,
      contratoFirmado: true,
      pagareFirmado: true,
      firmasValidadas: true,
      garantiasConstituidas: false,
      tipoOperacion: 'NOVACION',
      idCreditoOrigen: 33,
      pendientesGarantia: 'Inscripción en el Registro',
      montoEsperado: null,
    });

    // Con el pendiente registrado la API permite desembolsar: la pantalla no espera a que la garantía se constituya
    p.respuestas['GET /solicitudes/9'] = expediente({
      ...aprobada,
      documentos: FIRMADOS,
      contratoFirmado: true,
      pagareFirmado: true,
      garantiasConstituidas: false,
      tipoOperacion: 'NOVACION',
      idCreditoOrigen: 33,
      pendientesGarantia: 'Inscripción en el Registro',
    });
    await p.pulsar('Validar expediente y registrar firmas');
    expect(p.texto).toContain('Listo para desembolso');
    expect(p.texto).toContain('Inscripción en el Registro');
    // Se acredita el neto: no se anuncia el monto aprobado como si llegara completo a la cuenta
    expect(p.texto).toContain('saldo de la operación de origen 33');
    expect(p.texto).not.toContain('Se acreditarán $5,000.00');
    await p.pulsar('Desembolsar');
    expect(p.texto).toContain('El desembolso ya existe.');
    expect(p.veces('POST /desembolsos')).toBe(1); // un desembolso nunca se reintenta
  });

  const firmada = { ...aprobada, contratoFirmado: true, pagareFirmado: true };

  it.each([
    [
      { tasa: 0.0123, valor: 61.5, origen: 'OFICIAL v1', debitado: false },
      '$61.50 (1,23 % del monto)',
    ],
    [
      { tasa: 0.01, valor: 50, origen: 'SINTETICO_UAT v1', debitado: false },
      '$50.00 (1,00 % del monto, tasa de prueba)',
    ],
    [
      { tasa: null, valor: null, origen: null, debitado: false },
      'por confirmar, la cooperativa aún no define la tasa',
    ],
    [{ tasa: null, valor: 61.5, origen: null, debitado: true }, '$61.50, ya debitado'],
  ])('la oferta informa el seguro de desgravamen: %o', async (seguroDesgravamen, texto) => {
    const p = await abrir('OPERACIONES', { ...aprobada, seguroDesgravamen });
    expect(p.texto).toContain(`Seguro de desgravamen: ${texto}.`);
  });

  it('al desembolsar anuncia cuánto se descuenta por el seguro', async () => {
    const seguroDesgravamen = { tasa: 0.01, valor: 50, origen: 'OFICIAL v1', debitado: false };
    const p = await abrir('OPERACIONES', {
      ...firmada,
      garantiasConstituidas: true,
      seguroDesgravamen,
    });
    expect(p.texto).toContain('menos el seguro de desgravamen de $50.00');
  });

  it('sin garantías ni pendientes registrados pide el pendiente y no ofrece desembolsar', async () => {
    const p = await abrir('OPERACIONES', firmada);
    expect(p.texto).toContain('registra qué falta para habilitar el desembolso');
    expect(p.texto).not.toContain('Listo para desembolso');
  });

  it('Operaciones actualiza la garantía pendiente antes de desembolsar', async () => {
    const pendiente = { ...firmada, pendientesGarantia: 'Inscripción' };
    const p = await abrir('OPERACIONES', pendiente, { 'POST /formalizaciones': {} });
    await p.pulsar('Actualizar garantías');
    await p.llenar('g', true);
    p.respuestas['GET /solicitudes/9'] = expediente({ ...firmada, garantiasConstituidas: true });
    await p.pulsar('Validar expediente y registrar firmas');
    expect(p.enviada('POST /formalizaciones').cuerpo).toMatchObject({
      garantiasConstituidas: true,
      pendientesGarantia: null,
    });
    expect(p.texto).toContain('Listo para desembolso');
    expect(p.texto).not.toContain('Actualizar garantías');
  });

  it('en una novación el Monto Esperado se envía aunque sea 0 y es el que se anuncia y se acredita', async () => {
    const p = await abrir('OPERACIONES', aprobada, {
      'POST /formalizaciones': {},
      'POST /desembolsos': { montoAcreditado: 1200.5 },
    });
    await p.llenar('tipoOp', 'NOVACION');
    await p.llenar('origen', 33);
    await p.llenar('esperado', 0);
    await p.pulsar('Validar expediente y registrar firmas');
    expect(p.enviada('POST /formalizaciones').cuerpo).toMatchObject({ montoEsperado: 0 });

    const lista = {
      ...firmada,
      documentos: FIRMADOS,
      garantiasConstituidas: true,
      montoEsperado: 1200.5,
    };
    p.respuestas['GET /solicitudes/9'] = expediente(lista);
    await p.pulsar('Validar expediente y registrar firmas');
    expect(p.texto).toContain('Se acreditarán $1,200.50');
    await p.pulsar('Desembolsar');
    expect(p.texto).toContain('Desembolso registrado: se acreditaron $1,200.50');
  });

  it('una acreditación sin confirmar se puede reintentar y no permite cambiar la operación', async () => {
    const p = await abrir(
      'OPERACIONES',
      { ...firmada, estado: 'ACREDITANDO', garantiasConstituidas: true },
      { 'POST /desembolsos': { montoAcreditado: 4950 } },
    );
    expect(p.texto).toContain('Acreditación por confirmar');
    expect(p.texto).not.toContain('Actualizar garantías');
    expect(p.texto).not.toContain('El socio rechaza las condiciones');
    await p.pulsar('Reintentar el desembolso');
    expect(p.enviada('POST /desembolsos').cuerpo).toEqual({ idSolicitud: '9' });
    expect(p.texto).toContain('Desembolso registrado: se acreditaron $4,950.00');
  });

  it('solo Operaciones reintenta la acreditación', async () => {
    const p = await abrir('ASESOR', { ...firmada, estado: 'ACREDITANDO' });
    expect(p.texto).toContain('Operaciones confirma la acreditación');
    expect(p.texto).not.toContain('Reintentar el desembolso');
  });

  it('una operación original no admite Monto Esperado 0: el socio recibiría $0 y debería todo', async () => {
    const p = await abrir('OPERACIONES', aprobada, { 'POST /formalizaciones': {} });
    await p.llenar('esperado', 0);
    await p.pulsar('Validar expediente y registrar firmas');
    expect(p.texto).toContain('En una operación original el Monto Esperado no puede ser 0');
    expect(p.veces('POST /formalizaciones')).toBe(0);
    await p.llenar('esperado', '');
    await p.pulsar('Validar expediente y registrar firmas');
    expect(p.enviada('POST /formalizaciones').cuerpo).toMatchObject({ montoEsperado: null });
  });

  it('un error al registrar las firmas conserva lo que escribió Operaciones', async () => {
    const p = await abrir('OPERACIONES', aprobada, {
      'POST /formalizaciones': fallo(422, 'La operación de origen no pertenece al socio.'),
    });
    await p.llenar('tipoOp', 'REFINANCIAMIENTO');
    await p.llenar('origen', 7);
    await p.llenar('c', true);
    await p.llenar('p', true);
    await p.pulsar('Validar expediente y registrar firmas');
    expect(p.texto).toContain('La operación de origen no pertenece al socio.');
    const valor = (n: string) => p.raiz.querySelector<HTMLInputElement>(`[name="${n}"]`)!;
    expect([valor('tipoOp').value, valor('origen').value]).toEqual(['REFINANCIAMIENTO', '7']);
    expect([valor('c').checked, valor('p').checked, valor('g').checked]).toEqual([
      true,
      true,
      false,
    ]);
  });

  it('el socio puede rechazar las condiciones', async () => {
    const p = await abrir('ASESOR', aprobada, { 'PATCH /solicitudes/9': {} });
    await p.pulsar('El socio rechaza las condiciones');
    await p.llenar('md', 'Tasa alta');
    p.respuestas['GET /solicitudes/9'] = expediente({ ...aprobada, estado: 'DESISTIDA' });
    await p.pulsar('Registrar desistimiento');
    expect(p.enviada('PATCH /solicitudes/9').cuerpo).toEqual({
      estado: 'DESISTIDA',
      motivo: 'Tasa alta',
    });
    expect(p.texto).toContain('Solicitud desistida');
  });

  it('las firmas solo se dan por comparadas con la cédula si Operaciones lo marca', async () => {
    const p = await abrir(
      'OPERACIONES',
      { ...aprobada, contratoFirmado: true, pagareFirmado: true },
      { 'POST /formalizaciones': fallo(422, 'Confirma que comparaste las firmas.') },
    );
    expect(p.texto).toContain('Comparé las firmas con la cédula del socio');
    await p.pulsar('Validar expediente y registrar firmas');
    expect(p.enviada('POST /formalizaciones').cuerpo).toMatchObject({
      contratoFirmado: true,
      firmasValidadas: false, // haber firmado antes no confirma la comparación
    });
    expect(p.texto).toContain('Confirma que comparaste las firmas.');
  });

  it('el jefe de agencia legaliza el pagaré de un crédito desembolsado', async () => {
    const p = await abrir(
      'JEFE_AGENCIA',
      {
        ...aprobada,
        idEtapa: 6,
        estado: 'DESEMBOLSADA',
        numeroOperacion: 'OP-1',
        idCredito: 1,
        documentos: FIRMADOS,
      },
      { 'PUT /desembolsos/9/legalizacion': {} },
    );
    expect(p.raiz.querySelectorAll('a[href="/cartera/1"]').length).toBeGreaterThan(0);
    await p.pulsar('Legalizar el pagaré');
    expect(p.texto).toContain('Pagaré legalizado.');
  });

  it('con el pagaré en el expediente, el jefe de agencia no ve el aviso', async () => {
    const p = await abrir('JEFE_AGENCIA', {
      ...aprobada,
      idEtapa: 6,
      estado: 'DESEMBOLSADA',
      documentos: FIRMADOS,
    });
    expect(p.boton('Legalizar el pagaré').disabled).toBe(false);
    expect(p.texto).not.toContain('Faltan en el expediente');
    await p.pulsar('Documentos');
    expect(p.uno('ul.documentos').textContent).toContain('Pagaré');
  });

  it('una solicitud en proceso todavía no admite el pagaré', async () => {
    const p = await abrir('ANALISTA', { idSubetapa: '1.3' });
    await p.pulsar('Documentos');
    expect(p.uno('#tipo-doc').textContent).not.toContain('Pagaré');
    expect(p.texto).not.toContain('Sube el contrato y el pagaré');
  });

  it('el pagaré se carga con la solicitud aprobada, y la siguiente carga conserva un tipo válido', async () => {
    const p = await abrir('ANALISTA', aprobada, { 'POST /solicitudes/9/documentos': {} });
    await p.pulsar('Documentos');
    expect(p.uno('#tipo-doc').textContent).toContain('Pagaré');
    expect(p.texto).toContain('Sube el contrato y el pagaré firmados');
    const subir = async () => {
      const campo = p.uno<HTMLInputElement>('form.subida input[type=file]');
      const archivo = new File(['x'], 'pagare.pdf', { type: 'application/pdf' });
      Object.defineProperty(campo, 'files', { value: [archivo], configurable: true });
      campo.dispatchEvent(new Event('change'));
      p.uno('form.subida').dispatchEvent(new Event('submit', { cancelable: true }));
      await p.reposo();
      return (p.enviada('POST /solicitudes/9/documentos').cuerpo as FormData).get('tipo');
    };
    await p.llenar('tipo', 'PAGARE');
    p.respuestas['GET /solicitudes/9'] = expediente({
      ...aprobada,
      documentos: [{ ...DOCUMENTOS[0], tipo: 'PAGARE' }],
    });
    expect(await subir()).toBe('PAGARE');
    expect(p.texto).toContain('Sube el contrato y el pagaré firmados'); // falta el contrato
    expect(await subir()).toBe('CONTRATO'); // el que todavía falta
  });

  it.each(['contratoFirmado', 'pagareFirmado'])(
    'solo con %s se puede devolver al comité, y ya no desistir',
    async (firma) => {
      const p = await abrir('ANALISTA', { ...aprobada, [firma]: true });
      expect(p.boton('Derivar al comité (caso firmado)').disabled).toBe(false);
      expect(p.texto).not.toContain('El socio rechaza las condiciones');
    },
  );

  it('si la carga falla conserva el tipo elegido', async () => {
    const p = await abrir('ANALISTA', aprobada, {
      'POST /solicitudes/9/documentos': fallo(500, 'No se guardó.'),
    });
    await p.pulsar('Cargar documentos');
    const tipo = p.uno<HTMLSelectElement>('#tipo-doc');
    tipo.value = 'PAGARE';
    tipo.dispatchEvent(new Event('change'));
    const campo = p.uno<HTMLInputElement>('form.subida input[type=file]');
    const archivo = new File(['x'], 'pagare.pdf', { type: 'application/pdf' });
    Object.defineProperty(campo, 'files', { value: [archivo], configurable: true });
    campo.dispatchEvent(new Event('change'));
    p.uno('form.subida').dispatchEvent(new Event('submit', { cancelable: true }));
    await p.reposo();
    expect(p.texto).toContain('No se guardó.');
    expect(p.uno<HTMLSelectElement>('#tipo-doc').value).toBe('PAGARE');
  });

  it('tras subir el contrato propone el pagaré, y con los dos, el primer tipo', async () => {
    const p = await abrir('ANALISTA', aprobada, { 'POST /solicitudes/9/documentos': {} });
    await p.pulsar('Cargar documentos');
    const subir = async (tipos: string[]) => {
      const campo = p.uno<HTMLInputElement>('form.subida input[type=file]');
      const archivo = new File(['x'], 'firmado.pdf', { type: 'application/pdf' });
      Object.defineProperty(campo, 'files', { value: [archivo], configurable: true });
      campo.dispatchEvent(new Event('change'));
      p.respuestas['GET /solicitudes/9'] = expediente({
        ...aprobada,
        documentos: tipos.map((tipo) => ({ ...DOCUMENTOS[0], tipo })),
      });
      p.uno('form.subida').dispatchEvent(new Event('submit', { cancelable: true }));
      await p.reposo();
      return p.uno<HTMLSelectElement>('#tipo-doc').value;
    };
    expect(await subir(['CONTRATO'])).toBe('PAGARE');
    expect(await subir(['CONTRATO', 'PAGARE'])).toBe('CEDULA');
  });

  it('sin permiso para leer la cartera no se ofrece abrir el crédito', async () => {
    const p = await abrir('ASESOR', {
      ...aprobada,
      idEtapa: 6,
      estado: 'DESEMBOLSADA',
      numeroOperacion: 'OP-1',
      idCredito: 1,
    });
    expect(p.texto).not.toContain('Ver crédito');
    expect(p.raiz.querySelectorAll('a[href="/cartera/1"]').length).toBe(0);
  });
});

describe('expediente: lo escrito por el comité', () => {
  const PUT = 'PUT /decisiones/9/comite/fallo';

  it('tras un error, los dos envíos llevan el mismo monto, plazo, votos, acta y motivo', async () => {
    const p = await abrir(
      'COMITE',
      { idEtapa: 4, idSubetapa: '4.2', estado: 'EN_COMITE', montoSolicitado: 9000 },
      { [PUT]: fallo(500) },
    );
    await p.llenar('montoComite', 5000);
    await p.llenar('plazoComite', 18);
    await p.llenar('vf', 4);
    await p.llenar('vc', 1);
    await p.llenar('acta', 'AC-1');
    await p.llenar('motivo', 'Ingresos estables y garantía suficiente');
    await p.pulsar('Registrar aprobación');
    expect(p.uno<HTMLInputElement>('#montoComite').value).toBe('5000');
    await p.pulsar('Registrar aprobación');
    const [primero, segundo] = p.peticiones.filter((x) => x.clave === PUT).map((x) => x.cuerpo);
    expect(primero).toMatchObject({ montoAprobado: 5000, plazo: 18 });
    expect(segundo).toEqual(primero);
  });
});

describe('expediente: Cumplimiento', () => {
  const PUT = 'PUT /solicitudes/9/cumplimiento';
  const bloqueada = { estado: 'BLOQUEADA', idSubetapa: '1.2' };

  it.each([
    ['Descartar coincidencia', 'Sí, descartar', 'DESCARTADA'],
    ['Confirmar coincidencia', 'Sí, confirmar', 'CONFIRMADA'],
  ])('%s exige motivo y confirmación', async (accion, si, resultado) => {
    const p = await abrir('CUMPLIMIENTO', bloqueada, { [PUT]: {} });
    await p.pulsar(accion);
    expect(p.texto).toContain('mínimo 10 caracteres');
    await p.llenar('motivoCumplimiento', ' Homónimo: la cédula no coincide ');
    await p.pulsar(accion);
    expect(p.veces(PUT)).toBe(0); // falta confirmar
    await p.pulsar('Cancelar');
    await p.pulsar(accion);
    await p.pulsar(si);
    expect(p.enviada(PUT).cuerpo).toEqual({
      resultado,
      motivo: 'Homónimo: la cédula no coincide',
    });
    expect(p.veces(PUT)).toBe(1);
  });

  it('un error conserva el motivo', async () => {
    const p = await abrir('CUMPLIMIENTO', bloqueada, { [PUT]: fallo(409, 'Ya fue revisada.') });
    await p.llenar('motivoCumplimiento', 'Homónimo verificado');
    await p.pulsar('Descartar coincidencia');
    await p.pulsar('Sí, descartar');
    expect(p.texto).toContain('Ya fue revisada.');
    expect(p.uno<HTMLTextAreaElement>('#motivoCumplimiento').value).toBe('Homónimo verificado');
  });

  it('una coincidencia confirmada cierra la solicitud y solo Cumplimiento lee el motivo', async () => {
    const cerrada = {
      ...bloqueada,
      estado: 'RECHAZADA',
      revisionListas: 'CONFIRMADA',
      motivoRevision: 'Es la persona listada',
    };
    const p = await abrir('CUMPLIMIENTO', cerrada);
    expect(p.texto).toContain('Coincidencia confirmada por Cumplimiento: Es la persona listada');
    expect(p.texto).not.toContain('Descartar coincidencia');
  });

  it.each(['ASESOR', 'ANALISTA', 'JEFE_AGENCIA', 'ADMIN'] as Rol[])(
    '%s no resuelve la coincidencia',
    async (rol) => {
      const p = await abrir(rol, bloqueada);
      expect(p.texto).toContain('Solicitud bloqueada');
      expect(p.texto).not.toContain('Descartar coincidencia');
      expect(p.texto).not.toContain('Confirmar coincidencia');
    },
  );
});

describe('expediente: fecha de nacimiento', () => {
  const PUT = 'PUT /solicitudes/9/fecha-nacimiento';
  const observada = {
    idSubetapa: '1.2',
    kycResultado: 'OBSERVADO',
    datosValidados: false,
    fechaNacimientoDifiere: true,
  };

  it('el Jefe de Agencia la corrige con la del Registro Civil, con motivo', async () => {
    const p = await abrir('JEFE_AGENCIA', observada, { [PUT]: {} });
    await p.pulsar('Corregir con la fecha del Registro Civil');
    expect(p.texto).toContain('mínimo 10 caracteres');
    expect(p.veces(PUT)).toBe(0);
    await p.llenar('motivoFecha', ' Cédula revisada en ventanilla ');
    await p.pulsar('Corregir con la fecha del Registro Civil');
    expect(p.enviada(PUT).cuerpo).toEqual({ motivo: 'Cédula revisada en ventanilla' });
    expect(p.texto).toContain('Fecha de nacimiento corregida');
  });

  it.each([
    ['ASESOR', observada],
    ['ADMIN', observada],
    ['JEFE_AGENCIA', { ...observada, fechaNacimientoDifiere: false }],
    ['JEFE_AGENCIA', { idSubetapa: '1.1' }],
  ] as [Rol, Record<string, unknown>][])('%s no la ve: %o', async (rol, cambios) => {
    const p = await abrir(rol, cambios);
    expect(p.texto).not.toContain('Corregir con la fecha del Registro Civil');
  });
});

describe('expediente: contrato y pagaré', () => {
  const aprobada = {
    idEtapa: 5,
    idSubetapa: '5.1',
    estado: 'APROBADA',
    montoAprobado: 5000,
    plazoAprobado: 12,
    versionOferta: 1,
    detalleGarantia: 'Hipoteca',
  };
  const firmada = {
    ...aprobada,
    contratoFirmado: true,
    pagareFirmado: true,
    garantiasConstituidas: true,
  };

  it('lo firmado y guardado no se puede desmarcar, y se envía como booleano', async () => {
    const p = await abrir(
      'OPERACIONES',
      { ...aprobada, contratoFirmado: true },
      { 'POST /formalizaciones': {} },
    );
    expect(p.uno<HTMLInputElement>('[name="c"]').disabled).toBe(true);
    expect(p.uno<HTMLInputElement>('[name="p"]').disabled).toBe(false);
    await p.pulsar('Validar expediente y registrar firmas');
    expect(p.enviada('POST /formalizaciones').cuerpo).toMatchObject({
      contratoFirmado: true,
      pagareFirmado: false,
    });
  });

  it('sin CONTRATO o PAGARE indica cuáles faltan y no desembolsa', async () => {
    const p = await abrir('OPERACIONES', firmada);
    expect(p.texto).toContain('Faltan en el expediente: Contrato de crédito y Pagaré.');
    expect(p.boton('Desembolsar').disabled).toBe(true);
  });

  it('el analista los carga desde el expediente', async () => {
    const p = await abrir('ANALISTA', firmada);
    await p.pulsar('Cargar documentos');
    expect(p.uno<HTMLSelectElement>('#tipo-doc').value).toBe('CONTRATO');
  });

  it('con el crédito desembolsado, abrir Documentos ya propone un tipo que se admite', async () => {
    const p = await abrir('ANALISTA', { ...firmada, idEtapa: 6, estado: 'DESEMBOLSADA' });
    await p.pulsar('Documentos');
    expect(p.uno<HTMLSelectElement>('#tipo-doc').value).toBe('CONTRATO');
  });

  it('el analista puede devolver al comité un caso firmado', async () => {
    const POST = 'POST /decisiones/9/comite';
    const p = await abrir('ANALISTA', firmada, { [POST]: {} });
    await p.pulsar('Derivar al comité (caso firmado)');
    expect(p.veces(POST)).toBe(1);
  });

  it('Operaciones no devuelve al comité un caso firmado', async () => {
    const o = await abrir('OPERACIONES', firmada);
    expect(o.texto).not.toContain('Derivar al comité');
  });

  it('un crédito desembolsado sin documentos no se legaliza hasta cargarlos', async () => {
    const sinDocumentos = { ...firmada, idEtapa: 6, estado: 'DESEMBOLSADA' };
    const jefe = await abrir('JEFE_AGENCIA', sinDocumentos);
    expect(jefe.boton('Legalizar el pagaré').disabled).toBe(true);
    TestBed.resetTestingModule();
    const p = await abrir('ANALISTA', sinDocumentos);
    await p.pulsar('Cargar documentos');
    expect(p.uno('#tipo-doc').textContent).toContain('Contrato de crédito');
  });

  it('validar un documento no borra lo escrito en la formalización', async () => {
    const documentos = [
      {
        idDocumento: 1,
        tipo: 'CEDULA',
        nombreArchivo: 'c.pdf',
        estado: 'RECIBIDO',
        cargadoPor: 'x',
      },
    ];
    const REVISION = 'PUT /solicitudes/9/documentos/1/revision';
    const p = await abrir('OPERACIONES', { ...aprobada, documentos }, { [REVISION]: [] });
    await p.llenar('tipoOp', 'NOVACION');
    await p.llenar('origen', 33);
    await p.pulsar('Documentos');
    await p.pulsar('Validar Cédula');
    expect(p.veces(REVISION)).toBe(1);
    expect(p.uno<HTMLInputElement>('[name="origen"]').value).toBe('33');
  });

  it('cargar un documento no borra lo escrito en las condiciones', async () => {
    const POST = 'POST /solicitudes/9/documentos';
    const p = await abrir('ANALISTA', aprobada, { [POST]: {} });
    await p.pulsar('Ajustar condiciones');
    await p.llenar('am', 4100);
    await p.pulsar('Documentos');
    const campo = p.uno<HTMLInputElement>('form.subida input[type=file]');
    const archivo = new File(['x'], 'contrato.pdf', { type: 'application/pdf' });
    Object.defineProperty(campo, 'files', { value: [archivo], configurable: true });
    campo.dispatchEvent(new Event('change'));
    p.uno('form.subida').dispatchEvent(new Event('submit', { cancelable: true }));
    await p.reposo();
    expect(p.veces(POST)).toBe(1);
    expect(p.uno<HTMLInputElement>('#am').value).toBe('4100');
  });
});

describe('expediente: central sin datos y derivación', () => {
  it.each([false, 'N'])('informado = %s no se muestra como ceros', async (informado) => {
    const p = await abrir('ANALISTA', {
      externos: [
        {
          idConsulta: 1,
          fuente: 'CENTRAL_RIESGOS_SEPS',
          informado,
          operacionesActivas: 0,
          deudaTotal: 0,
          deudaVencida: 0,
          cuotaMensualSfn: 0,
        },
      ],
    });
    await p.pulsar('Datos y buró');
    expect(p.texto).toContain('La fuente no entregó datos');
    expect(p.texto).not.toContain('$0.00');
  });

  it('una oferta aceptada también se puede derivar; decide el servidor', async () => {
    const p = await abrir(
      'ANALISTA',
      {
        idEtapa: 5,
        idSubetapa: '5.1',
        estado: 'APROBADA',
        montoAprobado: 18000,
        aceptadaSocio: true,
        contratoFirmado: false,
      },
      { 'POST /decisiones/9/comite': fallo(409, 'La oferta todavía cabe en el límite.') },
    );
    await p.pulsar('Derivar al comité (monto alto)');
    expect(p.texto).toContain('La oferta todavía cabe en el límite.');
  });
});
