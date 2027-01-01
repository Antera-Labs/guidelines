import { useCallback, useEffect, useRef, useState, type ChangeEvent } from 'react';
import { createPortal } from 'react-dom';
import { Link, useParams } from 'react-router';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import {
  ArrowLeft,
  Camera,
  CircleCheck,
  FileText,
  FileUp,
  IdCard,
  Images,
  Send,
} from 'lucide-react';
import { api, mensaje, type SolicitudResumen } from '../api';
import { ArcoEtapas } from '../componentes/ArcoEtapas';
import { conSegundoFactor } from '../biometria';
import { ErrorCaja, Esqueleto, Hoja, useAviso } from '../componentes/Base';
import { ErrorOperacion } from '../componentes/ErrorOperacion';
import { FirmarAutorizacion } from '../componentes/TextosLegales';
import { dinero, fechaHora, pct } from '../formato';
import { RevisionDeRechazo, type Impugnacion } from './Derechos';

interface Evento {
  idHistorial: number;
  idEtapa: number;
  idSubetapa: string;
  evento: string;
  detalle: string | null;
  fecha: string;
}
interface Seguro {
  tasa: number | null;
  valor: number | null;
  debitado: boolean;
}
interface Condicion {
  montoAprobado: number;
  plazoMeses: number;
  tasaNominal: number;
  tasaEfectiva: number;
  cuotaMensual: number;
  detalleGarantia: string;
  /** Sin tasa vigente de la cooperativa, `tasa` y `valor` llegan en null. */
  seguroDesgravamen?: Seguro;
  aceptadaSocio: boolean;
  contratoFirmado: boolean;
  version?: number;
}
type Detalle = SolicitudResumen & {
  condicion: Condicion | null;
  documentos: { tipo: string; nombreArchivo: string; estado?: string }[];
  kyc: { resultado: string } | null;
  lineaTiempo: Evento[];
  /** Si el rechazo admite la revisión de una persona, y la que ya se pidió. */
  impugnacion?: Impugnacion;
};

const DOCS = [
  { tipo: 'CEDULA', texto: 'Foto de tu cédula (ambos lados)' },
  { tipo: 'PLANILLA_SERVICIO', texto: 'Planilla de luz o agua' },
  { tipo: 'RUC_RISE', texto: 'RUC o RISE, o tu rol de pagos' },
];
/**
 * Con `capture`, Android abre la cámara y, si se le niega el permiso, no deja elegir un archivo: solo lo lleva la foto.
 * El PDF va en su propio campo porque Chrome puede pedir la cámara si el campo acepta imágenes.
 */
const FOTOS = 'image/jpeg,image/png,image/webp';
const ORIGENES = [
  { texto: 'Tomar una foto', icono: Camera, acepta: FOTOS, camara: true },
  { texto: 'Elegir una foto', icono: Images, acepta: FOTOS, camara: false },
  { texto: 'Elegir un PDF', icono: FileText, acepta: 'application/pdf', camara: false },
];

const evaluando = (s: Detalle) =>
  s.estado === 'EN_PROCESO' && s.idSubetapa === '3.1' && !s.dictamen;

