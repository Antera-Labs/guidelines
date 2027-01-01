/**
 * [Objetivo] App nativa del socio: arranque seguro. Valida y activa la fijación de certificados, y recién entonces
 * permite iniciar sesión. Las pantallas de negocio reutilizan los contratos /movil/** de core-api (mismo backend que
 * la PWA app-socio). Esqueleto de preparación: no se compila ni se publica aquí.
 */
import { useEffect, useState } from 'react';
import { AppState, Button, SafeAreaView, Text, TextInput, View } from 'react-native';
import configuracion from '../config/fijacion.json';
import { crearAlmacen } from './nucleo/almacen.ts';
import { AVISO_CLAVE_VENCIDA, crearCliente, ErrorApi } from './nucleo/clienteApi.ts';
import { validarFijacion, type ConfigFijacion } from './nucleo/fijacion.ts';
import { crearGuardia, type MotivoCierre } from './nucleo/guardia.ts';
import { descartarSesionAnterior, type UsuarioSocio } from './nucleo/sesion.ts';
import { activarFijacion } from './plataforma/fijacionNativa.ts';
import { llaveroNativo } from './plataforma/llaveroNativo.ts';

const cfg = configuracion as ConfigFijacion;
const almacen = crearAlmacen(llaveroNativo);
const llamar = crearCliente({
  base: `https://${cfg.dominios[0]}/api/v1`,
  fetch: (url, init) => fetch(url, init),
  almacen,
  generarId: () => globalThis.crypto.randomUUID(),
  alVencerSesion: () => guardia.vencida(),
  alVencerClave: () => guardia.claveVencida(),
});
let alCerrar: (motivo: MotivoCierre) => void = () => undefined;
const guardia = crearGuardia({ llamar, almacen, alCerrar: (motivo) => alCerrar(motivo) });
const AVISO_CIERRE: Record<MotivoCierre, string> = {
  salir: '',
  inactiva: 'Cerramos tu sesión porque no usaste la app por dos minutos.',
  vencida: 'Tu sesión terminó. Ingresa de nuevo.',
  clave: AVISO_CLAVE_VENCIDA,
};

export default function App() {
  const [estado, setEstado] = useState<'iniciando' | 'bloqueada' | 'lista'>('iniciando');
  const [motivo, setMotivo] = useState('');
  const [usuario, setUsuario] = useState('');
  const [clave, setClave] = useState('');
  const [socio, setSocio] = useState<UsuarioSocio | null>(null);
  const [ingresando, setIngresando] = useState(false);

  useEffect(() => {
    const v = validarFijacion(cfg);
    if (!v.valida) {
      setMotivo(v.errores.join('\n'));
      setEstado('bloqueada');
      return;
    }
    activarFijacion(cfg, (servidor) => {
      setMotivo(`Certificado no reconocido para ${servidor}. Conexión cancelada.`);
      setEstado('bloqueada');
    }).then(
      // Una sesión que quedó de otra ejecución no se retoma: la app siempre pide ingresar
      () => descartarSesionAnterior(almacen).then(() => setEstado('lista')),
      (e: unknown) => {
        setMotivo(e instanceof Error ? e.message : 'No se pudo asegurar la conexión.');
        setEstado('bloqueada');
      },
    );
  }, []);

  useEffect(() => {
    alCerrar = (motivo) => {
      setSocio(null);
      setMotivo(AVISO_CIERRE[motivo]);
    };
    if (!socio) return;
    const cada = setInterval(() => void guardia.revisar(), 1000);
    const alVolver = AppState.addEventListener('change', (e) => void guardia.alCambiarApp(e));
    return () => {
      clearInterval(cada);
      alVolver.remove();
    };
  }, [socio]);

  if (estado !== 'lista') {
    return (
      <SafeAreaView>
        <Text accessibilityRole="header">{estado === 'iniciando' ? 'Asegurando la conexión…' : 'Conexión bloqueada'}</Text>
        {motivo ? <Text>{motivo}</Text> : null}
      </SafeAreaView>
    );
  }
  if (socio) {
    return (
      // Cada toque cuenta como uso y llega al control tocado; con la sesión vencida se captura aquí y no llega
      <SafeAreaView style={{ flex: 1 }} onStartShouldSetResponderCapture={() => !guardia.usar()}>
        <Text accessibilityRole="header">Hola, {socio.nombre}</Text>
        <Button title="Salir" onPress={() => void guardia.salir()} />
      </SafeAreaView>
    );
  }
  return (
    <SafeAreaView>
      <View>
        <Text accessibilityRole="header">Ingreso del socio</Text>
        <TextInput accessibilityLabel="Usuario" autoCapitalize="none" value={usuario} onChangeText={setUsuario} />
        <TextInput accessibilityLabel="Clave" secureTextEntry value={clave} onChangeText={setClave} />
        <Button
          title="Ingresar"
          disabled={ingresando}
          onPress={() => {
            setIngresando(true);
            void guardia
              .ingresar(usuario, clave)
              .then(
                (r) => {
                  setClave('');
                  setMotivo('');
                  setSocio(r.socio);
                },
                (e: unknown) => setMotivo(e instanceof ErrorApi ? e.message : 'No se pudo ingresar.'),
              )
              .finally(() => setIngresando(false));
          }}
        />
        {motivo ? <Text accessibilityLiveRegion="polite">{motivo}</Text> : null}
      </View>
    </SafeAreaView>
  );
}
