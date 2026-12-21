import { useEffect, useRef, useState } from 'react';
import { Link } from 'react-router';
import { api, ErrorApi, mensaje } from '../api';
import { CampoMarca } from '../componentes/Base';

type Estado = 'pendiente' | 'listo' | 'invalido';

/**
 * Enlace del aviso de bloqueo: quita el bloqueo del ingreso sin cambiar la clave.
 * El token llega en el fragmento (#token=…), que no viaja al servidor, y se borra de la dirección al leerlo. Pide un toque:
 * los filtros de correo abren los enlaces y lo gastarían.
 */
export function Desbloquear() {
  const [token] = useState(
    () => new URLSearchParams(window.location.hash.replace(/^#/, '')).get('token') ?? '',
  );
  const [estado, setEstado] = useState<Estado>(
    /^[\w-]{43}$/.test(token) ? 'pendiente' : 'invalido',
  );
  const [error, setError] = useState<string | null>(null);
  const [cargando, setCargando] = useState(false);
  const resultado = useRef<HTMLHeadingElement>(null);
  const inicial = useRef(estado);

  useEffect(() => {
    if (window.location.hash) {
      window.history.replaceState(window.history.state, '', window.location.pathname);
    }
  }, []);

  // El botón pulsado desaparece: el foco pasa al resultado y el lector de pantalla lo anuncia
  useEffect(() => {
    if (estado !== inicial.current) resultado.current?.focus();
  }, [estado]);

  async function desbloquear() {
    setCargando(true);
    setError(null);
    try {
      await api('/auth/recuperar/desbloquear', { cuerpo: { token } });
      setEstado('listo');
    } catch (e) {
      if (e instanceof ErrorApi && e.estado === 410) setEstado('invalido');
      else setError(mensaje(e));
    } finally {
      setCargando(false);
    }
  }

  return (
    <div className="ingreso">
      <CampoMarca />
      <main className="ingreso-forma">
        {estado === 'pendiente' && (
          <>
            <h1>Desbloquea tu acceso</h1>
            <p className="suave">Tu clave sigue siendo la misma.</p>
            {error && (
              <p className="error" role="alert">
                {error}
              </p>
            )}
            <button
              type="button"
              className="btn btn-primario btn-bloque"
              onClick={desbloquear}
              disabled={cargando}
            >
              {cargando ? 'Desbloqueando…' : 'Desbloquear'}
            </button>
          </>
        )}
        {estado === 'listo' && (
          <>
            <h1 ref={resultado} tabIndex={-1}>
              Acceso desbloqueado
            </h1>
            <p className="suave">Ya puedes ingresar con tu clave de siempre.</p>
            <Link to="/ingreso" className="btn btn-primario btn-bloque">
              Ingresar
            </Link>
          </>
        )}
        {estado === 'invalido' && (
          <>
            <h1 ref={resultado} tabIndex={-1}>
              El enlace ya no sirve
            </h1>
            <p className="suave">
              Venció o ya se usó. Intenta ingresar; si sigues sin poder, espera unos minutos.
            </p>
            <Link to="/ingreso" className="btn btn-primario btn-bloque">
              Volver a ingresar
            </Link>
          </>
        )}
      </main>
    </div>
  );
}
