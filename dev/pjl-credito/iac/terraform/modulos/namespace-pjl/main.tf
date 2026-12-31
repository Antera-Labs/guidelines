terraform {
  required_providers {
    kubernetes = { source = "hashicorp/kubernetes" }
  }
}

locals {
  etiquetas = {
    "app.kubernetes.io/part-of"    = "pjl-credito"
    "app.kubernetes.io/managed-by" = "terraform"
    "pjl.coop/entorno"             = var.entorno
  }
}

# Mismo Pod Security Admission que k8s/base/namespace.yaml: pods sin root, sin escalamiento, seccomp RuntimeDefault
resource "kubernetes_namespace_v1" "pjl" {
  count = var.crear_namespace ? 1 : 0
  metadata {
    name = var.namespace
    labels = merge(local.etiquetas, {
      "pod-security.kubernetes.io/enforce"         = "restricted"
      "pod-security.kubernetes.io/enforce-version" = "latest"
    })
  }
}

resource "kubernetes_resource_quota_v1" "pjl" {
  metadata {
    name      = "pjl-credito-cuota"
    namespace = var.namespace
    labels    = local.etiquetas
  }
  spec {
    hard = {
      "requests.cpu"    = var.cuota.cpu_solicitada
      "requests.memory" = var.cuota.memoria_solicitada
      "limits.cpu"      = var.cuota.cpu_limite
      "limits.memory"   = var.cuota.memoria_limite
      "pods"            = tostring(var.cuota.pods)
    }
  }
  depends_on = [kubernetes_namespace_v1.pjl]
}

resource "kubernetes_limit_range_v1" "pjl" {
  metadata {
    name      = "pjl-credito-limites"
    namespace = var.namespace
    labels    = local.etiquetas
  }
  spec {
    limit {
      type            = "Container"
      default         = { cpu = "500m", memory = "512Mi" }
      default_request = { cpu = "100m", memory = "128Mi" }
    }
  }
  depends_on = [kubernetes_namespace_v1.pjl]
}
