---
name: Sistema de Crédito · Diseño neutro
description: Sistema visual de la Web Trx (Angular) y la App del socio (React PWA) de la plataforma de crédito.
colors:
  primario: "#2563eb"
  primario-hover: "#1d4ed8"
  primario-claro: "#dbeafe"
  terciario: "#1e293b"
  terciario-noche: "#0f172a"
  secundario: "#64748b"
  secundario-oscuro: "#475569"
  secundario-claro: "#f1f5f9"
  secundario-texto: "#334155"
  fondo: "#f8fafc"
  neutro: "#111827"
  neutro-fuerte: "#1f2937"
  neutro-secundario: "#4b5563"
  neutro-terciario: "#6b7280"
  linea: "#e5e7eb"
  superficie: "#ffffff"
  aviso: "#b45309"
  riesgo-a: "#17663a"
  riesgo-b: "#1d4ed8"
  riesgo-c: "#b45309"
  riesgo-d: "#a3470a"
  riesgo-e: "#b42318"
typography:
  display:
    fontFamily: "system-ui, -apple-system, Segoe UI, Roboto, sans-serif"
    fontSize: "3rem"
    fontWeight: 800
    lineHeight: 1
    letterSpacing: "-0.04em"
  titulo:
    fontFamily: "system-ui, -apple-system, Segoe UI, Roboto, sans-serif"
    fontSize: "1.875rem"
    fontWeight: 800
    lineHeight: 1.2
    letterSpacing: "-0.025em"
  seccion:
    fontFamily: "system-ui, -apple-system, Segoe UI, Roboto, sans-serif"
    fontSize: "1rem"
    fontWeight: 700
    lineHeight: 1.2
    letterSpacing: "-0.015em"
  cuerpo-web:
    fontFamily: "system-ui, -apple-system, Segoe UI, Roboto, sans-serif"
    fontSize: "0.875rem"
    fontWeight: 500
    lineHeight: 1.5
  cuerpo-movil:
    fontFamily: "system-ui, -apple-system, Segoe UI, Roboto, sans-serif"
    fontSize: "1rem"
    fontWeight: 500
    lineHeight: 1.5
  etiqueta:
    fontFamily: "system-ui, -apple-system, Segoe UI, Roboto, sans-serif"
    fontSize: "0.75rem"
    fontWeight: 700
    lineHeight: 1.3
    letterSpacing: "0.04em"
rounded:
  control: "10px"
  boton-movil: "12px"
  tarjeta: "16px"
  hoja: "24px"
  pastilla: "999px"
spacing:
  xs: "6px"
  sm: "12px"
  md: "16px"
  lg: "24px"
  xl: "40px"
components:
  boton-primario:
    backgroundColor: "{colors.primario}"
    textColor: "{colors.superficie}"
    rounded: "{rounded.control}"
    padding: "0 16px"
    height: "40px"
  boton-primario-hover:
    backgroundColor: "{colors.primario-hover}"
  boton-secundario:
    backgroundColor: "{colors.superficie}"
    textColor: "{colors.neutro}"
    rounded: "{rounded.control}"
    height: "40px"
  chip-activo:
    backgroundColor: "{colors.terciario}"
    textColor: "{colors.superficie}"
    rounded: "{rounded.pastilla}"
    height: "36px"
  campo:
    backgroundColor: "{colors.superficie}"
    textColor: "{colors.neutro}"
    rounded: "{rounded.control}"
    height: "42px"
  tarjeta:
    backgroundColor: "{colors.superficie}"
    rounded: "{rounded.tarjeta}"
    padding: "20px"
  riel-navegacion:
    backgroundColor: "{colors.terciario}"
    textColor: "{colors.primario-claro}"
    width: "252px"
---

# Design System: Sistema de Crédito · Diseño neutro

## Overview

Sistema visual neutro, sin marca institucional: azul estándar para la acción, grises *slate* para el acento y la estructura, y fuentes del sistema. El estado del crédito es la única firma visual: las terrazas grises acompañan las pantallas de acceso de la Web Trx y el Value Stream de 6 etapas se dibuja como marcas de etapa (Web Trx) y como un arco segmentado (App del socio). Es una interfaz de trabajo en modo **Operate**: navegación y controles estándar, densidad de herramienta y una sola firma visual que siempre comunica estado, nunca adorno.

