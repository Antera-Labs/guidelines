/**
 * [Objetivo] App nativa del socio: arranque seguro. Valida y activa la fijación de certificados, y recién entonces
 * permite iniciar sesión. Las pantallas de negocio reutilizan los contratos /movil/** de core-api (mismo backend que
 * la PWA app-socio). Esqueleto de preparación: no se compila ni se publica aquí.
 */
import { useEffect, useState } from 'react';
import { Button, SafeAreaView, Text, TextInput, View } from 'react-native';
import configuracion from '../config/fijacion.json';
import { crearAlmacen } from './nucleo/almacen.ts';
import { crearCliente, ErrorApi } from './nucleo/clienteApi.ts';
import { validarFijacion, type ConfigFijacion } from './nucleo/fijacion.ts';
import { iniciarSesion, type UsuarioSocio } from './nucleo/sesion.ts';
import { activarFijacion } from './plataforma/fijacionNativa.ts';
import { llaveroNativo } from './plataforma/llaveroNativo.ts';

const cfg = configuracion as ConfigFijacion;
const almacen = crearAlmacen(llaveroNativo);
const llamar = crearCliente({
  base: `https://${cfg.dominios[0]}/api/v1`,
  fetch: (url, init) => fetch(url, init),
  almacen,
  generarId: () => globalThis.crypto.randomUUID(),
});

export default function App() {
  const [estado, setEstado] = useState<'iniciando' | 'bloqueada' | 'lista'>('iniciando');
  const [motivo, setMotivo] = useState('');
  const [usuario, setUsuario] = useState('');
  const [clave, setClave] = useState('');
  const [socio, setSocio] = useState<UsuarioSocio | null>(null);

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
      () => setEstado('lista'),
      (e: unknown) => {
        setMotivo(e instanceof Error ? e.message : 'No se pudo asegurar la conexión.');
        setEstado('bloqueada');
      },
    );
  }, []);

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
      <SafeAreaView>
        <Text accessibilityRole="header">Hola, {socio.nombre}</Text>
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
          onPress={() =>
            iniciarSesion(llamar, almacen, usuario, clave).then(setSocio, (e: unknown) =>
              setMotivo(e instanceof ErrorApi ? e.message : 'No se pudo ingresar.'),
            )
          }
        />
        {motivo ? <Text accessibilityLiveRegion="polite">{motivo}</Text> : null}
      </View>
    </SafeAreaView>
  );
}
