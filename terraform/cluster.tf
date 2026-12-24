module "eks" {
  source  = "terraform-aws-modules/eks/aws"
  version = "21.31.0"

  name                = local.name
  kubernetes_version  = var.kubernetes_version
  deletion_protection = !var.disposable

  # After 14 months AWS updates the cluster, instead of charging 0.50 USD per hour more
  upgrade_policy = { support_type = "STANDARD" }

  vpc_id                       = module.vpc.vpc_id
  subnet_ids                   = module.vpc.private_subnets
  endpoint_private_access      = true
  endpoint_public_access       = length(var.api_allowed_cidrs) > 0
  endpoint_public_access_cidrs = length(var.api_allowed_cidrs) > 0 ? var.api_allowed_cidrs : null

  # Named here and not "whoever runs terraform", otherwise a plan from another role shows changes
  access_entries = { for arn in var.cluster_admin_arns : arn => {
    principal_arn = arn
    policy_associations = {
      admin = {
        policy_arn   = "arn:${local.partition}:eks::aws:cluster-access-policy/AmazonEKSClusterAdminPolicy"
        access_scope = { type = "cluster" }
      }
    }
  } }
  kms_key_administrators          = ["arn:${local.partition}:iam::${local.account_id}:root"]
  kms_key_deletion_window_in_days = var.disposable ? 7 : 30

  enabled_log_types                      = var.cluster_log_types
  cloudwatch_log_group_retention_in_days = var.log_retention_days

  iam_role_permissions_boundary = local.boundary_arn
  enable_irsa                   = false # pods get their roles through EKS Pod Identity, see access.tf

  addons = {
    coredns    = {}
    kube-proxy = {}
    vpc-cni = {
      before_compute = true
      configuration_values = jsonencode({
        enableNetworkPolicy = "true"
        env                 = { ENABLE_PREFIX_DELEGATION = "true", WARM_PREFIX_TARGET = "1" }
      })
    }
    eks-pod-identity-agent = { before_compute = true }
    aws-ebs-csi-driver = {
      pod_identity_association = [{
        role_arn        = module.pod_role["ebs-csi"].iam_role_arn
        service_account = "ebs-csi-controller-sa"
      }]
    }
  }

  # The control plane calls istiod when it checks new resources. The module opens the other ports itself
  node_security_group_additional_rules = {
    istiod_webhook = {
      description                   = "Cluster API to istiod"
      from_port                     = 15017
      to_port                       = 15017
      source_cluster_security_group = true
    }
  }

  # One group per zone: disks cannot move between zones, so every zone must keep its own machine
  eks_managed_node_groups = { for i, letter in ["a", "b", "c"] : "${local.name}-${letter}" => {
    subnet_ids     = [module.vpc.private_subnets[i]]
    instance_types = var.node_instance_types
    capacity_type  = var.node_capacity_type
    min_size       = var.nodes_per_zone.min
    max_size       = var.nodes_per_zone.max
    desired_size   = var.nodes_per_zone.desired

    # Otherwise each plan would replace the machines as soon as AWS publishes a new image
    use_latest_ami_release_version = false

    # Without this a machine takes only 29 pods, although the network has room for more
    cloudinit_pre_nodeadm = [{
      content_type = "application/node.eks.aws"
      content = yamlencode({
        apiVersion = "node.eks.aws/v1alpha1"
        kind       = "NodeConfig"
        spec       = { kubelet = { config = { maxPods = 110 } } }
      })
    }]

    block_device_mappings = {
      root = {
        device_name = "/dev/xvda"
        ebs = {
          volume_size           = var.node_disk_gb
          volume_type           = "gp3"
          encrypted             = true
          delete_on_termination = true
        }
      }
    }

    # One hop: pods cannot reach the metadata service and take the role of the machine
    metadata_options = {
      http_endpoint               = "enabled"
      http_tokens                 = "required"
      http_put_response_hop_limit = 1
    }

    iam_role_permissions_boundary = local.boundary_arn
  } }
}
