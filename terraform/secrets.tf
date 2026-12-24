# Passwords that only machines use. They are created here and never written to the state or to a plan
locals {
  generated_passwords = [
    "db-owner-password",
    "app-db-password",
    "ai-db-password",
    "redis-password",
    "keycloak-audit-client-secret",
  ]
}

ephemeral "random_password" "app" {
  for_each = toset(local.generated_passwords)

  length  = 32
  special = false # they also end up in connection addresses
}

resource "aws_secretsmanager_secret" "app" {
  name                    = "finops/${var.environment}/app"
  description             = "Passwords of the services, read by External Secrets"
  kms_key_id              = aws_kms_key.data.arn
  recovery_window_in_days = var.disposable ? 0 : 30
}

resource "aws_secretsmanager_secret_version" "app" {
  secret_id                = aws_secretsmanager_secret.app.id
  secret_string_wo         = jsonencode({ for name, password in ephemeral.random_password.app : name => password.result })
  secret_string_wo_version = 1 # count up for new passwords
}
