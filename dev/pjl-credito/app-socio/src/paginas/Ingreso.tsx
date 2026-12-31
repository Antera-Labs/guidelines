import { useEffect, useRef, useState, type FormEvent } from 'react';
import { Link, useNavigate, useSearchParams } from 'react-router';
import { useQueryClient } from '@tanstack/react-query';
import { Eye, EyeOff, Calculator, Fingerprint } from 'lucide-react';
import { api, guardarSesion, mensaje, type Usuario } from '../api';
import { ingresarConBiometria, soportaBiometria } from '../biometria';
import { CampoMarca, useAviso } from '../componentes/Base';
import { EnlaceAviso } from '../componentes/TextosLegales';
import { esAlias, fechaHora, limpiarUsuario } from '../formato';

interface RespuestaIngreso {
  token: string;
  expiraEn: number;
  usuario: Usuario;
  /** Otro ingreso reciente de la cuenta, que podría seguir abierto en otro dispositivo. */
  ingresoAnterior?: string | null;
  debeCambiarClave?: boolean;
}

export function Ingreso() {
  const navegar = useNavigate();
  const cliente = useQueryClient();
  const aviso = useAviso();
  const [params] = useSearchParams();
  // La cédula o, si el socio creó uno, su usuario propio
  const [usuario, setUsuario] = useState('');
  const valido = /^\d{10}$/.test(usuario) || esAlias(usuario);
  const [clave, setClave] = useState('');
  const [ver, setVer] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const [cargando, setCargando] = useState(false);
  const [falloHuella, setFalloHuella] = useState(false);
  const campoClave = useRef<HTMLInputElement>(null);
  const [conBiometria, setConBiometria] = useState(false);
  const [demo, setDemo] = useState<{
    clave: string;
    socio: { usuario: string; nombre: string; codigoDactilar?: string };
  } | null>(null);
  // Al salir o vencer la sesión se llega aquí: se vacía lo guardado del socio anterior. Hacerlo antes, con su pantalla
  // aún abierta, la haría pedir los datos otra vez
  useEffect(() => cliente.clear(), [cliente]);
  // Cuenta de demostración: solo existe cuando el backend corre con el perfil "simulador"
  useEffect(() => {
    void soportaBiometria().then(setConBiometria);
    void api<{
      clave: string;
      socio: { usuario: string; nombre: string; codigoDactilar?: string };
    }>('/auth/demo')
      .then(setDemo)
      .catch(() => setDemo(null));
  }, []);

  // Si la huella falla, la alternativa es la clave: el foco va a su campo, que se lee junto con el aviso
  useEffect(() => {
    if (falloHuella) campoClave.current?.focus();
  }, [falloHuella]);

  function entrar(r: RespuestaIngreso) {
    cliente.clear();
    guardarSesion(r.token, r.usuario, r.expiraEn, r.debeCambiarClave);
    if (r.ingresoAnterior)
      aviso(
        `Tu cuenta tuvo otro ingreso el ${fechaHora(r.ingresoAnterior)}. Si no fuiste tú, cambia tu clave y avisa a la cooperativa.`,
        'info',
        15_000,
      );
    void navegar(r.debeCambiarClave ? '/clave' : '/', { replace: true });
  }

  async function ingresarBiometria() {
    if (!valido) {
      setError('Escribe tu cédula de 10 dígitos o tu usuario para ingresar con huella o rostro.');
      return;
    }
    setCargando(true);
    setError(null);
    setFalloHuella(false);
    try {
      entrar(await ingresarConBiometria(usuario));
    } catch (err) {
      setError(mensaje(err));
      setFalloHuella(true);
    } finally {
      setCargando(false);
    }
  }

  async function ingresar(e: FormEvent) {
    e.preventDefault();
    setFalloHuella(false);
    if (!valido) {
      setError('Escribe tu cédula de 10 dígitos o tu usuario.');
      return;
    }
    if (!clave) {
      setError('Escribe tu clave.');
      return;
    }
    setCargando(true);
    setError(null);
    try {
      entrar(
        await api<RespuestaIngreso>('/auth/login', {
          cuerpo: { usuario, clave, app: 'movil' },
        }),
      );
    } catch (err) {
      setError(mensaje(err));
    } finally {
      setCargando(false);
    }
  }

  return (
    <div className="ingreso">
      <CampoMarca />
      <main className="ingreso-forma">
        <h1>Tu crédito, en tu teléfono</h1>
        <p className="suave">Solicita, sigue cada etapa y paga tus cuotas.</p>
        {params.get('inactiva') && (
          <p className="nota-aviso" role="status">
            Cerramos tu sesión porque no usaste la app durante 2 minutos. Ingresa de nuevo.
          </p>
        )}
        {params.get('vencida') && (
          <p className="nota-aviso" role="status">
            Tu sesión terminó. Ingresa de nuevo.
          </p>
        )}
        <form onSubmit={ingresar} noValidate className="pila">
          <label className="campo">
            <span>Cédula o usuario</span>
            <input
              className="entrada"
              autoComplete="username"
              autoCapitalize="none"
              spellCheck={false}
              maxLength={40}
              value={usuario}
              onChange={(e) => setUsuario(limpiarUsuario(e.target.value))}
              aria-invalid={!!error && !falloHuella}
            />
          </label>
          <label className="campo">
            <span>Clave</span>
            <span className="con-icono">
              <input
                ref={campoClave}
                className="entrada"
                type={ver ? 'text' : 'password'}
                autoComplete="current-password"
                value={clave}
                onChange={(e) => setClave(e.target.value)}
                aria-invalid={!!error && !falloHuella}
                aria-describedby={error ? 'error-ingreso' : undefined}
              />
              <button
                type="button"
                className="icono-btn"
                onClick={() => setVer(!ver)}
                aria-label={ver ? 'Ocultar clave' : 'Mostrar clave'}
              >
                {ver ? <EyeOff size={20} aria-hidden /> : <Eye size={20} aria-hidden />}
              </button>
            </span>
          </label>
          {error && (
            <p id="error-ingreso" className="error" role="alert">
              {error}
            </p>
          )}
          <button className="btn btn-primario btn-bloque" type="submit" disabled={cargando}>
            {cargando ? 'Verificando…' : 'Ingresar'}
          </button>
          {conBiometria && (
            <button
              className="btn btn-bloque"
              type="button"
              disabled={cargando}
              onClick={() => void ingresarBiometria()}
            >
              <Fingerprint size={18} aria-hidden /> Ingresar con huella o rostro
            </button>
          )}
        </form>
        <Link to="/simulador" className="btn btn-fantasma btn-bloque">
          <Calculator size={18} aria-hidden /> Simular un crédito sin ingresar
        </Link>
        {demo && (
          <button
            type="button"
            className="demo"
            onClick={() => {
              setUsuario(demo.socio.usuario);
              setClave(demo.clave);
            }}
          >
            Datos de prueba: {demo.socio.nombre}, cédula <strong>{demo.socio.usuario}</strong>,
            clave <strong>{demo.clave}</strong>. Toca para completar.
          </button>
        )}
        <p className="muted pie-seguridad">
          La cooperativa nunca te pedirá tu clave por teléfono, mensaje ni correo.
          <br />
          <EnlaceAviso />
        </p>
      </main>
    </div>
  );
}
