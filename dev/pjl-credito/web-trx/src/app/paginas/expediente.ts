import {
  ChangeDetectionStrategy,
  Component,
  DestroyRef,
  computed,
  effect,
  inject,
  input,
  signal,
} from '@angular/core';
import { NgTemplateOutlet } from '@angular/common';
import { FormsModule } from '@angular/forms';
import { RouterLink } from '@angular/router';
import { Api, ETAPAS, LEE_CARTERA, Sesion, errorAlAbrir, mensajeError } from '../nucleo/api';
import { Avisos, FORMATOS, dinero, porcentaje } from '../nucleo/formato';
import { Riesgo } from '../ui/etapas';
import { Icono } from '../ui/icono';
import { OpcionVista, Vistas } from '../ui/vistas';
import { ESTADOS } from '../ui/tabla-solicitudes';
import { Metodologia } from '../ui/metodologia';
import { TramitesSocio } from '../ui/tramites-socio';

type Exp = Record<string, any>;
type Pestana = 'evaluacion' | 'solicitud' | 'datos' | 'documentos' | 'linea';

const DOCS = [
  { tipo: 'CEDULA', texto: 'Cédula de identidad' },
  { tipo: 'PLANILLA_SERVICIO', texto: 'Planilla de servicio básico' },
  { tipo: 'ROL_PAGOS', texto: 'Rol de pagos' },
  { tipo: 'RUC_RISE', texto: 'RUC o RISE' },
  { tipo: 'DECLARACION_SRI', texto: 'Declaración de impuestos' },
  { tipo: 'RESPALDO_GARANTIA', texto: 'Respaldo de garantía' },
  { tipo: 'CONTRATO', texto: 'Contrato de crédito' },
  { tipo: 'PAGARE', texto: 'Pagaré' },
  { tipo: 'OTRO', texto: 'Otro documento' },
];
/** Se firman con la oferta aprobada; sin ellos no se desembolsa ni se legaliza (CU-5.2 y CU-5.3). */
const FIRMADOS = ['CONTRATO', 'PAGARE'];
const GARANTIAS = [
  { codigo: 'A11', texto: 'Garante personal' },
  { codigo: 'A12', texto: 'Prenda' },
  { codigo: 'A13', texto: 'Hipoteca' },
];
/** Detalle que lee el socio según la garantía que elige el analista. El encaje no tiene uno fijo: se escribe. */
const DETALLE_GARANTIA: Record<string, string | undefined> = {
  SOBRE_FIRMAS: 'Firma del deudor y cónyuge',
  HIPOTECARIA: 'Hipoteca abierta sobre el inmueble declarado',
  PRENDARIA: 'Prenda sobre el vehículo declarado',
};
/** Misma regla que la oferta del sistema (MotorScoring): dos garantes sobre el umbral del comité. */
const UN_GARANTE = 'Un garante personal con ingresos demostrables';
const DOS_GARANTES = 'Dos garantes personales';
const MONTO_DOS_GARANTES = 20000;
/** Consultas del expediente mientras la evaluación termina en segundo plano. */
export const ESPERA_EVALUACION = { intentos: 20, ms: 1500 };
const FILTROS = [
  {
    clave: 'filtroEdad',
    texto: 'Edad y plazo dentro de la política (18 a 75 años al vencimiento)',
  },
  {
    clave: 'filtroCapacidadMinima',
    texto: 'Cuota dentro de la máxima permisible del ingreso líquido (60 % consumo, 50 % micro)',
  },
  {
    clave: 'filtroMoraVigente',
    texto: 'Sin deuda vencida, demanda judicial ni operaciones propias en mora',
  },
  { clave: 'filtroSobreendeudamiento', texto: 'Endeudamiento proyectado hasta 70 %' },
  { clave: 'filtroListas', texto: 'Listas UAFE, OFAC y ONU satisfactorias' },
];
const CORTES = [
  { cat: 'E', desde: 0, hasta: 500 },
  { cat: 'D', desde: 500, hasta: 580 },
  { cat: 'C', desde: 580, hasta: 650 },
  { cat: 'B', desde: 650, hasta: 720 },
  { cat: 'A', desde: 720, hasta: 1000 },
];

