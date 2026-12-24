# What Terraform itself needs before the rest can run: a place for its state, and roles for GitHub
# Actions without a stored key. Applied once by hand with your own login, its state stays on your machine

terraform {
  required_version = "~> 1.17"

  required_providers {
    aws = {
      source  = "hashicorp/aws"
      version = "~> 6.75"
    }
  }
}

provider "aws" {
  region = var.region

  default_tags {
    tags = {
      Project   = "finops"
      ManagedBy = "terraform-bootstrap"
    }
  }
}

data "aws_caller_identity" "current" {}

data "aws_partition" "current" {}

locals {
  account_id   = data.aws_caller_identity.current.account_id
  partition    = data.aws_partition.current.partition
  iam          = "arn:${local.partition}:iam::${local.account_id}"
  state_bucket = "finops-terraform-state-${local.account_id}"
  state_arn    = "arn:${local.partition}:s3:::${local.state_bucket}"
}

# ── State ─────────────────────────────────────────────────────
resource "aws_s3_bucket" "state" {
  bucket        = local.state_bucket
  force_destroy = var.disposable
}

resource "aws_s3_bucket_public_access_block" "state" {
  bucket                  = aws_s3_bucket.state.id
  block_public_acls       = true
  block_public_policy     = true
  ignore_public_acls      = true
  restrict_public_buckets = true
}

resource "aws_s3_bucket_versioning" "state" {
  bucket = aws_s3_bucket.state.id
  versioning_configuration {
    status = "Enabled"
  }
}

# An own key would cost a dollar per month and protect nothing more: there are no passwords in the state, see ../secrets.tf
#trivy:ignore:AWS-0132
resource "aws_s3_bucket_server_side_encryption_configuration" "state" {
  bucket = aws_s3_bucket.state.id
  rule {
    apply_server_side_encryption_by_default {
      sse_algorithm = "AES256"
    }
  }
}

resource "aws_s3_bucket_lifecycle_configuration" "state" {
  bucket = aws_s3_bucket.state.id

  rule {
    id     = "old-states"
    status = "Enabled"
    filter {}
    noncurrent_version_expiration {
      noncurrent_days = 90
    }
  }

  rule {
    id     = "saved-plans"
    status = "Enabled"
    filter {
      prefix = "plans/"
    }
    expiration {
      days = 7
    }
  }

  depends_on = [aws_s3_bucket_versioning.state]
}

resource "aws_s3_bucket_policy" "state" {
  bucket = aws_s3_bucket.state.id
  policy = jsonencode({
    Version = "2012-10-17"
    Statement = [{
      Sid       = "OnlyEncryptedConnections"
      Effect    = "Deny"
      Principal = "*"
      Action    = "s3:*"
      Resource  = [local.state_arn, "${local.state_arn}/*"]
      Condition = { Bool = { "aws:SecureTransport" = "false" } }
    }]
  })

  depends_on = [aws_s3_bucket_public_access_block.state]
}

# ── Login of GitHub Actions ───────────────────────────────────
resource "aws_iam_openid_connect_provider" "github" {
  url            = "https://token.actions.githubusercontent.com"
  client_id_list = ["sts.amazonaws.com"]
}

locals {
  # GitHub adds the numbers for repositories that are new, renamed or moved since 2026-07-15.
  # Both spellings mean the same repository
  owner = split("/", var.github_repository)[0]
  repo  = split("/", var.github_repository)[1]
  subjects = [
    "repo:${var.github_repository}",
    "repo:${local.owner}@${var.github_owner_id}/${local.repo}@${var.github_repository_id}",
  ]

  trust = { for role, contexts in {
    plan  = ["pull_request", "ref:refs/heads/main"]
    apply = ["environment:${var.github_environment}"]
    } : role => jsonencode({
      Version = "2012-10-17"
      Statement = [{
        Effect    = "Allow"
        Action    = "sts:AssumeRoleWithWebIdentity"
        Principal = { Federated = "${local.iam}:oidc-provider/token.actions.githubusercontent.com" }
        Condition = { StringEquals = {
          "token.actions.githubusercontent.com:aud" = "sts.amazonaws.com"
          "token.actions.githubusercontent.com:sub" = [for pair in setproduct(local.subjects, contexts) : "${pair[0]}:${pair[1]}"]
        } }
      }]
  }) }
}

# ── Plan: may read settings, but no contents ──────────────────
resource "aws_iam_role" "plan" {
  name               = "terraform-finops-plan"
  description        = "terraform plan on pull requests, read only"
  assume_role_policy = local.trust.plan
}

