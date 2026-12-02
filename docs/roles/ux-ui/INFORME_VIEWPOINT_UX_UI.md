# Informe por Rol (Viewpoint) – UX/UI

**Universidad Técnica Particular de Loja (UTPL)**  
**Asignatura**: Arquitectura de Software – Reto Empresarial Ascendere  
**Caso de Estudio**: Sistema de Scoring de Crédito Predictivo (`PJL Crédito · LorenteScore`)  
**Cliente**: Cooperativa de Ahorro y Crédito "Padre Julián Lorente" Ltda.

---

## 1. Información General del Informe

| Campo | Detalle |
| :--- | :--- |
| **Nombre del Equipo** | Antera Labs |
| **Rol Asignado** | UX/UI |
| **Nombre del Estudiante** | Calderón Carpio Ronald Alexander |
| **Fecha de Elaboración** | 29 de Noviembre de 2026 |

---

## 2. Resumen ejecutivo del visionamiento del sistema

El proyecto **PJL Crédito (LorenteScore)** para la Cooperativa de Ahorro y Crédito "Padre Julián Lorente" Ltda. digitaliza y automatiza integralmente el proceso crediticio de consumo y microcréditos mediante un **Value Stream de 6 etapas (CU-01 a CU-06)**, con la meta de reducir en un **40 %** el tiempo de colocación para comerciantes y empleados del sur del Ecuador bajo estricto cumplimiento de la **Ley Orgánica de Protección de Datos Personales (LOPDP)**.

Desde mi rol de **UX/UI**, mi objetivo es traducir la arquitectura multicapa (patrón Borde-Control-Entidad, estándar ISO/IEC/IEEE 42010:2022) en una experiencia unificada, transparente y accesible (**WCAG 2.2 AA**) en modo **Operate** sobre dos superficies:

- **Web Trx (Angular 22):** aplicación web transaccional responsiva que diseñé para los 7 roles internos (asesores, analistas de crédito y riesgo, comité, operaciones, cartera y cobranza).
- **App del Socio (React 19 PWA):** aplicación web progresiva instalable y mobile-first que concebí para operar desde teléfonos en mercados a pleno sol y con conectividad irregular.

Para cohesionar ambas aplicaciones definí el sistema visual **«Terrazas del escudo»** (`dev/pjl-credito/DESIGN.md`, `.impeccable/design.json`, `assets/tokens.css`), con el que convertí la geometría del escudo institucional (azul profundo `#0E3A60` / `#16588E` y terrazas ámbar `#F5B500` / `#E0A100`) en indicadores funcionales de estado del crédito (`<pjl-terrazas>`, `<pjl-marcas-etapa>` y `ArcoEtapas`), apoyados en **Manrope Variable** con cifras tabulares y una rampa fija de riesgo A–E.

---

## 3. Análisis de impacto de requisitos clave

| Requisito / Escenario | Mi enfoque e impacto desde UX/UI | Nivel de Influencia y Justificación |
| :--- | :--- | :--- |
| **Digitalización de solicitud, KYC y borradores** *(CU-01 – Etapa 1)* | Convertí el formulario físico de 10 secciones en un asistente de 8 pasos con autoguardado en Web Trx y un flujo de 4 pasos en móvil con selfie KYC y carga documental. | **Alto.** Sin fraccionamiento progresivo ni borradores, la carga cognitiva impediría alcanzar la reducción del 40 % en tiempos de colocación. |
| **Consentimiento informado y privacidad LOPDP** *(Transversal – CU-01 / CU-02)* | Diseñé una compuerta obligatoria y comprensible antes de consultar Buró AVAL, SB/SEPS, Registro Civil o listas UAFE/OFAC/ONU, con firma trazable, enmascaramiento de cédulas y opción de revocación en el perfil. | **Crítico (Legal).** Un consentimiento implícito o confuso vulnera la LOPDP y expone a la cooperativa a sanciones y pérdida de confianza. |
| **Trazabilidad visual del Value Stream de 6 etapas** *(CU-01 a CU-06)* | Unifiqué la comunicación de progreso mediante una rejilla de 6 columnas, marcas de etapa codificadas por forma y el arco de 180° (`ArcoEtapas`) en móvil, ocultando códigos numéricos internos (1.1, 4.2…) en pantalla. | **Alto.** Permite que analistas y socios identifiquen de inmediato el estado del crédito y el siguiente paso sin llamadas a agencia. |
| **Explicabilidad del Score, filtros y dictamen** *(CU-03 / CU-04)* | Estructuré la presentación del score (0–1000), la categoría en rampa fija A–E (insignias de 28 px con letra visible), filtros knock-out, cuota/ingreso y factores explicativos; en móvil, diseñé una hoja inferior para aceptar la oferta con costos reales. | **Crítico.** El comité necesita auditar la zona gris (C/D o montos altos) y el socio necesita transparencia total antes de aceptar el crédito. |
| **Operación responsiva, tarifario y cobranza en terreno** *(CU-05 / CU-06)* | Adapté pantallas densas mediante riel plegable (252 px → 76 px), chips `<pjl-vistas>` bajo 1100 px, filas convertidas en tarjetas bajo 860 px y objetivos táctiles ≥ 44 px (64 px en barra inferior móvil) bajo WCAG 2.2 AA. | **Alto.** El personal alterna entre PC en agencia y tablet/teléfono en visitas de cobranza; los socios operan principalmente en móvil bajo sol directo. |

---

## 4. Preocupaciones, riesgos y restricciones desde mi rol

