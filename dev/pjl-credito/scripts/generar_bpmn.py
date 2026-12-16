"""[Objetivo] BPMN 2.0 del proceso de crédito (SAD SD-01 … SD-06), generado desde el catálogo del Value Stream.

Fuente única: las subetapas de database/02_catalogos.sql (tb_subetapa). Cada subetapa es una tarea BPMN con su
código en pjl:subetapa; las decisiones del SAD son compuertas exclusivas (PLA/FT, matriz de decisión, comité,
aceptación del socio) y el evento DatosConsolidados es un mensaje entre SD-02 y SD-03. SD-06 corre en un proceso
aparte disparado por temporizador (programador diario con candado en Oracle).

Es un artefacto de preparación para el motor BPMN institucional: el prototipo no lo ejecuta.
Uso: python3 -I scripts/generar_bpmn.py [--verificar]
"""
import re
import sys
from pathlib import Path
from xml.sax.saxutils import escape

sys.stdout.reconfigure(encoding="utf-8")
RAIZ = Path(__file__).resolve().parent.parent
SALIDA = RAIZ / "iac" / "bpmn" / "proceso-credito-pjl.bpmn"
VERIFICAR = "--verificar" in sys.argv

cat = (RAIZ / "database" / "02_catalogos.sql").read_text(encoding="utf-8")
SUB = {m[0]: {"etapa": int(m[1]), "nombre": m[2], "auto": m[4] == "S"} for m in re.findall(
    r"INSERT INTO tb_subetapa \([^)]*\) VALUES \('(\d\.\d)', (\d), '([^']+)',\s*'([^']*)', '([SN])'", cat)}
assert len(SUB) >= 18, f"subetapas leídas: {len(SUB)}"

nodos, flujos = [], []   # (id, tipo, nombre, extra) · (id, origen, destino, condición)


def nodo(i, tipo, nombre, sub=None, extra=""):
    nodos.append((i, tipo, nombre, sub, extra))
    return i


def flujo(a, b, cond=None, nombre=None):
    flujos.append((f"f_{a}_{b}", a, b, cond, nombre))


def tarea(s):
    t = "serviceTask" if SUB[s]["auto"] or s in ("2.2", "2.3", "3.1", "3.2", "3.3", "3.4", "4.1") else "userTask"
    return nodo("t" + s.replace(".", "_"), t, f"{s} {SUB[s]['nombre']}", s)


# ---------------------------------------------------------------- proceso principal (SD-01 … SD-05)
ini = nodo("inicio", "startEvent", "Solicitud recibida (web-trx o app-socio)")
t11, t12 = tarea("1.1"), tarea("1.2")
g_kyc = nodo("g_kyc", "exclusiveGateway", "¿Coincidencia PLA/FT?")
fin_bloq = nodo("fin_bloqueada", "endEvent", "BLOQUEADA y derivada a Cumplimiento")
t13, t21, t22, t23 = tarea("1.3"), tarea("2.1"), tarea("2.2"), tarea("2.3")
msg = nodo("ev_datos_consolidados", "intermediateThrowEvent", "DatosConsolidados", extra='<bpmn:messageEventDefinition messageRef="msg_datos_consolidados"/>')
t31, t32, t33, t34, t41 = tarea("3.1"), tarea("3.2"), tarea("3.3"), tarea("3.4"), tarea("4.1")
g_mat = nodo("g_matriz", "exclusiveGateway", "Dictamen de la matriz")
fin_rech = nodo("fin_rechazada", "endEvent", "RECHAZADA")
t42 = tarea("4.2")
g_com = nodo("g_comite", "exclusiveGateway", "Fallo del comité")
t43 = tarea("4.3")
g_acep = nodo("g_aceptacion", "exclusiveGateway", "¿El socio acepta la oferta?")
fin_des = nodo("fin_desistida", "endEvent", "DESISTIDA")
t51, t52, t53 = tarea("5.1"), tarea("5.2"), tarea("5.3")
fin_ok = nodo("fin_desembolsada", "endEvent", "DESEMBOLSADA: crédito en seguimiento (CU-06)")