@Component({
  selector: 'pjl-expediente',
  changeDetection: ChangeDetectionStrategy.OnPush,
  imports: [
    NgTemplateOutlet,
    FormsModule,
    RouterLink,
    Riesgo,
    Icono,
    Vistas,
    Metodologia,
    TramitesSocio,
    ...FORMATOS,
  ],
  templateUrl: './expediente.html',
  styleUrl: './expediente.css',
})
export class Expediente {
  private readonly api = inject(Api);
  private readonly avisos = inject(Avisos);
  protected readonly sesion = inject(Sesion);
  protected readonly veCartera = this.sesion.puede(...LEE_CARTERA);
  readonly id = input.required<string>();

  protected readonly exp = signal<Exp | null>(null);
  protected readonly error = signal<string | null>(null);
  protected readonly trabajando = signal<string | null>(null);
  protected readonly descargando = signal<number | null>(null);
  protected readonly errorAccion = signal<string | null>(null);
  protected readonly pestana = signal<Pestana>('evaluacion');
  /** Pantallas pequeñas: se ve «Siguiente paso» (ruta y acción) o el contenido de una pestaña. */
  protected readonly enPaso = signal(true);
  protected readonly vistaChica = computed(() => (this.enPaso() ? 'paso' : this.pestana()));
  protected readonly vistasChicas = computed<OpcionVista[]>(() => [
    { id: 'paso', texto: 'Siguiente paso' },
    { id: 'evaluacion', texto: 'Evaluación' },
    { id: 'solicitud', texto: 'Solicitud' },
    { id: 'datos', texto: 'Datos y buró' },
    { id: 'documentos', texto: 'Documentos', cuenta: this.exp()?.['documentos']?.length },
    { id: 'linea', texto: 'Línea de tiempo' },
  ]);
  protected readonly etapas = ETAPAS;
  /** Contrato y pagaré se firman con la oferta aprobada (CU-5.2): antes no se ofrecen como tipo. */
  protected readonly docs = computed(() => {
    const estado = this.exp()?.['estado'];
    return DOCS.filter((d) => {
      if (estado === 'DESEMBOLSADA') return FIRMADOS.includes(d.tipo);
      return estado === 'APROBADA' || !FIRMADOS.includes(d.tipo);
    });
  });
  protected readonly garantias = GARANTIAS;
  protected readonly filtros = FILTROS;
  protected readonly cortes = CORTES;
  protected readonly ajustando = signal(false);
  protected justificacionGarantia = '';

  // Formularios
  protected comite = {
    dictamen: 'APROBADO',
    motivo: '',
    acta: '',
    votosFavor: 3,
    votosContra: 0,
    montoAprobado: 0,
    plazo: 0,
  };
  protected motivoDerivacion = '';
  protected motivoDesistimiento = '';
  protected codigoDactilarKyc = '';
  protected motivoDesbloqueo = '';
  protected motivoFecha = '';
  protected motivoCumplimiento = '';
  /** Resolución de Cumplimiento que espera confirmación. */
  protected readonly porConfirmar = signal<'DESCARTADA' | 'CONFIRMADA' | null>(null);
  /** Documento cuyo rechazo se está escribiendo. */
  protected readonly rechazando = signal<number | null>(null);
  protected observacionRevision = '';
  protected readonly desistiendo = signal(false);
  protected readonly actualizando = signal(false);
  protected ajuste = { montoAprobado: 0, plazoMeses: 0, tipoGarantia: '', detalleGarantia: '' };
  protected formal: {
    contratoFirmado: boolean;
    pagareFirmado: boolean;
    firmasValidadas: boolean;
    garantiasConstituidas: boolean;
    tipoOperacion: 'NUEVA' | 'NOVACION' | 'REFINANCIAMIENTO' | 'REESTRUCTURACION';
    idCreditoOrigen: number | null;
    pendientesGarantia: string;
    montoEsperado: number | null;
  } = {
    contratoFirmado: false,
    pagareFirmado: false,
    firmasValidadas: false,
    garantiasConstituidas: false,
    tipoOperacion: 'NUEVA',
    idCreditoOrigen: null,
    pendientesGarantia: '',
    montoEsperado: null,
  };
  protected tipoDoc = 'CEDULA';
  /** CU-1.3 «extend»: garantía que sustenta el respaldo (opcional). */
  protected garantiaDoc: { codigo: string; valor: number | null } = { codigo: '', valor: null };
  protected archivo: File | null = null;

