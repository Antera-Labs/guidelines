import { useEffect, useRef, useState, type FormEvent } from 'react';
import { Link } from 'react-router';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { ArrowLeft, Download, FileClock } from 'lucide-react';
import { api, mensaje, type SolicitudResumen } from '../api';
import { ErrorCaja, Esqueleto, useAviso } from '../componentes/Base';
import { EnlaceAviso } from '../componentes/TextosLegales';
import type { PedidoTitular, TipoPedido } from '../contratos';
import { fechaLarga } from '../formato';

const DERECHOS: { tipo: TipoPedido; nombre: string; explica: string; motivo: boolean }[] = [
  {
    tipo: 'ACCESO',
    nombre: 'Saber qué datos míos tienen',
    explica: 'Te diremos qué datos tuyos usamos y para qué.',
    motivo: false,
  },
  {
    tipo: 'RECTIFICACION',
    nombre: 'Corregir un dato',
    explica: 'Dinos qué dato está mal y cuál es el correcto.',
    motivo: true,
  },
  {
    tipo: 'ELIMINACION',
    nombre: 'Eliminar mis datos',
    explica:
      'Si aceptamos tu pedido, los datos eliminados no se pueden recuperar. Conservamos lo que exige la ley, como la información de tus créditos.',
    motivo: false,
  },
  {
    tipo: 'OPOSICION',
    nombre: 'Oponerme a un uso de mis datos',
    explica: 'Dinos qué uso de tus datos no quieres y por qué.',
    motivo: true,
  },
  {
    tipo: 'PORTABILIDAD',
    nombre: 'Llevar mis datos a otra entidad',
    explica: 'Prepararemos tus datos en un formato que otra entidad pueda leer.',
    motivo: false,
  },
  {
    tipo: 'IMPUGNACION',
    nombre: 'Pedir que revisen una decisión',
    explica: 'Una persona distinta revisará el rechazo de tu solicitud.',
    motivo: true,
  },
];
const nombreDe = (t: TipoPedido) => DERECHOS.find((d) => d.tipo === t)?.nombre ?? t;

interface NuevoPedido {
  tipo: TipoPedido;
  idSolicitud?: number;
  motivo?: string;
}
const usePedidos = () =>
  useQuery({ queryKey: ['pedidos'], queryFn: () => api<PedidoTitular[]>('/movil/pedidos') });

function usePedir(alPedir: () => void) {
  const cliente = useQueryClient();
  const aviso = useAviso();
  return useMutation({
    mutationFn: (cuerpo: NuevoPedido) => api<PedidoTitular>('/movil/pedidos', { cuerpo }),
    onSuccess: (_, { idSolicitud }) => {
      void cliente.invalidateQueries({ queryKey: ['pedidos'] });
      if (idSolicitud) void cliente.invalidateQueries({ queryKey: ['solicitud', idSolicitud] });
      alPedir();
      aviso('Recibimos tu pedido.');
    },
  });
}

function EstadoPedido({ p }: { p: PedidoTitular }) {
  if (p.estado === 'RESUELTO')
    return (
      <>
        <span className="muted">
          {p.resultado === 'ACEPTADO' ? 'Aceptado' : 'Negado'} el {fechaLarga(p.fechaRespuesta)}
        </span>
        {p.respuesta && <span>{p.respuesta}</span>}
      </>
    );
  return (
    <span className="muted">
      Pedido el {fechaLarga(p.fechaPedido)}. Te responderemos hasta el {fechaLarga(p.fechaLimite)}.
    </span>
  );
}

function CampoMotivo({
  etiqueta,
  valor,
  alCambiar,
  enfocar,
}: {
  etiqueta: string;
  valor: string;
  alCambiar: (v: string) => void;
  enfocar?: boolean;
}) {
  const ref = useRef<HTMLTextAreaElement>(null);
  useEffect(() => {
    if (enfocar) ref.current?.focus();
  }, [enfocar]);
  return (
    <label className="campo">
      <span>{etiqueta}</span>
      <textarea
        ref={ref}
        className="entrada"
        rows={4}
        maxLength={1000}
        value={valor}
        onChange={(e) => alCambiar(e.target.value)}
      />
    </label>
  );
}

