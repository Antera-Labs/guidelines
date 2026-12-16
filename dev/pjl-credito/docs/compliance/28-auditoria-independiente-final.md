# 28 · Auditoría independiente final

Fecha: 2026-12-15. Referencia: SAD v2.1.0. Rama local `feat/sad-v2.1.0-spring-boot-4`, sin commit ni push.

**Conclusión:** las cifras anteriores (82 de 103, 79,6 %) se sostienen, pero no todas las pruebas que las respaldaban. La auditoría encontró defectos en el código, requisitos dados por verificados con un criterio incompleto y una prueba que ocultaba una falla. Todo lo que se podía corregir en el repositorio está corregido y probado otra vez.

## 1. Defectos del producto

| # | Defecto | Cómo se encontró | Corrección | Prueba |
|---|---|---|---|---|
| 1 | Un socio con mora vigente en la propia cooperativa pasaba el filtro de política en los productos generales | Lectura de CU-3.1 contra `MotorScoring` | La mora propia es filtro duro | `riesgos_sad.py` §L |
| 2 | Una garantía declarada sumaba puntos sin documento que la respaldara | Análisis del dictamen automático | El documento lleva tipo y valor; solo cuenta cuando está validado | §L, `MotorScoringTest` |
| 3 | El Monto Esperado admitía valores negativos o mayores que lo aprobado | Revisión de CU5-03 | Debe estar entre 0 y lo aprobado, y no superar el neto al desembolsar | §I |
| 4 | Cuatro columnas que §10.3 declara obligatorias aceptaban nulos (DB-06 y DB-07 figuraban como verificados) | Comparación columna por columna | `NOT NULL`, con migración, reversión y validación | [migraciones](evidencias/migraciones-2026-12-15-v22.log) |
| 5 | Contabilidad (INT-06) no tenía adaptador | Revisión de los 21 pendientes | `ContabilidadServicio` publica el asiento equilibrado por la bandeja | `ContabilidadTest`, §J |
| 6 | Si un servicio dejaba de resolverse por DNS, la JVM recordaba el error 10 s | Prueba de caída y recuperación | El error se recuerda 1 s | §E y §F |

## 2. Defectos de las pruebas y de la evidencia

| # | Defecto | Consecuencia | Corrección |
|---|---|---|---|
| 7 | `reproducir_ci_local.sh` ejecutaba cada etapa dentro de un `if`, y ahí bash ignora `set -e` | **La evidencia anterior «CI local 10/10» era incorrecta:** la etapa `producto` terminó en OK con «API Manager: 1 falla(s)» en su propio registro. En GitHub, el job habría fallado | El script toma el código de salida fuera de la condición |
| 8 | `validar_api_manager.py` no leía `@PreAuthorize` en la clase | Daba por distintos los permisos de los tres reportes. El gateway y core-api sí coincidían | El validador aplica la anotación de la clase, como Spring. 61 rutas para 61 endpoints |
| 9 | La búsqueda de cédulas en los logs confundía diez dígitos de un identificador de traza con una cédula | Falsa alarma intermitente | Descarta solo los identificadores de traza y prueba antes que sigue detectando cédulas, tokens y claves |
| 10 | 18 requisitos verificados citaban «evidencias», sin archivo | No se podían comprobar | Cada uno enlaza su registro. `calcular_conformidad.py` rechaza las evidencias genéricas y los archivos que no existen |
| 11 | `CLAUDE.md` daba una ruta equivocada para la CI local | El comando no se podía ejecutar | Corregida |

## 3. Arquitectura frente al SAD v2.1.0

