import {
  createContext,
  useCallback,
  useContext,
  useEffect,
  useRef,
  useState,
  type ReactNode,
} from 'react';
import { NavLink, Outlet, useLocation, useNavigate } from 'react-router';
import { CircleAlert, CircleCheck, House, Calculator, FilePlus2, UserRound, X } from 'lucide-react';
import { leerSesion, terminarSesion } from '../api';

// ---------------------------------------------------------------- avisos (toasts)
interface Aviso {
  id: number;
  texto: string;
  tipo: 'ok' | 'info' | 'error';
}
const ContextoAvisos = createContext<(texto: string, tipo?: Aviso['tipo'], ms?: number) => void>(
  () => {},
);
export const useAviso = () => useContext(ContextoAvisos);

export function ProveedorAvisos({ children }: { children: ReactNode }) {
  const [lista, setLista] = useState<Aviso[]>([]);
  const sec = useRef(0);
  const mostrar = useCallback((texto: string, tipo: Aviso['tipo'] = 'ok', ms = 4500) => {
    const id = ++sec.current;
    setLista((l) => [...l.slice(-1), { id, texto, tipo }]);
    setTimeout(() => setLista((l) => l.filter((a) => a.id !== id)), ms);
  }, []);
  return (
    <ContextoAvisos.Provider value={mostrar}>
      {children}
      <div className="avisos" aria-live="polite">
        {lista.map((a) => (
          <div key={a.id} className={`aviso ${a.tipo}`} role="status">
            {a.tipo !== 'error' ? (
              <CircleCheck size={20} aria-hidden />
            ) : (
              <CircleAlert size={20} aria-hidden />
            )}
            <span>{a.texto}</span>
            <button
              type="button"
              aria-label="Cerrar aviso"
              onClick={() => setLista((l) => l.filter((x) => x.id !== a.id))}
            >
              <X size={18} aria-hidden />
            </button>
          </div>
        ))}
      </div>
    </ContextoAvisos.Provider>
  );
}

// ---------------------------------------------------------------- hoja inferior (bottom sheet)
export function Hoja({
  abierta,
  titulo,
  alCerrar,
  children,
}: {
  abierta: boolean;
  titulo: string;
  alCerrar: () => void;
  children: ReactNode;
}) {
  const ref = useRef<HTMLDivElement>(null);
  useEffect(() => {
    if (!abierta) return;
    const previo = document.activeElement as HTMLElement | null;
    const t = setTimeout(
      () => ref.current?.querySelector<HTMLElement>('button, input, [href]')?.focus(),
      60,
    );
    const tecla = (e: KeyboardEvent) => {
      if (e.key === 'Escape') alCerrar();
    };
    document.addEventListener('keydown', tecla);
    document.body.style.overflow = 'hidden';
    return () => {
      clearTimeout(t);
      document.removeEventListener('keydown', tecla);
      document.body.style.overflow = '';
      previo?.focus();
    };
  }, [abierta, alCerrar]);
  return (
    <div className={`hoja-capa ${abierta ? 'abierta' : ''}`} aria-hidden={!abierta}>
      <button type="button" className="hoja-velo" tabIndex={-1} aria-hidden onClick={alCerrar} />
      <div
        ref={ref}
        className="hoja"
        role="dialog"
        aria-modal="true"
        aria-label={titulo}
        inert={!abierta}
      >
        <span className="hoja-asa" aria-hidden />
        <div className="hoja-cab">
          <h2>{titulo}</h2>
          <button type="button" className="icono-btn" aria-label="Cerrar" onClick={alCerrar}>
            <X size={22} aria-hidden />
          </button>
        </div>
        {children}
      </div>
    </div>
  );
}

// ---------------------------------------------------------------- estados de carga y error
export function Esqueleto({ alto = 72, n = 3 }: { alto?: number; n?: number }) {
  return (
    <div className="pila">
      {Array.from({ length: n }, (_, i) => (
        <div key={i} className="esqueleto" style={{ height: alto }} />
      ))}
    </div>
  );
}

export function ErrorCaja({ texto, reintentar }: { texto: string; reintentar?: () => void }) {
  return (
    <div className="error-caja" role="alert">
      <CircleAlert size={20} aria-hidden />
      <span>{texto}</span>
      {reintentar && (
        <button type="button" className="btn btn-chico" onClick={reintentar}>
          Reintentar
        </button>
      )}
    </div>
  );
}

// ---------------------------------------------------------------- marco con navegación
const NAV = [
  { a: '/', texto: 'Inicio', icono: House, fin: true },
  { a: '/simulador', texto: 'Simular', icono: Calculator },
  { a: '/solicitar', texto: 'Solicitar', icono: FilePlus2 },
  { a: '/perfil', texto: 'Perfil', icono: UserRound },
];

export function Marco() {
  return (
    <div className="marco">
      <a className="salto" href="#contenido">
        Saltar al contenido
      </a>
      <header className="barra-sup">
        <img src="/logo-pjl-192.png" alt="" width={36} height={36} />
        <span>PJL Móvil</span>
        <nav aria-label="Principal" className="nav-sup">
          {NAV.map(({ a, texto, icono: I, fin }) => (
            <NavLink key={a} to={a} end={fin}>
              <I size={18} aria-hidden /> {texto}
            </NavLink>
          ))}
        </nav>
      </header>
      <main id="contenido" tabIndex={-1}>
        <Outlet />
      </main>
      <nav aria-label="Principal" className="nav-inf">
        {NAV.map(({ a, texto, icono: I, fin }) => (
          <NavLink key={a} to={a} end={fin}>
            <I size={22} aria-hidden />
            <span>{texto}</span>
          </NavLink>
        ))}
      </nav>
    </div>
  );
}

export function RequiereSesion({ children }: { children: ReactNode }) {
  const navegar = useNavigate();
  const { pathname } = useLocation();
  const sesion = leerSesion();
  // Con la clave vencida no hay otra pantalla que la del cambio
  const destino = !sesion
    ? '/ingreso'
    : sesion.debeCambiarClave && pathname !== '/clave'
      ? '/clave'
      : null;
  useEffect(() => {
    if (destino) void navegar(destino, { replace: true });
  }, [destino, navegar]);
  return destino ? null : <>{children}</>;
}

export function salir(navegar: (a: string) => void) {
  terminarSesion();
  navegar('/ingreso');
}

/** Cabecera con la marca de las pantallas sin sesión. */
export function CampoMarca() {
  return (
    <section className="ingreso-campo" aria-hidden>
      <img src="/logo-pjl-192.png" alt="" width={64} height={64} />
      <p className="ingreso-marca">
        Cooperativa de Ahorro y Crédito
        <br />
        <strong>Padre Julián Lorente</strong>
      </p>
      <svg viewBox="0 0 400 90" preserveAspectRatio="none">
        <path
          d="M0 90V40Q33 28 66 40V52Q100 42 133 52V60Q166 52 200 60V68Q233 62 266 68V74Q300 68 333 74V78Q366 74 400 78V90Z"
          fill="#f5b500"
        />
        <path
          d="M0 90V66Q33 58 66 66V72Q100 66 133 72V76Q166 72 200 76V80Q233 76 266 80V83Q300 80 333 83V85Q366 83 400 85V90Z"
          fill="#e0a100"
        />
      </svg>
    </section>
  );
}
