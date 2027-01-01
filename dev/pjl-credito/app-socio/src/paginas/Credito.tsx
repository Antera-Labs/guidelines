import { useState } from 'react';
import { Link, useParams } from 'react-router';
import { useIsMutating, useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { ArrowLeft, CircleCheck } from 'lucide-react';
import {
  api,
  ErrorApi,
  esAhorroActivo,
  mensaje,
  type Credito as TCredito,
  type Cuenta,
  type Inicio,
} from '../api';
import { conSegundoFactor, ErrorSegundoFactor, exigeSegundoFactor } from '../biometria';
import { ErrorCaja, Esqueleto, Hoja, useAviso } from '../componentes/Base';
import { ErrorOperacion } from '../componentes/ErrorOperacion';
import { dinero, fecha, fechaHora, pct, ultimos4 } from '../formato';
import { guardarPendiente, leerPendiente, olvidarPendiente } from '../pagoPendiente';

interface Cuota {
  idCuota: number;
  numero: number;
  fechaVencimiento: string;
  capital: number;
  interes: number;
  valorCuota: number;
  estado: string;
  /** Incluye la mora por pagar. */
  pendiente: number;
  moraPendiente?: number;
  diasAtraso: number;
}
interface Pago {
  idPago: number;
  fechaPago: string;
  monto: number;
  canal: string;
  referencia: string;
}
type Detalle = TCredito & {
  tabla: Cuota[];
  pagos: Pago[];
  totalAdeudado: number;
  /** Cobro pedido al core que falta registrar: se termina antes de hacer otro. */
  pagoPorConfirmar?: { monto: number; estado: string } | null;
};

const centavos = (v: number) => Math.round(v * 100) / 100;

export function PagarCuota({
  credito,
  cuenta,
  abierta,
  alCerrar,
  alPagar,
}: {
  credito: TCredito;
  cuenta: Cuenta;
  abierta: boolean;
  alCerrar: () => void;
  alPagar: () => void;
}) {
  const aviso = useAviso();
  const detalle = useQuery({
    queryKey: ['credito', credito.idCredito],
    queryFn: () => api<Detalle>(`/movil/creditos/${credito.idCredito}`),
    enabled: abierta,
  });
  const cuota = detalle.data?.tabla.find((q) => q.estado !== 'PAGADA');
  const vencidas =
    detalle.data?.tabla.filter(
      (q) => q.estado === 'VENCIDA' || (q.estado !== 'PAGADA' && (q.moraPendiente ?? 0) > 0),
    ) ?? [];
  const sugerido = centavos(
    vencidas.length
      ? vencidas.reduce((a, q) => a + q.pendiente, 0)
      : (cuota?.pendiente ?? credito.cuotaMensual),
  );
  const mora = (vencidas.length ? vencidas : cuota ? [cuota] : []).reduce(
    (a, q) => a + (q.moraPendiente ?? 0),
    0,
  );
  const abierto = detalle.data?.pagoPorConfirmar;
  // La hoja se desmonta al cerrarla: así se sabe, al reabrirla, que el pago anterior sigue en camino
  const enCamino = useIsMutating({ mutationKey: ['pago', credito.idCredito] }) > 0;
  const [listo, setListo] = useState<{ referencia: string; monto: number } | null>(null);
  const pago = useMutation({
    mutationKey: ['pago', credito.idCredito],
    mutationFn: () => {
      const propio = leerPendiente(credito.idCredito);
      // El cobro abierto en el servidor manda. Puede ser de otra pestaña: se confirma sin guardarlo como propio
      const clave = propio?.monto === abierto?.monto ? propio?.clave : undefined; // una clave vale para un solo monto
      const envio = abierto
        ? { clave: clave ?? crypto.randomUUID(), monto: abierto.monto }
        : (propio ?? { clave: crypto.randomUUID(), monto: sugerido });
      if (!abierto) guardarPendiente(credito.idCredito, envio);
      return conSegundoFactor(
        { operacion: 'PAGO', referencia: credito.idCredito, monto: envio.monto },
        (segundoFactor) =>
          api<{ referencia: string; monto: number }>(`/movil/creditos/${credito.idCredito}/pagos`, {
            cuerpo: {
              monto: envio.monto,
              ...(abierto && { soloConfirmar: true }),
              ...(segundoFactor && { segundoFactor }),
            },
            cabeceras: { 'Idempotency-Key': envio.clave },
          }),
      );
    },
    onError: (e) => {
      // Solo estos aseguran que la clave guardada no tiene un cobro pendiente; con otro error el pago pudo haberse hecho
      if (
        e instanceof ErrorSegundoFactor ||
        exigeSegundoFactor(e) ||
        (e instanceof ErrorApi &&
          (e.estado === 422 || e.codigo === 'PAGO_POR_CONFIRMAR' || e.codigo === 'PAGO_RESUELTO'))
      )
        olvidarPendiente(credito.idCredito);
      void detalle.refetch();
    },
    onSuccess: (r) => {
      olvidarPendiente(credito.idCredito);
      setListo(r);
      void detalle.refetch();
      alPagar();
      aviso('Pago registrado. Gracias por pagar a tiempo.');
    },
  });
  const pendiente = enCamino ? null : (abierto ?? leerPendiente(credito.idCredito));
  const total = pendiente?.monto ?? sugerido;
  // Un pago por confirmar pudo haberse cobrado ya: el saldo no impide repetirlo
  const insuficiente = !pendiente && cuenta.saldo < sugerido;
  // El servidor ya tiene un pago con esa clave: no se ofrece otro hasta ver cómo quedó el crédito
  const reutilizada = pago.error instanceof ErrorApi && pago.error.codigo === 'CLAVE_REUTILIZADA';
  const porRevisar = reutilizada && (detalle.isFetching || detalle.isError);

  return (
    <Hoja abierta={abierta} titulo={listo ? 'Pago realizado' : 'Pagar cuota'} alCerrar={alCerrar}>
      {listo ? (
        <div className="pago-listo">
          <CircleCheck size={48} aria-hidden />
          <p className="cifra-grande">{dinero(listo.monto)}</p>
          <p className="suave">
            Debitado de tu ahorro a la vista {ultimos4(cuenta.numero)}. Comprobante{' '}
            {listo.referencia}.
          </p>
          <button type="button" className="btn btn-primario btn-bloque" onClick={alCerrar}>
            Listo
          </button>
        </div>
      ) : detalle.isPending ? (
        <Esqueleto alto={56} n={3} />
      ) : !detalle.data && !pendiente ? (
        <ErrorCaja
          texto={`No pudimos consultar cuánto debes pagar. ${mensaje(detalle.error)}`}
          reintentar={() => detalle.refetch()}
        />
      ) : (
        <div className="pila">
          <dl className="resumen-pago">
            <div>
              <dt>Crédito</dt>
              <dd>
                {credito.producto} · {credito.numeroOperacion}
              </dd>
            </div>
            {!pendiente && (
              <div>
                <dt>
                  {vencidas.length > 1
                    ? `${vencidas.length} cuotas vencidas`
                    : `Cuota ${cuota?.numero ?? ''}`}
                </dt>
                <dd>
                  {vencidas.length
                    ? 'Incluye interés de mora'
                    : `Vence el ${fecha(cuota?.fechaVencimiento)}`}
                </dd>
              </div>
            )}
            {!pendiente && mora > 0 && (
              <div>
                <dt>Interés de mora </dt>
                <dd>{dinero(mora)}</dd>
              </div>
            )}
            <div>
              <dt>Se debita de</dt>
              <dd>
                Ahorro a la vista {ultimos4(cuenta.numero)} · saldo {dinero(cuenta.saldo)}
              </dd>
            </div>
          </dl>
          <p className="monto-pagar">
            <span>{pendiente ? 'Pago por confirmar' : 'Total a pagar'}</span>
            <strong>{dinero(total)}</strong>
          </p>
          {insuficiente && (
            <p className="texto-alerta">
              Tu saldo no alcanza. Deposita en tu cuenta o paga en ventanilla.
            </p>
          )}
          {reutilizada ? (
            <ErrorCaja texto="Ya enviaste un pago con otro monto. Revisa tus pagos realizados antes de hacer uno nuevo." />
          ) : (
            pago.isError && <ErrorOperacion error={pago.error} />
          )}
          {reutilizada && detalle.isError && (
            <ErrorCaja texto={mensaje(detalle.error)} reintentar={() => detalle.refetch()} />
          )}
          {pendiente && (
            <p className="texto-alerta">
              No sabemos si tu último pago se completó. Confírmalo aquí: si ya se cobró, no se cobra
              otra vez.
            </p>
          )}
          <button
            type="button"
            className="btn btn-primario btn-bloque btn-grande"
            disabled={enCamino || insuficiente || porRevisar}
            onClick={() => pago.mutate()}
          >
            {enCamino
              ? 'Procesando pago…'
              : `${pendiente ? 'Confirmar pago de' : 'Pagar'} ${dinero(total)}`}
          </button>
        </div>
      )}
    </Hoja>
  );
}

export function Credito() {
  const { id } = useParams();
  const cliente = useQueryClient();
  const consulta = useQuery({
    queryKey: ['credito', Number(id)],
    queryFn: () => api<Detalle>(`/movil/creditos/${id}`),
  });
  const inicio = useQuery({ queryKey: ['inicio'], queryFn: () => api<Inicio>('/movil/inicio') });
  const [pagar, setPagar] = useState(false);
  const c = consulta.data;
  const ahorro = inicio.data?.cuentas.find(esAhorroActivo);

  return (
    <div className="pagina">
      <Link to="/" className="volver">
        <ArrowLeft size={18} aria-hidden /> Inicio
      </Link>
      {consulta.isPending && <Esqueleto alto={120} n={3} />}
      {consulta.isError && (
        <ErrorCaja texto={mensaje(consulta.error)} reintentar={() => consulta.refetch()} />
      )}
      {c && (
        <>
          <header className="cab-credito">
            <span className="muted">
              {c.numeroOperacion} · desembolsado el {fecha(c.fechaDesembolso)}
            </span>
            <h1>{c.producto}</h1>
            <div className="saldos">
              <div>
                <span>Saldo de capital</span>
                <strong>{dinero(c.saldoCapital)}</strong>
              </div>
              <div>
                <span>Cuota mensual</span>
                <strong>{dinero(c.cuotaMensual)}</strong>
              </div>
              <div>
                <span>Tasa</span>
                <strong>{pct(c.tasaNominal)}</strong>
              </div>
            </div>
            <span
              className="progreso grande"
              aria-label={`${c.cuotasPagadas} de ${c.plazoMeses} cuotas pagadas`}
            >
              <i style={{ width: `${(c.cuotasPagadas / c.plazoMeses) * 100}%` }} />
            </span>
            <span className="muted">
              {c.cuotasPagadas} de {c.plazoMeses} cuotas pagadas
            </span>
            {c.estado !== 'CANCELADO' && ahorro && (
              <button
                type="button"
                className="btn btn-primario btn-bloque-movil"
                onClick={() => setPagar(true)}
              >
                Pagar cuota
              </button>
            )}
            {c.estado === 'CANCELADO' && (
              <p className="nota-ok">
                <CircleCheck size={18} aria-hidden /> Crédito cancelado. ¡Gracias!
              </p>
            )}
          </header>

          <section aria-labelledby="t-tabla">
            <h2 id="t-tabla" className="titulo-seccion">
              Tabla de amortización
            </h2>
            <ol className="tabla-cuotas tarjeta">
              {c.tabla.map((q) => (
                <li key={q.idCuota} className={q.estado.toLowerCase()}>
                  <span className="q-num">{q.numero}</span>
                  <span className="q-fecha">
                    {fecha(q.fechaVencimiento)}
                    <small>
                      Capital {dinero(q.capital)} · interés {dinero(q.interes)}
                      {(q.moraPendiente ?? 0) > 0 && ` · mora ${dinero(q.moraPendiente)}`}
                    </small>
                  </span>
                  <span className="q-valor">
                    {dinero(q.valorCuota)}
                    <small>
                      {q.estado === 'PAGADA'
                        ? 'Pagada'
                        : q.estado === 'VENCIDA'
                          ? `Vencida ${q.diasAtraso} d`
                          : q.estado === 'PARCIAL'
                            ? 'Parcial'
                            : 'Pendiente'}
                    </small>
                  </span>
                </li>
              ))}
            </ol>
          </section>

          {c.pagos.length > 0 && (
            <section aria-labelledby="t-pagos">
              <h2 id="t-pagos" className="titulo-seccion">
                Pagos realizados
              </h2>
              <ul className="lista tarjeta">
                {c.pagos.slice(0, 12).map((p) => (
                  <li key={p.idPago}>
                    <span className="lista-texto">
                      <strong>{dinero(p.monto)}</strong>
                      <span className="muted">
                        {fechaHora(p.fechaPago)} ·{' '}
                        {p.canal === 'MOVIL'
                          ? 'App'
                          : p.canal === 'VENTANILLA'
                            ? 'Ventanilla'
                            : 'Débito automático'}
                      </span>
                    </span>
                    <span className="muted">{p.referencia}</span>
                  </li>
                ))}
              </ul>
            </section>
          )}
          {ahorro && pagar && (
            <PagarCuota
              credito={c}
              cuenta={ahorro}
              abierta
              alCerrar={() => setPagar(false)}
              alPagar={() => {
                void cliente.invalidateQueries({ queryKey: ['credito', c.idCredito] });
                void cliente.invalidateQueries({ queryKey: ['inicio'] });
              }}
            />
          )}
        </>
      )}
    </div>
  );
}