for a, b in [(ini, t11), (t11, t12), (t12, g_kyc)]:
    flujo(a, b)
flujo(g_kyc, fin_bloq, "${coincidenciaPlaft == true}", "Coincidencia (422)")
flujo(g_kyc, t13, "${coincidenciaPlaft == false}", "Sin coincidencias")
for a, b in [(t13, t21), (t21, t22), (t22, t23), (t23, msg), (msg, t31), (t31, t32), (t32, t33), (t33, t34), (t34, t41), (t41, g_mat)]:
    flujo(a, b)
flujo(g_mat, t43, "${dictamen == 'APROBADO'}", "APROBADO")
flujo(g_mat, t42, "${dictamen == 'SUJETO_VERIFICACION'}", "SUJETO_VERIFICACION")
flujo(g_mat, fin_rech, "${dictamen == 'RECHAZADO'}", "RECHAZADO")
flujo(t42, g_com)
flujo(g_com, t43, "${fallo == 'APROBADO'}", "Aprobado con acta")
flujo(g_com, fin_rech, "${fallo == 'RECHAZADO'}", "Rechazado con acta")
flujo(t43, g_acep)
flujo(g_acep, t51, "${aceptada == true}", "Cliente acepta")
flujo(g_acep, fin_des, "${aceptada == false}", "Cliente rechaza")
for a, b in [(t51, t52), (t52, t53), (t53, fin_ok)]:
    flujo(a, b)

principal_nodos, principal_flujos = list(nodos), list(flujos)
nodos.clear(); flujos.clear()

# ---------------------------------------------------------------- SD-06 (programador diario, candado en Oracle)
ini6 = nodo("inicio_cierre", "startEvent", "Cierre diario (02:00 America/Guayaquil)", extra='<bpmn:timerEventDefinition><bpmn:timeCycle xsi:type="bpmn:tFormalExpression">0 0 2 * * *</bpmn:timeCycle></bpmn:timerEventDefinition>')
t61, t62, t63 = tarea("6.1"), tarea("6.2"), tarea("6.3")
fin6 = nodo("fin_cierre", "endEvent", "Cartera monitoreada y provisionada")
for a, b in [(ini6, t61), (t61, t62), (t62, t63), (t63, fin6)]:
    flujo(a, b)
cierre_nodos, cierre_flujos = list(nodos), list(flujos)


def emitir_proceso(pid, nombre, ns, fs):
    entrada = {n[0]: [f[0] for f in fs if f[2] == n[0]] for n in ns}
    salida = {n[0]: [f[0] for f in fs if f[1] == n[0]] for n in ns}
    out = [f'  <bpmn:process id="{pid}" name="{escape(nombre)}" isExecutable="false">']
    for i, tipo, nom, sub, extra in ns:
        out.append(f'    <bpmn:{tipo} id="{i}" name="{escape(nom)}">')
        if sub:
            out.append(f'      <bpmn:extensionElements><pjl:subetapa codigo="{sub}" etapa="{SUB[sub]["etapa"]}"/></bpmn:extensionElements>')
        out += [f"      <bpmn:incoming>{x}</bpmn:incoming>" for x in entrada[i]]
        out += [f"      <bpmn:outgoing>{x}</bpmn:outgoing>" for x in salida[i]]
        if extra:
            out.append("      " + extra)
        out.append(f"    </bpmn:{tipo}>")
    for fid, a, b, cond, nom in fs:
        n = f' name="{escape(nom)}"' if nom else ""
        if cond:
            out.append(f'    <bpmn:sequenceFlow id="{fid}" sourceRef="{a}" targetRef="{b}"{n}>'
                       f'<bpmn:conditionExpression xsi:type="bpmn:tFormalExpression">{escape(cond)}</bpmn:conditionExpression></bpmn:sequenceFlow>')
        else:
            out.append(f'    <bpmn:sequenceFlow id="{fid}" sourceRef="{a}" targetRef="{b}"{n}/>')
    out.append("  </bpmn:process>")
    return out


