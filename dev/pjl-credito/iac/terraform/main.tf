provider "kubernetes" {
  config_path = var.kubeconfig
}

module "pjl_credito" {
  source          = "./modulos/namespace-pjl"
  namespace       = "pjl-credito"
  entorno         = var.entorno
  crear_namespace = var.crear_namespace
  cuota           = var.cuota
}
