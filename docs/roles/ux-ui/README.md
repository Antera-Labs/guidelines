# Rol de Ingeniería UX/UI en PJL Crédito (LorenteScore)

> **Responsable del Rol**: Ronald Alexander Calderón Carpio — UX/UI Lead (**Antera Labs**)  
> **Proyecto**: Sistema de Scoring de Crédito Predictivo (`PJL Crédito · LorenteScore`)  
> **Cliente**: Cooperativa de Ahorro y Crédito "Padre Julián Lorente" Ltda. (COAC PJL)  
> **Rama Git**: `ux-ui` · **Estándares**: ISO/IEC/IEEE 42010:2022 (4+1 Vistas) · ISO/IEC 25010 · WCAG 2.2 AA · LOPDP

Este documento reúne, con evidencia directa del repositorio y de la Wiki del proyecto, **todo lo que un ingeniero con rol UX/UI diseña, gobierna, implementa y documenta** en `Antera-Labs/guidelines`, así como **la forma exacta en que se conecta con los otros 5 roles del equipo** (Arquitecto de Software, Base de Datos, Frontend, Backend y Seguridad).

---

## 1. ¿Qué hago desde mi rol de Ingeniería UX/UI en este proyecto?

En una arquitectura formal de software financiero, mi rol UX/UI **no se limita a dibujar pantallas estéticas**: traduzco el **Value Stream de 6 etapas (CU-01 a CU-06)**, las reglas de negocio, la explicabilidad del scoring y las exigencias legales de la **LOPDP** en un sistema de diseño ejecutable, accesible y verificable en código.

### 1.1. Mi alcance en Código (Artefactos reales en `dev/pjl-credito/`)

| Área técnica | Rutas reales en el repositorio | Qué diseño, defino o controlo desde UX/UI |
| :--- | :--- | :--- |
| **Fuente única de Design Tokens** | `dev/pjl-credito/assets/tokens.css`<br>`dev/pjl-credito/assets/marca/` | Definí la paleta oficial del escudo (`#16588E`, `#0E3A60`, `#F5B500`, `#E0A100`, `#1A212D`), la rampa fija de riesgo A–E (`--riesgo-a` a `--riesgo-e`), la escala tipográfica Manrope (`--t-11` a `--t-48`), los radios (`--r-6` a `--r-pill`), las sombras tintadas (`--sombra-1..3`), las curvas de movimiento (`--ease-out`, `--ease-drawer`) y el anillo de foco (`--foco`). |
| **Contrato estructurado del Sistema de Diseño** | `dev/pjl-credito/.impeccable/design.json`<br>`dev/pjl-credito/.impeccable/surfaces/apps-web.md` | Establecí la especificación legible por máquina de tokens, rampas tonales, breakpoints (`560px` teléfono, `900px` tablet, `1100px` riel), narrativa **«Terrazas del escudo»**, modo **Operate**, reglas Do/Don't y snippets base de componentes. |
| **Gobernanza automatizada en Git** | `dev/pjl-credito/.husky/pre-commit` | Configuré la regla automática que impide hacer commit si `src/UIs/web/src/styles/tokens.css` o `src/UIs/movil/src/estilos/tokens.css` difieren de `assets/tokens.css`, garantizando paridad visual entre Angular y React. |
| **Componentes de Interfaz · Web Trx (Angular 22)** | `dev/pjl-credito/src/UIs/web/src/app/ui/`<br>`dev/pjl-credito/src/UIs/web/src/app/paginas/`<br>`dev/pjl-credito/src/UIs/web/src/app/nucleo/borradores.ts`<br>`dev/pjl-credito/src/UIs/web/src/app/nucleo/formato.ts` | Definí los patrones visuales clave: `<pjl-terrazas>` y `<pjl-marcas-etapa>` (`etapas.ts`), `<pjl-vistas>` (`vistas.ts`, chips bajo 1100 px), `<pjl-tabla-solicitudes>` (`tabla-solicitudes.ts`), `<pjl-paginador>` (`paginador.ts`, 6 filas/página con `?pagina=`), `<pjl-marco-acceso>` (`marco-acceso.ts`), iconografía Lucide (`icono.ts`), riel plegable (`shell.ts`, 252 px → 76 px), formato local (`$8,500.00`, `21,80 %`) y borradores efímeros por pestaña (`borradores.ts`). |
| **Componentes de Interfaz · App del Socio (React 19 PWA)** | `dev/pjl-credito/src/UIs/movil/src/componentes/ArcoEtapas.tsx`<br>`dev/pjl-credito/src/UIs/movil/src/componentes/Base.tsx`<br>`dev/pjl-credito/src/UIs/movil/src/paginas/`<br>`dev/pjl-credito/src/UIs/movil/src/estilos/` | Diseñé la experiencia mobile-first instalable: arco segmentado de 180° (`ArcoEtapas.tsx`), navegación inferior de 4 destinos con objetivos de 64 px (escala a barra superior + 2 columnas desde 900 px), hojas inferiores (`radio 24px`) para aceptar ofertas y pagar cuotas, cuerpo de 16 px (sin zoom en iOS) y flujo de 4 pasos en `Solicitar.tsx` con firma LOPDP y selfie KYC. |
| **Accesibilidad (WCAG 2.2 AA)** | `dev/pjl-credito/DESIGN.md`<br>`dev/pjl-credito/PRODUCT.md` | Apliqué contraste AA (ej. `ambar-texto` `#7A5500` sobre `ambar-claro` `#FFF4CC`), estados comunicados por **forma + color** (no solo color), insignias de riesgo con letra visible, objetivos táctiles ≥ 44 px, `aria-pressed` / `aria-invalid`, foco visible por teclado y `prefers-reduced-motion`. |