/** Derechos del socio sobre sus datos: pedirlos, seguir la respuesta y descargar una copia. */
export function Derechos() {
  const pedidos = usePedidos();
  const solicitudes = useQuery({
    queryKey: ['solicitudes'],
    queryFn: () => api<SolicitudResumen[]>('/movil/solicitudes'),
  });
  const rechazadas =
    solicitudes.data?.filter(
      (s) =>
        s.estado === 'RECHAZADA' &&
        !pedidos.data?.some((p) => p.tipo === 'IMPUGNACION' && p.idSolicitud === s.idSolicitud),
    ) ?? [];
  const [tipo, setTipo] = useState<TipoPedido | ''>('');
  const [idSolicitud, setIdSolicitud] = useState('');
  const [motivo, setMotivo] = useState('');
  const [falta, setFalta] = useState<string | null>(null);
  const derecho = DERECHOS.find((d) => d.tipo === tipo);
  const pedir = usePedir(() => {
    setTipo('');
    setIdSolicitud('');
    setMotivo('');
  });
  const descarga = useMutation({
    mutationFn: () => api<unknown>('/movil/datos'),
    onSuccess: (datos) => {
      const url = URL.createObjectURL(
        new Blob([JSON.stringify(datos, null, 2)], { type: 'application/json' }),
      );
      const enlace = document.createElement('a');
      enlace.href = url;
      enlace.download = 'mis-datos-pjl.json';
      enlace.click();
      setTimeout(() => URL.revokeObjectURL(url), 1000); // Safari lee el archivo después del clic
    },
  });
  const impugna = tipo === 'IMPUGNACION';
  const sinRechazos = impugna && solicitudes.isSuccess && !rechazadas.length;

  function enviar(e: FormEvent) {
    e.preventDefault();
    const problema = !derecho
      ? 'Elige qué quieres pedir.'
      : impugna && !idSolicitud
        ? 'Elige la solicitud que quieres que revisemos.'
        : derecho.motivo && motivo.trim().length < 10
          ? 'Cuéntanos el motivo de tu pedido. Mínimo 10 caracteres.'
          : null;
    setFalta(problema);
    pedir.reset();
    if (problema || !derecho) return;
    pedir.mutate({
      tipo: derecho.tipo,
      ...(impugna && { idSolicitud: Number(idSolicitud) }),
      ...(motivo.trim() && { motivo: motivo.trim() }),
    });
  }

  return (
    <div className="pagina">
      <Link to="/perfil" className="volver">
        <ArrowLeft size={18} aria-hidden /> Perfil
      </Link>
      <h1>Mis derechos</h1>
      <p className="suave">
        Tus datos son tuyos. Puedes pedirnos lo siguiente sin costo y te responderemos aquí. Lee
        también el <EnlaceAviso />.
      </p>

      <section className="tarjeta pila" aria-labelledby="t-copia">
        <h2 id="t-copia" className="titulo-seccion">
          Copia de tus datos
        </h2>
        <p className="suave">
          Descárgala ahora mismo. Tiene información personal: guárdala en un lugar seguro.
        </p>
        {descarga.isError && <ErrorCaja texto={mensaje(descarga.error)} />}
        <button
          type="button"
          className="btn btn-bloque"
          disabled={descarga.isPending}
          onClick={() => descarga.mutate()}
        >
          <Download size={18} aria-hidden />{' '}
          {descarga.isPending ? 'Preparando…' : 'Descargar mis datos'}
        </button>
      </section>

      <form className="tarjeta pila" onSubmit={enviar} noValidate>
        <h2 className="titulo-seccion">Hacer un pedido</h2>
        <label className="campo">
          <span>¿Qué quieres pedir?</span>
          <select
            className="entrada"
            value={tipo}
            onChange={(e) => {
              setTipo(e.target.value as TipoPedido | '');
              setFalta(null);
              pedir.reset();
            }}
          >
            <option value="">Elige una opción</option>
            {DERECHOS.map((d) => (
              <option key={d.tipo} value={d.tipo}>
                {d.nombre}
              </option>
            ))}
          </select>
        </label>
        {derecho && <p className="suave">{derecho.explica}</p>}
        {impugna && solicitudes.isError && (
          <ErrorCaja
            texto={mensaje(solicitudes.error)}
            reintentar={() => void solicitudes.refetch()}
          />
        )}
        {sinRechazos && (
          <p className="nota-aviso" role="status">
            No tienes solicitudes rechazadas que se puedan revisar.
          </p>
        )}
        {impugna && rechazadas.length > 0 && (
          <label className="campo">
            <span>Solicitud</span>
            <select
              className="entrada"
              value={idSolicitud}
              onChange={(e) => setIdSolicitud(e.target.value)}
            >
              <option value="">Elige una solicitud</option>
              {rechazadas.map((s) => (
                <option key={s.idSolicitud} value={s.idSolicitud}>
                  {s.numero} · {s.producto}
                </option>
              ))}
            </select>
          </label>
        )}
        {derecho && !sinRechazos && (
          <CampoMotivo
            etiqueta={derecho.motivo ? 'Motivo' : 'Motivo (opcional)'}
            valor={motivo}
            alCambiar={setMotivo}
          />
        )}
        {falta && (
          <p className="error" role="alert">
            {falta}
          </p>
        )}
        {pedir.isError && <ErrorCaja texto={mensaje(pedir.error)} />}
        <button
          type="submit"
          className="btn btn-primario btn-bloque"
          disabled={pedir.isPending || (impugna && !rechazadas.length)}
        >
          {pedir.isPending ? 'Enviando…' : 'Enviar pedido'}
        </button>
      </form>

      <section className="pila" aria-labelledby="t-pedidos">
        <h2 id="t-pedidos" className="titulo-seccion">
          Tus pedidos
        </h2>
        {pedidos.isPending && <Esqueleto alto={64} n={2} />}
        {pedidos.isError && (
          <ErrorCaja texto={mensaje(pedidos.error)} reintentar={() => void pedidos.refetch()} />
        )}
        {pedidos.data && !pedidos.data.length && (
          <p className="tarjeta vacia-texto">Todavía no has hecho pedidos.</p>
        )}
        {!!pedidos.data?.length && (
          <ul className="lista tarjeta">
            {pedidos.data.map((p) => (
              <li key={p.idPedido}>
                <span className="icono-redondo">
                  <FileClock size={20} aria-hidden />
                </span>
                <span className="lista-texto">
                  <strong>{nombreDe(p.tipo)}</strong>
                  <EstadoPedido p={p} />
                </span>
              </li>
            ))}
          </ul>
        )}
      </section>
    </div>
  );
}