resource "aws_iam_role_policy_attachment" "plan_read" {
  role       = aws_iam_role.plan.name
  policy_arn = "arn:${local.partition}:iam::aws:policy/ReadOnlyAccess"
}

resource "aws_iam_role_policy" "plan_limits" {
  name = "limits"
  role = aws_iam_role.plan.id
  policy = jsonencode({
    Version = "2012-10-17"
    Statement = [
      {
        Sid         = "NoFilesExceptTheState"
        Effect      = "Deny"
        Action      = ["s3:GetObject", "s3:GetObjectVersion"]
        NotResource = "${local.state_arn}/*"
      },
      {
        Sid      = "NoSecretsAndNoLogs"
        Effect   = "Deny"
        Action   = ["secretsmanager:GetSecretValue", "ssm:GetParameter*", "logs:GetLogEvents", "logs:FilterLogEvents", "logs:StartQuery"]
        Resource = "*"
      },
      {
        # The apply job checks the checksum of the plan, so nobody can slip it another one
        Sid      = "SavePlans"
        Effect   = "Allow"
        Action   = "s3:PutObject"
        Resource = "${local.state_arn}/plans/*"
      },
    ]
  })
}

# ── Apply: only after the approval of the GitHub environment ──
resource "aws_iam_role" "apply" {
  name                 = "terraform-finops-apply"
  description          = "terraform apply, bound to the GitHub environment ${var.github_environment}"
  assume_role_policy   = local.trust.apply
  max_session_duration = 7200 # creating and destroying a cluster takes up to half an hour each
}

# Everything except users and rights
resource "aws_iam_role_policy_attachment" "apply_power_user" {
  role       = aws_iam_role.apply.name
  policy_arn = "arn:${local.partition}:iam::aws:policy/PowerUserAccess"
}

# Roles it creates can never do more than this. Without the limit it could create an administrator for itself
resource "aws_iam_policy" "boundary" {
  name        = "terraform-finops-boundary"
  description = "Upper limit for every role that Terraform creates for this project"
  policy = jsonencode({
    Version = "2012-10-17"
    Statement = [
      {
        Sid       = "NoUsersAndRights"
        Effect    = "Allow"
        NotAction = ["iam:*", "organizations:*", "account:*"]
        Resource  = "*"
      },
      {
        Sid      = "NeededByTheClusterAndTheLoadBalancerController"
        Effect   = "Allow"
        Action   = ["iam:CreateServiceLinkedRole", "iam:ListServerCertificates", "iam:GetServerCertificate"]
        Resource = "*"
      },
    ]
  })
}

resource "aws_iam_role_policy" "apply_roles" {
  name = "roles-of-this-project"
  role = aws_iam_role.apply.id
  policy = jsonencode({
    Version = "2012-10-17"
    Statement = [
      {
        Sid      = "Read"
        Effect   = "Allow"
        Action   = ["iam:Get*", "iam:List*"]
        Resource = "*"
      },
      {
        Sid    = "GiveRightsOnlyWithinTheBoundary"
        Effect = "Allow"
        Action = [
          "iam:CreateRole", "iam:PutRolePermissionsBoundary",
          "iam:AttachRolePolicy", "iam:DetachRolePolicy", "iam:PutRolePolicy", "iam:DeleteRolePolicy",
        ]
        Resource  = "${local.iam}:role/finops-*"
        Condition = { StringEquals = { "iam:PermissionsBoundary" = aws_iam_policy.boundary.arn } }
      },
      {
        Sid    = "ManageRoles"
        Effect = "Allow"
        Action = [
          "iam:DeleteRole", "iam:UpdateRole", "iam:UpdateRoleDescription", "iam:UpdateAssumeRolePolicy",
          "iam:TagRole", "iam:UntagRole",
        ]
        Resource = "${local.iam}:role/finops-*"
      },
      {
        Sid    = "ManagePolicies"
        Effect = "Allow"
        Action = [
          "iam:CreatePolicy", "iam:DeletePolicy", "iam:CreatePolicyVersion", "iam:DeletePolicyVersion",
          "iam:TagPolicy", "iam:UntagPolicy",
        ]
        Resource = "${local.iam}:policy/finops-*"
      },
      {
        Sid      = "GiveRolesToServices"
        Effect   = "Allow"
        Action   = "iam:PassRole"
        Resource = "${local.iam}:role/finops-*"
      },
    ]
  })
}