Escena de uso: personal en agencias con luz de oficina y socios comerciantes en el mercado, a pleno sol. Por eso es un tema claro con fondo `fondo`, campos oscuros sólidos para la navegación y cifras grandes y tabulares.

## Colors

En código, los tokens viven en `assets/tokens.css` (copiado a las dos apps): `--azul-*` (primario; `--azul-900`/`--azul-950` son el terciario), `--acento-*` (secundario), `--tinta-*` (neutros) y los estados.

### Primary
`primario` (`#2563EB`) es el color de las acciones primarias, la selección y las etapas completadas; `primario-hover` al pasar el cursor y `primario-claro` para fondos y anillos de foco.

### Secondary
`secundario` (`#64748B`) y `secundario-oscuro` pintan las terrazas, la etapa actual y el arco interior de avance. Sobre fondos claros, el texto de acento usa `secundario-texto` sobre `secundario-claro` (contraste AA). Sobre fondos oscuros se usa el tono claro `--acento-300`.

### Tertiary
`terciario` (`#1E293B`) y `terciario-noche` para el riel de navegación, las cabeceras móviles y el campo de las pantallas de acceso.

### Neutral
`neutro` (`#111827`) para el texto principal, `neutro-fuerte` (`#1F2937`), `neutro-secundario` y `neutro-terciario` para el texto de apoyo, y `linea` para los divisores.

### Named Rules
**La rampa fija de riesgo.** Las categorías A a E usan siempre `riesgo-a` … `riesgo-e` sobre su fondo tintado, en insignias de 28 px con la letra visible. Nunca se reasignan por pantalla.
**El acento señala el momento.** El acento gris marca lo actual (la etapa en curso, el paso del asistente, la pestaña activa) o el relleno de las terrazas. No sirve para decorar. Los avisos usan `aviso` (ámbar estándar), independiente del acento.

## Typography

Fuentes del sistema en todo (`system-ui, -apple-system, Segoe UI, Roboto, Helvetica Neue, Arial, sans-serif`): no se descarga ni se autoaloja ninguna fuente. Las cifras usan `font-variant-numeric: tabular-nums`. El cuerpo es de 14 px en la Web Trx (densidad de herramienta) y de 16 px en el móvil (entradas sin zoom en iOS).

### Hierarchy
- `display` (48 px/800): score y montos de oferta.
- `titulo` (30 px/800): h1 de cada pantalla.
- `seccion` (16–20 px/700): títulos de paneles y secciones del formulario.
- `cuerpo-web` / `cuerpo-movil`: texto y datos.
- `etiqueta` (12 px/700, mayúsculas con tracking 0,04 em): solo para las cabeceras de tabla.

## Layout

La Web Trx usa un riel de 252 px, plegable a 76 px desde 1100 px (solo íconos; la preferencia se guarda por navegador), y un contenido de hasta 1480 px.
**Los márgenes estándar.** Todas las páginas usan las mismas cuatro variables de `styles.css`: `--margen-x` (lados de la página, 40 px en PC y 16 en el teléfono), `--margen-y` (arriba y abajo, 32 y 20), `--separacion` (entre bloques, 24 y 16) y `--relleno-panel` (dentro de los paneles, 20 y 16). Dentro de un panel, la primera y la última columna de una tabla se alinean con el título del panel. Nada de márgenes negativos para acercar bloques: si dos bloques van pegados (las pestañas y su contenido), el negativo usa `--separacion`. Por debajo de 1100 px el riel pasa a ser un cajón con barra superior.
**La rejilla de 6 columnas.** Todo lo que habla de etapas (estadísticas por etapa del panel, ruta del expediente) usa la misma rejilla de 6 columnas. Por debajo de 1100 o 900 px pasa a 3, y en el teléfono a 2.
La App del socio es mobile-first: barra inferior de 4 destinos y hoja inferior para confirmar. Desde 900 px cambia a barra superior y contenido en 2 columnas de hasta 1080 px con bordes iguales.
Tablas: en el teléfono cada fila se vuelve una tarjeta con áreas de rejilla nombradas.

## Elevation & Depth

Profundidad sutil tintada del terciario y siempre con desplazamiento y desenfoque: `sombra-1` (paneles), `sombra-2` (bienvenida, tarjeta de cuota) y `sombra-3` (avisos, cajón, hojas). Sin halos de color ni sombras duras.

