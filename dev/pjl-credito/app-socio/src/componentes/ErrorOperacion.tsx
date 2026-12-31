import { Link } from 'react-router';
import { mensaje } from '../api';
import { ErrorSegundoFactor } from '../biometria';
import { ErrorCaja } from './Base';

/** Error de un pago o una aceptación; si falta activar la huella o el rostro, lleva a donde se activa. */
export function ErrorOperacion({ error }: { error: unknown }) {
  return (
    <>
      <ErrorCaja texto={mensaje(error)} />
      {error instanceof ErrorSegundoFactor && error.activar && (
        <Link to="/perfil" className="btn btn-bloque">
          Ir a Perfil
        </Link>
      )}
    </>
  );
}