  protected readonly estado = computed(
    () => ESTADOS[this.exp()?.['estado']] ?? { texto: '', clase: 'neutro' },
  );
  protected readonly sub = computed(() => String(this.exp()?.['idSubetapa'] ?? '1.1'));
  /** Un documento rechazado no cuenta: hay que volver a cargarlo. */
  protected readonly docsCargados = computed<string[]>(() =>
    (this.exp()?.['documentos'] ?? [])
      .filter((d: Exp) => d['estado'] !== 'RECHAZADO')
      .map((d: Exp) => d['tipo']),
  );
  protected readonly docsCompletos = computed(() => {
    const t = this.docsCargados();
    return (
      t.includes('CEDULA') &&
      t.includes('PLANILLA_SERVICIO') &&
      ['ROL_PAGOS', 'RUC_RISE', 'DECLARACION_SRI'].some((x) => t.includes(x))
    );
  });
  protected readonly factores = computed(() => {
    const f: Exp[] = this.exp()?.['factores'] ?? [];
    const max = Math.max(...f.map((x) => Math.abs(x['aporte'])), 0.01);
    return f.map((x): Exp => ({ ...x, ancho: Math.round((Math.abs(x['aporte']) / max) * 100) }));
  });
  /** Metodología KISS GLM v15 o nanocrédito v2 (tb_evaluacion.detalle). */
  protected readonly det = computed<Exp | null>(() => this.exp()?.['detalleEvaluacion'] ?? null);
  /** Sin historial, solo KISS conserva la PD interna (ADR 0008). */
  protected readonly sinBuro = computed(
    () => this.det()?.['riesgo']?.['fuentePdBuro'] === 'SIN_HISTORIAL',
  );
  /** Nanocrédito sin buró: la evaluación existe, pero no hay PD, score ni categoría que mostrar. */
  protected readonly sinPd = computed(
    () => this.det()?.['riesgo']?.['fuentePdInterna'] === 'NO_DETERMINADA',
  );
  protected readonly limiteNano = computed<number | null>(() => {
    const cupo = this.det()?.['cupo'];
    const limite = this.sinPd() ? cupo?.flujo : cupo?.final;
    return limite == null ? null : Math.min(limite, this.exp()?.['montoSolicitado']);
  });
  protected readonly usoCuota = computed(() => {
    const c = this.det()?.['capacidad'];
    if (!c?.['cuotaMaxima']) return null;
    return Math.round((Number(c['cuota']) / Number(c['cuotaMaxima'])) * 1000) / 10;
  });
  protected readonly marcador = computed(() =>
    Math.min(100, Math.max(0, (Number(this.exp()?.['score'] ?? 0) / 1000) * 100)),
  );
  protected readonly lineaPorEtapa = computed(() => {
    const eventos: Exp[] = this.exp()?.['lineaTiempo'] ?? [];
    return ETAPAS.map((e) => ({
      ...e,
      eventos: eventos.filter((x) => x['idEtapa'] === e.id),
    })).filter((g) => g.eventos.length);
  });
  protected readonly ultimaDecision = computed(() => {
    const d: Exp[] = this.exp()?.['decisiones'] ?? [];
    return d.length ? d[d.length - 1] : null;
  });
  /** Listo para desembolso: firmado y con la garantía constituida o su pendiente registrado (CU-5.2). */
  protected readonly formalizado = computed(() => {
    const e = this.exp();
    return (
      !!e?.['contratoFirmado'] &&
      !!e['pagareFirmado'] &&
      (!!e['garantiasConstituidas'] || !!e['pendientesGarantia'])
    );
  });

  protected readonly faltanFirmados = computed(() =>
    FIRMADOS.filter((t) => !this.docsCargados().includes(t)),
  );

  private activo = true;

  /** El contrato o el pagaré que falta; si no, el primer tipo que admite el estado de la solicitud. */
  private siguienteTipo(): string {
    const admite = this.docs().map((d) => d.tipo as string);
    return this.faltanFirmados().find((t) => admite.includes(t)) ?? admite[0];
  }

