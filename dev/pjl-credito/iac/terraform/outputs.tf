output "namespace" {
  value       = module.pjl_credito.namespace
  description = "Namespace donde se aplica k8s/ (kubectl apply -k k8s/)"
}

output "cuota" {
  value       = module.pjl_credito.cuota
  description = "Límites efectivos del namespace"
}
