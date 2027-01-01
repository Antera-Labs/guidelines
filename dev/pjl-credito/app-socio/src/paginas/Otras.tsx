import { useEffect, useRef, useState } from 'react';
import { Link, useNavigate } from 'react-router';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import {
  ArrowLeft,
  Building2,
  Fingerprint,
  IdCard,
  KeyRound,
  LogOut,
  Scale,
  ShieldCheck,
  ShieldOff,
} from 'lucide-react';
import {
  api,
  leerSesion,
  mensaje,
  type Autorizacion,
  type Inicio,
  type Producto,
  type Simulacion,
} from '../api';
import {
  registrarBiometria,
  revocarBiometria,
  soportaBiometria,
  verificarBiometriaLopdp,
} from '../biometria';
import { ErrorCaja, Esqueleto, Hoja, salir, useAviso } from '../componentes/Base';
import { EnlaceAviso, FirmarAutorizacion } from '../componentes/TextosLegales';
import { dinero, fechaLarga, pct, verificacion } from '../formato';

export function Simulador() {
  const productos = useQuery({
    queryKey: ['productos'],
    queryFn: () => api<{ productos: Producto[]; meta: { nota: string } }>('/info/productos'),
  });
  const [id, setId] = useState(7);
  const [monto, setMonto] = useState(5000);
  const [plazo, setPlazo] = useState(24);
  const [sim, setSim] = useState<Simulacion | null>(null);
  const [error, setError] = useState<string | null>(null);
  const p = productos.data?.productos.find((x) => x.id === id);
  const conSesion = !!leerSesion();

  useEffect(() => {
    if (!p) return;
    let vigente = true; // una respuesta que llega tarde no reemplaza a la de los datos actuales
    const t = setTimeout(() => {
      api<Simulacion>('/info/simulacion', { cuerpo: { idProducto: id, monto, plazoMeses: plazo } })
        .then((r) => {
          if (!vigente) return;
          setSim(r);
          setError(null);
        })
        .catch((e) => {
          if (!vigente) return;
          setSim(null);
          setError(mensaje(e));
        });
    }, 200);
    return () => {
      vigente = false;
      clearTimeout(t);
    };
  }, [p, id, monto, plazo]);

  return (
    <div className="pagina">
      {!conSesion && (
        <Link to="/ingreso" className="volver">
          <ArrowLeft size={18} aria-hidden /> Ingresar
        </Link>
      )}
      <h1>Simula tu crédito</h1>
      <p className="suave">Con el tarifario vigente publicado por la cooperativa.</p>
      {productos.isPending ? (
        <Esqueleto />
      ) : productos.isError ? (
        <ErrorCaja texto={mensaje(productos.error)} />
      ) : (
        <div className="simulador-rejilla">
          <div className="tarjeta pila">
            <label className="campo">
              <span>Producto</span>
              <select
                className="entrada"
                value={id}
                onChange={(e) => {
                  const n = productos.data!.productos.find((x) => x.id === Number(e.target.value))!;
                  setId(n.id);
                  setMonto(Math.min(Math.max(monto, n.montoMinimo), n.montoMaximo));
                  setPlazo(Math.min(plazo, n.plazoMaximoMeses));
                }}
              >
                <optgroup label="Microcrédito">
                  {productos
                    .data!.productos.filter((x) => x.segmento === 'MICROCREDITO')
                    .map((x) => (
                      <option key={x.id} value={x.id}>
                        {x.nombre} · {x.subsegmento}
                      </option>
                    ))}
                </optgroup>
                <optgroup label="Consumo">
                  {productos
                    .data!.productos.filter((x) => x.segmento === 'CONSUMO')
                    .map((x) => (
                      <option key={x.id} value={x.id}>
                        {x.nombre}
                      </option>
                    ))}
                </optgroup>
              </select>
            </label>
            <label className="campo">
              <span>Monto</span>
              <span className="prefijo grande">
                <span aria-hidden>$</span>
                <input
                  className="entrada cifra"
                  type="number"
                  inputMode="decimal"
                  value={monto}
                  step={50}
                  onChange={(e) => setMonto(Number(e.target.value))}
                />
              </span>
              {p && (
                <input
                  type="range"
                  min={p.montoMinimo}
                  max={Math.min(p.montoMaximo, 50000)}
                  step={50}
                  value={Math.min(monto, 50000)}
                  onChange={(e) => setMonto(Number(e.target.value))}
                  aria-label="Ajustar monto"
                />
              )}
            </label>
            <label className="campo">
              <span>Plazo: {plazo} meses</span>
              {p && (
                <input
                  type="range"
                  min={1}
                  max={p.plazoMaximoMeses}
                  value={plazo}
                  onChange={(e) => setPlazo(Number(e.target.value))}
                  aria-label="Plazo en meses"
                />
              )}
            </label>
            {p && (
              <p className="muted">
                {p.descripcion} De {dinero(p.montoMinimo)} a {dinero(p.montoMaximo)}.
              </p>
            )}
          </div>
          <div className="pila">
            {error && <ErrorCaja texto={error} />}
            {sim && (
              <dl className="tarjeta resultado-sim" aria-live="polite">
                <div className="principal">
                  <dt>Cuota mensual</dt>
                  <dd>{dinero(sim.cuota)}</dd>
                </div>
                <div>
                  <dt>Tasa nominal</dt>
                  <dd>{pct(sim.tasaNominal)}</dd>
                </div>
                <div>
                  <dt>Tasa efectiva anual</dt>
                  <dd>{pct(sim.tasaEfectiva)}</dd>
                </div>
                <div>
                  <dt>Total de intereses</dt>
                  <dd>{dinero(sim.totalIntereses)}</dd>
                </div>
                <div>
                  <dt>Total a pagar</dt>
                  <dd>{dinero(sim.totalPagar)}</dd>
                </div>
              </dl>
            )}
            {p && (
              <section className="tarjeta pila">
                <h2 className="titulo-seccion">Qué necesitas</h2>
                <ul className="requisitos">
                  {p.requisitos.map((r) => (
                    <li key={r}>{r}</li>
                  ))}
                </ul>
              </section>
            )}
            <p className="muted">{productos.data!.meta.nota}</p>
            <Link
              to={conSesion ? '/solicitar' : '/ingreso'}
              className="btn btn-primario btn-bloque btn-grande"
            >
              {conSesion ? 'Solicitar este crédito' : 'Ingresa para solicitarlo'}
            </Link>
          </div>
        </div>
      )}
    </div>
  );
}

