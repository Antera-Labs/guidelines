output "namespace" {
  value       = module.pjl_credito.namespace
  description = "Namespace donde se aplica k8s/overlays/<entorno> (kubectl apply -k)"
}

output "cuota" {
  value       = module.pjl_credito.cuota
  description = "Límites efectivos del namespace"
}
