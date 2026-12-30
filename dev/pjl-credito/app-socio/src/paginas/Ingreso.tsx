import { useEffect, useState, type FormEvent } from 'react';
import { Link, useNavigate, useSearchParams } from 'react-router';
import { useQueryClient } from '@tanstack/react-query';
import { Eye, EyeOff, Calculator, Fingerprint } from 'lucide-react';
import { api, guardarSesion, mensaje, type Usuario } from '../api';
import { ingresarConBiometria, soportaBiometria } from '../biometria';
import { CampoMarca } from '../componentes/Base';

export function Ingreso() {
  const navegar = useNavigate();
  const cliente = useQueryClient();
  const [params] = useSearchParams();
  const [cedula, setCedula] = useState('');
  const [clave, setClave] = useState('');
  const [ver, setVer] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const [cargando, setCargando] = useState(false);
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

  function entrar(r: { token: string; expiraEn: number; usuario: Usuario }) {
    cliente.clear();
    guardarSesion(r.token, r.usuario, r.expiraEn);
    void navegar('/', { replace: true });
  }

  async function ingresarBiometria() {
    if (!/^\d{10}$/.test(cedula)) {
      setError('Escribe tu cédula de 10 dígitos para ingresar con huella o rostro.');
      return;
    }
    setCargando(true);
    setError(null);
    try {
      entrar(await ingresarConBiometria(cedula));
    } catch (err) {
      setError(mensaje(err));
    } finally {
      setCargando(false);
    }
  }

  async function ingresar(e: FormEvent) {
    e.preventDefault();
    if (!/^\d{10}$/.test(cedula)) {
      setError('Tu usuario es tu cédula de 10 dígitos.');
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
        await api<{ token: string; expiraEn: number; usuario: Usuario }>('/auth/login', {
          cuerpo: { usuario: cedula, clave, app: 'movil' },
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
        {params.get('vencida') && (
          <p className="nota-aviso" role="status">
            Tu sesión terminó. Ingresa de nuevo.
          </p>
        )}
        <form onSubmit={ingresar} noValidate className="pila">
          <label className="campo">
            <span>Cédula</span>
            <input
              className="entrada"
              inputMode="numeric"
              autoComplete="username"
              maxLength={10}
              value={cedula}
              onChange={(e) => setCedula(e.target.value.replace(/\D/g, ''))}
              aria-invalid={!!error}
            />
          </label>
          <label className="campo">
            <span>Clave</span>
            <span className="con-icono">
              <input
                className="entrada"
                type={ver ? 'text' : 'password'}
                autoComplete="current-password"
                value={clave}
                onChange={(e) => setClave(e.target.value)}
                aria-invalid={!!error}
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
            <p className="error" role="alert">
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
              setCedula(demo.socio.usuario);
              setClave(demo.clave);
            }}
          >
            Datos de prueba: {demo.socio.nombre}, cédula <strong>{demo.socio.usuario}</strong>,
            clave <strong>{demo.clave}</strong>. Toca para completar.
          </button>
        )}
        <p className="muted pie-seguridad">
          La cooperativa nunca te pedirá tu clave por teléfono, mensaje ni correo.
        </p>
      </main>
    </div>
  );
}
