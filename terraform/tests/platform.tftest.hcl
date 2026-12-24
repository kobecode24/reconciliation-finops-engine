# Works without an AWS account: the real provider builds the plan and the policies, and the few answers
# that only AWS can give are written here. Run it once per file in environments/

provider "aws" {
  region                      = "us-east-1"
  access_key                  = "test"
  secret_key                  = "test"
  skip_credentials_validation = true
  skip_requesting_account_id  = true
  skip_metadata_api_check     = true
}

variables {
  dashboard_origins  = ["https://finops.test"]
  api_allowed_cidrs  = ["203.0.113.7/32"]
  cluster_admin_arns = ["arn:aws:iam::111122223333:role/admin"]
}

override_data {
  target = data.aws_caller_identity.current
  values = { account_id = "111122223333" }
}

override_data {
  target = data.aws_availability_zones.available
  values = { names = ["us-east-1a", "us-east-1b", "us-east-1c", "us-east-1d"] }
}

override_data {
  target = module.eks.data.aws_caller_identity.current
  values = { account_id = "111122223333", arn = "arn:aws:iam::111122223333:role/somebody" }
}

override_data {
  target = module.eks.data.aws_iam_session_context.current
  values = { issuer_arn = "arn:aws:iam::111122223333:role/somebody" }
}

override_data {
  target = module.eks.data.aws_eks_addon_version.this
  values = { version = "v1.0.0-eksbuild.1" }
}

override_data {
  target = module.eks.module.kms.data.aws_caller_identity.current
  values = { account_id = "111122223333" }
}

override_data {
  target = module.vpc.data.aws_caller_identity.current
  values = { account_id = "111122223333" }
}

override_resource {
  target          = aws_kms_key.data
  override_during = plan
  values          = { arn = "arn:aws:kms:us-east-1:111122223333:key/data", key_id = "data" }
}

run "network" {
  command = plan

  assert {
    condition     = length(distinct(module.vpc.azs)) == 3
    error_message = "The network must use three zones."
  }

  assert {
    condition     = length(module.vpc.private_subnets_cidr_blocks) == 3 && length(module.vpc.public_subnets_cidr_blocks) == 3
    error_message = "Each zone needs a private and a public network."
  }

  assert {
    condition     = length(module.vpc.natgw_ids) == (var.nat_gateway_per_zone ? 3 : 1)
    error_message = "Wrong number of NAT gateways."
  }
}

run "buckets" {
  command = plan

  assert {
    condition     = toset(keys(aws_s3_bucket.this)) == toset(["files", "archive", "backups"])
    error_message = "Unexpected list of buckets."
  }

  assert {
    condition = alltrue([
      for block in aws_s3_bucket_public_access_block.this :
      block.block_public_acls && block.block_public_policy && block.ignore_public_acls && block.restrict_public_buckets
    ]) && length(aws_s3_bucket_public_access_block.this) == 3
    error_message = "No bucket may be public."
  }

  assert {
    condition = alltrue([
      for encryption in aws_s3_bucket_server_side_encryption_configuration.this :
      one(one(encryption.rule).apply_server_side_encryption_by_default).kms_master_key_id == aws_kms_key.data.arn
    ]) && length(aws_s3_bucket_server_side_encryption_configuration.this) == 3
    error_message = "Every bucket must be encrypted with our own key."
  }

  assert {
    condition     = aws_kms_key.data.enable_key_rotation
    error_message = "The key must rotate."
  }

  assert {
    condition = alltrue([
      for policy in aws_s3_bucket_policy.tls_only :
      jsondecode(policy.policy).Statement[0].Effect == "Deny" &&
      jsondecode(policy.policy).Statement[0].Condition.Bool["aws:SecureTransport"] == "false"
    ]) && length(aws_s3_bucket_policy.tls_only) == 3
    error_message = "Every bucket must refuse unencrypted connections."
  }

  assert {
    condition     = alltrue([for bucket in aws_s3_bucket.this : endswith(bucket.bucket, "-111122223333")])
    error_message = "Bucket names are shared by all AWS customers, so they need the account number."
  }

  assert {
    condition     = alltrue([for bucket in aws_s3_bucket.this : bucket.force_destroy == var.disposable])
    error_message = "Only a demonstration may delete buckets with contents."
  }

  assert {
    condition     = one(aws_s3_bucket_cors_configuration.files.cors_rule).allowed_origins == toset(["https://finops.test"])
    error_message = "Only the dashboard may upload from a browser."
  }

  assert {
    condition     = length(one(aws_s3_bucket_lifecycle_configuration.files.rule).expiration) == 0
    error_message = "Files may only be deleted if files_retention_days is set."
  }
}

