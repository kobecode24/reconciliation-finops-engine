variable "environment" {
  description = "Name of this installation, part of all names"
  type        = string

  validation {
    condition     = can(regex("^[a-z]{2,12}$", var.environment))
    error_message = "Use 2 to 12 small letters, because the name becomes part of bucket names."
  }
}

variable "region" {
  description = "AWS region"
  type        = string
  default     = "us-east-1"
}

variable "vpc_cidr" {
  description = "Address range of the network, a /16"
  type        = string
  default     = "10.0.0.0/16"
}

variable "nat_gateway_per_zone" {
  description = "One NAT gateway per zone survives the loss of a zone, a single one is cheaper"
  type        = bool
}

variable "flow_logs" {
  description = "Record all connections in the network"
  type        = bool
}

variable "kubernetes_version" {
  description = "Istio 1.32, Argo CD 3.6, CloudNativePG 1.31 and Kyverno 1.20 all support 1.35 to 1.37"
  type        = string
  default     = "1.37"

  validation {
    condition     = contains(["1.35", "1.36", "1.37"], var.kubernetes_version)
    error_message = "The tools in the cluster support 1.35 to 1.37."
  }
}

variable "api_allowed_cidrs" {
  description = "Addresses that may reach the API of the cluster from the internet. Empty: only from inside of the network"
  type        = list(string)
  default     = []
  sensitive   = true # your own address does not belong into the log of a workflow

  validation {
    condition     = alltrue([for cidr in var.api_allowed_cidrs : can(cidrhost(cidr, 0)) && tonumber(split("/", cidr)[1]) >= 16])
    error_message = "Use ranges of /16 or smaller, for example 203.0.113.7/32."
  }
}

variable "cluster_admin_arns" {
  description = "IAM roles or users that administer the cluster with kubectl"
  type        = list(string)
  default     = []
}

variable "cluster_log_types" {
  description = "Logs of the control plane that go to CloudWatch"
  type        = list(string)
}

variable "log_retention_days" {
  description = "How long CloudWatch keeps logs"
  type        = number
}

variable "node_instance_types" {
  description = "Machine types with x86 processors. Several help only with SPOT"
  type        = list(string)
}

variable "node_capacity_type" {
  description = "ON_DEMAND, or SPOT: cheaper, but AWS can take the machine back"
  type        = string
  default     = "ON_DEMAND"

  validation {
    condition     = contains(["ON_DEMAND", "SPOT"], var.node_capacity_type)
    error_message = "Use ON_DEMAND or SPOT."
  }
}

variable "nodes_per_zone" {
  description = "Machines in each of the three zones"
  type        = object({ min = number, max = number, desired = number })

  validation {
    condition     = var.nodes_per_zone.min >= 1
    error_message = "Each zone needs a machine, otherwise the loss of one zone can stop Kafka and PostgreSQL."
  }
}

variable "node_disk_gb" {
  description = "Disk of each machine"
  type        = number
  default     = 50
}

variable "dashboard_origins" {
  description = "Addresses of the dashboard, for example https://finops.your-domain.com. Browsers upload files from there"
  type        = list(string)

  validation {
    condition     = alltrue([for origin in var.dashboard_origins : can(regex("^https://[^*/]+$", origin))])
    error_message = "Use full https addresses without a path or a wildcard."
  }
}

variable "files_retention_days" {
  description = "Delete uploaded files after this time. Null keeps them"
  type        = number
  default     = null
}

variable "archive_retention_years" {
  description = "Nothing in the audit archive can be deleted for this long"
  type        = number
  default     = 7
}

variable "external_logins" {
  description = "Logins for mail and Slack. Empty switches them off. Never written to the state or to a plan"
  type = object({
    mail_username = optional(string, "")
    mail_password = optional(string, "")
    slack_url     = optional(string, "")
  })
  default   = {}
  ephemeral = true
}

variable "external_logins_version" {
  description = "Count up after a change of external_logins, because Terraform cannot see the change itself"
  type        = number
  default     = 1
}

variable "disposable" {
  description = "True for a demonstration: terraform destroy deletes everything, data included. False protects cluster and data"
  type        = bool
  default     = false
}