### 4.1. Mis principales preocupaciones
- **Alfabetización digital diversa y lectura en exteriores:** Me preocupa que los socios comerciantes utilicen la app en mercados a pleno sol y teléfonos de gama variada, donde contrastes bajos o jerga técnica provocarían abandono.
- **Carga cognitiva en pantallas operativas densas:** El expediente reúne formulario de 10 secciones, datos del Core, Buró AVAL, documentos, evaluación y línea de tiempo; por ello prioricé una jerarquía visual estricta.
- **Consistencia visual entre Angular y React:** Al convivir dos frameworks distintos, identifiqué el riesgo de que los estilos diverjan si no los gobierno desde una única fuente de tokens.
- **Claridad en excepciones, RBAC y privacidad:** Cuidé que los rechazos por filtros knock-out, los permisos por rol y los borradores en equipos compartidos de agencia se comuniquen con claridad sin exponer datos sensibles.

### 4.2. Riesgos que identifiqué y nivel de severidad

| Riesgo | Severidad | Probabilidad |
| :--- | :---: | :---: |
| **Desalineación de tokens de diseño entre Web Trx y App del Socio** respecto a `assets/tokens.css`, rompiendo contraste AA e identidad institucional. | Alta | Media |
| **Abandono del flujo de solicitud móvil (CU-01)** por fricción en firma LOPDP, selfie KYC o carga documental con señal débil. | Alta | Media-Alta |
| **Mala interpretación de la rampa de riesgo (A–E)** si depende solo del color sin letra visible, afectando daltonismo o decisiones de comité. | Crítica | Baja-Media |
| **Desbordamiento de tablas densas en pantallas < 1100 px** (Bandeja, Cartera, Tarifario) dificultando gestión en territorio. | Media-Alta | Media |
| **Persistencia inadvertida de datos personales en borradores (LOPDP)** en equipos compartidos de agencia tras cerrar sesión. | Crítica | Baja-Media |

---

## 5. Recomendaciones y consideraciones técnicas

### 5.1. Mis principales recomendaciones
- **Gobernanza automatizada de Design Tokens:** Mantengo `assets/tokens.css` y `.impeccable/design.json` como fuente única verificada por `.husky/pre-commit`.
- **Sistema visual semántico y WCAG 2.2 AA:** Aplico la rampa fija A–E con letra visible, reservo el ámbar para estado actual y terrazas, uso iconos Lucide sin emojis, estandarizo el formato local (`$8,500.00`, `21,80 %`) en cifras tabulares Manrope y respeto `prefers-reduced-motion`.
- **Arquitectura de información responsiva:** Consolido el riel plegable, la rejilla de 6 columnas, la paginación fija de 6 registros en URL (`?pagina=`), `<pjl-vistas>` bajo 1100 px, tarjetas bajo 860 px, la barra inferior móvil de 4 destinos (64 px) y las hojas inferiores de 24 px.
- **Privacy by Design y borradores efímeros:** Garantizo la compuerta LOPDP explícita, el enmascaramiento de cédulas y la purga automática de borradores al cerrar sesión.

### 5.2. Trade-offs que definí
- **Tema claro de alto contraste vs. Modo oscuro:** Prioricé la legibilidad en oficinas iluminadas y mercados a pleno sol por encima de ofrecer un tema oscuro.
- **Densidad operativa (Modo Operate) vs. Estética decorativa:** Descarté adornos (tarjetas anidadas, bordes laterales gruesos, kickers) en favor de la rapidez operativa.
- **Nombres legibles de subetapa vs. Códigos internos en pantalla:** Oculté los códigos (`1.1`, `4.2`) en la UI para priorizar la claridad humana, manteniéndolos intactos en los datos.
- **React PWA mobile-first vs. Apps nativas separadas:** Prioricé la instalación directa sin fricción y una sola base de diseño responsivo móvil/tablet/PC.

---

## 6. Relación con los artefactos de arquitectura y requisitos

- **Stakeholders y roles:** Alineé el diseño con las necesidades de los socios (mobile-first, claridad de cuota/tasa, WCAG 2.2 AA), los 7 roles internos (navegación RBAC y densidad *Operate* adaptable a terreno) y los reguladores SEPS/SB/UAFE/LOPDP (consentimiento previo, control PLA/FT y auditoría).
- **Casos de uso (CU-01 a CU-06):** Diseñé el asistente de 8/4 pasos para CU-01; la pestaña *Datos y buró* para CU-02; el panel explicativo y la vista *Comité* para CU-03/CU-04; y la separación entre vistas informativas de nube privada (*Tarifario*, *Simulador*) y transaccionales de Oracle (`PKG_CREDITO`) para CU-05/CU-06.
- **Brechas y supuestos que identifiqué:** Queda pendiente validar el tarifario definitivo con la cooperativa, especificar estados de reintento/fallback para integraciones reales de biometría, firma electrónica y notificaciones, y ejecutar pruebas UAT moderadas en campo con comerciantes reales.

---

## 7. Conclusiones y aportes desde mi rol

- **Mis principales aportes:** Consolidé el Sistema de Diseño «Terrazas del escudo» (`DESIGN.md`, `design.json`), goberné los tokens en código (`assets/tokens.css`, `.husky/pre-commit`), definí componentes reutilizables y diseñé una experiencia accesible y explicable conforme a la LOPDP.
- **Mis aprendizajes clave:** Comprobé que mi rol UX/UI dentro de una arquitectura ISO/IEC/IEEE 42010 no es meramente estético: traduje reglas financieras, controles de seguridad y cumplimiento legal en interfaces comprensibles, versionadas y verificables junto al código fuente.