| Aspecto | Resultado |
|---|---|
| Vistas 4+1 y patrón BCE | Conformes. Los diagramas del SAD no mostraban las clases reales; la v2.2.0 los genera desde el código |
| Siete capas del monorepo | Conformes con la Tabla 8.1b. Hay 7 flujos y el SAD dice 6 |
| CU-01 a CU-06 | Todos los subcasos están implementados. El alcance (a) y (b) de CU-05 sigue sin confirmar |
| Diccionario de clases | 45 clases con su realización ([13](13-mapeo-clases-dc.md)) |
| Endpoints de la Tabla 7.3 | Todos implementados y en OpenAPI (61 operaciones en total). Sin endpoint público para CU-03, CU-4.1, CU-6.1 ni CU-6.3 |
| Oracle | 29 tablas, 12 vistas, `PKG_CREDITO` válido, sin objetos inválidos |
| Modelo financiero | Igual a los libros de la cooperativa, salvo las diferencias documentadas ([22](22-trazabilidad-fuentes-financieras.md)) |
| Kubernetes | 51/51 en kind con el código final ([09](09-informe-infraestructura.md)) |
| Versiones | Spring Boot 4.1.3 y Groovy 5 difieren del SAD. MR-06 sigue bloqueado hasta aprobar ADR-0007 |

### Contradicciones del propio SAD

Las cuatro primeras ya estaban en [27](27-propuesta-actualizacion-SAD-v2.2.0.md). Las nuevas:

5. CU-04 asigna CU-4.3 al `AsesorNegocios`; DC-04, SD-04 y la Tabla 7.3, al `AnalistaCredito`. El código sigue a estos últimos. **Lo decide la cooperativa.**
6. SD-03 y la Tabla 7.2 dicen que un rechazo por política no calcula capacidad ni score, pero §10.3 exige esos datos en `tb_evaluacion`. El código los calcula y rechaza igual.
7. SD-01 dice que el guardarraíl «cifra los datos», mientras §12.2 deja el cifrado en reposo como [Objetivo]. El código guarda la huella de la firma y cifra el tránsito.

## 4. SonarQube y Trivy en `main`

Los dos fallan sobre el commit `d92b7d9`, anterior a esta rama.

- **Trivy:** la imagen base Alpine de `pjl-credito-web` era antigua. Con las imágenes de esta rama hay 0 críticas y 0 altas corregibles en las cinco ([trivy](evidencias/trivy-imagenes-2026-12-15-v22.txt)).
- **SonarQube:** el Quality Gate falla por fiabilidad, seguridad y cobertura del código nuevo. Se corrigieron las instalaciones de npm que ejecutaban scripts, las acciones sin versión fija y los defectos de accesibilidad y estilos. Quedan, sin silenciarse:
  - columnas `CHAR(1)`, que son parte del esquema del SAD;
  - el generador pseudoaleatorio de los datos de prueba, que necesita revisión humana en SonarQube;

El contenedor de desarrollo ya no usa root y el análisis ya recibe la cobertura. Medición local: [08 §7](08-informe-seguridad.md).

Solo un push puede confirmar el resultado.

## 5. Revisión de los cambios locales

Se revisaron todos los archivos nuevos y modificados del árbol de trabajo.

- **Secretos:** gitleaks no encontró ninguno.
- **Datos personales:** no hay libros Excel ni modelos entrenados con la cartera real. Las cédulas de las pruebas son sintéticas, y los registros no contienen ninguna.
- **Temporales:** las carpetas de compilación, cachés y `node_modules` están en `.gitignore`.
- **Eliminaciones:** 15 archivos figuran como borrados porque se reescribieron en la nueva estructura de carpetas.
- **Duplicados:** el informe 14 lo sustituye el [15](15-preparacion-arquitectura-objetivo.md), y el 26 lo sustituye el [33](33-informe-final-entrega.md). Se conservan como historial, marcados en su encabezado.
- El archivo más pesado es el Word de la v2.2.0 (8,7 MB).

## 6. Lo que esta auditoría no pudo comprobar

- **Kubernetes con el código final:** se comprobó después, con autorización expresa (51/51).
- GitHub Actions y CodeQL sobre los cambios locales: exigen push.
- Cualquier integración o infraestructura de la cooperativa.
