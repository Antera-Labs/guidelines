import { useCallback, useEffect, useRef, useState } from 'react';
import { useNavigate } from 'react-router';
import {
  anotarActividad,
  CLAVE_VENCIDA,
  api,
  enviosEnCurso,
  leerSesion,
  renovarSesion,
  terminarSesion,
  ultimaActividad,
} from '../api';

/** Tiempo sin uso tras el que se cierra la sesión, y aviso previo. */
export const INACTIVIDAD_MS = 2 * 60_000;
export const AVISO_MS = 20_000;
const GESTOS = ['pointerdown', 'keydown', 'wheel', 'touchmove'] as const;

/**
 * Cierra la sesión del socio tras dos minutos sin uso, con un aviso previo. Compara marcas de tiempo, no solo
 * temporizadores: el teléfono los detiene con la app en segundo plano, y al volver la sesión ya debe estar cerrada.
 * Mientras la persona usa la app renueva el token; las consultas en segundo plano no cuentan como uso.
 */
export function GuardiaSesion() {
  const navegar = useNavigate();
  const [aviso, setAviso] = useState(false);
  const enAviso = useRef(false);
  const ultima = useRef(0);
  const guardada = useRef(0);
  const token = useRef<string | null>(null);
  const renovada = useRef(0);
  const seguirRef = useRef<HTMLButtonElement>(null);

  const usar = useCallback(() => {
    ultima.current = Date.now();
    if (ultima.current - guardada.current < 1000) return;
    guardada.current = ultima.current;
    anotarActividad(ultima.current);
  }, []);
  const avisar = useCallback((si: boolean) => {
    enAviso.current = si;
    setAviso(si);
  }, []);

  const revisar = useCallback(() => {
    const sesion = leerSesion();
    if (!sesion) {
      token.current = null;
      if (enAviso.current) avisar(false);
      return;
    }
    if (!token.current) {
      // Ingreso nuevo, o página recargada con la sesión abierta
      const previa = ultimaActividad();
      ultima.current = previa ?? Date.now();
      if (!previa) usar();
    }
    token.current = sesion.token;
    const quieta = Date.now() - ultima.current;
    if (quieta >= INACTIVIDAD_MS) {
      // Un pago o un envío ya hecho se deja terminar: su resultado decide si hay que repetirlo
      if (enviosEnCurso() > 0) return;
      avisar(false);
      terminarSesion();
      void navegar('/ingreso?inactiva=1', { replace: true });
      return;
    }
    const avisa = quieta >= INACTIVIDAD_MS - AVISO_MS;
    if (avisa !== enAviso.current) avisar(avisa);
    const emitida = sesion.dura ? sesion.expira - sesion.dura : Infinity;
    if (
      sesion.dura &&
      ultima.current > emitida &&
      sesion.expira - Date.now() < sesion.dura / 2 &&
      Date.now() - renovada.current > 10_000
    ) {
      renovada.current = Date.now();
      void api<{ token: string; expiraEn: number }>('/auth/renovar', { metodo: 'POST' })
        .then((r) => renovarSesion(sesion.token, r.token, r.expiraEn))
        .catch(() => undefined); // se reintenta; si ya no vale, `api` lleva al ingreso
    }
  }, [avisar, navegar, usar]);

  useEffect(() => {
    const gesto = () => {
      revisar(); // primero: si el plazo ya pasó, este toque no revive la sesión
      if (token.current && !enAviso.current) usar();
    };
    revisar();
    const t = setInterval(revisar, 1000);
    GESTOS.forEach((g) => window.addEventListener(g, gesto, { capture: true, passive: true }));
    document.addEventListener('visibilitychange', revisar);
    window.addEventListener('pageshow', revisar);
    return () => {
      clearInterval(t);
      GESTOS.forEach((g) => window.removeEventListener(g, gesto, { capture: true }));
      document.removeEventListener('visibilitychange', revisar);
      window.removeEventListener('pageshow', revisar);
    };
  }, [revisar, usar]);

  useEffect(() => {
    const cambiarClave = () => void navegar('/clave', { replace: true });
    window.addEventListener(CLAVE_VENCIDA, cambiarClave);
    return () => window.removeEventListener(CLAVE_VENCIDA, cambiarClave);
  }, [navegar]);

  useEffect(() => {
    if (!aviso) return;
    const previo = document.activeElement as HTMLElement | null;
    seguirRef.current?.focus();
    return () => previo?.focus();
  }, [aviso]);

  if (!aviso) return null;
  const seguir = () => {
    revisar();
    if (!token.current) return;
    usar();
    avisar(false);
  };
  return (
    <div className="hoja-capa abierta">
      <div className="hoja-velo" />
      <div
        className="hoja"
        role="alertdialog"
        aria-modal="true"
        aria-labelledby="inactiva-titulo"
        aria-describedby="inactiva-texto"
        onKeyDown={(e) => {
          if (e.key === 'Tab') e.preventDefault(); // un solo botón: el foco no sale del aviso
          if (e.key !== 'Escape') return;
          e.stopPropagation();
          seguir();
        }}
      >
        <div className="hoja-cab">
          <h2 id="inactiva-titulo">¿Sigues ahí?</h2>
        </div>
        <p id="inactiva-texto">
          Por seguridad, tu sesión se cerrará en {AVISO_MS / 1000} segundos si no la usas.
        </p>
        <button
          ref={seguirRef}
          type="button"
          className="btn btn-primario btn-bloque"
          onClick={seguir}
        >
          Seguir en la app
        </button>
      </div>
    </div>
  );
}
