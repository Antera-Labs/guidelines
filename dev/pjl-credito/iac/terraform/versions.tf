# [Objetivo] Terraform · clúster Kubernetes de la nube privada (SAD §9). No aplicado: requiere el kubeconfig y el
# backend de estado institucionales. Verificación sin costos: fmt, validate y terraform test con proveedor simulado.
terraform {
  required_version = ">= 1.9"
  required_providers {
    kubernetes = { source = "hashicorp/kubernetes", version = "~> 2.35" }
  }
  # backend "s3" {}  # estado remoto institucional: lo define la cooperativa (17-requisitos-institucionales-pendientes)
}