## Shapes

Controles de 10 px; botones móviles de 12 px; tarjetas y paneles de 16 px; hojas inferiores de 24 px; chips e insignias en pastilla. Los arcos y las terrazas son las únicas curvas libres del sistema.

## Components

### Buttons
Primario azul con sombra corta; secundario blanco con borde; fantasma azul para la navegación secundaria; peligro con texto rojo. Todos tienen `scale(0.97)` al presionar (140 ms, `--ease-out`) y el hover solo aplica con puntero fino. La altura es de 40 px en la web (48 en el grande) y de 48 a 54 px en el móvil.

### Chips
Los filtros usan pastilla con borde. El estado activo es `terciario` con texto blanco y `aria-pressed`.

### Cards / Containers
Paneles blancos con borde `linea` y radio de 16 px. Nunca se anidan tarjetas: dentro de un panel se usan listas con divisores.

### Inputs / Fields
42 px en la web y 50 px en el móvil, con borde `#d1d5db`. Al enfocar, el borde pasa a azul y aparece un anillo `primario-claro`. Los errores se muestran bajo cada campo, en rojo y con `aria-invalid`.

### Navigation
Riel `terciario` con el ítem activo en `primario` y una barra de acento de 4 px en el borde. Al pie del riel, «Ocultar menú» lo pliega a íconos; plegado, cada ícono muestra su nombre en un globo `neutro` al pasar el cursor o enfocarlo con el teclado. En el móvil, una barra inferior translúcida con objetivos de 64 px.

### Bienvenida (CréditoScore)
Al ingresar aparece la **pantalla de carga** (`/cargando`, a pantalla completa): campo `terciario`, el ícono genérico de la plataforma, «Bienvenidos a / Crédito**Score**» (la marca en blanco y `--acento-300`, 800, tracking −0,04 em), el nombre de la institución y «Hola, {nombre}» con rol y agencia. Una barra de acento de 8 px avanza por pasos reales (verificar la sesión, precargar el panel, preparar el espacio de trabajo; mínimo 1,4 s) y, al terminar, en el mismo lugar aparecen «Ir al panel» (botón de acento, con el foco) y «Cambiar de usuario». La portada pública en `/` repite la marca e invita a «Ingresar»; con la sesión abierta lleva al panel.

### Panel: solicitudes de crédito
Título «Solicitudes de crédito» con agencia y fecha; «Actualizar» y «Nueva solicitud» arriba a la derecha. Debajo, «Solicitudes por etapa», sencillo: las 6 etapas en la rejilla de 6 columnas, cada una con su nombre y el conteo en 30 px/800 (los indicadores del proceso no van en el panel). El detalle (montos, tiempos, comité, mora) está a un clic: cada etapa enlaza a su bandeja filtrada. Al final, «Solicitudes en espera» (Solicitud · Socio con la cédula completa · Monto · Estado con el nombre de su subetapa, sin el número · Tipo de crédito con el plazo) y, al lado, «Alertas de cartera» de 340 px; las dos se apilan cuando el contenido mide menos de 1180 px (consulta de contenedor, así responde también al riel plegado). «Solicitudes en espera» muestra 6. La Bandeja y el Comité usan la misma tabla (`<app-tabla-solicitudes>`): sin fecha, canal, marcas de etapa, riesgo ni tiempo en la etapa; ese detalle vive en el expediente. En la Bandeja y el Comité, desde 761 px la página mide la pantalla: título, chips de etapa, búsqueda, estado y conteo quedan quietos y solo la lista se desplaza dentro del panel, con los títulos de columna fijos; el panel se ajusta a su contenido cuando hay pocas filas. La Bandeja muestra 6 solicitudes por página, como el Panel: al pie, «1–6 de 34», «Anterior», los números de página (la actual en `terciario`) y «Siguiente»; en el teléfono, solo ← rango → con flechas de 44 px. La página va en la URL (`?pagina=2`) y cambiar un filtro vuelve a la primera. Cartera y cobranza sigue el mismo patrón (`.pagina.fija` en styles.css y `<app-paginador>`): título, resumen, filtros y búsqueda quietos, 6 créditos por página y sin la fecha de desembolso bajo la operación; socio y producto pueden ir en dos líneas, bajo 940 px de lista se oculta la cuota y bajo 860 px las filas pasan a tarjetas. En el teléfono la página se desplaza normal y solo los chips quedan fijos bajo la barra superior, en una línea deslizable.

