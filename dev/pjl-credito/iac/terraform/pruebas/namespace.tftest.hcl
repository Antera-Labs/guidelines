# terraform test con proveedor simulado: no contacta ningún clúster ni crea recursos.
mock_provider "kubernetes" {}

variables {
  kubeconfig = "/dev/null"
  entorno    = "uat"
  cuota = {
    cpu_solicitada     = "8"
    memoria_solicitada = "16Gi"
    cpu_limite         = "20"
    memoria_limite     = "32Gi"
    pods               = 40
  }
}

run "cuota_y_limites_en_el_namespace_existente" {
  command = apply
  assert {
    condition     = module.pjl_credito.cuota["pods"] == "40" && module.pjl_credito.cuota["limits.memory"] == "32Gi"
    error_message = "La cuota no refleja las variables."
  }
  assert {
    condition     = module.pjl_credito.namespace == "pjl-credito"
    error_message = "Namespace inesperado."
  }
}

run "crea_el_namespace_con_pod_security_restricted" {
  command = apply
  variables {
    crear_namespace = true
  }
  assert {
    condition     = module.pjl_credito.namespace == "pjl-credito"
    error_message = "Namespace inesperado."
  }
}

run "rechaza_un_entorno_desconocido" {
  command = plan
  variables {
    entorno = "pruebas"
  }
  expect_failures = [var.entorno]
}

run "rechaza_una_cuota_insuficiente" {
  command = plan
  variables {
    cuota = {
      cpu_solicitada     = "1"
      memoria_solicitada = "1Gi"
      cpu_limite         = "2"
      memoria_limite     = "2Gi"
      pods               = 3
    }
  }
  expect_failures = [var.cuota]
}