  constructor() {
    inject(DestroyRef).onDestroy(() => (this.activo = false));
    effect(() => {
      void this.cargar(this.id());
    });
  }

  protected async cargar(id = this.id()): Promise<void> {
    try {
      const e = await this.api.get<Exp>(`/solicitudes/${id}`);
      this.exp.set(e);
      this.error.set(null);
      this.formal = {
        contratoFirmado: !!e['contratoFirmado'],
        pagareFirmado: !!e['pagareFirmado'],
        firmasValidadas: false, // se confirma en cada registro
        garantiasConstituidas: !!e['garantiasConstituidas'],
        tipoOperacion: e['tipoOperacion'] ?? 'NUEVA',
        idCreditoOrigen: e['idCreditoOrigen'] ?? null,
        pendientesGarantia: e['pendientesGarantia'] ?? '',
        montoEsperado: e['montoEsperado'] ?? null,
      };
      this.comite.montoAprobado = this.limiteNano() ?? e['montoSolicitado'];
      this.comite.plazo = this.det()?.['cupo']?.plazo ?? e['plazoMeses'];
      this.ajuste = {
        montoAprobado:
          e['montoAprobado'] ??
          this.ultimaDecision()?.['montoAprobado'] ??
          this.comite.montoAprobado,
        plazoMeses: e['plazoAprobado'] ?? this.ultimaDecision()?.['plazo'] ?? this.comite.plazo,
        tipoGarantia: e['tipoGarantia'] ?? '',
        detalleGarantia: e['detalleGarantia'] ?? '',
      };
      if (e['score'] == null && !this.sinPd() && this.pestana() === 'evaluacion')
        this.pestana.set('solicitud');
    } catch (err) {
      this.error.set(errorAlAbrir(err, 'La solicitud'));
    }
  }

  private async accion<T>(
    nombre: string,
    fn: () => Promise<T>,
    exito: string | ((r: T) => string),
  ): Promise<boolean> {
    this.trabajando.set(nombre);
    this.errorAccion.set(null);
    try {
      const r = await fn();
      // Cargar o revisar documentos no es enviar un formulario: lo escrito se queda
      if (['subir', 'revision', 'validar'].includes(nombre)) await this.recargarSinPerder();
      else await this.cargar();
      this.avisos.mostrar(typeof exito === 'function' ? exito(r) : exito);
      return true;
    } catch (err) {
      this.errorAccion.set(mensajeError(err));
      // Algunas respuestas de error dejan cambios confirmados (p. ej. KYC 422: solicitud BLOQUEADA)
      await this.recargarSinPerder();
      return false;
    } finally {
      this.trabajando.set(null);
    }
  }

  /** Recarga el expediente y repone lo escrito en el comité, las condiciones y la formalización. */
  private async recargarSinPerder(): Promise<void> {
    const comite = { ...this.comite };
    const ajuste = { ...this.ajuste };
    const formal = { ...this.formal };
    await this.cargar();
    const e = this.exp();
    this.comite = comite;
    this.ajuste = ajuste;
    this.formal = {
      ...formal,
      contratoFirmado: formal.contratoFirmado || !!e?.['contratoFirmado'],
      pagareFirmado: formal.pagareFirmado || !!e?.['pagareFirmado'],
    };
  }

  protected codigoDactilarValido() {
    return /^[A-Z0-9]{10}$/i.test(this.codigoDactilarKyc.trim());
  }

  protected validarIdentidad() {
    const codigoDactilar = this.codigoDactilarKyc.trim().toUpperCase();
    return this.accion(
      'kyc',
      () =>
        this.api.post<{ resultado: string }>(`/solicitudes/${this.id()}/kyc`, { codigoDactilar }),
      (r) =>
        r.resultado === 'APROBADO'
          ? 'Identidad validada en el Registro Civil y en las listas restrictivas.'
          : 'Identidad observada: los datos no coinciden con el Registro Civil. Requiere verificación presencial.',
    );
  }

