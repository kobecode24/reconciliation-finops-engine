# EKS Pod Identity: a pod gets the role that belongs to its service account, without a stored key
locals {
  secret_arns = "arn:${local.partition}:secretsmanager:${var.region}:${local.account_id}:secret:finops/${var.environment}/*"

  bucket_arns = { for key, name in local.buckets : key => "arn:${local.partition}:s3:::${name}" }

  use_data_key = {
    sid       = "UseTheKeyThroughS3"
    actions   = ["kms:Decrypt", "kms:GenerateDataKey"]
    resources = [aws_kms_key.data.arn]
    condition = [{ test = "StringEquals", variable = "kms:ViaService", values = ["s3.${var.region}.amazonaws.com"] }]
  }

  # Without the right to list, S3 answers "forbidden" for a file that does not exist
  list_bucket = { for key, arn in local.bucket_arns : key => {
    sid       = "FindFiles"
    actions   = ["s3:ListBucket"]
    resources = [arn]
  } }

  read_write_files = [
    local.list_bucket["files"],
    { sid = "ReadAndWriteFiles", actions = ["s3:GetObject", "s3:PutObject"], resources = ["${local.bucket_arns["files"]}/*"] },
    local.use_data_key,
  ]

  pod_roles = {
    api-gateway           = { namespace = "finops", service_account = "api-gateway", statements = local.read_write_files }
    reconciliation-api    = { namespace = "finops", service_account = "reconciliation-api", statements = local.read_write_files }
    reconciliation-worker = { namespace = "finops", service_account = "reconciliation-worker", statements = local.read_write_files }

    audit-service = {
      namespace       = "finops"
      service_account = "audit-service"
      statements = [
        local.list_bucket["archive"],
        { sid = "ReadAndAdd", actions = ["s3:GetObject", "s3:PutObject"], resources = ["${local.bucket_arns["archive"]}/*"] },
        {
          sid       = "LockWhatItWrites"
          actions   = ["s3:PutObjectRetention"]
          resources = ["${local.bucket_arns["archive"]}/*"]
          condition = [{ test = "StringEquals", variable = "s3:object-lock-mode", values = [local.archive_lock_mode] }]
        },
        local.use_data_key,
      ]
    }

    postgres = {
      namespace       = "finops"
      service_account = "postgres"
      statements = [
        local.list_bucket["backups"],
        {
          sid       = "WriteAndCleanUpBackups"
          actions   = ["s3:GetObject", "s3:PutObject", "s3:DeleteObject", "s3:AbortMultipartUpload"]
          resources = ["${local.bucket_arns["backups"]}/*"]
        },
        local.use_data_key,
      ]
    }

    external-secrets = {
      namespace       = "external-secrets"
      service_account = "external-secrets"
      statements = [
        {
          sid       = "ReadSecretsOfThisInstallation"
          actions   = ["secretsmanager:GetSecretValue", "secretsmanager:DescribeSecret"]
          resources = [local.secret_arns]
        },
        merge(local.use_data_key, {
          sid       = "UseTheKeyThroughSecretsManager"
          actions   = ["kms:Decrypt"]
          condition = [{ test = "StringEquals", variable = "kms:ViaService", values = ["secretsmanager.${var.region}.amazonaws.com"] }]
        }),
      ]
    }

    # The module carries the policies that both projects publish. They limit changes to resources
    # with the tag of a cluster, but they need "*" for reading
    ebs-csi                      = { namespace = "kube-system", service_account = "ebs-csi-controller-sa", statements = [] }
    aws-load-balancer-controller = { namespace = "kube-system", service_account = "aws-load-balancer-controller", statements = [] }
  }
}

module "pod_role" {
  source   = "terraform-aws-modules/eks-pod-identity/aws"
  version  = "2.12.0"
  for_each = local.pod_roles

  name                     = "${local.name}-${each.key}"
  use_name_prefix          = false
  policy_name_prefix       = "${local.name}-"
  permissions_boundary_arn = local.boundary_arn

  attach_custom_policy            = length(each.value.statements) > 0
  policy_statements               = each.value.statements
  attach_aws_ebs_csi_policy       = each.key == "ebs-csi"
  attach_aws_lb_controller_policy = each.key == "aws-load-balancer-controller"

  # Only this service account in this cluster, even if somebody adds a wrong association
  trust_policy_conditions = [
    { test = "StringEquals", variable = "aws:SourceAccount", values = [local.account_id] },
    { test = "ArnEquals", variable = "aws:SourceArn", values = ["arn:${local.partition}:eks:${var.region}:${local.account_id}:cluster/${local.name}"] },
    { test = "StringEquals", variable = "aws:RequestTag/kubernetes-namespace", values = [each.value.namespace] },
    { test = "StringEquals", variable = "aws:RequestTag/kubernetes-service-account", values = [each.value.service_account] },
  ]

  # The add-on brings its own association, see cluster.tf
  associations = each.key == "ebs-csi" ? {} : {
    this = {
      cluster_name    = module.eks.cluster_name
      namespace       = each.value.namespace
      service_account = each.value.service_account
    }
  }
}