export function Solicitud() {
  const { id } = useParams();
  const cliente = useQueryClient();
  const aviso = useAviso();
  const clave = ['solicitud', Number(id)];
  // La evaluación corre en segundo plano: se vuelve a consultar hasta que aparece el dictamen
  const q = useQuery({
    queryKey: clave,
    queryFn: () => api<Detalle>(`/movil/solicitudes/${id}`),
    refetchInterval: ({ state }) => (state.data && evaluando(state.data) ? 3000 : false),
  });
  const [ofertaAbierta, setOfertaAbierta] = useState(false);
  // La oferta puede cambiar con la hoja abierta: por un 409 al aceptar o al recargarse cuando el socio vuelve a la app
  const [versionAbierta, setVersionAbierta] = useState<number>();
  const [versionRevisada, setVersionRevisada] = useState<number>();
  const [codigoDactilar, setCodigoDactilar] = useState('');
  const refrescar = () => {
    void cliente.invalidateQueries({ queryKey: clave });
    void cliente.invalidateQueries({ queryKey: ['inicio'] });
  };

  const identidad = useMutation({
    mutationFn: () =>
      api<{ resultado: string; codigoDactilarValidado?: boolean }>(`/movil/solicitudes/${id}/kyc`, {
        metodo: 'POST',
        cuerpo: { codigoDactilar: codigoDactilar.trim().toUpperCase() },
      }),
    // 422: código dactilar inválido o solicitud en revisión de cumplimiento; el estado nuevo se vuelve a leer
    onError: () => refrescar(),
    onSuccess: (r) => {
      refrescar();
      aviso(
        r.resultado === 'APROBADO'
          ? 'Identidad verificada.'
          : 'No pudimos verificarte en línea. Acércate a tu agencia.',
        r.resultado === 'APROBADO' ? 'ok' : 'error',
      );
    },
  });
  const envio = useMutation({
    mutationFn: () =>
      api<{ resultado: { dictamen: string } | null }>(`/movil/solicitudes/${id}/envio`, {
        metodo: 'POST',
      }),
    onError: () => refrescar(),
    onSuccess: (r) => {
      refrescar();
      const d = r.resultado?.dictamen;
      aviso(
        !d
          ? 'Recibimos tu solicitud. La evaluación termina en unos minutos.'
          : d === 'APROBADO'
            ? '¡Tu solicitud fue preaprobada! Tu asesor define las condiciones.'
            : d === 'SUJETO_VERIFICACION'
              ? 'Tu solicitud necesita una revisión adicional del comité.'
              : d === 'RECHAZADO'
                ? 'Tu solicitud no fue aprobada esta vez.'
                : 'Tu solicitud está en revisión.',
        d === 'RECHAZADO' ? 'error' : 'ok',
      );
    },
  });
  const aceptar = useMutation({
    mutationFn: (version: number | undefined) =>
      conSegundoFactor(
        {
          operacion: 'ACEPTACION',
          referencia: Number(id),
          monto: q.data!.condicion!.montoAprobado,
        },
        (segundoFactor) =>
          api(`/movil/solicitudes/${id}/aceptacion`, {
            cuerpo: { version, ...(segundoFactor && { segundoFactor }) },
          }),
      ),
    // 409: el analista cambió las condiciones; se carga la oferta nueva para que el socio la revise
    onError: () => refrescar(),
    onSuccess: () => {
      setOfertaAbierta(false);
      refrescar();
      aviso('Oferta aceptada. Te esperamos en la agencia para firmar.');
    },
  });
  // SD-05 [cliente rechaza]: PATCH con estado DESISTIDA
  const rechazar = useMutation({
    mutationFn: () =>
      api(`/movil/solicitudes/${id}`, {
        metodo: 'PATCH',
        cuerpo: { estado: 'DESISTIDA', motivo: 'El socio rechazó las condiciones desde la app.' },
      }),
    onError: () => refrescar(),
    onSuccess: () => {
      setOfertaAbierta(false);
      refrescar();
      aviso('Rechazaste la oferta. Tu solicitud quedó cerrada.');
    },
  });

  const s = q.data;
  const seguro = s?.condicion?.seguroDesgravamen;
  const version = s?.condicion?.version;
  const cambio = versionAbierta !== undefined && version !== versionAbierta;
  const decidiendo = aceptar.isPending || rechazar.isPending || q.isFetching;
  // El error de aceptar una versión anterior ya no aplica: lo reemplaza el aviso de que la oferta cambió
  const errorOferta = (aceptar.variables === version ? aceptar.error : null) ?? rechazar.error;

  const abrirOferta = () => {
    aceptar.reset();
    rechazar.reset();
    setVersionAbierta((v) => v ?? version);
    setOfertaAbierta(true);
  };

  return (
    <div className="pagina-solicitud">
      <section className="cielo compacto">
        <div className="cielo-cont">
          <Link to="/" className="volver claro">
            <ArrowLeft size={18} aria-hidden /> Inicio
          </Link>
          {s && (
            <div className="cab-solicitud">
              <ArcoEtapas
                etapa={s.idEtapa}
                subetapa={s.idSubetapa}
                estado={s.estado}
                claro
                tam={240}
              />
              <div>
                <span className="suave-claro">{s.numero}</span>
                <h1>{s.producto}</h1>
                <p className="suave-claro">
                  {dinero(s.montoSolicitado)} a {s.plazoMeses} meses
                </p>
              </div>
            </div>
          )}
        </div>
      </section>

      <div className="contenido-inicio">
        {q.isPending && <Esqueleto alto={120} n={2} />}
        {q.isError && <ErrorCaja texto={mensaje(q.error)} reintentar={() => q.refetch()} />}
        {s && (
          <>
            <section className="tarjeta siguiente-paso" aria-labelledby="t-sig">
              <PasoSiguiente
                s={s}
                onIdentidad={() => identidad.mutate()}
                onEnviar={() => envio.mutate()}
                onOferta={abrirOferta}
                codigoDactilar={codigoDactilar}
                onCodigoDactilar={setCodigoDactilar}
                ocupado={identidad.isPending || envio.isPending}
                alSubir={refrescar}
              />
              {(identidad.isError || envio.isError) && (
                <ErrorCaja texto={mensaje(identidad.error ?? envio.error)} />
              )}
            </section>

            <section aria-labelledby="t-linea">
              <h2 id="t-linea" className="titulo-seccion">
                Historial de tu solicitud
              </h2>
              <ol className="linea tarjeta">
                {[...s.lineaTiempo].reverse().map((e) => (
                  <li key={e.idHistorial}>
                    <span className="punto" aria-hidden />
                    <div>
                      <strong>{e.evento}</strong>
                      {e.detalle && <p className="suave">{e.detalle}</p>}
                      <span className="muted">{fechaHora(e.fecha)}</span>
                    </div>
                  </li>
                ))}
              </ol>
            </section>
          </>
        )}
      </div>

      {/* Fuera de .contenido-inicio: su z-index dejaría la hoja debajo del menú inferior */}
      {s?.condicion && (
        <Hoja
          abierta={ofertaAbierta}
          titulo="Tu oferta de crédito"
          alCerrar={() => setOfertaAbierta(false)}
        >
          <div className="pila">
            <p className="monto-pagar">
              <span>Monto aprobado</span>
              <strong>{dinero(s.condicion.montoAprobado)}</strong>
            </p>
            <dl className="resumen-pago">
              <div>
                <dt>Plazo</dt>
                <dd>{s.condicion.plazoMeses} meses</dd>
              </div>
              <div>
                <dt>Cuota mensual</dt>
                <dd>{dinero(s.condicion.cuotaMensual)}</dd>
              </div>
              <div>
                <dt>Tasa nominal · efectiva</dt>
                <dd>
                  {pct(s.condicion.tasaNominal)} · {pct(s.condicion.tasaEfectiva)}
                </dd>
              </div>
              <div>
                <dt>Garantía</dt>
                <dd>{s.condicion.detalleGarantia}</dd>
              </div>
              <div>
                <dt>Seguro de desgravamen</dt>
                <dd>
                  {seguro?.valor == null ? 'Por confirmar' : dinero(seguro.valor)}
                  {seguro?.tasa != null && ` (${pct(seguro.tasa * 100)} del monto)`}
                </dd>
              </div>
              <div>
                <dt>Total a pagar</dt>
                <dd>{dinero(s.condicion.cuotaMensual * s.condicion.plazoMeses)}</dd>
              </div>
            </dl>
            <p className="muted">
              {seguro?.valor == null
                ? 'La cooperativa aún no define la tasa del seguro de desgravamen. Pregunta su valor a tu asesor antes de firmar.'
                : 'Se descuenta del monto cuando se acredita el crédito. Se calcula con la tasa vigente ese día.'}
            </p>
            {errorOferta && <ErrorOperacion error={errorOferta} />}
            {cambio && (
              <>
                <p className="nota-aviso" role="alert">
                  Tu asesor cambió las condiciones de esta oferta. Revísalas antes de aceptarla.
                </p>
                <label className="check">
                  <input
                    type="checkbox"
                    checked={versionRevisada === version}
                    onChange={(e) => setVersionRevisada(e.target.checked ? version : undefined)}
                  />{' '}
                  <span>Revisé las nuevas condiciones.</span>
                </label>
              </>
            )}
            <button
              type="button"
              className="btn btn-primario btn-bloque btn-grande"
              disabled={decidiendo || (cambio && versionRevisada !== version)}
              onClick={() => {
                rechazar.reset();
                aceptar.mutate(version);
              }}
            >
              {aceptar.isPending ? 'Aceptando…' : 'Acepto la oferta'}
            </button>
            <button
              type="button"
              className="btn btn-bloque"
              disabled={decidiendo}
              onClick={() => {
                aceptar.reset();
                rechazar.mutate();
              }}
            >
              {rechazar.isPending ? 'Cerrando…' : 'No me interesa esta oferta'}
            </button>
            <p className="muted centro">
              Después firmas el contrato y el pagaré en tu agencia y recibes el dinero en tu cuenta
              de ahorros.
            </p>
          </div>
        </Hoja>
      )}
    </div>
  );
}