def emitir_di(pid, ns, fs, y0):
    # Diseño simple en filas de 8 nodos para que cualquier modelador lo abra
    pos, out = {}, []
    for k, (i, tipo, *_r) in enumerate(ns):
        ancho, alto = (36, 36) if tipo.endswith("Event") else (50, 50) if tipo.endswith("Gateway") else (130, 70)
        x, y = 40 + (k % 8) * 180, y0 + (k // 8) * 160
        pos[i] = (x, y, ancho, alto)
        out.append(f'      <bpmndi:BPMNShape id="{i}_di" bpmnElement="{i}"><dc:Bounds x="{x}" y="{y}" width="{ancho}" height="{alto}"/></bpmndi:BPMNShape>')
    for fid, a, b, *_r in fs:
        (xa, ya, wa, ha), (xb, yb, wb, hb) = pos[a], pos[b]
        out.append(f'      <bpmndi:BPMNEdge id="{fid}_di" bpmnElement="{fid}"><di:waypoint x="{xa + wa}" y="{ya + ha // 2}"/><di:waypoint x="{xb}" y="{yb + hb // 2}"/></bpmndi:BPMNEdge>')
    return out


xml = ['<?xml version="1.0" encoding="UTF-8"?>',
       '<!-- Generado por scripts/generar_bpmn.py desde database/02_catalogos.sql: no editar a mano. -->',
       '<bpmn:definitions xmlns:bpmn="http://www.omg.org/spec/BPMN/20100524/MODEL" xmlns:bpmndi="http://www.omg.org/spec/BPMN/20100524/DI"'
       ' xmlns:dc="http://www.omg.org/spec/DD/20100524/DC" xmlns:di="http://www.omg.org/spec/DD/20100524/DI"'
       ' xmlns:xsi="http://www.w3.org/2001/XMLSchema-instance" xmlns:pjl="https://pjl-credito.coop/bpmn/1.0"'
       ' id="def_credito_pjl" targetNamespace="https://pjl-credito.coop/bpmn" exporter="scripts/generar_bpmn.py" exporterVersion="1.0">',
       '  <bpmn:message id="msg_datos_consolidados" name="ec.coop.pjl.credito.DatosConsolidados.v1"/>',
       '  <bpmn:collaboration id="colaboracion_credito">',
       '    <bpmn:participant id="p_credito" name="Originación de crédito (CU-01 … CU-05)" processRef="proceso_credito"/>',
       '    <bpmn:participant id="p_cierre" name="Seguimiento y cobranza (CU-06, SD-06)" processRef="proceso_cierre_diario"/>',
       '  </bpmn:collaboration>']
xml += emitir_proceso("proceso_credito", "Originación de crédito PJL (SD-01 … SD-05)", principal_nodos, principal_flujos)
xml += emitir_proceso("proceso_cierre_diario", "Cierre diario de cartera (SD-06)", cierre_nodos, cierre_flujos)
xml += ['  <bpmndi:BPMNDiagram id="diagrama">', '    <bpmndi:BPMNPlane id="plano" bpmnElement="colaboracion_credito">']
xml += emitir_di("proceso_credito", principal_nodos, principal_flujos, 40)
xml += emitir_di("proceso_cierre_diario", cierre_nodos, cierre_flujos, 900)
xml += ["    </bpmndi:BPMNPlane>", "  </bpmndi:BPMNDiagram>", "</bpmn:definitions>", ""]
texto = "\n".join(xml)

if VERIFICAR:
    actual = SALIDA.read_text(encoding="utf-8") if SALIDA.exists() else ""
    if actual != texto:
        sys.exit("El BPMN no coincide con el catálogo: ejecute python3 -I scripts/generar_bpmn.py")
    print("BPMN sin cambios")
else:
    SALIDA.parent.mkdir(parents=True, exist_ok=True)
    SALIDA.write_text(texto, encoding="utf-8", newline="\n")
    print(f"{len(principal_nodos) + len(cierre_nodos)} nodos · {len(principal_flujos) + len(cierre_flujos)} flujos · {SALIDA.relative_to(RAIZ)}")
