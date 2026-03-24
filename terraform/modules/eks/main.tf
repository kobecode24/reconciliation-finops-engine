# EKS Module — Uses terraform-aws-modules/eks v21
# SPOT instances, IRSA, EKS addons, IMDSv2, Access Entries
# Matches Excelo production patterns

variable "project_name" { type = string }
variable "environment" { type = string }
variable "vpc_id" { type = string }
variable "private_subnets" { type = list(string) }
variable "cluster_version" { type = string }
variable "node_instance_types" { type = list(string) }
variable "node_min_size" { type = number }
variable "node_max_size" { type = number }
variable "node_desired_size" { type = number }

locals {
  cluster_name = "${var.project_name}-eks"
  tags = {
    Project     = var.project_name
    Environment = var.environment
  }
}

# ── EKS Cluster (terraform-aws-modules v21) ───────────────────
module "eks" {
  source  = "terraform-aws-modules/eks/aws"
  version = "~> 21.0"

  name               = local.cluster_name
  kubernetes_version = var.cluster_version

  # Network
  vpc_id     = var.vpc_id
  subnet_ids = var.private_subnets

  endpoint_public_access  = true
  endpoint_private_access = true

  # v21: cluster creator gets admin automatically
  enable_cluster_creator_admin_permissions = true

  # Enable IRSA for service account roles
  enable_irsa = true

  # Cost optimization: disable audit logs ($0.57/GB)
  enabled_log_types = ["api", "authenticator"]

  # ── Managed Node Groups ───────────────────────────────────
  eks_managed_node_groups = {
    # SPOT nodes — 70% cost savings (matching Excelo pattern)
    spot_workers = {
      name           = "${local.cluster_name}-spot"
      instance_types = var.node_instance_types
      capacity_type  = "SPOT"

      min_size     = var.node_min_size
      max_size     = var.node_max_size
      desired_size = var.node_desired_size

      # SSM for debugging (no SSH keys, no port 22)
      iam_role_additional_policies = {
        AmazonSSMManagedInstanceCore = "arn:aws:iam::aws:policy/AmazonSSMManagedInstanceCore"
      }

      # CPU credits standard mode (prevents billing trap on burstable)
      credit_specification = {
        cpu_credits = "standard"
      }

      # IMDSv2 hop limit = 2 (CRITICAL for ALB Controller)
      metadata_options = {
        http_endpoint               = "enabled"
        http_tokens                 = "required"
        http_put_response_hop_limit = 2
      }

      labels = {
        "node-type" = "spot"
        "workload"  = "finops"
      }
    }
  }

  # ── EKS Addons ────────────────────────────────────────────
  cluster_addons = {
    coredns    = { most_recent = true }
    kube-proxy = { most_recent = true }
    vpc-cni = {
      most_recent    = true
      before_compute = true
      # Prefix Delegation: 110+ pods/node (vs 17 default)
      configuration_values = jsonencode({
        env = {
          ENABLE_PREFIX_DELEGATION = "true"
          WARM_PREFIX_TARGET       = "1"
        }
      })
    }
    eks-pod-identity-agent = {
      most_recent    = true
      before_compute = true
    }
    aws-ebs-csi-driver = {
      most_recent              = true
      service_account_role_arn = module.ebs_csi_irsa.iam_role_arn
    }
  }

  tags = local.tags
}

# ── IRSA: EBS CSI Driver ─────────────────────────────────────
module "ebs_csi_irsa" {
  source  = "terraform-aws-modules/iam/aws//modules/iam-role-for-service-accounts-eks"
  version = "~> 5.30"

  role_name             = "${local.cluster_name}-ebs-csi-driver"
  attach_ebs_csi_policy = true

  oidc_providers = {
    main = {
      provider_arn               = module.eks.oidc_provider_arn
      namespace_service_accounts = ["kube-system:ebs-csi-controller-sa"]
    }
  }
  tags = local.tags
}

# ── IRSA: AWS Load Balancer Controller ────────────────────────
module "aws_lb_controller_irsa" {
  source  = "terraform-aws-modules/iam/aws//modules/iam-role-for-service-accounts-eks"
  version = "~> 5.30"

  role_name                              = "${local.cluster_name}-aws-lb-controller"
  attach_load_balancer_controller_policy = true

  oidc_providers = {
    main = {
      provider_arn               = module.eks.oidc_provider_arn
      namespace_service_accounts = ["kube-system:aws-load-balancer-controller"]
    }
  }
  tags = local.tags
}

# ── IRSA: External Secrets Operator ───────────────────────────
module "external_secrets_irsa" {
  source  = "terraform-aws-modules/iam/aws//modules/iam-role-for-service-accounts-eks"
  version = "~> 5.30"

  role_name                      = "${local.cluster_name}-external-secrets"
  attach_external_secrets_policy = true

  oidc_providers = {
    main = {
      provider_arn               = module.eks.oidc_provider_arn
      namespace_service_accounts = ["external-secrets:external-secrets"]
    }
  }
  tags = local.tags
}

# ── Outputs ───────────────────────────────────────────────────
output "cluster_endpoint" { value = module.eks.cluster_endpoint }
output "cluster_name" { value = module.eks.cluster_name }
output "cluster_ca_cert" { value = module.eks.cluster_certificate_authority_data }
output "node_security_group_id" { value = module.eks.node_security_group_id }
output "aws_lb_controller_role_arn" { value = module.aws_lb_controller_irsa.iam_role_arn }
output "external_secrets_role_arn" { value = module.external_secrets_irsa.iam_role_arn }
output "oidc_provider_arn" { value = module.eks.oidc_provider_arn }
