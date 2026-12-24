# Passwords that the parts of the system share. They are created here and never written to the state or to a
# plan. The operator of PostgreSQL makes its own
locals {
  generated_passwords = ["redis-password", "keycloak-audit-client-secret", "grafana-admin-password"]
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

# Logins of services outside of the system. A secret of its own, so that a new mail password does not change the rest
resource "aws_secretsmanager_secret" "external" {
  name                    = "finops/${var.environment}/external"
  description             = "Logins for mail and Slack, read by External Secrets"
  kms_key_id              = aws_kms_key.data.arn
  recovery_window_in_days = var.disposable ? 0 : 30
}

resource "aws_secretsmanager_secret_version" "external" {
  secret_id = aws_secretsmanager_secret.external.id
  secret_string_wo = jsonencode({
    mail-username = var.external_logins.mail_username
    mail-password = var.external_logins.mail_password
    slack-url     = var.external_logins.slack_url
  })
  secret_string_wo_version = var.external_logins_version
}
