# Infraestructura como código · [Objetivo]

Este directorio prepara la arquitectura objetivo (SAD v2.1.0 §9 y §12). **Nada de esto se ha aplicado en la infraestructura de la cooperativa.** Aprovisionarla tiene costos y requiere su cuenta, su red y sus credenciales, que el prototipo no tiene.

Todo se verifica en local sin costo. Verificar en local es preparar, no desplegar. El estado de cada pieza en tres niveles está en `docs/compliance/15-preparacion-arquitectura-objetivo.md`.

| Carpeta | Contenido | Verificación local (sin aprovisionar) |
|---|---|---|
| `terraform/` | Módulo `namespace-pjl`: namespace con Pod Security restricted, cuota y LimitRange, con validaciones de variables. Incluye `entornos/*.tfvars.example` | `terraform fmt -check`, `init -backend=false`, `validate` y `terraform test -test-directory=pruebas`. Las pruebas usan `mock_provider` |
| `ansible/` | Rol `oracle_endurecimiento`: listener privado, cifrado de red en `sqlnet.ora`, wallet con permisos 0700, scripts TDE y firewalld. Incluye el playbook `oracle-institucional.yml` y un inventario de ejemplo | `ansible-playbook --syntax-check`, `ansible-lint --profile production` y `pruebas/convergencia.yml` (dos corridas: la segunda con changed=0) |
| `oracle/` | TDE: `tde-verificacion.sql` (solo lectura), `tde-activacion-fase1.sql` / `-fase2.sql` y `tde-reversion.sql` | `tests/database/tde_activacion_test.py` sobre un Oracle **desechable**. **TDE no está activo en ninguna base del proyecto** |
| `api-manager/` | `kong.yaml` (Kong 3.x DB-less), generado por `scripts/generar_contratos.py`. No se edita a mano | `tests/iac/validar_api_manager.py [--kong]` |
| `bpmn/` | `proceso-credito-pjl.bpmn` (BPMN 2.0), generado por `scripts/generar_bpmn.py` desde `tb_subetapa` | `generar_bpmn.py --verificar` y `tests/iac/validar_bpmn.py` |
| `waf/` | `reglas-pjl.conf` sobre OWASP CRS 4.31 (perfil `waf` de Compose) | `tests/waf/ataques_waf.py` y el E2E a través del WAF (también en el CI). Traslado al WAF institucional: `docs/operacion-waf.md` |
| `observabilidad/` | Prometheus (configuración y 14 reglas ASR con pruebas), OTel Collector, tablero Grafana, `asr.sql` e `inclusion-y-cartera.sql` (aprobación por segmento e historial, fallas del buró, rechazos por causa, mora por cosecha y calibración) | `tests/observabilidad/verificar_observabilidad.py` (promtool, y en vivo con `make up-observabilidad`); `tests/database/inclusion_cartera_test.py` (INC-01 e INC-02 en Oracle) |
