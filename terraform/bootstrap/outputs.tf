output "backend" {
  description = "Contents of ../backend.hcl"
  value       = <<-EOT
    bucket = "${aws_s3_bucket.state.id}"
    region = "${var.region}"
  EOT
}

output "github_variables" {
  description = "Variables of the GitHub repository, see ../README.md"
  value = {
    TF_STATE_BUCKET = aws_s3_bucket.state.id
    TF_PLAN_ROLE    = aws_iam_role.plan.arn
    TF_APPLY_ROLE   = aws_iam_role.apply.arn
  }
}
