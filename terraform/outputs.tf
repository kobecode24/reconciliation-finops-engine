output "region" {
  description = "AWS region"
  value       = var.region
}

output "cluster_name" {
  description = "Name of the cluster, also for the AWS Load Balancer Controller"
  value       = module.eks.cluster_name
}

output "vpc_id" {
  description = "Network, for the AWS Load Balancer Controller, which cannot ask the machine for it"
  value       = module.vpc.vpc_id
}

output "files_bucket" {
  description = "MINIO_BUCKET of api-gateway, reconciliation-api and reconciliation-worker"
  value       = aws_s3_bucket.this["files"].id
}

output "archive_bucket" {
  description = "AUDIT_BUCKET of audit-service"
  value       = aws_s3_bucket.this["archive"].id
}

output "archive_lock_mode" {
  description = "Object Lock mode that audit-service must use, S3 refuses the other one"
  value       = local.archive_lock_mode
}

output "backups_bucket" {
  description = "Backups of CloudNativePG"
  value       = aws_s3_bucket.this["backups"].id
}

output "app_secret_name" {
  description = "Generated passwords: redis-password, keycloak-audit-client-secret, grafana-admin-password"
  value       = aws_secretsmanager_secret.app.name
}

output "external_secret_name" {
  description = "Logins from outside: mail-username, mail-password, slack-url. Empty by default"
  value       = aws_secretsmanager_secret.external.name
}

output "kubeconfig_command" {
  description = "Gives kubectl access to the cluster"
  value       = "aws eks update-kubeconfig --region ${var.region} --name ${module.eks.cluster_name}"
}
