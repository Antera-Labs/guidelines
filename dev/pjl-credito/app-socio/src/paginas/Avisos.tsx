import { Link } from 'react-router';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { ArrowLeft } from 'lucide-react';
import { api, mensaje, type AvisoSocio } from '../api';
import { ErrorCaja, Esqueleto } from '../componentes/Base';
import { dinero, fechaHora } from '../formato';

const TITULOS: Record<AvisoSocio['tipo'], string> = {
  INGRESO: 'Ingreso a tu cuenta',
  PAGO: 'Pago',
  DESEMBOLSO: 'Desembolso',
  CLAVE: 'Cambio de clave',
  CONTACTO: 'Cambio de contacto',
  AUTORIZACION: 'Autorización de datos',
  PEDIDO: 'Pedido sobre tus datos',
};

/** Los movimientos realizados se anuncian solo por su nombre; los demás dicen en qué quedaron. */
function titulo({ tipo, resultado }: AvisoSocio): string {
  if (resultado === 'RECHAZADO') return `${TITULOS[tipo]} rechazado`;
  if (resultado === 'POR_CONFIRMAR') return `${TITULOS[tipo]} por confirmar`;
  return TITULOS[tipo];
}

export function Avisos() {
  const cliente = useQueryClient();
  const consulta = useQuery({
    queryKey: ['avisos'],
    queryFn: () => api<AvisoSocio[]>('/movil/avisos'),
  });
  const leidos = useMutation({
    mutationFn: () => api('/movil/avisos/leidos', { metodo: 'PUT' }),
    onSuccess: () => cliente.invalidateQueries({ queryKey: ['avisos'] }),
  });
  const lista = consulta.data;

  return (
    <div className="pagina">
      <Link to="/" className="volver">
        <ArrowLeft size={18} aria-hidden /> Inicio
      </Link>
      <h1>Tus avisos</h1>
      <p className="suave">Si no reconoces un movimiento, avisa a la cooperativa.</p>
      {consulta.isPending && <Esqueleto alto={64} n={3} />}
      {consulta.isError && (
        <ErrorCaja texto={mensaje(consulta.error)} reintentar={() => consulta.refetch()} />
      )}
      {leidos.isError && <ErrorCaja texto={mensaje(leidos.error)} />}
      {lista && !lista.length && <p className="tarjeta vacia-texto">Todavía no tienes avisos.</p>}
      {!!lista?.length && (
        <>
          {lista.some((a) => !a.leido) && (
            <button
              type="button"
              className="btn btn-bloque"
              disabled={leidos.isPending}
              onClick={() => leidos.mutate()}
            >
              Marcar como leídos
            </button>
          )}
          <ul className="lista tarjeta">
            {lista.map((a) => (
              <li key={a.idAviso}>
                <span className="lista-texto">
                  <strong>{titulo(a)}</strong>
                  <span className="muted">
                    {fechaHora(a.ocurrido)} · {a.referencia}
                  </span>
                  {!a.leido && <span className="nuevo texto-alerta">Sin leer</span>}
                </span>
                {a.monto != null && <span className="cifra">{dinero(a.monto)}</span>}
              </li>
            ))}
          </ul>
        </>
      )}
    </div>
  );
}
