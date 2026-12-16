variable "namespace" {
  type = string
  validation {
    condition     = can(regex("^[a-z0-9]([-a-z0-9]*[a-z0-9])?$", var.namespace)) && length(var.namespace) <= 63
    error_message = "namespace debe ser un nombre DNS-1123 válido."
  }
}

variable "entorno" {
  type = string
}

variable "crear_namespace" {
  type    = bool
  default = false
}

variable "cuota" {
  type = object({
    cpu_solicitada     = string
    memoria_solicitada = string
    cpu_limite         = string
    memoria_limite     = string
    pods               = number
  })
  validation {
    condition     = var.cuota.pods >= 10
    error_message = "La cuota debe admitir al menos 10 pods (HPA de core-api, Oracle, scoring-ml, web y móvil)."
  }
}