  /** CU-1.2: el Jefe de Agencia autoriza otros intentos de código dactilar. */
  protected async desbloquearKyc() {
    const motivo = this.motivoDesbloqueo.trim();
    if (motivo.length < 10) {
      this.errorAccion.set('Escribe el motivo del desbloqueo (mínimo 10 caracteres).');
      return;
    }
    const listo = await this.accion(
      'desbloqueo',
      () => this.api.post(`/solicitudes/${this.id()}/kyc/desbloqueo`, { motivo }),
      'Nuevos intentos autorizados: el asesor puede volver a validar la identidad.',
    );
    if (listo) this.motivoDesbloqueo = '';
  }

  /** CU-1.2: la fecha la toma el servidor del Registro Civil; aquí solo va el motivo. */
  protected async corregirFechaNacimiento() {
    const motivo = this.motivoFecha.trim();
    if (motivo.length < 10) {
      this.errorAccion.set('Escribe el motivo de la corrección (mínimo 10 caracteres).');
      return;
    }
    const lista = await this.accion(
      'fecha',
      () => this.api.put(`/solicitudes/${this.id()}/fecha-nacimiento`, { motivo }),
      'Fecha de nacimiento corregida con la del Registro Civil. Vuelve a validar la identidad.',
    );
    if (lista) this.motivoFecha = '';
  }

  protected pedirConfirmacion(resultado: 'DESCARTADA' | 'CONFIRMADA') {
    if (this.motivoCumplimiento.trim().length < 10) {
      this.errorAccion.set('Escribe el motivo de la resolución (mínimo 10 caracteres).');
      return;
    }
    this.errorAccion.set(null);
    this.porConfirmar.set(resultado);
  }

  /** PLA/FT: Cumplimiento descarta (homónimo) o confirma la coincidencia. */
  protected async resolverCoincidencia() {
    const resultado = this.porConfirmar();
    if (!resultado) return;
    const lista = await this.accion(
      'cumplimiento',
      () =>
        this.api.put(`/solicitudes/${this.id()}/cumplimiento`, {
          resultado,
          motivo: this.motivoCumplimiento.trim(),
        }),
      resultado === 'DESCARTADA' ? 'Coincidencia descartada.' : 'Coincidencia confirmada.',
    );
    this.porConfirmar.set(null);
    if (lista) this.motivoCumplimiento = '';
  }

  /** SD-02 · CU-2.1: datos internos del core. */
  protected datosInternos() {
    return this.accion(
      'internos',
      () => this.api.post(`/solicitudes/${this.id()}/datos-internos`),
      'Datos internos consultados en el core de la cooperativa.',
    );
  }

  /** SD-02 · CU-2.2 y CU-2.3; el motor encadena SD-03 (score) y CU-4.1 (matriz). */
  protected async datosExternos() {
    this.trabajando.set('motor');
    this.errorAccion.set(null);
    const id = this.id();
    try {
      const r = await this.api.post<{ resultado: Exp | null }>(`/solicitudes/${id}/datos-externos`);
      const evaluada = r.resultado ?? (await this.esperarDictamen(id));
      if (!this.activo || id !== this.id()) return;
      await this.cargar();
      this.verVista('evaluacion');
      const d = evaluada?.['dictamen'];
      this.avisos.mostrar(
        !d
          ? 'Datos consolidados. La evaluación quedó pendiente y se reintentará automáticamente.'
          : d === 'APROBADO'
            ? `Aprobada por la matriz · score ${evaluada?.['score']}. Define las condiciones.`
            : d === 'RECHAZADO'
              ? 'La matriz rechazó la solicitud. Revisa los factores.'
              : 'Sujeto a verificación: deriva el caso al comité.',
        d === 'RECHAZADO' ? 'info' : 'ok',
      );
    } catch (err) {
      if (id === this.id()) this.errorAccion.set(mensajeError(err));
    } finally {
      // Si ya se abrió otro expediente, conserva su propio estado
      if (id === this.id()) this.trabajando.set(null);
    }
  }

  /** La API responde al consolidar los datos; el dictamen aparece después en el expediente. */
  private async esperarDictamen(id: string): Promise<Exp | null> {
    for (let i = 0; i < ESPERA_EVALUACION.intentos && this.activo && id === this.id(); i++) {
      if (i) await new Promise((listo) => setTimeout(listo, ESPERA_EVALUACION.ms));
      const e = await this.api.get<Exp>(`/solicitudes/${id}`).catch(() => null);
      if (e?.['dictamen']) return e;
    }
    return null;
  }

