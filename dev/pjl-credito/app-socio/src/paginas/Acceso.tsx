import { useEffect, useRef, useState, type FormEvent } from 'react';
import { Link } from 'react-router';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { ArrowLeft } from 'lucide-react';
import { api, mensaje, type Inicio, type SesionYo } from '../api';
import { ErrorCaja, Esqueleto, useAviso } from '../componentes/Base';
import type { CambioContactoPedido } from '../contratos';
import { esAlias, fechaHora, limpiarUsuario } from '../formato';

/** Contacto y usuario del socio: los dos cambios piden una comprobación aparte de la sesión. */
export function Acceso() {
  return (
    <div className="pagina">
      <Link to="/perfil" className="volver">
        <ArrowLeft size={18} aria-hidden /> Perfil
      </Link>
      <h1>Contacto y usuario</h1>
      <Contacto />
      <Usuario />
    </div>
  );
}

function Contacto() {
  const cliente = useQueryClient();
  const aviso = useAviso();
  const inicio = useQuery({ queryKey: ['inicio'], queryFn: () => api<Inicio>('/movil/inicio') });
  const [correo, setCorreo] = useState('');
  const [celular, setCelular] = useState('');
  const [codigo, setCodigo] = useState('');
  const [falta, setFalta] = useState<string | null>(null);
  const campoCodigo = useRef<HTMLInputElement>(null);
  const pedir = useMutation({
    mutationFn: () =>
      api<CambioContactoPedido>('/movil/contacto', {
        cuerpo: { ...(correo && { correo }), ...(celular && { celular }) },
      }),
  });
  const cambio = pedir.data;
  const confirmar = useMutation({
    mutationFn: () =>
      api('/movil/contacto/confirmacion', { cuerpo: { idCambio: cambio?.idCambio, codigo } }),
    onSuccess: () => {
      void cliente.invalidateQueries({ queryKey: ['inicio'] });
      pedir.reset();
      setCorreo('');
      setCelular('');
      setCodigo('');
      aviso('Tu contacto quedó actualizado.');
    },
  });
  useEffect(() => {
    if (cambio) campoCodigo.current?.focus();
  }, [cambio]);

  function pedirCodigo(e: FormEvent) {
    e.preventDefault();
    const problema =
      !correo && !celular
        ? 'Escribe tu correo o tu celular nuevo.'
        : correo && !/^[^\s@]+@[^\s@]+\.[^\s@]+$/.test(correo)
          ? 'Revisa el correo: debe parecerse a nombre@correo.com.'
          : celular && !/^09\d{8}$/.test(celular)
            ? 'El celular tiene 10 dígitos y empieza con 09.'
            : null;
    setFalta(problema);
    if (!problema) pedir.mutate();
  }
  function guardar(e: FormEvent) {
    e.preventDefault();
    const bien = /^\d{6}$/.test(codigo);
    setFalta(bien ? null : 'El código tiene 6 dígitos.');
    if (bien) confirmar.mutate();
  }

  const s = inicio.data?.socio;
  const fallo = cambio ? confirmar.error : pedir.error;
  const problemas = (
    <>
      {falta && (
        <p className="error" role="alert">
          {falta}
        </p>
      )}
      {!falta && fallo && <ErrorCaja texto={mensaje(fallo)} />}
    </>
  );
  return (
    <section className="tarjeta pila" aria-labelledby="t-contacto">
      <h2 id="t-contacto" className="titulo-seccion">
        Correo y celular
      </h2>
      {inicio.isPending && <Esqueleto alto={56} n={2} />}
      {inicio.isError && (
        <ErrorCaja texto={mensaje(inicio.error)} reintentar={() => void inicio.refetch()} />
      )}
      {s && (
        <dl className="datos">
          <div>
            <dt>Correo</dt>
            <dd>{s.correo || 'Sin registrar'}</dd>
          </div>
          <div>
            <dt>Celular</dt>
            <dd>{s.celular || 'Sin registrar'}</dd>
          </div>
        </dl>
      )}
      {s && !s.correo && (
        <p className="nota-aviso">
          No tienes un correo registrado para enviarte el código. Acércate a tu agencia con tu
          cédula para registrar uno.
        </p>
      )}
      {s?.correo && !cambio && (
        <form className="pila" onSubmit={pedirCodigo} noValidate>
          <p className="suave">
            Llena solo lo que quieres cambiar. Enviaremos un código a tu correo actual.
          </p>
          <label className="campo">
            <span>Correo nuevo</span>
            <input
              className="entrada"
              type="email"
              autoComplete="email"
              maxLength={120}
              value={correo}
              onChange={(e) => setCorreo(e.target.value.trim())}
            />
          </label>
          <label className="campo">
            <span>Celular nuevo</span>
            <input
              className="entrada"
              type="tel"
              inputMode="numeric"
              autoComplete="tel-national"
              maxLength={10}
              value={celular}
              onChange={(e) => setCelular(e.target.value.replace(/\D/g, ''))}
            />
          </label>
          {problemas}
          <button type="submit" className="btn btn-primario btn-bloque" disabled={pedir.isPending}>
            {pedir.isPending ? 'Enviando…' : 'Enviar código'}
          </button>
        </form>
      )}
      {cambio && (
        <form className="pila" onSubmit={guardar} noValidate>
          <p role="status">
            Enviamos un código a {cambio.enviadoA}. Vale hasta el {fechaHora(cambio.expira)}.
          </p>
          <label className="campo">
            <span>Código</span>
            <input
              ref={campoCodigo}
              className="entrada cifra"
              inputMode="numeric"
              autoComplete="one-time-code"
              maxLength={6}
              value={codigo}
              onChange={(e) => setCodigo(e.target.value.replace(/\D/g, ''))}
            />
          </label>
          {problemas}
          <button
            type="submit"
            className="btn btn-primario btn-bloque"
            disabled={confirmar.isPending}
          >
            {confirmar.isPending ? 'Guardando…' : 'Guardar cambio'}
          </button>
          <button
            type="button"
            className="btn btn-bloque"
            onClick={() => {
              pedir.reset();
              confirmar.reset();
              setCodigo('');
              setFalta(null);
            }}
          >
            Cambiar los datos o pedir otro código
          </button>
        </form>
      )}
    </section>
  );
}

