variable "region" {
  description = "AWS region of the state"
  type        = string
  default     = "us-east-1"
}

variable "github_repository" {
  description = "Only workflows of this repository can log in"
  type        = string
  default     = "kobecode24/Distributed-FinOps-Reconciliation-Engine"

  validation {
    condition     = can(regex("^[A-Za-z0-9-]+/[A-Za-z0-9._-]+$", var.github_repository))
    error_message = "Write owner/name, without a wildcard."
  }
}

# gh api repos/OWNER/NAME --jq '.owner.id, .id'
variable "github_owner_id" {
  description = "Number of the owner. Unlike the name, nobody else can get it later"
  type        = number
  default     = 144924056
}

variable "github_repository_id" {
  description = "Number of the repository"
  type        = number
  default     = 1163836110
}

variable "github_environment" {
  description = "GitHub environment that approves an apply"
  type        = string
  default     = "aws"
}

variable "disposable" {
  description = "True lets terraform destroy delete the state bucket with all its contents"
  type        = bool
  default     = false
}
