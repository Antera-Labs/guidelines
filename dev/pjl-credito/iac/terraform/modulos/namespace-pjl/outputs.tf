output "namespace" {
  value = var.namespace
}

output "cuota" {
  value = kubernetes_resource_quota_v1.pjl.spec[0].hard
}
