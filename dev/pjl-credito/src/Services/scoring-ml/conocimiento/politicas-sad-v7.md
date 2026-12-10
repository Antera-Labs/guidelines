# Políticas del proceso de crédito (SAD v7)

Fuente: Documento de Arquitectura de Software de PJL Crédito, versión 7 (secciones 4, 7 y 12).

## Consentimiento LOPDP
Sin una autorización LOPDP vigente no se consulta el buró ni la central de riesgos. El socio puede revocarla, y la base exige el consentimiento en cada consulta externa.

## Validación de identidad y listas
El KYC valida la cédula, los nombres y la fecha de nacimiento contra el Registro Civil, sin biometría, y revisa las listas UAFE, OFAC y ONU. Una coincidencia en listas impide continuar y no se informa al socio el detalle de la lista.

## Filtros de política
Se rechaza la solicitud con mora vigente en el sistema financiero, edad fuera de rango (de 18 años hasta 75 al vencimiento), sin capacidad de pago o con sobreendeudamiento, y la que no supera las listas restrictivas.

## Comité de crédito
La matriz de decisión deriva al comité los casos sujetos a verificación: zona gris de riesgo, compensación por pricing y montos altos. El comité registra su fallo con acta y votos; si aprueba, el analista define tasa, plazo, cupo y garantía.

## Explicabilidad del score
Cada dictamen guarda el aporte de cada variable al riesgo, la PD del modelo de aprendizaje automático, la del modelo logístico institucional y la del buró, para que el socio, el analista y el comité entiendan por qué se aprobó, se condicionó o se rechazó.