---

### 1.2. Mi alcance en Documentación y Wiki

| Artefacto documental | Ubicación | Mi aporte desde el rol UX/UI |
| :--- | :--- | :--- |
| **Sistema de Diseño oficial** | `dev/pjl-credito/DESIGN.md` | Documenté la tesis visual «Terrazas del escudo», colores, tipografía, layout, elevación, formas, reglas de cada pantalla (Bienvenida LorenteScore, Panel, Bandeja, Comité, Tarifario, Acceso, Borradores) y reglas Do's/Don'ts. |
| **Contexto y Principios de Producto** | `dev/pjl-credito/PRODUCT.md` | Definí los perfiles de usuario (Socio + 7 roles internos), el contexto operativo (paso de papel a digital, uso en agencia y mercado a pleno sol), compromisos de marca, 5 principios de producto y requisitos de accesibilidad e inclusión. |
| **Documento de Arquitectura (SAD)** | `docs/DAS.md` (v1.2.0) y `docs/V5/SAD_Padre_Julian_Lorente_v5.docx` | Realicé la revisión formal como **Diseñador UX/UI Lead** y la autoría directa de la **versión 1.2.0 (25/11/2026)**: actualicé la **Vista de Implementación (Sección 8)** y el **Diagrama de Componentes de Desarrollo bajo Arquitectura EAI** (System-Monorepo de 7 capas, articulando la capa de Presentación con Negocio, Plataforma, Infraestructura y Oracle). |
| **GitHub Wiki del Proyecto** | [Antera-Labs/guidelines Wiki](https://github.com/Antera-Labs/guidelines/wiki) | Publiqué y audité las secciones del SAD (`Home`, `1-introduccion` a `13-informacion-de-contacto`). En particular, verifiqué que `8-vista-de-implementacion` ya incorpora el modelo de 7 capas y el diagrama EAI actualizado. |
| **Informe por Rol (Viewpoint)** | `docs/roles/ux-ui/INFORME_VIEWPOINT_UX_UI.md` | Elaboré el análisis formal desde mi punto de vista UX/UI: visionamiento, impacto de requisitos, preocupaciones, riesgos, trade-offs, relación con artefactos y aprendizajes. |

> **Observación de auditoría en la Wiki:**  
> Al revisar `https://github.com/Antera-Labs/guidelines/wiki`, verifiqué que la página `8-vista-de-implementacion.md` refleja la arquitectura vigente de 7 capas (Angular, React, Groovy, Oracle), mientras que `Home.md` (que indica v1.1.0), `10-vista-de-datos.md` y `12-seguridad.md` aún conservan referencias del borrador inicial (PostgreSQL/Flutter/FastAPI). Desde mi rol UX/UI y como custodio de la claridad documental, identifiqué esta brecha para proponer la sincronización de la Wiki con `DAS.md` v1.4.0 y `dev/pjl-credito/docs/ARQUITECTURA.md`.

---

## 2. Cómo me conecto desde UX/UI con los otros 5 roles del equipo

Desde mi rol UX/UI actúo como **articulador entre las necesidades humanas del negocio y las decisiones técnicas de cada disciplina**. En el siguiente diagrama muestro los flujos bidireccionales de colaboración dentro de **Antera Labs**:

```mermaid
flowchart LR
  UX["UX/UI Lead\nRonald Calderón\n(Terrazas del escudo · WCAG 2.2 AA)"]

  ARQ["Arquitecto de Software\nAndrés Cárdenas\n(SAD 4+1 · ArchiMate · EAI)"]
  FE["Frontend Lead\nJosue Pardo\n(Angular 22 · React 19 PWA)"]
  BE["Backend Lead\nAnthony Romero\n(Groovy · core-api · MotorScoring)"]
  BD["Base de Datos Lead\nMartin Ruiz\n(Oracle · Vistas V_* · PKG_CREDITO)"]
  SEG["Seguridad Lead\nAlberto Herrera\n(LOPDP · JWT/RBAC · OWASP)"]

  UX <-->|"Value Stream 6 etapas / Vista de Implementación"| ARQ
  UX <-->|"tokens.css, DESIGN.md, componentes / Feedback técnico"| FE
  UX <-->|"Contratos JSON, factores del score, errores / Estados UI"| BE
  UX <-->|"Campos de vistas V_*, formato, paginación / Trazabilidad"| BD
  UX <-->|"Flujo LOPDP, enmascaramiento, RBAC, borradores efímeros"| SEG
```

### 2.1. Matriz detallada de mi conexión rol por rol

| Rol del equipo | Integrante | Qué entrego desde UX/UI a este rol | Qué recibo desde este rol | Evidencia concreta en el repositorio |
| :--- | :--- | :--- | :--- | :--- |
| **1. Arquitecto de Software** | **Andrés Sebastián Cárdenas Armijos** | • Traduzco visualmente el Value Stream de 6 etapas (CU-01 a CU-06) sin romper las fronteras de capas (Presentación desacoplada).<br>• Especifico la capa de Presentación en la Vista de Implementación (EAI, System-Monorepo).<br>• Documento los trade-offs UX (PWA vs. Nativa, tema claro, modo *Operate*). | • Mapa de Capacidades (ArchiMate v4) y las 18 subfases del proceso.<br>• Reglas arquitectónicas de la cooperativa (lecturas informativas desde Nube Privada vs. transacciones en Oracle).<br>• Atributos de calidad (ISO 25010) y metas ASR (reducción del 40 % en tiempo). | `docs/DAS.md` (v1.2.0), `docs/V4/MapaDeCapacidades_v4/`, `dev/pjl-credito/docs/ARQUITECTURA.md`, Wiki `8-vista-de-implementacion`. |
| **2. Base de Datos** | **Martin Emanuel Ruiz Sánchez** | • Defino los requerimientos exactos de información visible por pantalla (columnas del Panel, Bandeja, Expediente, Amortización y Tarifario).<br>• Establezco criterios de paginación (6 registros), ordenamiento y separación de eventos `visible_socio` para la línea de tiempo del socio vs. personal.<br>• Valido formatos de dominio (cédula 10 dígitos, RUC 13, USD, porcentajes). | • Estructura de las 9 vistas Oracle (`V_BANDEJA_SOLICITUDES`, `V_EXPEDIENTE_SOLICITUD`, `V_KPI_ETAPAS`, `V_CARTERA`, `V_TABLA_AMORTIZACION`, `V_PROVISIONES_RESUMEN`, `V_LINEA_TIEMPO`, `V_TARIFARIO`).<br>• Restricciones de integridad (ej. FK obligatoria `tb_consulta_externa.id_consentimiento`) y columnas virtuales (pérdida esperada = PD × LGD × EAD). | `dev/pjl-credito/src/Database/oracle/` (01 a 05), `docs/V1/ModelodeEntidadRelacion_v1/`, `docs/DAS.md` (Sección 10). |
| **3. Frontend** | **Josue Xavier Pardo Chamba** | • Entrego el sistema de diseño completo (`DESIGN.md`, `.impeccable/design.json`) y tokens listos para importar (`assets/tokens.css`).<br>• Especifico reglas exactas de layout, breakpoints (`560px`, `900px`, `1100px`), estados interactivos (`hover`, `active`, `focus-visible`, `aria-pressed`), microinteracciones y accesibilidad WCAG 2.2 AA.<br>• Defino los componentes (`<pjl-terrazas>`, `<pjl-vistas>`, `<pjl-tabla-solicitudes>`, `ArcoEtapas`). | • Implementación real en Angular 22 (`src/UIs/web`) y React 19 PWA (`src/UIs/movil`).<br>• Restricciones técnicas de rendimiento, responsive en contenedores (`container queries` bajo 1180 px), comportamiento en navegadores móviles (iOS zoom con 16 px) y verificación en `make test-web` / `make test-movil`. | `assets/tokens.css`, `.husky/pre-commit`, `src/UIs/web/src/app/ui/`, `src/UIs/movil/src/componentes/`, `DESIGN.md`. |
| **4. Backend** | **Anthony Joel Romero Yaguana** | • Defino los estados y mensajes que necesita cada flujo (carga progresiva en `/cargando`, errores de validación por campo, desglose de factores del score, filtros knock-out y dictámenes legibles).<br>• Separo claramente en la experiencia los endpoints informativos (`/api/v1/info/**`) de los transaccionales (`/api/v1/solicitudes/**`, `/api/v1/movil/**`). | • Contratos REST JSON de `core-api` (Groovy / Spring Boot) y lógica de `MotorScoring.groovy` (cortes A ≥ 720, B ≥ 650, C ≥ 580, D ≥ 500, E < 500; reglas de aprobación automática vs. comité).<br>• Diagramas de secuencia (SD-00 a SD-06) que definen las transiciones válidas del Value Stream y las respuestas de error HTTP. | `dev/pjl-credito/src/Services/core-api/`, `_httpclients/core-api/*.http`, `docs/V2/DiagramaDeSecuencia_v2/`. |
| **5. Seguridad** | **Alberto Nicolás Herrera Salinas** | • Diseño flujos de *Privacy by Design*: compuerta obligatoria de consentimiento LOPDP en lenguaje claro, opción de revocación en el perfil del socio, pantallas de acceso y recuperación de clave (`<pjl-marco-acceso>`, requisitos visuales en verde en tiempo real) y borradores efímeros que se destruyen al cerrar sesión.<br>• Oculto acciones no permitidas según rol (RBAC) sin confundir al usuario. | • Políticas de control de acceso (`@PreAuthorize` por rol y aislamiento por `idSocio` en móvil).<br>• Reglas de enmascaramiento de cédulas en expediente y app móvil.<br>• Restricciones OWASP Web/Mobile (CSP, `X-Frame-Options`, tokens de recuperación en fragmento `#token=` de 30 min, mensajes neutros ante cuentas inexistentes) y trazabilidad en `tb_auditoria`. | `dev/pjl-credito/docs/ARQUITECTURA.md` (Sección Seguridad), `src/UIs/web/src/app/paginas/recuperar.ts`, `restablecer.ts`, `borradores.ts`, Wiki `12-seguridad`. |

---

## 3. Mi trazabilidad UX/UI en el Value Stream (CU-01 a CU-06)

| Etapa | Caso de Uso | Superficie Web Trx (Personal · Angular) | Superficie App del Socio (React PWA) | Mi decisión UX/UI clave |
| :--- | :--- | :--- | :--- | :--- |
| **1. Solicitud y captación** | CU-01 | `Nueva solicitud` (10 secciones en 8 pasos + borradores efímeros) · `Expediente` (KYC y documentos) | `Solicitar` (4 pasos con firma LOPDP) · `Seguimiento` (selfie y documentos) | Apliqué fraccionamiento progresivo y autoguardado para eliminar el formulario en papel. |
| **2. Recolección y consolidación** | CU-02 | `Expediente` → pestaña `Datos y buró` y acción *Ejecutar motor* | Acción *Enviar a evaluación* | Diseñé un contraste limpio entre datos internos (Core) y externos (Buró AVAL) previa verificación LOPDP. |
| **3. Evaluación y score** | CU-03 | `Expediente` → pestaña `Evaluación` (score 0–1000, rampa A–E, filtros knock-out, factores) | `ArcoEtapas` actualizado automáticamente | Establecí la rampa fija de riesgo A–E con letra visible y factores explicables (sin «caja negra»). |
| **4. Decisión crediticia** | CU-04 | `Comité de crédito` (resolución de zona gris y ajuste de condiciones) | Hoja inferior (*bottom sheet*) con tasa, cuota y monto total | Garanticé transparencia financiera absoluta antes de aceptar la oferta. |
| **5. Formalización y desembolso** | CU-05 | `Expediente` → registro de contrato, pagaré, garantías y *Desembolsar* | Confirmación *Acepto la oferta* | Incorporé confirmación explícita con feedback claro de transición a crédito activo. |
| **6. Seguimiento y cobranza** | CU-06 | `Cartera y cobranza` · `Crédito` · `Provisiones` · `Alertas de cartera` en Panel | `Tu crédito` (tabla de amortización y *Pagar cuota*) | Diseñé adaptación responsiva (`<pjl-vistas>`, tarjetas bajo 860 px) para trabajo en agencia y territorio. |

---

## 4. Estructura de presentación de mi rol UX/UI

1. **Propósito de mi rol (1 min):** Explico cómo desde UX/UI en PJL Crédito traduje el Value Stream de 6 etapas y la LOPDP en dos superficies responsivas (Web Trx + App del Socio) para alcanzar la meta del **40 % de reducción en tiempo de colocación**.
2. **Sistema de Diseño «Terrazas del escudo» (2 min):** Muestro `DESIGN.md`, `assets/tokens.css` y `.impeccable/design.json` para evidenciar cómo convertí el escudo de la cooperativa en el azul de navegación y el ámbar de estado, junto con la tipografía Manrope con cifras tabulares y la rampa fija A–E.
3. **Evidencia en código y gobernanza (2 min):** Destaco cómo integré el diseño al repositorio mediante el hook `.husky/pre-commit` (paridad de tokens entre Angular y React), componentes reutilizables (`<pjl-terrazas>`, `<pjl-vistas>`, `ArcoEtapas`) y cumplimiento **WCAG 2.2 AA**.
4. **Mi conexión con los otros 5 roles (3 min):** Recorro el diagrama Mermaid y la matriz de la Sección 2 mostrando qué entrego y qué recibo desde UX/UI respecto a **Arquitecto, Base de Datos, Frontend, Backend y Seguridad**.
5. **Documentación, Wiki y cierre (1 min):** Resalto mi aporte a la Vista de Implementación EAI (`DAS.md` v1.2.0 y Wiki `8-vista-de-implementacion`) y expongo mi propuesta de sincronizar las secciones pendientes de la Wiki con la versión vigente del SAD.