function PasoSiguiente({
  s,
  onIdentidad,
  onEnviar,
  onOferta,
  codigoDactilar,
  onCodigoDactilar,
  ocupado,
  alSubir,
}: {
  s: Detalle;
  onIdentidad: () => void;
  onEnviar: () => void;
  onOferta: () => void;
  codigoDactilar: string;
  onCodigoDactilar: (v: string) => void;
  ocupado: boolean;
  alSubir: () => void;
}) {
  const sub = s.idSubetapa;
  if (s.estado === 'RECHAZADA')
    return (
      <>
        <Texto
          t="Tu solicitud no fue aprobada"
          d="Tu asesor te contactará para revisar alternativas, como un monto o un plazo diferente."
        />
        <RevisionDeRechazo idSolicitud={s.idSolicitud} impugnacion={s.impugnacion} />
      </>
    );
  if (s.estado === 'SUSPENDIDA')
    return (
      <>
        <Texto
          t="Tu solicitud está en pausa"
          d="Retiraste tu autorización para usar tus datos y sin ella no podemos continuar. Nadie decidió en contra de tu solicitud: si firmas de nuevo, sigue donde quedó."
        />
        <FirmarAutorizacion boton="Firmar de nuevo" alFirmar={alSubir} />
      </>
    );
  if (s.estado === 'BLOQUEADA')
    return (
      <Texto
        t="Tu solicitud está en revisión"
        d="Necesitamos una revisión adicional antes de continuar. Tu asesor se comunicará contigo."
      />
    );
  if (s.estado === 'ACREDITANDO')
    return (
      <Texto
        t="Estamos acreditando tu crédito"
        d="El dinero va en camino a tu cuenta de ahorros. Te lo mostraremos aquí en cuanto se confirme."
        icono
      />
    );
  if (s.estado === 'DESEMBOLSADA')
    return (
      <Texto
        t="¡Tu crédito ya está en tu cuenta!"
        d="Revisa tu tabla de amortización y paga tus cuotas desde Inicio."
        icono
      />
    );
  if (s.estado === 'DESISTIDA')
    return (
      <Texto
        t="Solicitud cerrada"
        d="Rechazaste las condiciones o retiraste la solicitud. Puedes solicitar un nuevo crédito cuando quieras."
      />
    );
  if (
    s.estado === 'EN_COMITE' ||
    (s.estado === 'EN_PROCESO' && s.dictamen === 'SUJETO_VERIFICACION')
  )
    return (
      <Texto
        t="En revisión del comité de crédito"
        d="Tu caso necesita una revisión adicional. Te avisaremos apenas haya una resolución."
      />
    );
  if (s.estado === 'APROBADA') {
    if (!s.condicion)
      return (
        <Texto
          t="¡Tu solicitud fue preaprobada!"
          d="Tu asesor está definiendo el monto, la tasa y el plazo. Te avisaremos cuando tengas tu oferta."
          icono
        />
      );
    if (!s.condicion.aceptadaSocio) {
      return (
        <>
          <Texto
            t="¡Tu crédito fue aprobado!"
            d={`${dinero(s.condicion.montoAprobado)} con una cuota de ${dinero(s.condicion.cuotaMensual)} durante ${s.condicion.plazoMeses} meses.`}
            icono
          />
          <button
            type="button"
            className="btn btn-primario btn-bloque btn-grande"
            onClick={onOferta}
          >
            Revisar y aceptar la oferta
          </button>
        </>
      );
    }
    return (
      <Texto
        t={s.condicion?.contratoFirmado ? 'Listo para el desembolso' : 'Firma en tu agencia'}
        d={
          s.condicion?.contratoFirmado
            ? 'Operaciones acreditará el dinero en tu cuenta de ahorros.'
            : 'Acércate con tu cédula para firmar el contrato y el pagaré.'
        }
        icono
      />
    );
  }
  if (sub === '1.1' || sub === '1.2') {
    const listoDactilar = /^[A-Z0-9]{10}$/.test(codigoDactilar.trim());
    return (
      <>
        <Texto
          t="Verifica tu identidad"
          d="Confirmamos tu cédula, código dactilar (10 caracteres en el reverso de tu cédula) y datos en el Registro Civil y listas de control."
        />
        <label className="campo">
          <span>Código dactilar (reverso de la cédula)</span>
          <input
            className="entrada"
            maxLength={10}
            autoCapitalize="characters"
            placeholder="Ej. V1234E5678"
            value={codigoDactilar}
            onChange={(e) =>
              onCodigoDactilar(
                e.target.value
                  .toUpperCase()
                  .replace(/[^A-Z0-9]/g, '')
                  .slice(0, 10),
              )
            }
          />
        </label>
        <button
          type="button"
          className="btn btn-primario btn-bloque btn-grande"
          disabled={ocupado || !listoDactilar}
          onClick={onIdentidad}
        >
          <IdCard size={20} aria-hidden /> {ocupado ? 'Verificando…' : 'Verificar mis datos'}
        </button>
      </>
    );
  }
  if (evaluando(s))
    return (
      <Texto
        t="Estamos evaluando tu solicitud"
        d="Ya recibimos tus datos. El resultado aparecerá aquí en unos minutos."
      />
    );
  if (sub === '1.3')
    return <Documentos s={s} onEnviar={onEnviar} ocupado={ocupado} alSubir={alSubir} />;
  return (
    <>
      <Texto
        t="Lista para evaluación"
        d="Consultaremos tu historial en la cooperativa y la central de riesgos con tu autorización, y te daremos una respuesta."
      />
      <button
        type="button"
        className="btn btn-primario btn-bloque btn-grande"
        disabled={ocupado}
        onClick={onEnviar}
      >
        <Send size={18} aria-hidden /> {ocupado ? 'Evaluando…' : 'Enviar a evaluación'}
      </button>
    </>
  );
}

