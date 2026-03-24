# Addons Module — Helm chart installations for AWS EKS
# Connects IAM Roles (from EKS module) to actual running software
# Pattern from Excelo production: LBC → wait → ESO → Metrics Server

variable "cluster_name" { type = string }
variable "vpc_id" { type = string }
variable "aws_region" { type = string }
variable "aws_lb_controller_role_arn" { type = string }
variable "external_secrets_role_arn" { type = string }

# =============================================================================
# 1. AWS Load Balancer Controller
# =============================================================================
# Without this, Ingress resources stay in "Pending" state forever
resource "helm_release" "aws_load_balancer_controller" {
  name       = "aws-load-balancer-controller"
  repository = "https://aws.github.io/eks-charts"
  chart      = "aws-load-balancer-controller"
  namespace  = "kube-system"
  version    = "1.16.0" # K8s 1.31 compatible

  values = [
    yamlencode({
      clusterName = var.cluster_name
      region      = var.aws_region
      vpcId       = var.vpc_id
      serviceAccount = {
        create = true
        name   = "aws-load-balancer-controller"
        annotations = {
          "eks.amazonaws.com/role-arn" = var.aws_lb_controller_role_arn
        }
      }
      # Fail open during bootstrap (prevents webhook deadlock)
      webhookConfig = {
        failurePolicy = "Ignore"
      }
    })
  ]
}

# =============================================================================
# 1.5. LBC Webhook Readiness Buffer
# =============================================================================
# CRITICAL: Terraform reports "Complete" before webhook is ready.
# 180s buffer prevents race condition in dependent Helm releases.
resource "time_sleep" "wait_for_lbc_webhook" {
  create_duration = "180s"
  depends_on      = [helm_release.aws_load_balancer_controller]
}

# =============================================================================
# 2. External Secrets Operator
# =============================================================================
# Syncs AWS Secrets Manager → Kubernetes Secrets (no hardcoded secrets)
resource "helm_release" "external_secrets" {
  name             = "external-secrets"
  repository       = "https://charts.external-secrets.io"
  chart            = "external-secrets"
  namespace        = "external-secrets"
  create_namespace = true
  version          = "0.14.0"

  depends_on = [time_sleep.wait_for_lbc_webhook]

  values = [
    yamlencode({
      installCRDs = true
      serviceAccount = {
        create = true
        name   = "external-secrets"
        annotations = {
          "eks.amazonaws.com/role-arn" = var.external_secrets_role_arn
        }
      }
    })
  ]
}

# =============================================================================
# 3. Metrics Server (Required for HPA)
# =============================================================================
# Without this, HPA cannot read pod CPU/memory, and kubectl top won't work
resource "helm_release" "metrics_server" {
  name       = "metrics-server"
  repository = "https://kubernetes-sigs.github.io/metrics-server/"
  chart      = "metrics-server"
  namespace  = "kube-system"
  version    = "3.12.2"

  values = [
    yamlencode({
      args = ["--kubelet-insecure-tls"]
    })
  ]
}