function Usuario() {
  const cliente = useQueryClient();
  const aviso = useAviso();
  const yo = useQuery({ queryKey: ['yo'], queryFn: () => api<SesionYo>('/auth/yo') });
  const [alias, setAlias] = useState('');
  const [clave, setClave] = useState('');
  const [falta, setFalta] = useState<string | null>(null);
  const guardar = useMutation({
    mutationFn: () =>
      api<{ alias: string }>('/movil/alias', {
        metodo: 'PUT',
        cuerpo: { alias, claveActual: clave },
      }),
    onSuccess: (r) => {
      void cliente.invalidateQueries({ queryKey: ['yo'] });
      aviso(`Desde ahora ingresas con ${r.alias}.`);
      setAlias('');
      setClave('');
    },
  });

  function enviar(e: FormEvent) {
    e.preventDefault();
    const problema = !esAlias(alias)
      ? 'De 4 a 40 caracteres: letras sin tilde, números, punto o guion, y no solo números.'
      : !clave
        ? 'Escribe tu clave actual.'
        : null;
    setFalta(problema);
    if (!problema) guardar.mutate();
  }

  return (
    <section className="tarjeta pila" aria-labelledby="t-usuario">
      <h2 id="t-usuario" className="titulo-seccion">
        Usuario para ingresar
      </h2>
      <p className="suave">
        {yo.data?.alias
          ? `Tu usuario es ${yo.data.alias}.`
          : 'Ingresas con tu cédula. Un usuario propio es más difícil de adivinar.'}{' '}
        Cuando lo guardes, ya no podrás ingresar con tu cédula.
      </p>
      <form className="pila" onSubmit={enviar} noValidate>
        <label className="campo">
          <span>Usuario nuevo</span>
          <input
            className="entrada"
            autoComplete="off"
            autoCapitalize="none"
            spellCheck={false}
            maxLength={40}
            value={alias}
            onChange={(e) => setAlias(limpiarUsuario(e.target.value))}
          />
        </label>
        <label className="campo">
          <span>Clave actual</span>
          <input
            className="entrada"
            type="password"
            autoComplete="current-password"
            value={clave}
            onChange={(e) => setClave(e.target.value)}
          />
        </label>
        {falta && (
          <p className="error" role="alert">
            {falta}
          </p>
        )}
        {!falta && guardar.isError && <ErrorCaja texto={mensaje(guardar.error)} />}
        <button type="submit" className="btn btn-primario btn-bloque" disabled={guardar.isPending}>
          {guardar.isPending ? 'Guardando…' : 'Guardar usuario'}
        </button>
      </form>
    </section>
  );
}