/** Lo que el detalle de una solicitud dice sobre su revisión. */
export interface Impugnacion {
  disponible: boolean;
  pedido: PedidoTitular | null;
}

/** Junto a un rechazo: informa el derecho a la revisión y permite pedirla o seguirla. */
export function RevisionDeRechazo({
  idSolicitud,
  impugnacion,
}: {
  idSolicitud: number;
  impugnacion?: Impugnacion;
}) {
  const [abierto, setAbierto] = useState(false);
  const [motivo, setMotivo] = useState('');
  const [falta, setFalta] = useState<string | null>(null);
  const pedir = usePedir(() => setAbierto(false));
  const propio = impugnacion?.pedido ?? pedir.data;
  if (propio)
    return (
      <div className="lista-texto">
        <strong>Tu pedido de revisión</strong>
        <EstadoPedido p={propio} />
      </div>
    );
  if (!impugnacion?.disponible) return null;

  function enviar(e: FormEvent) {
    e.preventDefault();
    const m = motivo.trim();
    const corto = m.length < 10;
    setFalta(corto ? 'Cuéntanos por qué no estás de acuerdo. Mínimo 10 caracteres.' : null);
    pedir.reset();
    if (!corto) pedir.mutate({ tipo: 'IMPUGNACION', idSolicitud, motivo: m });
  }
  return (
    <>
      <p>
        Tienes derecho a que una persona revise esta decisión. Es gratis y puedes contarnos por qué
        no estás de acuerdo.
      </p>
      {!abierto ? (
        <button type="button" className="btn btn-bloque" onClick={() => setAbierto(true)}>
          Pedir revisión
        </button>
      ) : (
        <form className="pila" onSubmit={enviar} noValidate>
          <CampoMotivo
            etiqueta="¿Por qué no estás de acuerdo?"
            valor={motivo}
            alCambiar={setMotivo}
            enfocar
          />
          {falta && (
            <p className="error" role="alert">
              {falta}
            </p>
          )}
          {pedir.isError && <ErrorCaja texto={mensaje(pedir.error)} />}
          <button type="submit" className="btn btn-primario btn-bloque" disabled={pedir.isPending}>
            {pedir.isPending ? 'Enviando…' : 'Enviar pedido'}
          </button>
        </form>
      )}
    </>
  );
}
