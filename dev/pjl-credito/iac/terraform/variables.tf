variable "kubeconfig" {
  type        = string
  description = "Ruta del kubeconfig del clúster de la cooperativa (nunca se versiona)"
}

variable "entorno" {
  type        = string
  description = "uat o produccion"
  validation {
    condition     = contains(["uat", "produccion"], var.entorno)
    error_message = "entorno debe ser uat o produccion."
  }
}

variable "crear_namespace" {
  type        = bool
  default     = false
  description = "true si Terraform crea el namespace; false si ya lo crea k8s/base/namespace.yaml (kustomize)"
}

variable "cuota" {
  type = object({
    cpu_solicitada     = string
    memoria_solicitada = string
    cpu_limite         = string
    memoria_limite     = string
    pods               = number
  })
  description = "Cuota del namespace (dimensionamiento técnico inicial; lo ajusta infraestructura de la cooperativa)"
  validation {
    condition     = var.cuota.pods >= 10
    error_message = "La cuota debe admitir al menos 10 pods (HPA de core-api, Oracle, scoring-ml, web y móvil)."
  }
}