run "archive_is_locked_for_seven_years" {
  command = plan

  assert {
    condition     = aws_s3_bucket.this["archive"].object_lock_enabled
    error_message = "Object Lock must be on."
  }

  assert {
    condition     = one(one(aws_s3_bucket_object_lock_configuration.archive.rule).default_retention).years == 7
    error_message = "The retention must be 7 years."
  }

  assert {
    condition     = one(one(aws_s3_bucket_object_lock_configuration.archive.rule).default_retention).mode == (var.environment == "demo" ? "GOVERNANCE" : "COMPLIANCE")
    error_message = "Only the demonstration may use the mode that can be undone."
  }
}

run "pods_get_only_what_they_need" {
  command = plan

  assert {
    condition = { for name, role in local.pod_roles : name => "${role.namespace}/${role.service_account}" } == {
      api-gateway                  = "finops/api-gateway"
      reconciliation-api           = "finops/reconciliation-api"
      reconciliation-worker        = "finops/reconciliation-worker"
      audit-service                = "finops/audit-service"
      postgres                     = "finops/postgres"
      external-secrets             = "external-secrets/external-secrets"
      ebs-csi                      = "kube-system/ebs-csi-controller-sa"
      aws-load-balancer-controller = "kube-system/aws-load-balancer-controller"
    }
    error_message = "A role was added, removed or given to another service account."
  }

  assert {
    condition = alltrue(flatten([
      for role in local.pod_roles : [
        for statement in role.statements : [
          alltrue([for action in statement.actions : !strcontains(action, "*")]),
          alltrue([for resource in statement.resources : resource != "*"]),
        ]
      ]
    ]))
    error_message = "Our own policies may not contain a wildcard as action or as whole resource."
  }

  assert {
    condition = alltrue(flatten([
      for role in ["api-gateway", "reconciliation-api", "reconciliation-worker"] : [
        for statement in local.pod_roles[role].statements : [
          for resource in statement.resources :
          startswith(resource, "arn:aws:s3:::finops-${var.environment}-files-111122223333") || resource == aws_kms_key.data.arn
        ]
      ]
    ]))
    error_message = "The services may only use the bucket for files."
  }

  assert {
    condition = !anytrue(flatten([
      for role in ["api-gateway", "reconciliation-api", "reconciliation-worker", "audit-service"] : [
        for statement in local.pod_roles[role].statements : [for action in statement.actions : strcontains(action, "Delete") || strcontains(action, "Bypass")]
      ]
    ]))
    error_message = "Services may not delete files or go around the lock."
  }

  assert {
    condition     = local.pod_roles["external-secrets"].statements[0].resources[0] == "arn:aws:secretsmanager:us-east-1:111122223333:secret:finops/${var.environment}/*"
    error_message = "External Secrets may only read secrets of this installation."
  }
}

run "rejects_an_api_that_is_open_to_everyone" {
  command = plan

  variables {
    api_allowed_cidrs = ["0.0.0.0/0"]
  }

  expect_failures = [var.api_allowed_cidrs]
}

run "rejects_any_website_as_dashboard" {
  command = plan

  variables {
    dashboard_origins = ["*"]
  }

  expect_failures = [var.dashboard_origins]
}

run "rejects_a_version_that_the_tools_do_not_support" {
  command = plan

  variables {
    kubernetes_version = "1.34"
  }

  expect_failures = [var.kubernetes_version]
}