interface Consentimiento extends Autorizacion {
  canal: string;
  revocado: boolean;
  fechaRevocacion: string | null;
  /** El socio firmó otra después de esta. */
  reemplazado?: boolean;
}
const enUso = (c: Consentimiento) => !c.revocado && !c.reemplazado;
interface Agencia {
  codigo: string;
  nombre: string;
  canton: string;
  direccion: string;
  horario: string;
}

/**
 * El botón se deshabilita mientras espera al sensor y puede perder el foco: al terminar lo recupera. Si lo conservó,
 * enfocarlo no desplaza la página, y el aviso que aparece encima lo dejaría debajo del menú inferior.
 */
function useFocoAlTerminar(estado: string) {
  const boton = useRef<HTMLButtonElement>(null);
  useEffect(() => {
    if (estado !== 'error' && estado !== 'success') return;
    boton.current?.focus();
    boton.current?.scrollIntoView({ block: 'nearest' });
  }, [estado]);
  return boton;
}

export function Perfil() {
  const navegar = useNavigate();
  const aviso = useAviso();
  const cliente = useQueryClient();
  const inicio = useQuery({ queryKey: ['inicio'], queryFn: () => api<Inicio>('/movil/inicio') });
  const permisos = useQuery({
    queryKey: ['consentimientos'],
    queryFn: () => api<Consentimiento[]>('/movil/consentimientos'),
  });
  const agencias = useQuery({
    queryKey: ['agencias'],
    queryFn: () => api<{ agencias: Agencia[] }>('/info/agencias'),
  });
  const [revocar, setRevocar] = useState<Consentimiento | null>(null);
  const mutacion = useMutation({
    mutationFn: (c: Consentimiento) =>
      api<Consentimiento[]>(`/movil/consentimientos/${c.idConsentimiento}/revocacion`, {
        metodo: 'POST',
      }),
    onSuccess: (lista) => {
      cliente.setQueryData(['consentimientos'], lista);
      void cliente.invalidateQueries({ queryKey: ['inicio'] });
      // Revocar pone en pausa las solicitudes en curso
      void cliente.invalidateQueries({ queryKey: ['solicitud'] });
      void cliente.invalidateQueries({ queryKey: ['solicitudes'] });
      setRevocar(null);
      aviso('Autorización revocada.');
    },
  });
  const s = inicio.data?.socio;
  const [conBiometria, setConBiometria] = useState(false);
  const [claveBio, setClaveBio] = useState('');
  useEffect(() => {
    void soportaBiometria().then(setConBiometria);
  }, []);
  const credencialesBio = useQuery({
    queryKey: ['biometria-credenciales'],
    queryFn: () =>
      api<{ idCredencial: number; dispositivo: string; metodoBiometrico: string }[]>(
        '/auth/biometria/credenciales',
      ),
  });
  const activarBio = useMutation({
    mutationFn: () => {
      if (!claveBio.trim()) {
        return Promise.reject(new Error('Ingresa tu clave actual para activar la biometría.'));
      }
      return registrarBiometria(claveBio);
    },
    onSuccess: () => {
      setClaveBio('');
      void cliente.invalidateQueries({ queryKey: ['biometria-credenciales'] });
      aviso('Huella / rostro activado en este dispositivo (WebAuthn/FIDO2).');
    },
  });
  const botonActivar = useFocoAlTerminar(activarBio.status);
  const darBajaBio = useMutation({
    mutationFn: (idCredencial: number) => revocarBiometria(idCredencial),
    onSuccess: () => {
      void cliente.invalidateQueries({ queryKey: ['biometria-credenciales'] });
      aviso('Dispositivo biométrico dado de baja.');
    },
    onError: (err) => aviso(mensaje(err), 'error'),
  });
  const confirmarLopdpBio = useMutation({
    mutationFn: (idConsentimiento: number) => verificarBiometriaLopdp(idConsentimiento),
    onSuccess: () => {
      void cliente.invalidateQueries({ queryKey: ['consentimientos'] });
      void cliente.invalidateQueries({ queryKey: ['inicio'] });
      aviso('Consentimiento LOPDP confirmado con biometría local.');
    },
  });
  const botonConfirmar = useFocoAlTerminar(confirmarLopdpBio.status);
  // Vigente es la que dice el inicio: una vencida o de una versión anterior ya no sirve y se firma otra
  const vigente = (c: Consentimiento) =>
    enUso(c) && inicio.data?.consentimiento?.idConsentimiento === c.idConsentimiento;
  // Sin respuesta del inicio no se sabe si la que está en uso sigue vigente: no se afirma ni se pide otra firma
  const sinVigente = permisos.data && !permisos.data.some(inicio.data ? vigente : enUso);

  return (
    <div className="pagina">
      <h1>Tu perfil</h1>
      {s && (
        <section className="tarjeta pila">
          <h2 className="titulo-seccion">
            {s.nombres} {s.apellidos}
          </h2>
          <dl className="datos">
            <div>
              <dt>Socio</dt>
              <dd>{s.numeroSocio}</dd>
            </div>
            <div>
              <dt>Agencia</dt>
              <dd>{s.agencia}</dd>
            </div>
            <div>
              <dt>Celular</dt>
              <dd>{s.celular}</dd>
            </div>
            <div>
              <dt>Correo</dt>
              <dd>{s.correo}</dd>
            </div>
          </dl>
          <Link to="/acceso" className="btn btn-bloque">
            <IdCard size={18} aria-hidden /> Cambiar contacto o usuario
          </Link>
        </section>
      )}

      <section className="pila" aria-labelledby="t-bio">
        <h2 id="t-bio" className="titulo-seccion">
          Biometría del dispositivo (Huella / Rostro)
        </h2>
        <div className="tarjeta pila">
          <p className="suave">
            Tu huella o rostro nunca sale de tu teléfono (WebAuthn/FIDO2 · Art. 25 LOPDP). Solo
            guardamos una clave pública del dispositivo.
          </p>
          {credencialesBio.data?.length ? (
            <ul className="lista">
              {credencialesBio.data.map((c) => (
                <li key={c.idCredencial}>
                  <span className="lista-texto">
                    <strong>{c.dispositivo || 'Dispositivo biométrico'}</strong>
                  </span>
                  <button
                    type="button"
                    className="btn btn-chico btn-peligro"
                    disabled={darBajaBio.isPending}
                    onClick={() => darBajaBio.mutate(c.idCredencial)}
                  >
                    Dar de baja
                  </button>
                </li>
              ))}
            </ul>
          ) : (
            <p className="muted">Aún no has activado el acceso biométrico en este dispositivo.</p>
          )}
          {conBiometria ? (
            <div className="pila">
              <label className="campo">
                <span>Confirma tu clave actual</span>
                <input
                  className="entrada"
                  type="password"
                  autoComplete="current-password"
                  value={claveBio}
                  onChange={(e) => setClaveBio(e.target.value)}
                />
              </label>
              {activarBio.isError && <ErrorCaja texto={mensaje(activarBio.error)} />}
              <button
                ref={botonActivar}
                type="button"
                className="btn btn-primario btn-bloque"
                disabled={activarBio.isPending}
                onClick={() => activarBio.mutate()}
              >
                <Fingerprint size={18} aria-hidden />{' '}
                {activarBio.isPending
                  ? 'Esperando sensor…'
                  : credencialesBio.data?.length
                    ? 'Registrar otro dispositivo'
                    : 'Activar huella o rostro'}
              </button>
            </div>
          ) : (
            <p className="muted">
              Este navegador no reporta sensor biométrico local; puedes seguir usando tu clave.
            </p>
          )}
        </div>
      </section>

      <section id="autorizaciones" className="pila" aria-labelledby="t-aut">
        <h2 id="t-aut" className="titulo-seccion">
          Autorizaciones de datos (LOPDP)
        </h2>
        {confirmarLopdpBio.isError && <ErrorCaja texto={mensaje(confirmarLopdpBio.error)} />}
        {permisos.isPending ? (
          <Esqueleto alto={64} n={1} />
        ) : permisos.isError ? (
          <ErrorCaja texto={mensaje(permisos.error)} reintentar={() => permisos.refetch()} />
        ) : permisos.data?.length ? (
          <ul className="lista tarjeta">
            {permisos.data.map((c) => (
              <li key={c.idConsentimiento}>
                <span className={`icono-redondo ${vigente(c) ? '' : 'apagado'}`}>
                  {vigente(c) ? (
                    <ShieldCheck size={20} aria-hidden />
                  ) : (
                    <ShieldOff size={20} aria-hidden />
                  )}
                </span>
                <span className="lista-texto">
                  <strong>Central de riesgos y datos personales</strong>
                  <span className="muted">
                    {c.revocado
                      ? `Revocada el ${fechaLarga(c.fechaRevocacion)}`
                      : c.reemplazado
                        ? 'Reemplazada por una más reciente'
                        : vigente(c)
                          ? `Firmada el ${fechaLarga(c.fechaOtorgamiento)} · vigente hasta ${fechaLarga(c.vigenteHasta)}`
                          : `Firmada el ${fechaLarga(c.fechaOtorgamiento)}${inicio.data ? ' · ya no está vigente' : ''}`}
                  </span>
                  <span className="muted">
                    Versión {c.versionTexto} · {verificacion(c)}
                  </span>
                </span>
                {enUso(c) && (
                  <div className="pila">
                    {conBiometria &&
                      vigente(c) &&
                      !c.verificadoBiometria &&
                      !!credencialesBio.data?.length && (
                        <button
                          ref={
                            c.idConsentimiento === confirmarLopdpBio.variables
                              ? botonConfirmar
                              : undefined
                          }
                          type="button"
                          className="btn btn-chico"
                          disabled={confirmarLopdpBio.isPending}
                          onClick={() => confirmarLopdpBio.mutate(c.idConsentimiento)}
                        >
                          <Fingerprint size={14} aria-hidden /> Confirmar
                        </button>
                      )}
                    <button
                      type="button"
                      className="btn btn-chico btn-peligro"
                      onClick={() => setRevocar(c)}
                    >
                      Revocar
                    </button>
                  </div>
                )}
              </li>
            ))}
          </ul>
        ) : (
          <p className="tarjeta vacia-texto">No has firmado autorizaciones.</p>
        )}
        {sinVigente && (
          <div className="tarjeta">
            <FirmarAutorizacion boton="Firmar autorización" />
          </div>
        )}
        <Link to="/derechos" className="btn btn-bloque">
          <Scale size={18} aria-hidden /> Mis derechos sobre mis datos
        </Link>
        <p className="centro">
          <EnlaceAviso />
        </p>
      </section>

      <section className="pila" aria-labelledby="t-ag">
        <h2 id="t-ag" className="titulo-seccion">
          Agencias
        </h2>
        <ul className="lista tarjeta">
          {agencias.data?.agencias.map((a) => (
            <li key={a.codigo}>
              <span className="icono-redondo">
                <Building2 size={20} aria-hidden />
              </span>
              <span className="lista-texto">
                <strong>{a.nombre}</strong>
                <span className="muted">{a.direccion}</span>
                <span className="muted">{a.horario}</span>
              </span>
            </li>
          ))}
        </ul>
      </section>

      <Link to="/clave" className="btn btn-bloque">
        <KeyRound size={18} aria-hidden /> Cambiar mi clave
      </Link>

      <button type="button" className="btn btn-bloque" onClick={() => salir(navegar)}>
        <LogOut size={18} aria-hidden /> Cerrar sesión
      </button>

      <Hoja abierta={!!revocar} titulo="Revocar autorización" alCerrar={() => setRevocar(null)}>
        <div className="pila">
          <p>
            Si revocas tu autorización, la cooperativa no podrá consultar la central de riesgos ni
            evaluar nuevas solicitudes hasta que firmes otra. Tus solicitudes en curso quedarán en
            pausa; si firmas de nuevo, siguen donde quedaron.
          </p>
          {mutacion.isError && <ErrorCaja texto={mensaje(mutacion.error)} />}
          <button
            type="button"
            className="btn btn-peligro btn-bloque btn-grande"
            disabled={mutacion.isPending}
            onClick={() => revocar && mutacion.mutate(revocar)}
          >
            {mutacion.isPending ? 'Revocando…' : 'Sí, revocar'}
          </button>
          <button type="button" className="btn btn-bloque" onClick={() => setRevocar(null)}>
            Mantener autorización
          </button>
        </div>
      </Hoja>
    </div>
  );
}
