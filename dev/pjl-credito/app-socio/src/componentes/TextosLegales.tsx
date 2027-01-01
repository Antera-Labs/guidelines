import { useState } from 'react';
import { Link } from 'react-router';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { ShieldCheck } from 'lucide-react';
import { api, ErrorApi, mensaje } from '../api';
import type { TextoLegal } from '../contratos';
import { ErrorCaja, Esqueleto, useAviso } from './Base';

/** Texto vigente de la cooperativa. La app no guarda una copia: si no carga, no hay texto que mostrar ni firmar. */
export function useTextoLegal(tipo: TextoLegal['tipo'], activo = true) {
  return useQuery({
    queryKey: ['texto', tipo],
    queryFn: () => api<TextoLegal>(`/textos/${tipo}`),
    enabled: activo,
    retry: false,
  });
}

export function ContenidoLegal({ texto }: { texto: TextoLegal }) {
  return (
    <>
      {texto.contenido.split(/\n\s*\n/).map((parrafo, i) => (
        <p key={i} className="parrafo-legal">
          {parrafo}
        </p>
      ))}
      <p className="muted">Versión {texto.version}</p>
    </>
  );
}

/** En medio de un formulario se abre en otra pestaña: en la misma se perdería lo que ya llenó. */
export const EnlaceAviso = ({ otraPestana = false }) => (
  <Link to="/privacidad" {...(otraPestana && { target: '_blank', rel: 'noopener noreferrer' })}>
    Aviso de privacidad{otraPestana && ' (se abre en otra pestaña)'}
  </Link>
);

export const desactualizado = (e: unknown) =>
  e instanceof ErrorApi && e.codigo === 'TEXTO_DESACTUALIZADO';
export const TEXTO_CAMBIO = 'El texto de la autorización cambió. Léelo y firma de nuevo.';

/**
 * Lectura y firma de la autorización de datos. La casilla queda ligada a la huella del texto que se leyó: si el texto
 * cambia, deja de estar marcada.
 */
export function useFirma(activa = true) {
  const cliente = useQueryClient();
  const consulta = useTextoLegal('AUTORIZACION', activa);
  const [leida, setLeida] = useState<string | null>(null);
  const texto = consulta.data;
  const acepta = !!texto && leida === texto.huella;
  return {
    consulta,
    acepta,
    marcar: (si: boolean) => setLeida(si && texto ? texto.huella : null),
    cuerpo: () => ({
      acepta: true,
      versionTexto: texto?.version,
      huellaTexto: texto?.huella,
    }),
    recargar: () => cliente.invalidateQueries({ queryKey: ['texto', 'AUTORIZACION'] }),
  };
}

export function TextoAutorizacion({ firma }: { firma: ReturnType<typeof useFirma> }) {
  const { consulta, acepta, marcar } = firma;
  if (consulta.isPending) return <Esqueleto alto={160} n={1} />;
  if (!consulta.data)
    return (
      <ErrorCaja
        texto="No pudimos cargar el texto de la autorización. Sin leerlo no puedes firmar."
        reintentar={() => void consulta.refetch()}
      />
    );
  return (
    <>
      <ContenidoLegal texto={consulta.data} />
      <p className="muted">
        Puedes revisar o revocar esta autorización cuando quieras desde tu perfil.{' '}
        <EnlaceAviso otraPestana />
      </p>
      <label className="check">
        <input type="checkbox" checked={acepta} onChange={(e) => marcar(e.target.checked)} />{' '}
        <span>Leí y autorizo. Firmo con mi sesión de PJL Móvil.</span>
      </label>
    </>
  );
}

/** Firma suelta: retoma una solicitud en pausa o repone una autorización revocada. */
export function FirmarAutorizacion({ boton, alFirmar }: { boton: string; alFirmar?: () => void }) {
  const aviso = useAviso();
  const cliente = useQueryClient();
  const firma = useFirma();
  const [falta, setFalta] = useState<string | null>(null);
  const firmar = useMutation({
    mutationFn: () => api('/movil/consentimientos', { cuerpo: firma.cuerpo() }),
    onError: async (e) => {
      if (!desactualizado(e)) return;
      setFalta(TEXTO_CAMBIO);
      await firma.recargar();
    },
    onSuccess: () => {
      void cliente.invalidateQueries({ queryKey: ['consentimientos'] });
      void cliente.invalidateQueries({ queryKey: ['inicio'] });
      // Firmar retoma las solicitudes que estaban en pausa
      void cliente.invalidateQueries({ queryKey: ['solicitud'] });
      void cliente.invalidateQueries({ queryKey: ['solicitudes'] });
      aviso('Firmaste tu autorización.');
      alFirmar?.();
    },
  });
  const texto =
    falta ?? (firmar.isError && !desactualizado(firmar.error) ? mensaje(firmar.error) : null);

  return (
    <div className="pila autorizacion">
      <h3>
        <ShieldCheck size={20} aria-hidden /> Autorización de uso de datos personales
      </h3>
      <TextoAutorizacion firma={firma} />
      {texto && <ErrorCaja texto={texto} />}
      <button
        type="button"
        className="btn btn-primario btn-bloque btn-grande"
        disabled={!firma.consulta.data || firmar.isPending}
        onClick={() => {
          setFalta(firma.acepta ? null : 'Marca que leíste y autorizas para poder firmar.');
          if (firma.acepta) firmar.mutate();
          else firmar.reset();
        }}
      >
        {firmar.isPending ? 'Firmando…' : boton}
      </button>
    </div>
  );
}