  /** CU-1.3: revisa los documentos otra persona, nunca quien los cargó. La API aplica la misma regla. */
  protected puedeRevisar(d: Exp): boolean {
    const e = this.exp();
    const usuario = this.sesion.usuario()?.usuario.toLowerCase();
    return (
      (this.sesion.es('ANALISTA') || this.sesion.es('OPERACIONES')) &&
      usuario !== String(d['cargadoPor'] ?? '').toLowerCase() &&
      ['EN_PROCESO', 'EN_COMITE', 'APROBADA'].includes(e?.['estado']) &&
      this.sub() >= '1.3' &&
      !e?.['contratoFirmado'] &&
      !e?.['pagareFirmado']
    );
  }

  protected abrirRechazo(d: Exp) {
    this.observacionRevision = '';
    this.rechazando.set(d['idDocumento']);
  }

  protected async revisar(d: Exp, resultado: 'VALIDADO' | 'RECHAZADO') {
    const observacion = this.observacionRevision.trim();
    if (resultado === 'RECHAZADO' && !observacion) {
      this.avisos.mostrar('Escribe por qué rechazas el documento.', 'error');
      return;
    }
    const lista = await this.accion(
      'revision',
      () =>
        this.api.put(`/solicitudes/${this.id()}/documentos/${d['idDocumento']}/revision`, {
          resultado,
          observacion: resultado === 'RECHAZADO' ? observacion : null,
        }),
      resultado === 'VALIDADO' ? 'Documento validado.' : 'Documento rechazado.',
    );
    if (lista) this.rechazando.set(null);
    else this.avisos.mostrar(this.errorAccion() ?? 'No se pudo revisar el documento.', 'error');
  }

  /** SD-04 · CU-4.2: el analista deriva el caso al comité. */
  protected derivarComite() {
    return this.accion(
      'derivar',
      () =>
        this.api.post(`/decisiones/${this.id()}/comite`, {
          motivo: this.motivoDerivacion.trim() || null,
        }),
      'Caso derivado al comité de crédito.',
    );
  }

  /** SD-05 [cliente rechaza]: la solicitud queda desistida. */
  protected desistir() {
    return this.accion(
      'desistir',
      async () => {
        await this.api.patch(`/solicitudes/${this.id()}`, {
          estado: 'DESISTIDA',
          motivo: this.motivoDesistimiento.trim() || null,
        });
        this.desistiendo.set(false);
      },
      'Solicitud desistida: el proceso terminó.',
    );
  }

  protected resolverComite() {
    if (this.comite.motivo.trim().length < 10) {
      this.errorAccion.set('Escribe el motivo de la resolución (mínimo 10 caracteres).');
      return;
    }
    if (!this.comite.acta.trim()) {
      this.errorAccion.set('Registra el número del acta del comité.');
      return;
    }
    return this.accion(
      'comite',
      () => this.api.put(`/decisiones/${this.id()}/comite/fallo`, { ...this.comite }),
      this.comite.dictamen === 'APROBADO'
        ? 'Fallo registrado: aprobado. El analista define las condiciones.'
        : 'Fallo registrado: rechazado.',
    );
  }

  /** El detalle sigue al tipo: si quedara el anterior, el socio leería una garantía que no es. */
  protected elegirGarantia(tipo: string) {
    this.ajuste.tipoGarantia = tipo;
    this.ajuste.detalleGarantia = this.detallePropuesto();
  }

  protected cambiarMonto(monto: number) {
    const sinEditar = this.ajuste.detalleGarantia === this.detallePropuesto();
    this.ajuste.montoAprobado = monto;
    if (sinEditar) this.ajuste.detalleGarantia = this.detallePropuesto();
  }

  /** Texto que corresponde al tipo y al monto del formulario; vacío si lo pone la API o debe escribirlo el analista. */
  private detallePropuesto(): string {
    const { tipoGarantia: tipo, montoAprobado } = this.ajuste;
    const e = this.exp();
    const ofertado: string = (tipo && tipo === e?.['tipoGarantia'] && e['detalleGarantia']) || '';
    if (tipo === 'GARANTE_PERSONAL' && ['', UN_GARANTE, DOS_GARANTES].includes(ofertado))
      return montoAprobado > MONTO_DOS_GARANTES ? DOS_GARANTES : UN_GARANTE;
    return ofertado || DETALLE_GARANTIA[tipo] || '';
  }

