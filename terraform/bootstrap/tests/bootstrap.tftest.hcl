provider "aws" {
  region                      = "us-east-1"
  access_key                  = "test"
  secret_key                  = "test"
  skip_credentials_validation = true
  skip_requesting_account_id  = true
  skip_metadata_api_check     = true
}

override_data {
  target = data.aws_caller_identity.current
  values = { account_id = "111122223333" }
}

override_resource {
  target          = aws_iam_policy.boundary
  override_during = plan
  values          = { arn = "arn:aws:iam::111122223333:policy/terraform-finops-boundary" }
}

run "only_this_repository_can_log_in" {
  command = plan

  variables {
    github_repository    = "owner/name"
    github_owner_id      = 1
    github_repository_id = 2
  }

  assert {
    condition = toset(jsondecode(aws_iam_role.apply.assume_role_policy).Statement[0].Condition.StringEquals["token.actions.githubusercontent.com:sub"]) == toset([
      "repo:owner/name:environment:aws",
      "repo:owner@1/name@2:environment:aws",
    ])
    error_message = "Apply must be bound to the GitHub environment."
  }

  assert {
    condition = toset(jsondecode(aws_iam_role.plan.assume_role_policy).Statement[0].Condition.StringEquals["token.actions.githubusercontent.com:sub"]) == toset([
      "repo:owner/name:pull_request",
      "repo:owner/name:ref:refs/heads/main",
      "repo:owner@1/name@2:pull_request",
      "repo:owner@1/name@2:ref:refs/heads/main",
    ])
    error_message = "Plan is for pull requests and the main branch."
  }

  assert {
    condition = alltrue([
      for role in [aws_iam_role.plan, aws_iam_role.apply] :
      length(jsondecode(role.assume_role_policy).Statement) == 1 &&
      keys(jsondecode(role.assume_role_policy).Statement[0].Condition) == ["StringEquals"] &&
      jsondecode(role.assume_role_policy).Statement[0].Condition.StringEquals["token.actions.githubusercontent.com:aud"] == "sts.amazonaws.com"
    ])
    error_message = "The login must compare exactly, without wildcards, and check the audience."
  }
}

run "plan_reads_and_apply_cannot_raise_its_rights" {
  command = plan

  assert {
    condition     = endswith(aws_iam_role_policy_attachment.plan_read.policy_arn, "/ReadOnlyAccess")
    error_message = "The plan role must be read only."
  }

  assert {
    condition = alltrue([
      for statement in jsondecode(aws_iam_role_policy.plan_limits.policy).Statement :
      statement.Effect == "Deny" || statement.Resource == "arn:aws:s3:::finops-terraform-state-111122223333/plans/*"
    ])
    error_message = "The plan role may write nothing except saved plans."
  }

  assert {
    condition = alltrue([
      for statement in jsondecode(aws_iam_role_policy.apply_roles.policy).Statement :
      statement.Sid == "Read" || can(regex("^arn:aws:iam::111122223333:(role|policy)/finops-\\*$", statement.Resource))
    ])
    error_message = "The apply role may only change roles and policies of this project, not its own."
  }

  assert {
    condition = alltrue([
      for statement in jsondecode(aws_iam_role_policy.apply_roles.policy).Statement :
      statement.Condition.StringEquals["iam:PermissionsBoundary"] == "arn:aws:iam::111122223333:policy/terraform-finops-boundary"
      if contains(flatten([statement.Action]), "iam:CreateRole") || contains(flatten([statement.Action]), "iam:AttachRolePolicy") || contains(flatten([statement.Action]), "iam:PutRolePolicy")
    ])
    error_message = "New roles need the boundary, otherwise the apply role could create an administrator."
  }
}

run "state_is_private_and_encrypted" {
  command = plan

  assert {
    condition = (aws_s3_bucket_public_access_block.state.block_public_acls && aws_s3_bucket_public_access_block.state.block_public_policy &&
    aws_s3_bucket_public_access_block.state.ignore_public_acls && aws_s3_bucket_public_access_block.state.restrict_public_buckets)
    error_message = "The state may not be public."
  }

  assert {
    condition     = one(aws_s3_bucket_versioning.state.versioning_configuration).status == "Enabled"
    error_message = "Old states must be kept."
  }

  assert {
    condition     = !aws_s3_bucket.state.force_destroy
    error_message = "By default the state cannot be deleted by accident."
  }
}

run "rejects_a_wildcard_as_repository" {
  command = plan

  variables {
    github_repository = "owner/*"
  }

  expect_failures = [var.github_repository]
}