### Botones de sección en pantallas pequeñas
Por debajo de 1100 px (tablet y teléfono), toda página con más de una sección usa `<app-vistas>`: una fila de chips fija bajo la barra superior, con objetivos de 44 px, que muestra una sección a la vez (`.fuera-de-vista` en styles.css). Si no caben, la fila se desliza de lado y el chip activo se trae a la vista. En PC no aparecen y todas las secciones quedan a la vista.
- Panel: Por etapa · En espera · Alertas.
- Cartera y cobranza: Resumen · Créditos.
- Crédito: Amortización · Pago · Cobranza · Historial (Pago y Cobranza solo si el rol puede usarlas).
- Expediente: Siguiente paso (ruta y acción) · Evaluación · Solicitud · Datos y buró · Documentos · Línea de tiempo; reemplazan a la barra de pestañas.
- Nueva solicitud: Formulario · Sin terminar, solo cuando hay borradores.
- Tarifario: un chip por segmento más «Simulador».
- Bandeja, Comité y Provisiones tienen una sola sección y no los llevan.

### Tarifario
Un segmento a la vez, también en PC: sobre la tabla, un chip por segmento (Microcrédito · Microcrédito minorista, Microcrédito · Acumulación simple, Microcrédito · Acumulación ampliada, Consumo) y el simulador al lado. La página mide la pantalla (`.pagina.fija`) y no se desplaza; si el panel es angosto (menos de 760 px) o la pantalla baja (menos de 820 px), la descripción de cada producto se oculta para que las filas quepan. Elegir un producto lo marca en `secundario-claro` y lo lleva al simulador.

### Acceso (ingreso, recuperar y restablecer la clave)
Las tres pantallas comparten `<app-marco-acceso>`: a la izquierda el campo `terciario`, fijo a la altura de la pantalla, con el ícono genérico de la plataforma (hasta 420 px, según el alto disponible), la marca «Crédito**Score**» y el nombre de la institución, centrados sobre las terrazas; a la derecha el formulario de 420 px. En el teléfono el campo se vuelve una franja con el ícono de 76 px junto a la marca. El ingreso no lleva título visible. «¿Olvidaste tu clave?» va en la misma línea que la etiqueta «Clave». Los requisitos de la clave nueva se marcan en verde a medida que se cumplen.

### Borradores de solicitud
La nueva solicitud se guarda sola mientras se escribe («Borrador guardado» en verde junto a «Empezar otra solicitud»). Las demás quedan en el panel «Solicitudes sin terminar»: una fila por socio con producto, monto, paso y antigüedad, y «Continuar» (primario) o «Descartar» (fantasma, con confirmación en la misma fila). Viven en la pestaña del navegador y se borran al cerrar sesión, porque llevan datos del socio.

### Marcas de etapa y arco
Estados por forma: hueco = pendiente, lleno azul = hecha, acento anillado = actual, tachado rojo = cerrada. En el móvil, un arco de 180° con 6 segmentos y un arco interior `secundario-oscuro` que muestra el avance por subetapa.

## Do's and Don'ts

### Do:
- Mostrar en cada pantalla en qué etapa está el crédito y qué sigue.
- Explicar los dictámenes con los factores del score y los filtros.
- Usar montos como en el tarifario de la institución (`$8,500.00`) y porcentajes con coma (`21,80 %`).
- Respetar `prefers-reduced-motion`: el movimiento se reduce a fundidos.

### Don't:
- No usar el acento ni las terrazas como adorno sin estado.
- No usar bordes laterales gruesos de color en tarjetas ni alertas.
- No poner etiquetas «kicker» sobre los títulos ni usar emoji como iconos: los iconos son Lucide, con trazo uniforme.
- No animar acciones de teclado ni filas de tabla al hacer scroll.
- No mostrar los códigos de subetapa (1.1, 4.2, 6.1…) ni líneas de etapa bajo los títulos de página («Etapa 6 · Seguimiento y cobranza»): en pantalla va el nombre de la subetapa, sin número. Los códigos siguen en los datos para la lógica.
