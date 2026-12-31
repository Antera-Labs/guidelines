import { Link } from 'react-router';
import { ArrowLeft } from 'lucide-react';
import { leerSesion, mensaje } from '../api';
import { ErrorCaja, Esqueleto } from '../componentes/Base';
import { ContenidoLegal, useTextoLegal } from '../componentes/TextosLegales';

/** Aviso de privacidad de la cooperativa: se puede leer sin sesión. */
export function Privacidad() {
  const conSesion = !!leerSesion();
  const texto = useTextoLegal('AVISO');
  return (
    <div className="pagina">
      <Link to={conSesion ? '/perfil' : '/ingreso'} className="volver">
        <ArrowLeft size={18} aria-hidden /> {conSesion ? 'Perfil' : 'Ingresar'}
      </Link>
      <h1>Aviso de privacidad</h1>
      {texto.isPending && <Esqueleto alto={160} n={2} />}
      {texto.isError && (
        <ErrorCaja texto={mensaje(texto.error)} reintentar={() => void texto.refetch()} />
      )}
      {texto.data && (
        <article className="tarjeta pila">
          <ContenidoLegal texto={texto.data} />
        </article>
      )}
    </div>
  );
}