  /** Seguro de la oferta. Sin tasa vigente (A-02) se dice que está por confirmar: no se muestra como $0. */
  protected seguro(): string {
    const s = this.exp()?.['seguroDesgravamen'];
    if (s?.valor == null) return 'por confirmar, la cooperativa aún no define la tasa';
    if (s.debitado) return `${dinero(s.valor)}, ya debitado`;
    const prueba = s.origen?.startsWith('SINTETICO') ? ', tasa de prueba' : '';
    return `${dinero(s.valor)} (${porcentaje(s.tasa, 2, true)} del monto${prueba})`;
  }

  /** La garantía ya no es la de la oferta ni la que propone el sistema. */
  protected cambiaGarantia(): boolean {
    const { tipoGarantia: tipo, detalleGarantia } = this.ajuste;
    return (
      (!!tipo && tipo !== this.exp()?.['tipoGarantia']) ||
      detalleGarantia.trim() !== this.detallePropuesto()
    );
  }

  /** SD-04 · CU-4.3: si la cuota pasa la máxima permisible, la API responde 422 con el monto que sí cabe. */
  protected async guardarAjuste() {
    const a = this.ajuste;
    if (a.tipoGarantia && !a.detalleGarantia.trim()) {
      this.errorAccion.set('Escribe el detalle de la garantía.');
      return;
    }
    const justificar = this.cambiaGarantia();
    const justificacion = this.justificacionGarantia.trim();
    if (justificar && justificacion.length < 10) {
      this.errorAccion.set('Justifica el cambio de garantía (mínimo 10 caracteres).');
      return;
    }
    await this.accion(
      'ajuste',
      async () => {
        await this.api.put(`/decisiones/${this.id()}/condiciones`, {
          ...a,
          tipoGarantia: a.tipoGarantia || null,
          detalleGarantia: a.detalleGarantia || null,
          ...(justificar && { justificacion }),
        });
        this.ajustando.set(false);
        this.justificacionGarantia = '';
      },
      'Condiciones definidas y enviadas al socio.',
    );
  }

  /** SD-05 · CU-5.1: aprobación, ficha del socio en el core y declaraciones PEPS. */
  protected validarExpediente() {
    return this.accion(
      'validar',
      () => this.api.post('/formalizaciones/validar', { idSolicitud: this.id() }),
      'Expediente validado.',
    );
  }

  /** SD-05 · CU-5.2: instrumentar y firmar según el tipo de operación. */
  protected async formalizar() {
    const f = this.formal;
    if (f.tipoOperacion === 'NUEVA' && f.montoEsperado === 0) {
      this.errorAccion.set(
        'En una operación original el Monto Esperado no puede ser 0: déjalo vacío para acreditar el neto.',
      );
      return;
    }
    const guardada = await this.accion(
      'formal',
      () =>
        this.api.post('/formalizaciones', {
          idSolicitud: this.id(),
          version: this.exp()?.['versionOferta'],
          contratoFirmado: !!f.contratoFirmado,
          pagareFirmado: !!f.pagareFirmado,
          firmasValidadas: f.firmasValidadas,
          garantiasConstituidas: f.garantiasConstituidas,
          tipoOperacion: f.tipoOperacion,
          idCreditoOrigen: f.tipoOperacion === 'NUEVA' ? null : f.idCreditoOrigen,
          pendientesGarantia: f.garantiasConstituidas ? null : f.pendientesGarantia.trim() || null,
          montoEsperado: f.montoEsperado ?? null, // 0 solo vale si la operación cancela otra
        }),
      'Formalización guardada.',
    );
    if (guardada) this.actualizando.set(false);
  }

  /** SD-05 · CU-5.3: el Jefe de Agencia legaliza el pagaré al cierre del día; la API no recibe el archivo. */
  protected legalizar() {
    return this.accion(
      'legalizar',
      () => this.api.put(`/desembolsos/${this.id()}/legalizacion`, {}),
      'Pagaré legalizado.',
    );
  }