function Texto({ t, d, icono }: { t: string; d: string; icono?: boolean }) {
  return (
    <div className="paso-texto">
      {icono && <CircleCheck size={28} aria-hidden className="ok" />}
      <h2 id="t-sig">{t}</h2>
      <p className="suave">{d}</p>
    </div>
  );
}

function Documentos({
  s,
  onEnviar,
  ocupado,
  alSubir,
}: {
  s: Detalle;
  onEnviar: () => void;
  ocupado: boolean;
  alSubir: () => void;
}) {
  const aviso = useAviso();
  const [subiendo, setSubiendo] = useState<string | null>(null);
  const deTipo = (t: string) =>
    s.documentos.filter((d) =>
      t === 'RUC_RISE'
        ? ['RUC_RISE', 'ROL_PAGOS', 'DECLARACION_SRI'].includes(d.tipo)
        : d.tipo === t,
    );
  // Uno rechazado en la revisión no cuenta: el servidor pide otro antes de evaluar
  const tiene = (t: string) => deTipo(t).some((d) => d.estado !== 'RECHAZADO');
  const rechazado = (t: string) => !tiene(t) && deTipo(t).length > 0;
  const completos = DOCS.every((d) => tiene(d.tipo));
  const [doc, setDoc] = useState(DOCS[0]);
  const [eligiendo, setEligiendo] = useState(false);
  const cerrar = useCallback(() => setEligiendo(false), []);
  const entradas = useRef<(HTMLInputElement | null)[]>([]);

  // Mientras sube, el botón se deshabilita y pierde el foco. Al terminar va a la fila ya recibida o, si falló, al botón
  const [terminado, setTerminado] = useState<{ tipo: string; bien: boolean } | null>(null);
  const filas = useRef<Record<string, HTMLElement | null>>({});
  const botones = useRef<Record<string, HTMLButtonElement | null>>({});
  const recibido = !!terminado && tiene(terminado.tipo);
  useEffect(() => {
    if (!terminado) return;
    if (!terminado.bien) botones.current[terminado.tipo]?.focus();
    else if (recibido) filas.current[terminado.tipo]?.focus();
  }, [terminado, recibido]);

  function elegido(e: ChangeEvent<HTMLInputElement>) {
    const archivo = e.target.files?.[0];
    if (archivo) {
      cerrar();
      void subir(doc.tipo, archivo);
    }
    e.target.value = '';
  }

  async function subir(tipo: string, archivo: File) {
    setSubiendo(tipo);
    setTerminado(null);
    const f = new FormData();
    f.append('tipo', tipo);
    f.append('archivo', archivo);
    try {
      await api(`/movil/solicitudes/${s.idSolicitud}/documentos`, { formulario: f });
      alSubir();
      aviso('Documento guardado.');
      setTerminado({ tipo, bien: true });
    } catch (e) {
      aviso(mensaje(e), 'error');
      setTerminado({ tipo, bien: false });
    } finally {
      setSubiendo(null);
    }
  }

  return (
    <>
      <Texto
        t="Sube tus documentos"
        d="Toma una foto clara o sube un PDF. Se guardan en tu expediente digital de la cooperativa."
      />
      <ul className="docs">
        {DOCS.map((d) => (
          <li key={d.tipo} className={tiene(d.tipo) ? 'ok' : ''}>
            {tiene(d.tipo) ? (
              <CircleCheck size={22} aria-hidden />
            ) : (
              <FileUp size={22} aria-hidden />
            )}
            <span
              ref={(el) => {
                filas.current[d.tipo] = el;
              }}
              tabIndex={-1}
            >
              {d.texto}
              {tiene(d.tipo) && <span className="docs-estado">Documento recibido</span>}
              {rechazado(d.tipo) && (
                <span className="docs-estado">No pudimos aceptarlo. Súbelo de nuevo.</span>
              )}
            </span>
            {!tiene(d.tipo) && (
              <button
                ref={(el) => {
                  botones.current[d.tipo] = el;
                }}
                type="button"
                className="btn btn-chico"
                aria-label={`${subiendo === d.tipo ? 'Subiendo' : 'Subir'} ${d.texto}`}
                disabled={!!subiendo}
                onClick={() => {
                  setDoc(d);
                  setEligiendo(true);
                }}
              >
                {subiendo === d.tipo ? 'Subiendo…' : 'Subir'}
              </button>
            )}
          </li>
        ))}
      </ul>
      {/* En la raíz: el z-index de .contenido-inicio la dejaría debajo del menú inferior, que tapa el PDF */}
      {createPortal(
        <Hoja abierta={eligiendo} titulo={`Subir ${doc.texto}`} alCerrar={cerrar}>
          <div className="pila">
            <p className="suave">
              Si no das permiso a la cámara, puedes elegir una foto guardada o un PDF.
            </p>
            {ORIGENES.map(({ texto, icono: Icono, acepta, camara }, i) => (
              <div key={texto}>
                <button
                  type="button"
                  className="btn btn-bloque"
                  onClick={() => entradas.current[i]?.click()}
                >
                  <Icono size={18} aria-hidden /> {texto}
                </button>
                <input
                  ref={(el) => {
                    entradas.current[i] = el;
                  }}
                  type="file"
                  accept={acepta}
                  capture={camara ? 'environment' : undefined}
                  className="sr-only"
                  tabIndex={-1}
                  aria-hidden
                  onChange={elegido}
                />
              </div>
            ))}
          </div>
        </Hoja>,
        document.getElementById('raiz')!,
      )}
      <button
        type="button"
        className="btn btn-primario btn-bloque btn-grande"
        disabled={!completos || ocupado}
        onClick={onEnviar}
      >
        <Send size={18} aria-hidden /> {ocupado ? 'Evaluando tu solicitud…' : 'Enviar a evaluación'}
      </button>
    </>
  );
}
