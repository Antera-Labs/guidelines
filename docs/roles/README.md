# Aporte por rol

Cada rol consolida su trabajo en una rama permanente y lo documenta en su carpeta. El flujo de ramas y las áreas de cada rol están en [`CONTRIBUTING.md`](../../CONTRIBUTING.md).

| Rol | Responsable | Rama | Cambios | Documentación |
|---|---|---|---|---|
| Arquitecto | Andrés Sebastián Cárdenas Armijos | [`rol/arquitecto`](https://github.com/Antera-Labs/guidelines/tree/rol/arquitecto) | [PRs](https://github.com/Antera-Labs/guidelines/pulls?q=is%3Apr+base%3Arol%2Farquitecto) | `docs/roles/arquitecto/` |
| Seguridad | Alberto Nicolás Herrera Salinas | [`rol/seguridad`](https://github.com/Antera-Labs/guidelines/tree/rol/seguridad) | [PRs](https://github.com/Antera-Labs/guidelines/pulls?q=is%3Apr+base%3Arol%2Fseguridad) | `docs/roles/seguridad/` |
| Front-End | Josue Xavier Pardo Chamba | [`rol/frontend`](https://github.com/Antera-Labs/guidelines/tree/rol/frontend) | [PRs](https://github.com/Antera-Labs/guidelines/pulls?q=is%3Apr+base%3Arol%2Ffrontend) | `docs/roles/frontend/` |
| Back-End | Anthony Joel Romero Yaguana | [`rol/backend`](https://github.com/Antera-Labs/guidelines/tree/rol/backend) | [PRs](https://github.com/Antera-Labs/guidelines/pulls?q=is%3Apr+base%3Arol%2Fbackend) | `docs/roles/backend/` |
| UX/UI | Ronald Alexander Calderón Carpio | [`rol/ux-ui`](https://github.com/Antera-Labs/guidelines/tree/rol/ux-ui) | [PRs](https://github.com/Antera-Labs/guidelines/pulls?q=is%3Apr+base%3Arol%2Fux-ui) | `docs/roles/ux-ui/` |
| Base de datos | Martin Emanuel Ruiz Sánchez | [`rol/base-datos`](https://github.com/Antera-Labs/guidelines/tree/rol/base-datos) | [PRs](https://github.com/Antera-Labs/guidelines/pulls?q=is%3Apr+base%3Arol%2Fbase-datos) | `docs/roles/base-datos/` |

Los PRs anteriores a las ramas de rol fueron directo a `staging`, así que no salen en esos enlaces. Lo que cada rol implementó antes se explica en su carpeta, por área.

## Qué documenta cada rol

En `docs/roles/<rol>/README.md`:

1. **Alcance:** qué hace el rol y en qué carpetas del repositorio.
2. **Decisiones técnicas:** qué se eligió y por qué, con enlace al ADR o a la sección del SAD.
3. **Evidencias:** PRs, pruebas, reportes o capturas que lo respaldan.
4. **Integración:** qué entrega a los demás roles y qué recibe de ellos.

Además, según el rol:

| Rol | Contenido propio |
|---|---|
| Arquitecto | Estructura de servicios, modularidad, dependencias entre componentes y correspondencia con las vistas de Implementación y Despliegue |
| Seguridad | Autenticación, autorización, protección de datos, controles del pipeline y **reportes de SonarQube** en `docs/roles/seguridad/evidencias/` |
| Front-End | Apps, comunicación con el backend y artefactos de cliente |
| Back-End | Servicios, interfaces, responsabilidades y dependencias |
| UX/UI | Flujos, componentes y criterios de interfaz |
| Base de datos | Esquema, scripts, artefactos de persistencia y linaje de datos |

El reporte semanal de SonarQube Cloud (`sonar-reporte.yml`) guarda su PDF como artefacto durante 90 días: Seguridad copia a su carpeta los que sirvan de evidencia.