  protected desembolsar() {
    return this.accion(
      'desembolso',
      () => this.api.post<{ montoAcreditado?: number }>('/desembolsos', { idSolicitud: this.id() }),
      (r) =>
        r?.montoAcreditado == null
          ? 'Desembolso registrado.'
          : `Desembolso registrado: se acreditaron ${dinero(r.montoAcreditado)} en la cuenta del socio.`,
    );
  }

  protected elegirArchivo(ev: Event) {
    this.archivo = (ev.target as HTMLInputElement).files?.[0] ?? null;
  }

  protected async subir(form: HTMLFormElement): Promise<void> {
    if (!this.archivo) {
      this.errorAccion.set('Elige un archivo PDF o una imagen.');
      return;
    }
    const datos = new FormData();
    datos.append('tipo', this.tipoDoc);
    datos.append('archivo', this.archivo);
    if (this.tipoDoc === 'RESPALDO_GARANTIA' && this.garantiaDoc.codigo) {
      if (!this.garantiaDoc.valor) {
        this.errorAccion.set('Indica el valor o la cobertura de la garantía.');
        return;
      }
      datos.append('garantia', this.garantiaDoc.codigo);
      datos.append('valorGarantia', String(this.garantiaDoc.valor));
    }
    const guardado = await this.accion(
      'subir',
      async () => {
        await this.api.subir(`/solicitudes/${this.id()}/documentos`, datos);
        this.archivo = null;
        this.garantiaDoc = { codigo: '', valor: null };
        form.reset();
      },
      'Documento guardado en el expediente digital.',
    );
    if (guardado) this.tipoDoc = this.siguienteTipo(); // con el expediente ya recargado; reset() lo deja en null
  }

  protected async descargar(d: Exp): Promise<void> {
    this.descargando.set(d['idDocumento']);
    try {
      await this.api.descargar(
        `/solicitudes/${this.id()}/documentos/${d['idDocumento']}/archivo`,
        d['nombreArchivo'],
      );
    } catch (e) {
      this.avisos.mostrar(
        `No se pudo descargar ${d['nombreArchivo']}: ${mensajeError(e)}`,
        'error',
      );
    } finally {
      this.descargando.set(null);
    }
  }

  /** Abre el componente de documentos en el primer documento firmado que falta. */
  protected cargarFirmados() {
    this.tipoDoc = this.faltanFirmados()[0] ?? 'CONTRATO';
    this.verVista('documentos');
  }

  /** Abre una pestaña (o «Siguiente paso»); en pantallas pequeñas también cambia la sección visible. */
  protected verVista(v: string): void {
    if (v === 'documentos' && !this.docs().some((d) => d.tipo === this.tipoDoc)) {
      this.tipoDoc = this.siguienteTipo();
    }
    if (v === 'paso') {
      this.enPaso.set(true);
      return;
    }
    this.pestana.set(v as Pestana);
    this.enPaso.set(false);
  }

  protected tieneDoc(tipo: string) {
    return this.docsCargados().includes(tipo);
  }
  protected nombreGarantia(codigo: string) {
    return GARANTIAS.find((g) => g.codigo === codigo)?.texto ?? codigo;
  }
  protected nombreDoc(tipo: string) {
    return DOCS.find((d) => d.tipo === tipo)?.texto ?? tipo;
  }
  protected nombresFaltantes(): string {
    return this.faltanFirmados()
      .map((t) => this.nombreDoc(t))
      .join(' y ');
  }
  protected kb(b: number) {
    return b > 1048576
      ? `${(b / 1048576).toFixed(1)} MB`
      : `${Math.max(1, Math.round(b / 1024))} KB`;
  }
  protected marca(idEtapa: number): string {
    const e = this.exp();
    if (!e) return 'pendiente';
    if (e['estado'] === 'DESEMBOLSADA') return idEtapa < 6 ? 'hecha' : 'actual';
    if (idEtapa < e['idEtapa']) return 'hecha';
    if (idEtapa === e['idEtapa']) return e['estado'] === 'RECHAZADA' ? 'rechazada' : 'actual';
    return 'pendiente';
  }
  protected suma(obj: Exp | null, claves: string[]): number {
    return claves.reduce((t, k) => t + Number(obj?.[k] ?? 0), 0);
  }
}
