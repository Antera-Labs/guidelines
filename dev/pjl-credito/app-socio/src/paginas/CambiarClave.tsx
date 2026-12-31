import { useState, type FormEvent } from 'react';
import { useNavigate } from 'react-router';
import { useMutation, useQueryClient } from '@tanstack/react-query';
import { api, guardarSesion, leerSesion, mensaje } from '../api';
import { ErrorCaja, salir, useAviso } from '../componentes/Base';

export function CambiarClave() {
  const navegar = useNavigate();
  const cliente = useQueryClient();
  const aviso = useAviso();
  const [actual, setActual] = useState('');
  const [nueva, setNueva] = useState('');
  const [repetida, setRepetida] = useState('');
  const [falta, setFalta] = useState<string | null>(null);
  const [sesion] = useState(leerSesion);
  const vencida = !!sesion?.debeCambiarClave;
  const cambio = useMutation({
    mutationFn: () =>
      api<{ token: string; expiraEn: number }>('/auth/clave', {
        cuerpo: { claveActual: actual, claveNueva: nueva },
      }),
    onSuccess: (r) => {
      // El servidor cierra las demás sesiones y entrega el token con el que sigue esta
      if (sesion) guardarSesion(r.token, sesion.usuario, r.expiraEn);
      cliente.clear();
      aviso('Cambiaste tu clave.');
      void navegar('/', { replace: true });
    },
  });

  function guardar(e: FormEvent) {
    e.preventDefault();
    const problema =
      !actual || !nueva
        ? 'Escribe tu clave actual y la nueva.'
        : nueva !== repetida
          ? 'Las claves no coinciden.'
          : null;
    setFalta(problema);
    if (!problema) cambio.mutate();
  }

  const campo = (etiqueta: string, valor: string, cambiar: (v: string) => void, tipo: string) => (
    <label className="campo">
      <span>{etiqueta}</span>
      <input
        className="entrada"
        type="password"
        autoComplete={tipo}
        value={valor}
        onChange={(e) => cambiar(e.target.value)}
      />
    </label>
  );

  return (
    <div className="pagina">
      <h1>Cambiar tu clave</h1>
      {vencida && (
        <p className="nota-aviso" role="status">
          Tu clave venció. Cámbiala para seguir usando la app.
        </p>
      )}
      <p className="suave">
        Al menos 10 caracteres, con letras y números, sin tu cédula. Cerraremos tus otras sesiones.
      </p>
      <form onSubmit={guardar} noValidate className="tarjeta pila">
        {campo('Clave actual', actual, setActual, 'current-password')}
        {campo('Clave nueva', nueva, setNueva, 'new-password')}
        {campo('Repite la clave nueva', repetida, setRepetida, 'new-password')}
        {falta && (
          <p className="error" role="alert">
            {falta}
          </p>
        )}
        {cambio.isError && <ErrorCaja texto={mensaje(cambio.error)} />}
        <button type="submit" className="btn btn-primario btn-bloque" disabled={cambio.isPending}>
          {cambio.isPending ? 'Guardando…' : 'Guardar clave'}
        </button>
        <button type="button" className="btn btn-bloque" onClick={() => salir(navegar)}>
          Cerrar sesión
        </button>
      </form>
    </div>
  );
}
