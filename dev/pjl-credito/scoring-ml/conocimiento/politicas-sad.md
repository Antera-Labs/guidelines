# Políticas del proceso de crédito (SAD v2.1.0)

Fuente: Documento de Arquitectura de Software de PJL Crédito, versión 2.1.0 (secciones 4, 7 y 12).

## Consentimiento LOPDP
Sin una autorización LOPDP vigente no se registra la solicitud ni se consulta el buró o la central de riesgos: core-api responde 403. El consentimiento se vuelve a verificar antes de cada consulta externa y el socio puede revocarlo.

## Validación de identidad y listas
El KYC valida la cédula, los nombres y la fecha de nacimiento contra el Registro Civil, sin biometría, y revisa las listas UAFE, OFAC y ONU. Una coincidencia en listas PLA/FT bloquea la solicitud y la deriva a Cumplimiento; al socio no se le informa el detalle de la lista.

## Filtros de política
Se rechaza la solicitud con mora vigente en el sistema financiero, edad fuera de rango (de 18 años hasta 75 al vencimiento), sin capacidad de pago o con sobreendeudamiento, y la que no supera las listas restrictivas.

## PD maestra híbrida
Con ambas fuentes, la PD maestra combina 60 % de la PD interna (modelo de la cooperativa: XGBoost o, si no responde, el GLM institucional v15) y 40 % de la PD implícita del buró. El score del buró no es una PD: primero se transforma en probabilidad. Con la PD maestra se asignan el score de 0 a 1000 y la categoría de riesgo de A a E.

## Comité de crédito
La matriz de decisión deriva al comité los casos sujetos a verificación: zona gris de riesgo, compensación por pricing y montos altos. Las condiciones no se definen hasta que el comité falla. El comité registra su fallo con acta, votos, responsable, monto y plazo; si aprueba, el analista define tasa, plazo, cupo y garantía.

Sin historial (ADR 0008), los filtros obligatorios prevalecen. Solo si se superan corresponde verificación manual. KISS usa la PD interna y el Nanocrédito queda sin PD, score ni categoría. El fallo y las condiciones respetan la capacidad de pago y el monto solicitado.

## Explicabilidad del score
Cada dictamen guarda los factores e indicadores disponibles según el producto y las fuentes, para que el socio, el analista y el comité entiendan por qué se aprobó, se condicionó o se rechazó. La explicación se recupera de estas políticas; ningún modelo de lenguaje decide el dictamen.
